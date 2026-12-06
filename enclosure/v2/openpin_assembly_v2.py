#!/usr/bin/env python3
"""
open-pin enclosure v2 — internals assembly + interference report.

Builds every v2 module at its final position (MAX envelopes from
docs/module-dimensions.md), exports the assembly (STEP + combined STL) and
writes enclosure/v2/INTERFERENCE.md with pairwise clearances.

Method: axis-aligned bounding boxes (AABB) in global enclosure coordinates.
Cylindrical parts (speaker, LED, inserts, cord) are tested with the AABB of
their cylinder, except the speaker locating ring which is tested radially.
A pair PASSES when the AABB gap is >= 0 mm (no overlap); the report also flags
gaps below 0.2 mm as TIGHT.
"""
import json
import math
import os
import sys

import cadquery as cq

import openpin_case_v2 as C

OUT = os.path.dirname(os.path.abspath(__file__))
GAP_TIGHT = 0.2

# ---------------------------------------------------------------------------
# module table: name -> (kind, dims, cavity-local placement)
#   box: (x, y, l, w, z0, z1)      cyl: (cx, cy, d, z0, z1)
# ---------------------------------------------------------------------------
MODULES = {
    "battery_502535": ("box", C.LAYOUT["battery"]),
    "mic_INMP441": ("box", C.LAYOUT["mic"]),
    "jst_ph_mated": ("box", C.LAYOUT["jst"]),
    "slide_switch": ("box", C.LAYOUT["switch"]),
    "xiao_esp32s3": ("box", C.LAYOUT["xiao"]),
    "amp_MAX98357A": ("box", C.LAYOUT["amp"]),
    "speaker_20mm": ("cyl", (C.LAYOUT["speaker"][0], C.LAYOUT["speaker"][1], 21.0,
                             C.LAYOUT["speaker"][4], C.LAYOUT["speaker"][5])),
    "tact_button": ("box", C.LAYOUT["tact"]),
    "led_3mm": ("cyl", (C.LAYOUT["led"][0] + 1.5, C.LAYOUT["led"][1] + 1.5, 3.0,
                        C.LAYOUT["led"][4], C.LAYOUT["led"][5])),
}
INSERTS = {"insert_%d" % (i + 1): (C.LAYOUT["boss"][i][0], C.LAYOUT["boss"][i][1],
                                   3.6, C.CAV_H - C.BOSS_H, C.CAV_H - 0.5)
           for i in range(4)}
CLIP_RECESS = C.LAYOUT["clip_recess"]


def gbox(x, y, l, w, z0, z1):
    return C.gbox(x, y, l, w, z0, z1)


def gcyl(cx, cy, d, z0, z1):
    g = C.G(cx, cy, z0)
    return C.cyl(d, z1 - z0, (g[0], g[1]), g[2])


def aabb(shape):
    bb = shape.val().BoundingBox()
    return (bb.xmin, bb.ymin, bb.zmin, bb.xmax, bb.ymax, bb.zmax)


def gap(a, b):
    """AABB gap (>=0 = separated, <0 = overlap depth). Returns (gap, axis)."""
    best, axis = -1e9, ""
    for i, ax in enumerate("xyz"):
        lo = max(a[i], b[i])
        hi = min(a[i + 3], b[i + 3])
        sep = max(b[i] - a[i + 3], a[i] - b[i + 3])
        if sep > best:
            best, axis = sep, ax
        if hi - lo > 0:                       # overlapping on this axis
            best = max(best, min(-(hi - lo), best)) if best < 0 else best
    return best, axis


def overlap_depth(a, b):
    """Largest penetration depth if the boxes overlap on all axes."""
    d = []
    for i in range(3):
        lo, hi = max(a[i], b[i]), min(a[i + 3], b[i + 3])
        d.append(hi - lo)
    if min(d) <= 0:
        return 0.0
    return min(d)


def build_modules():
    shapes, boxes = {}, {}
    for name, (kind, p) in MODULES.items():
        s = gbox(*p) if kind == "box" else gcyl(*p)
        shapes[name] = s
        boxes[name] = aabb(s)
    for name, p in INSERTS.items():
        s = gcyl(*p)
        shapes[name] = s
        boxes[name] = aabb(s)
    # metal clothing clip (25 x 8 x 0.6) seated in the floor recess
    rl, rw, rd, rcx, rcy = CLIP_RECESS
    shapes["metal_clip"] = gbox(rcx - 12.5, rcy - 4.0, 25.0, 8.0, -rd, -rd + 0.6)
    boxes["metal_clip"] = aabb(shapes["metal_clip"])
    # lanyard cord through the ear
    e = C.EAR
    shapes["lanyard_cord"] = C.cyl(2.0, 12.0, (C.BODY_L + C.EAR_L / 2, C.W / 2),
                                   e["z0"] - 3.0)
    boxes["lanyard_cord"] = aabb(shapes["lanyard_cord"])
    return shapes, boxes


def build_features():
    """Lid-hung and shell features that must clear every module."""
    f, b = {}, {}
    for i, (bx, by) in enumerate(C.LAYOUT["boss"]):
        s = gcyl(bx, by, C.BOSS_D, C.CAV_H - C.BOSS_H, C.CAV_H)
        f["boss_%d" % (i + 1)] = s
        b["boss_%d" % (i + 1)] = aabb(s)
    up = C.LAYOUT["ui_plate"]
    s = gbox(up["x0"], up["y0"], up["x1"] - up["x0"], up["y1"] - up["y0"],
             up["z0"], up["z1"])
    f["ui_plate"] = s
    b["ui_plate"] = aabb(s)
    for i, (px, py) in enumerate(up["posts"]):
        s = gcyl(px, py, up["post_d"], up["z1"], C.CAV_H)
        f["ui_post_%d" % (i + 1)] = s
        b["ui_post_%d" % (i + 1)] = aabb(s)
    for i, (x, y, l, w, z0, z1) in enumerate(C.LAYOUT["batt_ribs"]):
        s = gbox(x, y, l, w, z0, z1)
        f["batt_rib_%d" % (i + 1)] = s
        b["batt_rib_%d" % (i + 1)] = aabb(s)
    sw = C.LAYOUT["switch"]
    for i, x in enumerate((sw[0] - 1.0, sw[0] + sw[2])):
        s = gbox(x, sw[1] - 1.0, 1.0, 5.2, 0.0, sw[5] + 0.4)
        f["switch_wall_%d" % (i + 1)] = s
        b["switch_wall_%d" % (i + 1)] = aabb(s)
    return f, b


def cavity_box():
    return (C.CAV_X0, C.CAV_Y0, C.FLOOR,
            C.CAV_X0 + C.CAV_L, C.CAV_Y0 + C.CAV_W, C.PART_Z)


def main():
    parts_dir = OUT
    shell = cq.importers.importStep(os.path.join(parts_dir, "openpin_shell_v2.step"))
    lid = cq.importers.importStep(os.path.join(parts_dir, "openpin_lid_v2.step"))
    cap = cq.importers.importStep(os.path.join(parts_dir, "openpin_cap_v2.step"))
    cp = C.G(*C.LAYOUT["cap"])
    cap_bottom = C.FLOOR + C.LAYOUT["tact"][5] + 0.2 - C.CAP["bore_depth"]
    cap = cap.translate((cp[0], cp[1], cap_bottom))
    shapes, boxes = build_modules()
    feats, fboxes = build_features()

    # ---- assembly export -------------------------------------------------
    assy = cq.Assembly(name="openpin_v2")
    assy.add(shell, name="shell", color=cq.Color(0.62, 0.70, 0.78))
    assy.add(lid, name="lid", color=cq.Color(0.85, 0.88, 0.92))
    assy.add(cap, name="cap", color=cq.Color(0.91, 0.56, 0.22))
    cols = {"battery_502535": (0.85, 0.35, 0.35), "mic_INMP441": (0.35, 0.6, 0.85),
            "jst_ph_mated": (0.9, 0.9, 0.4), "slide_switch": (0.5, 0.5, 0.5),
            "xiao_esp32s3": (0.2, 0.55, 0.45), "amp_MAX98357A": (0.55, 0.4, 0.75),
            "speaker_20mm": (0.3, 0.3, 0.32), "tact_button": (0.8, 0.6, 0.3),
            "led_3mm": (0.95, 0.2, 0.2), "metal_clip": (0.7, 0.7, 0.72),
            "lanyard_cord": (0.9, 0.5, 0.2)}
    for n, s in shapes.items():
        assy.add(s, name=n, color=cq.Color(*cols.get(n, (0.75, 0.75, 0.3))))
    assy.save(os.path.join(OUT, "openpin_assembly_v2.step"))

    # per-module STLs (for renders / inspection) + sectioned shell and lid
    mdir = os.path.join(OUT, "modules")
    os.makedirs(mdir, exist_ok=True)
    for n, s in shapes.items():
        cq.exporters.export(s, os.path.join(mdir, n + ".stl"), exportType="STL",
                            tolerance=0.05, angularTolerance=0.1)
    # cutaway helpers for the internals render: the front (-Y) half of the walls
    # and the whole lid are removed, the floor stays so every module still sits
    # on something.
    half = C.box_at(-1, C.W / 2, -1, C.L + 1, C.W + 1, C.H + 1)
    floor_slab = C.box_at(0, 0, -1, C.L, C.W, C.FLOOR)
    cq.exporters.export(shell.intersect(half.union(floor_slab)),
                        os.path.join(OUT, "openpin_shell_cut_v2.stl"),
                        exportType="STL", tolerance=0.05, angularTolerance=0.1)
    cq.exporters.export(lid.intersect(half),
                        os.path.join(OUT, "openpin_lid_cut_v2.stl"),
                        exportType="STL", tolerance=0.05, angularTolerance=0.1)

    combo = shell
    for s in [lid, cap] + list(shapes.values()):
        combo = combo.union(s)
    cq.exporters.export(combo, os.path.join(OUT, "openpin_assembly_v2.stl"),
                        exportType="STL", tolerance=0.05, angularTolerance=0.1)

    # ---- interference report --------------------------------------------
    rows, fails, tight = [], [], []
    cav = cavity_box()

    def rec(a, b, g, note=""):
        st = "PASS" if g >= 0 else "FAIL"
        if abs(g) < 1e-6:
            st = "PASS (CONTACT)"
        elif 0 <= g < GAP_TIGHT:
            st = "PASS (TIGHT)"
            tight.append((a, b, g))
        if g < 0:
            fails.append((a, b, g))
        rows.append((a, b, round(g, 3), st, note))

    mods = [n for n in shapes if n != "lanyard_cord"]
    spk = MODULES["speaker_20mm"][1]

    def radial(other_c, other_r):
        d = math.hypot(spk[0] - other_c[0], spk[1] - other_c[1])
        return d - spk[2] / 2 - other_r

    for i, a in enumerate(mods):
        for b in mods[i + 1:]:
            if {a, b} == {"metal_clip", "battery_502535"}:
                continue
            if "speaker_20mm" in (a, b):
                o = b if a == "speaker_20mm" else a
                if o in INSERTS:
                    rec(a, b, radial(INSERTS[o][:2], INSERTS[o][2] / 2), "radial")
                    continue
            g, ax = gap(boxes[a], boxes[b])
            rec(a, b, g, f"axis {ax}")
    for a in mods:
        for b in fboxes:
            if a.startswith("insert_") and b == "boss_" + a[-1]:
                continue                      # insert pressed into its own boss
            if a == "speaker_20mm" and b.startswith("boss_"):
                bx, by = C.LAYOUT["boss"][int(b[-1]) - 1]
                rec(a, b, radial((bx, by), C.BOSS_D / 2), "radial")
                continue
            g, ax = gap(boxes[a], fboxes[b])
            rec(a, b, g, f"axis {ax}")
    # module vs cavity (shell walls / lid inner face)
    for a in mods:
        if a == "metal_clip":
            continue                          # seated in the floor recess
        bb = boxes[a]
        g = min(bb[0] - cav[0], bb[1] - cav[1], bb[2] - cav[2],
                cav[3] - bb[3], cav[4] - bb[4], cav[5] - bb[5])
        rec(a, "shell_walls+lid_face", g, "inside cavity")
    # speaker locating ring (radial test)
    rg = C.LAYOUT["ring"]
    sp = MODULES["speaker_20mm"][1]
    rec("speaker_20mm", "speaker_ring", rg["id"] / 2 - sp[2] / 2, "radial")
    # cord through the ear hole
    rec("lanyard_cord", "ear_hole", C.EAR["hole_d"] / 2 - 1.0, "radial")
    # metal clip in the recess
    rec("metal_clip", "clip_recess", min(CLIP_RECESS[0] / 2 - 12.5,
                                         CLIP_RECESS[1] / 2 - 4.0), "recess fit")
    # antenna keepout (documented deviation, reported separately)
    xiao, batt = boxes["xiao_esp32s3"], boxes["battery_502535"]
    ant_gap = xiao[2] - batt[5]

    used = sum((bb[3] - bb[0]) * (bb[4] - bb[1]) * (bb[5] - bb[2])
               for n, bb in boxes.items() if n in MODULES)
    avail = C.CAV_L * C.CAV_W * C.CAV_H

    lines = []
    A = lines.append
    A("# open-pin enclosure v2 — internals interference / clearance report")
    A("")
    A("Envelope 55 x 32 x 16 mm (rev B, XIAO ESP32-S3 primary). "
      "All dimensions in mm, global enclosure coordinates.")
    A("")
    A("## Method")
    A("")
    A("* Every module is placed at its **MAX** envelope from the module dimension "
      "table (battery 37.5 x 25.5 x 5.5, XIAO 21 x 17.8 x 3.5, "
      "INMP441 13 x 9 x 2.2 (rotated), MAX98357A 19 x 20 x 3.0, speaker ⌀21 x 5.5, "
      "switch 8.5 x 3.8 x 4.0, tact 6 x 6 x 5, LED ⌀3 x 5.0, JST-PH mated 4.5 x 8.0, "
      "M2 insert OD 3.6 x 4.0, metal clip 25 x 8 x 0.6, lanyard cord ⌀2.0).")
    A("* Clearance = axis-aligned bounding-box (AABB) gap; the reported value is the "
      "largest separation along any axis (>= 0 means no overlap). Cylinders are "
      "tested with the AABB of their cylinder, except the speaker locating ring "
      "(radial test) and the cord (radial test in the ear hole).")
    A("* **PASS** = no overlap. **PASS (TIGHT)** = separated by < 0.2 mm. "
      "**PASS (CONTACT)** = 0.0 mm, i.e. a designed resting contact (module on the "
      "floor, in its pocket, or on its support plate). **FAIL** = AABB overlap.")
    A("* Module vs `shell_walls+lid_face` = distance from the module AABB to the "
      "cavity box (48.3 x 27.24 x 12.9).")
    A("")
    A("## Internal volume")
    A("")
    A(f"* available cavity volume: **{avail:.0f} mm³** "
      f"({C.CAV_L:.2f} x {C.CAV_W:.2f} x {C.CAV_H:.2f})")
    A(f"* module volume (AABB sum): **{used:.0f} mm³** "
      f"= **{100 * used / avail:.1f} %** of the cavity")
    A("")
    A("## Pairwise clearances")
    A("")
    A("| A | B | clearance (mm) | result | note |")
    A("|---|---|---|---|---|")
    for a, b, g, st, note in rows:
        A(f"| {a} | {b} | {g} | {st} | {note} |")
    A("")
    A("## Summary")
    A("")
    worst = min(r[2] for r in rows)
    A(f"* pairs checked: **{len(rows)}**")
    A(f"* worst clearance: **{worst} mm**")
    A(f"* FAIL pairs: **{len(fails)}**")
    A(f"* TIGHT pairs (< {GAP_TIGHT} mm): **{len(tight)}**")
    for a, b, g in fails:
        A(f"  * FAIL {a} vs {b}: {g:.3f} mm")
    for a, b, g in tight:
        A(f"  * TIGHT {a} vs {b}: {g:.3f} mm")
    A("")
    A("## Documented deviations / open items")
    A("")
    A(f"1. **Antenna vs battery metal** — the XIAO antenna end sits "
      f"{ant_gap:.2f} mm above the 502535 cell (foam only). "
      "The module dimension table asks for >= 5 mm of metal-free space at the "
      "antenna. Not achievable inside 55 x 32 x 16 with a 37.5 mm cell and a "
      "21 mm XIAO; **verify RSSI on the bench** or fit a 35 mm cell.")
    A("2. **INMP441 at MAX (16 x 14 x 2.2) does not fit** — the cavity is 48.3 x 27.24; "
      "battery + XIAO + speaker + amp consume the whole layer. The design therefore "
      "uses the documented **13 x 9 mm** clone envelope (rotated to 9 x 13) in the "
      "+X strip. A 16 x 14 breakout needs **H = 18 mm** (3-high stack) — see "
      "DESIGN_NOTES.md.")
    A("3. **Second tactile switch** is a spare part (BOM quantity 2) and is not "
      "installed in the enclosure.")
    A("4. **Printed clip vs metal clip** — the exported `openpin_clip_v2.stl` is the "
      "printable alternative; the assembly carries the metal clip. They share the "
      "floor recess and are mutually exclusive.")
    A("")
    open(os.path.join(OUT, "INTERFERENCE.md"), "w", encoding="utf-8").write(
        "\n".join(lines) + "\n")

    json.dump({"rows": [{"a": a, "b": b, "clearance_mm": g, "result": st,
                         "note": n} for a, b, g, st, n in rows],
               "volume_available_mm3": round(avail, 1),
               "volume_used_mm3": round(used, 1),
               "fails": len(fails), "tight": len(tight)},
              open(os.path.join(OUT, "interference.json"), "w"), indent=2)
    print("pairs", len(rows), "fails", len(fails), "tight", len(tight),
          "worst", worst, "volume %.1f%%" % (100 * used / avail))
    for a, b, g in fails:
        print("FAIL", a, b, g)
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
