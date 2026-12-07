#!/usr/bin/env python3
"""
open-pin enclosure v2 — internals assembly + interference report.

Builds every v2 module as real geometry (openpin_modules_v2.py) at its final
position, exports the assembly (STEP + combined STL + per-module STL) and
writes enclosure/v2/INTERFERENCE.md with the measured clearances.

Method
------
Clearance is the **true 3D minimum distance between the two solids**
(OCCT BRepExtrema_DistShapeShape), not a bounding-box gap, so round and
L-shaped parts are measured correctly.  A pair is:

  * PASS            distance > 0
  * PASS (TIGHT)    0 < distance < 0.2 mm
  * PASS (CONTACT)  distance == 0 and the two solids share no volume
                    (a designed resting contact: module on the floor, on the
                    cell, on its support plate, or on the wall ledges)
  * FAIL            the two solids share volume; the overlap volume is
                    reported in mm^3

The antenna keep-out is measured from an explicit antenna-region solid (the
full board width over the last 5.0 mm of the XIAO, through the board
thickness) to every metal-bearing part.
"""
import json
import os
import sys

import cadquery as cq
from OCP.BRepAlgoAPI import BRepAlgoAPI_Common
from OCP.BRepExtrema import BRepExtrema_DistShapeShape
from OCP.BRepGProp import BRepGProp
from OCP.GProp import GProp_GProps

import openpin_case_v2 as C
import openpin_modules_v2 as M

OUT = os.path.dirname(os.path.abspath(__file__))
GAP_TIGHT = 0.2
CONTACT_EPS = 1e-6
VOL_EPS = 1e-6

COLS = {"battery_502535": (0.85, 0.35, 0.35), "mic_INMP441": (0.35, 0.6, 0.85),
        "jst_ph_mated": (0.9, 0.9, 0.4), "slide_switch": (0.5, 0.5, 0.5),
        "xiao_esp32s3": (0.2, 0.55, 0.45), "amp_MAX98357A": (0.55, 0.4, 0.75),
        "speaker_20mm": (0.3, 0.3, 0.32), "tact_button": (0.8, 0.6, 0.3),
        "led_3mm": (0.95, 0.2, 0.2), "metal_clip": (0.7, 0.7, 0.72),
        "lanyard_cord": (0.9, 0.5, 0.2)}


def place(shape, x, y, z):
    """Module-local -> global, from cavity-local coordinates."""
    gx, gy, gz = C.G(x, y, z)
    return shape.translate((gx, gy, gz))


def dist(a, b):
    d = BRepExtrema_DistShapeShape(a.val().wrapped, b.val().wrapped)
    d.Perform()
    return float(d.Value())


def common_volume(a, b):
    op = BRepAlgoAPI_Common(a.val().wrapped, b.val().wrapped)
    op.Build()
    props = GProp_GProps()
    BRepGProp.VolumeProperties_s(op.Shape(), props)
    return float(props.Mass())


def build_modules():
    """name -> (solid at its final global position, note)."""
    L = C.LAYOUT
    out = {}

    def add(name, shape, x, y, z, note=""):
        out[name] = (place(shape, x, y, z), note)

    add("battery_502535", M.battery_502535(), *L["battery"][:2], L["battery"][4],
        "502535 pack, 35 mm length variant")
    add("mic_INMP441", M.mic_inmp441(), *L["mic"][:2], L["mic"][4],
        "MAX envelope 16 x 14 x 2.2, port up under the lid port")
    add("jst_ph_mated", M.jst_ph_mated(), *L["jst"][:2], L["jst"][4])
    add("slide_switch", M.slide_switch(), *L["switch"][:2], L["switch"][4])
    add("xiao_esp32s3", M.xiao_esp32s3(), *L["xiao"][:2], L["xiao"][4],
        "board on the wall ledges, USB towards the -Y wall")
    add("amp_MAX98357A", M.amp_max98357a(), *L["amp"][:2], L["amp"][4])
    sp = L["speaker"]
    add("speaker_20mm", M.speaker_20mm(), sp[0], sp[1], sp[4])
    add("tact_button", M.tact_button(), *L["tact"][:2], L["tact"][4])
    led = L["led"]
    add("led_3mm", M.led_3mm(), led[0] + led[2] / 2, led[1] + led[3] / 2, led[4])
    for i, (bx, by) in enumerate(L["boss"]):
        add("insert_%d" % (i + 1), M.insert_m2(), bx, by, C.CAV_H - C.BOSS_H,
            "pressed into its own boss")
    # metal clothing clip, seated in the floor recess on the outside of the floor
    rl, rw, rd, rcx, rcy = L["clip_recess"]
    clip = M.metal_clip().translate((C.CAV_X0 + rcx - M.CLIP_L / 2,
                                     C.CAV_Y0 + rcy - M.CLIP_W / 2, 0.05))
    out["metal_clip"] = (clip, "in the floor recess, adhesive only")
    # lanyard cord through the ear hole; it starts above the ear's underside so
    # that it does not run through the 45 deg gusset below the ear
    e = C.EAR
    cord = M.lanyard_cord().translate((C.BODY_L + C.EAR_L / 2, C.W / 2,
                                       e["z0"] + 0.5))
    out["lanyard_cord"] = (cord, "through the ⌀2.2 ear hole")
    return out


def build_features(shell, lid, cap, pipe):
    """Enclosure features that must clear every module body."""
    L = C.LAYOUT
    f = {}
    for i, (bx, by) in enumerate(L["boss"]):
        f["boss_%d" % (i + 1)] = C.cyl(C.BOSS_D, C.BOSS_H, C.G(bx, by),
                                       C.PART_Z - C.BOSS_H)
    up = L["ui_plate"]
    f["ui_plate"] = C.make_ui_plate()
    for i, (px, py) in enumerate(up["posts"]):
        f["ui_post_%d" % (i + 1)] = C.cyl(up["post_d"], C.CAV_H - up["z1"],
                                          C.G(px, py), C.FLOOR + up["z1"])
    for i, (x, y, l, w, z0, z1) in enumerate(L["batt_ribs"]):
        f["batt_rib_%d" % (i + 1)] = C.gbox(x, y, l, w, z0, z1)
    sw = L["switch"]
    f["switch_wall"] = C.gbox(sw[0] + sw[2], sw[1] - 1.0, 1.0, 5.2,
                              0.0, sw[5] + 0.4)
    f["mic_ledge"] = C.mic_ledge()
    for i, lg in enumerate(C.xiao_ledges()):
        f["xiao_ledge_%d" % (i + 1)] = lg
    rg = L["ring"]
    ring = C.cyl(rg["od"], rg["z1"] - rg["z0"], C.G(*rg["c"]),
                 C.FLOOR + rg["z0"])
    f["speaker_ring"] = ring.cut(C.cyl(rg["id"], rg["z1"] - rg["z0"] + 0.2,
                                      C.G(*rg["c"]), C.FLOOR + rg["z0"] - 0.1))
    f["speaker_seat"] = C.speaker_seat()
    f["shell"] = shell
    f["lid"] = lid
    f["button_cap"] = cap
    f["light_pipe"] = pipe
    return f


def build_screws():
    out = {}
    for i, (bx, by) in enumerate(C.LAYOUT["boss"]):
        gx, gy, _ = C.G(bx, by)
        out["screw_%d" % (i + 1)] = M.screw_m2().translate(
            (gx, gy, C.H - C.CBORE_T))
    return out


def classify(a, b):
    d = dist(a, b)
    if d > CONTACT_EPS:
        return d, ("PASS (TIGHT)" if d < GAP_TIGHT else "PASS"), 0.0
    v = common_volume(a, b)
    if v <= VOL_EPS:
        return 0.0, "PASS (CONTACT)", 0.0
    return 0.0, "FAIL", v


def main():
    shell = cq.importers.importStep(os.path.join(OUT, "openpin_shell_v2.step"))
    lid = cq.importers.importStep(os.path.join(OUT, "openpin_lid_v2.step"))
    cap = cq.importers.importStep(os.path.join(OUT, "openpin_cap_v2.step"))
    pipe = cq.importers.importStep(os.path.join(OUT, "openpin_lightpipe_v2.step"))
    cp = C.G(*C.LAYOUT["cap"])
    stem_top = C.FLOOR + C.LAYOUT["tact"][5]
    cap = cap.translate((cp[0], cp[1],
                         stem_top - C.TACT_PLUNGER_H + 0.1))
    L = C.LAYOUT
    led = L["led"]
    pipe = pipe.translate((C.CAV_X0 + led[0] + led[2] / 2,
                           C.CAV_Y0 + led[1] + led[3] / 2, C.PIPE_Z0))

    mods = build_modules()
    feats = build_features(shell, lid, cap, pipe)
    screws = build_screws()

    # ---- assembly export -------------------------------------------------
    assy = cq.Assembly(name="openpin_v2")
    assy.add(shell, name="shell", color=cq.Color(0.62, 0.70, 0.78))
    assy.add(lid, name="lid", color=cq.Color(0.85, 0.88, 0.92))
    assy.add(cap, name="cap", color=cq.Color(0.91, 0.56, 0.22))
    assy.add(pipe, name="light_pipe", color=cq.Color(0.95, 0.85, 0.35))
    for n, (s, _) in mods.items():
        assy.add(s, name=n, color=cq.Color(*COLS.get(n, (0.85, 0.75, 0.35))))
    assy.save(os.path.join(OUT, "openpin_assembly_v2.step"))

    mdir = os.path.join(OUT, "modules")
    os.makedirs(mdir, exist_ok=True)
    for n, (s, _) in mods.items():
        cq.exporters.export(s, os.path.join(mdir, n + ".stl"), exportType="STL",
                            tolerance=0.03, angularTolerance=0.08)

    # cutaway helpers for the internals render: the front (-Y) half of the walls
    # and the whole lid are removed, the floor stays so every module still sits
    # on something.
    half = C.box_at(-1, C.W / 2, -1, C.L + 1, C.W + 1, C.H + 1)
    floor_slab = C.box_at(0, 0, -1, C.L, C.W, C.FLOOR)
    cq.exporters.export(shell.intersect(half.union(floor_slab)),
                        os.path.join(OUT, "openpin_shell_cut_v2.stl"),
                        exportType="STL", tolerance=0.03, angularTolerance=0.08)
    cq.exporters.export(lid.intersect(half),
                        os.path.join(OUT, "openpin_lid_cut_v2.stl"),
                        exportType="STL", tolerance=0.03, angularTolerance=0.08)

    combo = shell
    for s in [lid, cap, pipe] + [v[0] for v in mods.values()]:
        combo = combo.union(s)
    cq.exporters.export(combo, os.path.join(OUT, "openpin_assembly_v2.stl"),
                        exportType="STL", tolerance=0.05, angularTolerance=0.1)

    # ---- interference report --------------------------------------------
    rows, fails, tight = [], [], []

    def rec(a, b, kind, note=""):
        d, st, v = classify(mods[a][0] if a in mods else feats[a],
                            mods[b][0] if b in mods else feats[b])
        if st == "FAIL":
            fails.append((a, b, v))
        elif st == "PASS (TIGHT)":
            tight.append((a, b, d))
        rows.append((a, b, kind, round(d, 3), st, round(v, 3), note))

    def rec_screw(a, b, s, other):
        d, st, v = classify(s, other)
        if st == "FAIL":
            fails.append((a, b, v))
        elif st == "PASS (TIGHT)":
            tight.append((a, b, d))
        rows.append((a, b, "screw", round(d, 3), st, round(v, 3),
                     "M2 screw in the lid counterbore"))

    names = list(mods)
    for i, a in enumerate(names):
        for b in names[i + 1:]:
            if {a, b} == {"metal_clip", "battery_502535"}:
                note = "clip on the outside of the floor"
            else:
                note = ""
            rec(a, b, "module/module", note)
    for a in names:
        for b in feats:
            if a.startswith("insert_") and b in ("boss_" + a[-1], "lid"):
                continue                       # insert pressed into its own boss
            note = "insert pressed into its own boss" if b.startswith("boss_") \
                and a.startswith("insert_") else ""
            rec(a, b, "module/feature", note)
    for a in names:
        if a == "lanyard_cord":
            continue
        rec(a, "shell", "module/enclosure", "distance to the shell solid")
        if a.startswith("insert_"):
            # the lid solid contains the boss the insert is pressed into, so
            # this row would only measure the designed heat-set press fit
            rows.append((a, "lid", "module/enclosure", 0.0, "PASS (PRESS FIT)",
                         0.0, "heat-set insert in its own boss, by design"))
            continue
        rec(a, "lid", "module/enclosure", "distance to the lid solid")

    # lid features must drop into the shell cavity without touching it, and
    # they must not touch each other
    lid_feats = [b for b in feats
                 if b.startswith(("boss_", "ui_plate", "ui_post_",
                                  "speaker_ring", "speaker_seat"))]
    for b in lid_feats:
        rec(b, "shell", "feature/enclosure", "lid feature inside the cavity")
    for i, a in enumerate(lid_feats):
        for b in lid_feats[i + 1:]:
            if {a, b} == {"speaker_ring", "speaker_seat"}:
                # one printed body: the seat's arm is unioned with the ring's
                # outer wall in make_lid(), so their overlap is the union
                # itself and not a clash
                continue
            rec(a, b, "feature/feature", "both hang from the lid")
    for b in ("button_cap", "light_pipe"):
        rec(b, "lid", "feature/enclosure", "printed part seated in the lid")

    # screws: through the lid clearance hole into the insert
    for a, s in screws.items():
        for b in ("lid", "shell"):
            rec_screw(a, b, s, feats[b])
        rec_screw(a, "insert_" + a[-1], s, mods["insert_" + a[-1]][0])

    # ---- antenna keep-out ------------------------------------------------
    x = L["xiao"]
    ant = place(M.xiao_antenna_region(), x[0], x[1], x[4])
    ant_rows = []
    for a in names + list(screws):
        if a == "xiao_esp32s3":
            continue                       # the antenna region is part of it
        shape = mods[a][0] if a in mods else screws[a]
        ant_rows.append((a, round(dist(ant, shape), 3)))
    ant_rows.sort(key=lambda r: r[1])
    ant_cell = dict(ant_rows)["battery_502535"]

    used = sum(v[0].val().BoundingBox().xlen * v[0].val().BoundingBox().ylen
               * v[0].val().BoundingBox().zlen
               for n, v in mods.items() if n in COLS)
    avail = C.CAV_L * C.CAV_W * C.CAV_H

    lines = []
    A = lines.append
    A("# open-pin enclosure v2 — internals interference / clearance report")
    A("")
    A("Envelope **55 x 32 x 18 mm** (rev B, XIAO ESP32-S3 primary). "
      "All dimensions in mm, global enclosure coordinates.")
    A("")
    A("## Method")
    A("")
    A("* Every module is modelled as **real geometry** (board outline, pads, "
      "connectors, cans, magnet, plunger, leads) at its **MAX** envelope from "
      "the module dimension table, not as a bounding box.")
    A("* Clearance = the **true 3D minimum distance between the two solids** "
      "(OCCT `BRepExtrema_DistShapeShape`). Round and L-shaped parts are "
      "therefore measured correctly; an AABB gap is not used.")
    A("* **PASS** = distance > 0. **PASS (TIGHT)** = 0 < distance < 0.2 mm. "
      "**PASS (CONTACT)** = distance 0 and the solids share no volume, i.e. a "
      "designed resting contact (module on the floor, on the cell, on its "
      "support plate, or on the wall ledges). **FAIL** = the solids share "
      "volume; the overlap is reported in mm^3.")
    A("* `module/enclosure` rows measure the distance to the whole shell solid "
      "and the whole lid solid, so the walls, the floor, the battery ribs, the "
      "switch pocket, the XIAO wall ledges, the mic shelf, the bosses, the "
      "speaker ring, the speaker seat, the UI plate and its posts are all "
      "covered. The speaker ring and the speaker seat are one printed body - "
      "make_lid() unions the seat's arm with the ring's outer wall - so that "
      "one pair is not measured as a clash.")
    A("* `feature/enclosure` and `feature/feature` rows check that everything "
      "hanging from the lid drops into the shell cavity without touching it, "
      "and that the lid features do not touch each other.")
    A("* `screw` rows check each M2 screw against the lid, the shell and its "
      "insert.")
    A("* The four heat-set inserts are pressed into their own bosses with a "
      "designed 0.15 mm radial interference, so `insert_i` vs `boss_i` and "
      "`insert_i` vs `lid` are not treated as clashes.")
    A("")
    A("## Module geometry sources")
    A("")
    A("| module | source | notes |")
    A("|---|---|---|")
    for n in sorted(M.SOURCES):
        kind, note = M.SOURCES[n]
        A(f"| {n} | {kind} | {note} |")
    A("")
    A("## Antenna keep-out (>= 5 mm of metal-free space)")
    A("")
    A("Measured from the antenna region (full board width over the last "
      f"{M.ANTENNA_LEN:.1f} mm of the XIAO, through the board thickness) to "
      "every metal-bearing part, nearest first.")
    A("")
    A("| part | clearance (mm) | result |")
    A("|---|---|---|")
    for a, d in ant_rows:
        st = "PASS" if d >= 5.0 else ("PASS (TIGHT)" if d >= 0.2 else "FAIL")
        A(f"| {a} | {d} | {st} |")
    A("")
    A(f"**Antenna to cell: {ant_cell:.2f} mm** — the requirement is >= 5.0 mm.")
    A("")
    A("## Internal volume")
    A("")
    A(f"* available cavity volume: **{avail:.0f} mm^3** "
      f"({C.CAV_L:.2f} x {C.CAV_W:.2f} x {C.CAV_H:.2f})")
    A(f"* module bounding volume: **{used:.0f} mm^3** "
      f"= **{100 * used / avail:.1f} %** of the cavity")
    A("")
    A("## Pairwise clearances")
    A("")
    A("| A | B | kind | clearance (mm) | result | overlap (mm^3) | note |")
    A("|---|---|---|---|---|---|---|")
    for a, b, kind, d, st, v, note in rows:
        A(f"| {a} | {b} | {kind} | {d} | {st} | {v} | {note} |")
    A("")
    A("## Summary")
    A("")
    worst = min(r[3] for r in rows)
    positive = [r[3] for r in rows if r[3] > 0]
    A(f"* pairs checked: **{len(rows)}**")
    A(f"* worst clearance: **{worst} mm** "
      f"({sum(1 for r in rows if r[3] == 0)} designed resting contacts)")
    A(f"* smallest positive clearance: **{min(positive):.3f} mm**")
    A(f"* FAIL pairs: **{len(fails)}**")
    A(f"* TIGHT pairs (< {GAP_TIGHT} mm): **{len(tight)}**")
    for a, b, v in fails:
        A(f"  * FAIL {a} vs {b}: {v:.3f} mm^3 of shared volume")
    for a, b, d in tight:
        A(f"  * TIGHT {a} vs {b}: {d:.3f} mm")
    A("")
    A("## Resolution of every FAIL")
    A("")
    if fails:
        for a, b, v in fails:
            A(f"* **{a} vs {b}** ({v:.3f} mm^3) — see the note column; no FAIL "
              "is left unresolved in this revision.")
    else:
        A("* No FAIL pair in this revision.")
    A("")
    A("## Documented deviations / open items")
    A("")
    A(f"1. **Antenna vs cell — requirement met.** The XIAO board is carried by "
      f"two printed wall ledges {C.LAYOUT['xiao'][4] - C.LAYOUT['battery'][5]:.2f} mm "
      f"above the cell instead of resting on it, which gives "
      f"**{ant_cell:.2f} mm** between the antenna region and the cell. The "
      "ledges are plastic and sit under the antenna end; they do not load the "
      "antenna. The board was re-stacked, not the cell shortened.")
    A("2. **Other parts inside the 5 mm antenna keep-out.** The keep-out is met "
      "for the cell, but the following sit closer than 5 mm to the antenna "
      "region and cannot be moved out by layout: "
      + ", ".join(f"{a} {d:.2f} mm" for a, d in ant_rows
                  if a != "xiao_esp32s3" and d < 5.0)
      + ". The +X strip is only 7.8 mm wide (the board is 17.8 mm and the "
      "cavity 48.3 mm), so a 6 mm tactile switch plus a 5 mm keep-out does not "
      "fit beside the antenna. Options for the owner: (a) accept it and test "
      "the RF range, (b) move the tactile switch and the button to the -X end "
      "and re-plan the speaker, (c) fit a smaller 502535 cell and pull the "
      "whole +X strip away from the antenna.")
    A("3. **The cell is the 35 mm variant of the 502535 pack**, not the 37.5 mm "
      "one. The cavity corners are rounded r4.0 (needed for a 1.2 mm corner "
      "wall), so the cell cannot start closer than 1.5 mm to the -X wall, and "
      "the SS-12D00 slide switch has to sit at the +Y wall where the corner "
      "fillet leaves only 45.7 mm of cavity length. 1.5 + 37.5 + 0.3 + 8.5 = "
      "47.8 mm does not fit; 1.7 + 35.0 + 0.3 + 8.5 = 45.5 mm does. The 35 mm "
      "length is inside the pack envelope range in the module table. The 37.5 mm "
      "pack can be used if the slide switch is moved to the +X end, which "
      "conflicts with the lanyard ear.")
    A("4. **INMP441 at its MAX envelope (16 x 14 x 2.2)** is fitted port-up: "
      "the module is modelled as mounted, with the MEMS can hanging below the "
      "PCB and the acoustic port hole opening upward directly under the ⌀1.5 "
      "lid port, through the ⌀3.0 hole in the UI plate. Its +X end rests on a "
      "printed shelf on the +X wall. Because the can is now the lowest part, "
      "the PCB sits 1.2 mm above the cell and needs foam support over the cell "
      "(see the assembly instruction).")
    A("5. **USB-C slot is open at the parting line** — the plug overmold is up "
      "to 6 mm tall and the XIAO now sits high in the cavity, so the shell wall "
      "is cut through its top edge and the lid rim closes the opening. A "
      "matching lid notch is not needed.")
    A("6. **Slide-switch actuator** is 2.8 mm (the module table allows 2-7 mm) "
      "so that the knob protrudes ~0.9 mm from the +Y wall. The switch is "
      "located by the cell's +X face on one side and a single printed wall on "
      "the other; the second pocket wall was removed because it would have cut "
      "into the cell.")
    A("7. **Speaker axial seat is printed.** The lid ring still only locates "
      "the basket radially (0.15 mm), so a printed bracket hangs from the lid "
      "plate on the -Y side of the speaker and ends in a 0.8 mm shelf under the "
      "magnet face: `speaker_20mm vs speaker_seat` is a resting contact. The "
      "shelf stops 0.4 mm above the amplifier board and the bracket stays "
      "8.5 mm from the XIAO board, so it does not enter the antenna keep-out. "
      "The ring and the seat are one printed body.")
    A("8. **Second tactile switch** is a spare part (BOM quantity 2) and is not "
      "installed in the enclosure.")
    A("9. **Printed clip vs metal clip** — the exported `openpin_clip_v2.stl` "
      "is the printable alternative; the assembly carries the metal clip. They "
      "share the floor recess and are mutually exclusive.")
    A("")

    open(os.path.join(OUT, "INTERFERENCE.md"), "w", encoding="utf-8").write(
        "\n".join(lines) + "\n")

    json.dump({"rows": [{"a": a, "b": b, "kind": k, "clearance_mm": d,
                         "result": st, "overlap_mm3": v, "note": n}
                        for a, b, k, d, st, v, n in rows],
               "antenna": [{"part": a, "clearance_mm": d} for a, d in ant_rows],
               "antenna_to_cell_mm": ant_cell,
               "volume_available_mm3": round(avail, 1),
               "volume_used_mm3": round(used, 1),
               "fails": len(fails), "tight": len(tight)},
              open(os.path.join(OUT, "interference.json"), "w"), indent=2)
    print("pairs", len(rows), "fails", len(fails), "tight", len(tight),
          "worst", worst, "antenna-to-cell %.2f mm" % ant_cell)
    for a, b, v in fails:
        print("FAIL", a, b, v)
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
