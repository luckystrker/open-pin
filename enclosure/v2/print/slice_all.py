#!/usr/bin/env python3
"""Slice every printable enclosure v2 part and report what the slicer says.

Machine: 180 x 180 x 180 mm bed-slinger, 0.4 mm nozzle, open frame.
Process: 0.2 mm layers, 3 perimeters, PETG.
Orientations: exactly as documented in enclosure/v2/DESIGN_NOTES.md - the
print-oriented meshes written by make_print_stl.py are the exported meshes
translated onto the bed, nothing else.

Every part is sliced twice: once with the documented settings (no support) and
once with support generation enabled, so that the report can quote both.

Outputs
    enclosure/v2/print/<part>.3mf          project file per part (no G-code)
    enclosure/v2/print/plate_two_tone.3mf  all five parts, two filaments
    enclosure/v2/print/slice_results.json  every number quoted in SLICING.md

Usage
    python enclosure/v2/print/slice_all.py [--skip-plate] [--skip-verify]

Environment
    SLICER      path to the slicer executable
    SLICER_RES  path to the slicer's BBL profile directory
    SLICE_WORK  scratch directory (never committed)
"""
from __future__ import annotations

import argparse
import json
import math
import os
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

from flatten_preset import (apply_resolved, flatten,          # noqa: E402
                           read_config_block, write)
from gcode_stats import GCode                                # noqa: E402

V2 = HERE.parent
STL = HERE / "stl"
WORK = Path(os.environ.get("SLICE_WORK", r"C:/tmp/openpin_slice"))
SLICER = os.environ.get("SLICER", r"C:/tools/BambuStudio/bambu-studio.exe")

MACHINE = "Bambu Lab A1 mini 0.4 nozzle"
PROCESS = "0.20mm Standard @BBL A1M"
FILAMENT = "Bambu PETG Basic @BBL A1M 0.4 nozzle"

MACHINE_OVERRIDES = {"curr_bed_type": "Textured PEI Plate"}
PROCESS_OVERRIDES = {"wall_loops": "3", "wall_generator": "arachne"}
SUPPORT_OVERRIDES = {
    "enable_support": "1",
    "support_type": "normal(auto)",
    "support_on_build_plate_only": "1",
    "support_threshold_angle": "30",
    "support_top_z_distance": "0.2",
    "support_bottom_z_distance": "0.2",
    "support_object_xy_distance": "0.35",
}
BRIM_OVERRIDES = {"brim_type": "outer_only", "brim_width": "5"}
# the single-filament probe slice resolves enable_prime_tower to 0, so the
# two-tone plate has to switch the prime tower back on explicitly
PLATE_OVERRIDES = {"enable_prime_tower": "1"}

BODY_COLOUR = "#00AE42"
ACCENT_COLOUR = "#FF7F00"

PARTS = {
    "shell": dict(stl="shell_print.stl", accent=False, recommend="support"),
    "lid": dict(stl="lid_print.stl", accent=True, recommend="support"),
    "cap": dict(stl="cap_print.stl", accent=True, recommend="support"),
    "clip": dict(stl="clip_print.stl", accent=False, recommend="doc"),
    "lightpipe": dict(stl="lightpipe_print.stl", accent=True, recommend="brim"),
}

# plate layout: plate coordinates of each part's bounding-box centre (mm).
# The bed is 180 x 180 and every gap below is >= 8 mm, so the skirt, the brim
# and the prime tower have room.
PLATE = {
    "shell": (109.25, 113.30),
    "lid": (109.25, 66.30),
    "clip": (56.25, 66.30),
    "cap": (56.25, 101.30),
    "lightpipe": (56.25, 116.30),
}

STRIP = ("Metadata/plate_1.gcode", "Metadata/plate_1.gcode.md5",
         "Metadata/slice_info.config")

# prime tower position for the two-tone plate (bed coordinates, mm)
PLATE_TOWER = (20.0, 145.0)

# part coordinates of the features the two verification checks look at
PROBE = {
    "shell_wall_x": 14.5,          # between two grip ribs
    "shell_wall_z": [4.0, 8.0, 16.0],
    "boss": (4.25, 5.43),          # M2 boss 1 axis, part coordinates
    "boss_z": [4.0, 6.8, 7.6],
    "mic_port": (42.8, 14.28),
    "led_window": (45.7, 10.88),
    "grille": (13.2, 16.0),
}

# the print meshes are the exported meshes centred on the plate origin
CENTRE = {"shell": (27.5, 16.0), "lid": (25.37, 16.0), "cap": (4.5, 4.5),
          "clip": (13.0, 3.45), "lightpipe": (2.0, 2.0)}


# --------------------------------------------------------------------------
def app_resolved() -> dict[str, str]:
    """Slice the smallest part with the stock presets and read the config."""
    work = WORK / "resolve"
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)
    res = Path(os.environ.get("SLICER_RES",
                              r"C:/tools/BambuStudio/resources/profiles/BBL"))
    args = [
        "--slice", "0", "--outputdir", str(work),
        "--load-settings",
        f"{res / 'machine' / (MACHINE + '.json')};"
        f"{res / 'process' / (PROCESS + '.json')}",
        "--load-filaments", str(res / "filament" / (FILAMENT + ".json")),
        str(STL / "lightpipe_print.stl"),
    ]
    run_slicer(work, args)
    return read_config_block(work / "plate_1.gcode")


def build_presets() -> dict[str, Path]:
    pres = WORK / "presets"
    resolved = app_resolved()
    machine = apply_resolved(flatten("machine", MACHINE), resolved)
    machine.update(MACHINE_OVERRIDES)
    process = apply_resolved(flatten("process", PROCESS), resolved)
    process.update(PROCESS_OVERRIDES)
    process_sup = apply_resolved(flatten("process", PROCESS), resolved)
    process_sup.update({**PROCESS_OVERRIDES, **SUPPORT_OVERRIDES})
    process_brim = apply_resolved(flatten("process", PROCESS), resolved)
    process_brim.update({**PROCESS_OVERRIDES, **BRIM_OVERRIDES})
    process_plate = apply_resolved(flatten("process", PROCESS), resolved)
    process_plate.update({**PROCESS_OVERRIDES, **SUPPORT_OVERRIDES,
                          **PLATE_OVERRIDES})
    body = apply_resolved(flatten("filament", FILAMENT), resolved)
    accent = dict(body)
    accent["name"] = "open-pin PETG accent"
    accent["filament_colour"] = [ACCENT_COLOUR]
    body["filament_colour"] = [BODY_COLOUR]
    return {
        "machine": write(machine, pres / "machine.json"),
        "process": write(process, pres / "process.json"),
        "process_support": write(process_sup, pres / "process_support.json"),
        "process_brim": write(process_brim, pres / "process_brim.json"),
        "process_plate": write(process_plate, pres / "process_plate.json"),
        "body": write(body, pres / "filament_body.json"),
        "accent": write(accent, pres / "filament_accent.json"),
    }


def run_slicer(work: Path, args: list[str]) -> int:
    work.mkdir(parents=True, exist_ok=True)
    return subprocess.run([SLICER] + args, cwd=str(work),
                          capture_output=True).returncode


def variant_process(presets: dict[str, Path], variant: str) -> Path:
    return {"doc": presets["process"],
            "support": presets["process_support"],
            "brim": presets["process_brim"]}[variant]


def slice_part(name: str, variant: str, presets: dict[str, Path],
               reuse: bool = False) -> dict:
    work = WORK / f"{name}_{variant}"
    project = work / f"{name}.3mf"
    if reuse and (work / "result.json").exists() and project.exists():
        res = json.loads((work / "result.json").read_text(encoding="utf-8"))
        return dict(name=name, variant=variant, work=work, rc=0, result=res,
                    gcode=GCode(str(work / "plate_1.gcode")), project=project)
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)
    stl = STL / PARTS[name]["stl"]
    args = [
        "--slice", "0",
        "--outputdir", str(work),
        "--load-settings",
        f"{presets['machine']};{variant_process(presets, variant)}",
        "--load-filaments", str(presets["body"]),
        "--export-3mf", f"{name}.3mf",
        str(stl),
    ]
    rc = run_slicer(work, args)
    res = json.loads((work / "result.json").read_text(encoding="utf-8"))
    if res.get("return_code") != 0:
        raise RuntimeError(f"{name}/{variant}: {res.get('error_string')}")
    return dict(name=name, variant=variant, work=work, rc=rc, result=res,
                gcode=GCode(str(work / "plate_1.gcode")),
                project=work / f"{name}.3mf")


def placement(three_mf: Path) -> dict[str, tuple[float, float, float]]:
    """part name -> build translation (tx, ty, tz) from the project file."""
    with zipfile.ZipFile(three_mf) as z:
        model = z.read("3D/3dmodel.model").decode("utf-8", "replace")
        ms = z.read("Metadata/model_settings.config").decode("utf-8", "replace")
    names = {}
    for m in re.finditer(r'<object id="(\d+)">(.*?)</object>', ms, re.S):
        nm = re.search(r'key="name" value="([^"]+)"', m.group(2))
        if nm:
            stem = Path(nm.group(1)).stem
            names[m.group(1)] = stem[:-6] if stem.endswith("_print") else stem
    out = {}
    for m in re.finditer(r'<item objectid="(\d+)"[^>]*transform="([^"]+)"',
                         model):
        vals = [float(v) for v in m.group(2).split()]
        if len(vals) >= 12 and m.group(1) in names:
            out[names[m.group(1)]] = (vals[9], vals[10], vals[11])
    return out


def strip_project(src: Path, dst: Path) -> None:
    """Copy a project 3MF without the machine-specific G-code."""
    with zipfile.ZipFile(src) as zin, zipfile.ZipFile(
            dst, "w", zipfile.ZIP_DEFLATED) as zout:
        for item in zin.infolist():
            if item.filename in STRIP:
                continue
            data = zin.read(item.filename)
            if item.filename == "Metadata/model_settings.config":
                text = data.decode("utf-8")
                text = re.sub(r'\s*<metadata key="gcode_file"[^/]*/>', "", text)
                data = text.encode("utf-8")
            zout.writestr(item, data)


def total_time(header: dict[str, str]) -> str:
    raw = header.get("model printing time", "")
    m = re.search(r"total estimated time:\s*(.+)$", raw)
    return m.group(1).strip() if m else raw


def summarise(r: dict, place: dict) -> dict:
    res, gc = r["result"], r["gcode"]
    plate = res["sliced_plates"][0]
    hdr = gc.header
    feats = gc.feature_volumes()
    sup = gc.support_volume()
    zs = gc.layer_zs()
    b = gc.bbox(feats=("Outer wall", "Inner wall", "Internal solid infill",
                       "Sparse infill", "Top surface", "Bottom surface",
                       "Bridge", "Gap infill", "Overhang wall"))
    return {
        "part": r["name"],
        "variant": r["variant"],
        "print_time_s": round(plate["total_predication"], 1),
        "print_time_human": total_time(hdr),
        "layers": int(hdr.get("total layer number", 0) or len(zs)),
        "print_height_mm": float(hdr.get("max_z_height", 0) or 0),
        "filament_g": float(hdr.get("total filament weight [g]", "0") or 0),
        "filament_mm": float(hdr.get("total filament length [mm]", "0") or 0),
        "filament_mm3": round(gc.total_volume(), 1),
        "support_mm3": round(sup, 1),
        "support_cm3": round(sup / 1000.0, 3),
        "feature_mm3": {k: round(v, 1) for k, v in sorted(feats.items())},
        "bbox_mm": [round(v, 2) for v in b],
        "plate_translation": place.get(r["name"]),
        "warning_message": plate.get("warning_message", ""),
        "filaments": plate.get("filaments", []),
    }


# ------------------------------------------------------------- verification
def local(part: str, px: float, py: float) -> tuple[float, float]:
    cx, cy = CENTRE[part]
    return px - cx, py - cy


def mesh_wall_intervals(stl: Path, x: float, z: float) -> list[tuple]:
    """Solid intervals along y at (x, z), read from the exported mesh."""
    import numpy as np
    from stl import mesh as stl_mesh
    tris = np.asarray(stl_mesh.Mesh.from_file(str(stl)).vectors, dtype=float)
    hits = []
    for t in tris:
        a, b, c = t
        m = np.array([[b[0] - a[0], c[0] - a[0]], [b[2] - a[2], c[2] - a[2]]])
        rhs = np.array([x - a[0], z - a[2]])
        det = m[0, 0] * m[1, 1] - m[0, 1] * m[1, 0]
        if abs(det) < 1e-12:
            continue
        u = (rhs[0] * m[1, 1] - rhs[1] * m[0, 1]) / det
        v = (m[0, 0] * rhs[1] - m[1, 0] * rhs[0]) / det
        if u < -1e-9 or v < -1e-9 or u + v > 1 + 1e-9:
            continue
        hits.append(a[1] + u * (b[1] - a[1]) + v * (c[1] - a[1]))
    hits.sort()
    merged = []
    for i in range(0, len(hits) - 1, 2):
        merged.append((round(hits[i], 3), round(hits[i + 1], 3)))
    return merged


def verify_shell_wall(r: dict, place: dict) -> dict:
    """Count the beads across the long wall and their widths."""
    tx, ty, _ = place["shell"]
    out = {"probe": "vertical line at part x = %.1f mm, -Y long wall"
                    % PROBE["shell_wall_x"], "samples": []}
    lx, _ = local("shell", PROBE["shell_wall_x"], 0.0)
    gc = r["gcode"]
    for z in PROBE["shell_wall_z"]:
        iv = mesh_wall_intervals(V2 / "openpin_shell_v2.stl",
                                 PROBE["shell_wall_x"], z)
        rows = []
        for m in gc.moves:
            if abs(m.z - z) > 0.01 or m.x0 == m.x1:
                continue
            if not (min(m.x0, m.x1) <= tx + lx <= max(m.x0, m.x1)):
                continue
            t = (tx + lx - m.x0) / (m.x1 - m.x0)
            yy = m.y0 + t * (m.y1 - m.y0)
            if not (ty - 18.0 <= yy <= ty - 11.0):
                continue
            rows.append((yy - ty + 16.0, m.feat,
                         (m.e * 2.4053) / (m.length * 0.2)))
        rows.sort()
        out["samples"].append({
            "z_mm": z,
            "mesh_solid_intervals_part_y": iv,
            "wall_thickness_mm": round(iv[0][1] - iv[0][0], 3) if iv else None,
            "bead_count": len(rows),
            "beads": [{"part_y": round(a, 3), "feature": f,
                       "width_mm": round(w, 3)} for a, f, w in rows],
        })
    return out


def verify_shell_slots(r: dict, place: dict) -> dict:
    """The USB-C slot and the slide-switch slot must stay open."""
    tx, ty, _ = place["shell"]
    gc = r["gcode"]
    out = {}

    def open_at(x0, x1, y0, y1, z):
        hits = []
        for m in gc.moves:
            if abs(m.z - z) > 0.01:
                continue
            for (px, py) in ((m.x0, m.y0), (m.x1, m.y1),
                             ((m.x0 + m.x1) / 2, (m.y0 + m.y1) / 2)):
                lx, ly = px - tx, py - ty
                if x0 <= lx <= x1 and y0 <= ly <= y1:
                    hits.append((round(lx, 2), round(ly, 2), m.feat))
        return hits

    # USB-C slot: 12.6 x 6.4 mm in the -Y wall, part x 26.5..39.1, z 10.0..16.4
    out["usb_slot_open"] = not open_at(27.0, 38.5, -16.0, -13.6, 12.0)
    out["usb_slot_hits"] = open_at(27.0, 38.5, -16.0, -13.6, 12.0)[:6]
    # slide-switch slot: 5.4 x 2.9 mm in the +Y wall, part x 40.5..45.9, z 2.95..5.85
    out["switch_slot_open"] = not open_at(41.0, 45.4, 13.6, 16.0, 4.0)
    out["switch_slot_hits"] = open_at(41.0, 45.4, 13.6, 16.0, 4.0)[:6]
    return out


def verify_lid(r: dict, place: dict) -> dict:
    tx, ty, _ = place["lid"]
    lx, ly = local("lid", *PROBE["boss"])
    gc = r["gcode"]
    out = {"boss_axis_local": [round(lx, 3), round(ly, 3)],
           "variant": r["variant"], "samples": []}
    # expected bore radius at each probe height (mm)
    expect = {4.0: ("M2 insert pocket d3.3", 1.65),
              6.8: ("screw clearance hole d2.2", 1.10),
              7.6: ("counterbore d4.2", 2.10)}
    for z in PROBE["boss_z"]:
        prof = gc.radial_profile(tx + lx, ty + ly, 4.0, z=z)
        name, rad = expect.get(z, ("", 0.0))
        inside = {k: [[round(a, 3), round(b, 3)] for a, b in v
                      if b < rad - 0.1]
                  for k, v in prof.items()}
        inside = {k: v for k, v in inside.items() if v}
        out["samples"].append({
            "z_mm": z,
            "feature": name,
            "bore_radius_mm": rad,
            "bands": {k: [[round(a, 3), round(b, 3)] for a, b in v]
                      for k, v in sorted(prof.items())},
            "material_inside_bore": inside,
            "bore_clear": not inside,
        })
    # Support material inside a bore, measured over every layer: a probe at a
    # single height can miss a support grid line that does not pass the axis.
    for z, (name, rad) in ((4.0, expect[4.0]), (6.8, expect[6.8])):
        zs = []
        feats = set()
        for m in gc.moves:
            r = min(math.hypot(m.x0 - tx - lx, m.y0 - ty - ly),
                    math.hypot(m.x1 - tx - lx, m.y1 - ty - ly),
                    math.hypot((m.x0 + m.x1) / 2 - tx - lx,
                               (m.y0 + m.y1) / 2 - ty - ly))
            if r < rad - 0.1:
                feats.add(m.feat)
                zs.append(round(m.z, 2))
        out.setdefault("bore_scan", {})[name] = {
            "features": sorted(feats),
            "layers": len(set(zs)),
            "z_min": min(zs) if zs else None,
            "z_max": max(zs) if zs else None,
        }

    # mic port, LED window and one grille slot, all in the lid plate
    for key, rmax in (("mic_port", 1.6), ("led_window", 2.6)):
        px, py = PROBE[key]
        lx2, ly2 = local("lid", px, py)
        prof = gc.radial_profile(tx + lx2, ty + ly2, rmax, z=7.0)
        out[key] = {k: [[round(a, 3), round(b, 3)] for a, b in v]
                    for k, v in sorted(prof.items())}
    # raised wordmark: plateau at 7.85 mm, relief top at 8.20 mm
    wx0, wy0 = local("lid", 25.37, 14.31)
    wx1, wy1 = local("lid", 38.54, 17.23)
    for z in (7.8, 8.0, 8.2):
        sel = [m for m in gc.moves if abs(m.z - z) < 0.01
               and wx0 <= m.x0 - tx <= wx1 and wy0 <= m.y0 - ty <= wy1]
        out.setdefault("wordmark", {})[str(z)] = {
            "moves": len(sel),
            "features": sorted({m.feat for m in sel}),
        }
    gx, gy = local("lid", *PROBE["grille"])
    # a radial slot lies along +x from the grille centre: it must be empty
    hits = gc.probe_y(ty + gy, tx + gx + 2.7, tx + gx + 9.3, z=7.0)
    out["grille_slot_empty"] = len(hits) == 0
    out["grille_slot_hits"] = [[round(h[0] - tx - gx, 3), h[1]] for h in hits]
    hits2 = gc.probe_y(ty + gy + 1.9, tx + gx + 2.7, tx + gx + 9.3, z=7.0)
    out["grille_between_slots_hits"] = len(hits2)
    return out


# --------------------------------------------------------------------- plate
def build_plate(presets: dict[str, Path]) -> dict:
    work = WORK / "plate"
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)
    stls = [str(STL / PARTS[n]["stl"]) for n in PARTS]
    args = [
        "--slice", "0", "--outputdir", str(work), "--arrange", "1",
        "--load-settings", f"{presets['machine']};{presets['process_plate']}",
        "--load-filaments", f"{presets['body']};{presets['accent']}",
        "--export-3mf", "plate_raw.3mf",
    ] + stls
    run_slicer(work, args)
    raw = work / "plate_raw.3mf"
    res = json.loads((work / "result.json").read_text(encoding="utf-8"))
    if res.get("return_code") != 0:
        raise RuntimeError("plate: " + str(res.get("error_string")))

    fixed = work / "plate_fixed.3mf"
    rewrite_plate(raw, fixed)
    run_slicer(work, ["--slice", "0", "--outputdir", str(work),
                      "--export-3mf", "plate_two_tone.3mf", str(fixed)])
    res2 = json.loads((work / "result.json").read_text(encoding="utf-8"))
    if res2.get("return_code") != 0:
        raise RuntimeError("plate re-slice: " + str(res2.get("error_string")))
    gc = GCode(str(work / "plate_1.gcode"))
    with zipfile.ZipFile(work / "plate_two_tone.3mf") as z:
        plate_json = json.loads(z.read("Metadata/plate_1.json").decode("utf-8"))
    strip_project(work / "plate_two_tone.3mf", HERE / "plate_two_tone.3mf")
    p = res2["sliced_plates"][0]
    return {
        "print_time_s": round(p["total_predication"], 1),
        "print_time_human": total_time(gc.header),
        "layers": int(gc.header.get("total layer number", 0) or 0),
        "filament_g": [float(v) for v in
                       gc.header.get("total filament weight [g]", "0").split(",")],
        "filaments": p.get("filaments", []),
        "support_cm3": round(gc.support_volume() / 1000.0, 3),
        "feature_mm3": {k: round(v, 1) for k, v in
                        sorted(gc.feature_volumes().items())},
        "objects": plate_json.get("bbox_objects", []),
        "bbox_all": plate_json.get("bbox_all", []),
        "warning_message": p.get("warning_message", ""),
        "layout": {k: list(v) for k, v in PLATE.items()},
    }


def rewrite_plate(src: Path, dst: Path) -> None:
    """Force the plate layout and the two-tone extruder assignment."""
    with zipfile.ZipFile(src) as zin:
        names = {}
        ms = zin.read("Metadata/model_settings.config").decode("utf-8", "replace")
        for m in re.finditer(r'<object id="(\d+)">(.*?)</object>', ms, re.S):
            nm = re.search(r'key="name" value="([^"]+)"', m.group(2))
            if nm:
                stem = Path(nm.group(1)).stem
                names[m.group(1)] = stem[:-6] if stem.endswith("_print") else stem
        model = zin.read("3D/3dmodel.model").decode("utf-8", "replace")

        def fix_item(m):
            part = names.get(m.group(1))
            if part not in PLATE:
                return m.group(0)
            tx, ty = PLATE[part]
            return (f'<item objectid="{m.group(1)}" p:UUID="{m.group(2)}" '
                    f'transform="1 0 0 0 1 0 0 0 1 {tx} {ty} 0" printable="1"/>')

        model = re.sub(
            r'<item objectid="(\d+)" p:UUID="([^"]+)" transform="[^"]+"'
            r' printable="1"/>', fix_item, model)

        def fix_extruder(m):
            part = names.get(m.group(1))
            val = "2" if PARTS.get(part, {}).get("accent") else "1"
            body = m.group(2)
            if 'key="extruder"' in body:
                body = re.sub(r'key="extruder" value="\d+"',
                              f'key="extruder" value="{val}"', body)
            else:
                body = body.replace(
                    "<metadata",
                    f'<metadata key="extruder" value="{val}"/>\n    <metadata', 1)
            return f'<object id="{m.group(1)}">{body}</object>'

        ms = re.sub(r'<object id="(\d+)">(.*?)</object>', fix_extruder, ms,
                    flags=re.S)

        with zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED) as zout:
            for item in zin.infolist():
                data = zin.read(item.filename)
                if item.filename == "3D/3dmodel.model":
                    data = model.encode("utf-8")
                elif item.filename == "Metadata/model_settings.config":
                    data = ms.encode("utf-8")
                elif item.filename == "Metadata/project_settings.config":
                    ps = json.loads(data.decode("utf-8"))
                    ps["wipe_tower_x"] = [str(PLATE_TOWER[0])]
                    ps["wipe_tower_y"] = [str(PLATE_TOWER[1])]
                    data = json.dumps(ps, indent=2).encode("utf-8")
                zout.writestr(item, data)


# ----------------------------------------------------------------------- main
def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--skip-plate", action="store_true")
    ap.add_argument("--skip-verify", action="store_true")
    ap.add_argument("--reuse", action="store_true",
                    help="reuse the scratch slices instead of re-slicing")
    args = ap.parse_args()

    WORK.mkdir(parents=True, exist_ok=True)
    presets = build_presets()
    results = {
        "settings": {
            "machine_profile": MACHINE,
            "process_profile": PROCESS,
            "filament_profile": FILAMENT,
            "machine_overrides": MACHINE_OVERRIDES,
            "process_overrides": PROCESS_OVERRIDES,
            "support_overrides": SUPPORT_OVERRIDES,
            "brim_overrides": BRIM_OVERRIDES,
            "nozzle_mm": 0.4, "layer_height_mm": 0.2, "material": "PETG",
            "bed_mm": [180, 180, 180],
        },
        "parts": {},
    }

    sliced: dict[tuple[str, str], dict] = {}
    for name in PARTS:
        results["parts"][name] = {}
        for variant in ("doc", "support", "brim"):
            if variant == "brim" and PARTS[name]["recommend"] != "brim":
                continue
            if variant == "support" and name in ("clip", "lightpipe"):
                continue
            print(f"== slicing {name} [{variant}]")
            r = slice_part(name, variant, presets, args.reuse)
            place = placement(r["project"])
            s = summarise(r, place)
            results["parts"][name][variant] = s
            sliced[(name, variant)] = r
            print(f"   {s['print_time_human']:>10s}  {s['filament_g']:6.2f} g  "
                  f"{s['layers']:3d} layers  h={s['print_height_mm']:.2f}  "
                  f"support={s['support_cm3']:.3f} cm3  "
                  f"warn={s['warning_message'][:60]!r}")
        rec = PARTS[name]["recommend"]
        strip_project(sliced[(name, rec)]["project"], HERE / f"{name}.3mf")
        results["parts"][name]["recommended_variant"] = rec

    if not args.skip_verify:
        print("== verification probes")
        results["verify"] = {}
        sh = sliced[("shell", "doc")]
        results["verify"]["shell_wall"] = verify_shell_wall(
            sh, placement(sh["project"]))
        results["verify"]["shell_slots"] = verify_shell_slots(
            sh, placement(sh["project"]))
        print("   shell slots:", json.dumps(results["verify"]["shell_slots"]))
        for variant in ("doc", "support"):
            ld = sliced[("lid", variant)]
            results["verify"][f"lid_{variant}"] = verify_lid(
                ld, placement(ld["project"]))
        print("   shell wall:", json.dumps(results["verify"]["shell_wall"]))
        print("   lid doc   :", json.dumps(results["verify"]["lid_doc"])[:400])

    if not args.skip_plate:
        print("== plate (five parts, two filaments)")
        results["plate"] = build_plate(presets)
        print("   ", results["plate"]["print_time_human"],
              results["plate"]["filament_g"], "g",
              results["plate"]["warning_message"][:80])

    (HERE / "slice_results.json").write_text(
        json.dumps(results, indent=2), encoding="utf-8")
    print("wrote", HERE / "slice_results.json")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
