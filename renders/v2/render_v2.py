#!/usr/bin/env python3
"""open-pin enclosure v2 — visual evidence renders.

Reuses the CPU z-buffer renderer from renders/render_views.py (imported, not
modified): orthographic projection, per-pixel z-buffer, back-face culling,
Lambert shading, 2x supersampling, PIL labels with leaders.
All meshes are the ACTUAL exported v2 STLs (enclosure/v2/).
"""
import os
import sys

import numpy as np
from PIL import Image
from stl import mesh as stl_mesh

ROOT = r"C:\projects\open-pin"
sys.path.insert(0, os.path.join(ROOT, "renders"))
import render_views as R                                    # noqa: E402

V2 = os.path.join(ROOT, "enclosure", "v2")
MOD = os.path.join(V2, "modules")
OUT = os.path.join(ROOT, "renders", "v2")
os.makedirs(OUT, exist_ok=True)

C_SHELL = (0.62, 0.70, 0.78)
C_LID = (0.82, 0.87, 0.91)
C_CAP = (0.91, 0.56, 0.22)
C_PIPE = (0.95, 0.85, 0.35)
C_CLIP = (0.45, 0.63, 0.45)
C_MARK = (0.42, 0.50, 0.58)
MODCOL = {"battery_502535": (0.85, 0.35, 0.35), "mic_INMP441": (0.35, 0.60, 0.85),
          "jst_ph_mated": (0.90, 0.88, 0.40), "slide_switch": (0.50, 0.50, 0.52),
          "xiao_esp32s3": (0.20, 0.55, 0.45), "amp_MAX98357A": (0.55, 0.42, 0.75),
          "speaker_20mm": (0.28, 0.28, 0.30), "tact_button": (0.82, 0.62, 0.30),
          "led_3mm": (0.95, 0.20, 0.20), "metal_clip": (0.72, 0.72, 0.74),
          "lanyard_cord": (0.90, 0.50, 0.20), "insert_1": (0.85, 0.75, 0.35),
          "insert_2": (0.85, 0.75, 0.35), "insert_3": (0.85, 0.75, 0.35),
          "insert_4": (0.85, 0.75, 0.35)}

L, W, H = 55.0, 32.0, 16.0
CROWN = 15.65
FONT = r"C:\Windows\Fonts\arialbd.ttf"
CAP_XY = (45.1, 20.38)
CAP_Z = 13.0
PIPE_XY = (45.1, 11.38)
PIPE_Z = 13.7


def stl(path):
    return np.asarray(stl_mesh.Mesh.from_file(path).vectors, dtype=float)


def placed(path, t):
    return stl(path) + np.asarray(t, dtype=float)


def wordmark():
    """Same text solid as the lid carries, lifted 0.02 mm for display only so
    the accent colour is not lost in the z-buffer."""
    import cadquery as cq
    p = os.path.join(OUT, "_wordmark_display.stl")
    wm = (cq.Workplane("XY", origin=(31.0, W / 2, CROWN))
          .text("open-pin", 3.2, H - CROWN + 0.02, fontPath=FONT))
    cq.exporters.export(wm, p, exportType="STL", tolerance=0.02, angularTolerance=0.05)
    return stl(p)


def parts_exterior(mark=False):
    out = [(stl(os.path.join(V2, "openpin_shell_v2.stl")), C_SHELL),
           (stl(os.path.join(V2, "openpin_lid_v2.stl")), C_LID),
           (placed(os.path.join(V2, "openpin_cap_v2.stl"),
                   (CAP_XY[0], CAP_XY[1], CAP_Z)), C_CAP),
           (placed(os.path.join(V2, "openpin_lightpipe_v2.stl"),
                   (PIPE_XY[0], PIPE_XY[1], PIPE_Z)), C_PIPE)]
    if mark:
        out.append((wordmark(), C_MARK))
    return out


def parts_modules():
    out = []
    for n, c in MODCOL.items():
        p = os.path.join(MOD, n + ".stl")
        if os.path.exists(p):
            out.append((stl(p), c))
    return out


def flip_z(v):
    """Mirror through the mid-plane in z and y (lid underside view)."""
    zmid = (v[..., 2].min() + v[..., 2].max()) / 2
    w = v.copy()
    w[..., 1] = W - v[..., 1]
    w[..., 2] = 2 * zmid - v[..., 2]
    return w


def main():
    src = "rendered from the exported STL: openpin_shell_v2.stl + openpin_lid_v2.stl"
    R.render_view(parts_exterior(), 27, -62, os.path.join(OUT, "v2_iso.png"),
                  "open-pin enclosure v2 — assembled, isometric",
                  f"55 x 32 x 16 mm envelope · {src}",
                  "Pebble plan (superellipse n=8), drafted long walls, domed lid with a "
                  "truncated crown carrying the raised wordmark, sunburst speaker grille, "
                  "protruding lanyard ear at the +X end, domed accent button cap, LED light "
                  "pipe. CPU z-buffered orthographic render of the actual exported mesh.",
                  [((CAP_XY[0], CAP_XY[1], 16.0), "button cap ⌀9", (70, -60), "left"),
                   ((12.1, 16.0, 15.65), "sunburst grille ⌀20", (-60, -70), "right"),
                   ((52.9, 16.0, 14.1), "lanyard ear, cord hole ⌀2.2", (-70, 60), "right"),
                   ((45.1, 11.38, 15.65), "LED light pipe", (80, 20), "left")],
                  fit=(0.84, 0.74))

    R.render_view(parts_exterior(mark=True), 90, -90, os.path.join(OUT, "v2_top.png"),
                  "open-pin enclosure v2 — top (lid outer face)",
                  f"55 x 32 x 16 mm · {src}",
                  "Wall 1.2 mm (3 perimeters @ 0.4 mm nozzle), floor 1.2 mm, lid plate 1.1 mm "
                  "at the rim rising to a 15.65 mm crown plateau; wordmark relief 0.35 mm "
                  "(drawn in an accent colour, display lift 0.02 mm). 4 x M2 counterbores, "
                  "mic port ⌀1.5, LED window ⌀3.4, button recess ⌀9.6.",
                  [((12.1, 16.0, 15.65), "grille ⌀20", (60, -60), "left"),
                   ((45.1, 20.38, 16.0), "button cap", (70, -50), "left"),
                   ((45.1, 11.38, 15.65), "LED window ⌀3.4", (70, 30), "left"),
                   ((44.0, 15.88, 15.65), "mic port ⌀1.5", (-40, 70), "right"),
                   ((31.0, 16.0, 16.0), "wordmark 0.35 mm relief", (-40, -180), "left")],
                  fit=(0.84, 0.74))

    R.render_view([(stl(os.path.join(V2, "openpin_shell_v2.stl")), C_SHELL),
                   (stl(os.path.join(MOD, "metal_clip.stl")), C_CLIP)],
                  -90, -90, os.path.join(OUT, "v2_back.png"),
                  "open-pin enclosure v2 — back (floor face)",
                  "55 x 32 x 16 mm · openpin_shell_v2.stl + metal clip",
                  "Metal clothing clip (25 x 8 x 0.6 mm) seated in the 26 x 14 x 0.7 mm floor "
                  "recess, adhesive only — no through-holes near the cell. The exported "
                  "openpin_clip_v2.stl is the printable alternative.",
                  [((25.2, 16.0, 0.0), "metal clip in floor recess", (90, -80), "left"),
                   ((52.9, 16.0, 9.0), "lanyard ear", (-90, 70), "right")],
                  fit=(0.84, 0.74))

    R.render_view(parts_exterior(), 12, -55, os.path.join(OUT, "v2_side.png"),
                  "open-pin enclosure v2 — front-right side",
                  f"55 x 32 x 16 mm · {src}",
                  "USB-C slot 12.6 x 6.4 mm in the -Y wall (slim overmold <= 6 mm) aligned with "
                  "the XIAO receptacle; slide-switch slot 5.4 x 2.9 mm in the +Y wall; "
                  "0.4 mm grip ribs on both long walls; drafted walls (0.95x at the floor).",
                  [((31.5, 0.0, 9.8), "USB-C slot 12.6 x 6.4", (-40, -70), "right"),
                   ((52.9, 16.0, 11.5), "lanyard ear", (-60, -50), "right")],
                  fit=(0.84, 0.74))

    cut = [(stl(os.path.join(V2, "openpin_shell_cut_v2.stl")), C_SHELL)] + parts_modules()
    R.render_view(cut, 44, -70, os.path.join(OUT, "v2_internals.png"),
                  "open-pin enclosure v2 — internals cutaway (lid off, front wall sectioned)",
                  "55 x 32 x 16 mm · openpin_shell_cut_v2.stl + modules/*.stl at final position",
                  "Battery 502535 on the floor, INMP441 and JST-PH in the +X strip, XIAO on "
                  "foam above the cell, MAX98357A taped to the lid above the XIAO, ⌀21 "
                  "speaker on the lid-hung ring, tactile switch + LED on the lid-hung UI plate, "
                  "4 x M2 bosses hanging from the lid. The section keeps the floor so every "
                  "module still sits on a surface.",
                  [((20.0, 16.0, 4.0), "battery 37.5 x 25.5 x 5.5", (-80, 140), "right"),
                   ((30.0, 5.6, 8.0), "XIAO 21 x 17.8 x 3.5 (under the amp)", (-90, -90),
                    "right"),
                   ((30.0, 16.0, 12.0), "MAX98357A 19 x 20 x 3.0", (30, -90), "left"),
                   ((10.8, 16.0, 10.0), "speaker ⌀21 x 5.5", (-60, -50), "right"),
                   ((44.0, 15.0, 3.4), "INMP441 9 x 13 x 2.2", (-40, 110), "right"),
                   ((45.2, 5.0, 9.2), "JST-PH 4.5 x 8.0", (30, 120), "left"),
                   ((45.1, 20.4, 14.0), "tact 6 x 6 x 5", (90, -30), "left"),
                   ((45.1, 11.38, 13.6), "LED ⌀3 x 5.0", (70, 30), "left"),
                   ((46.9, 27.12, 13.6), "M2 insert ⌀3.6 x 4.0", (40, -70), "left"),
                   ((52.9, 16.0, 18.0), "lanyard cord ⌀2.0", (-40, -190), "right")],
                  fit=(0.84, 0.74))

    lid = stl(os.path.join(V2, "openpin_lid_v2.stl"))
    lf = flip_z(lid)
    R.render_view([(lf, C_LID)], 40, -70, os.path.join(OUT, "v2_lid_underside.png"),
                  "open-pin enclosure v2 — lid underside (flipped for display)",
                  "openpin_lid_v2.stl · 4 x M2 bosses ⌀5.0 x 4.5, speaker ring, UI plate",
                  "Hanging features are printed with the lid dome-up on supports: M2 heat-set "
                  "insert bosses (⌀3.3 hole, 4.0 deep), speaker locating ring ID 21.4 / "
                  "OD 22.4, UI plate with a ⌀3.0 mic port hole and two ⌀3.0 posts.",
                  [((3.7, 27.12, 14.6), "M2 boss ⌀5.0 x 4.5", (60, 60), "left"),
                   ((12.1, 16.0, 11.6), "speaker ring ID 21.4 / OD 22.4", (-60, -70), "right"),
                   ((45.5, 12.0, 16.0), "UI plate + 2 posts ⌀3.0", (-90, 130), "right"),
                   ((44.0, 16.12, 16.0), "mic port hole ⌀3.0", (-40, -80), "right")],
                  fit=(0.80, 0.74))

    exp = [(stl(os.path.join(V2, "openpin_shell_v2.stl")), C_SHELL)]
    exp += [(v + np.array([0, 0, 12.0]), c) for v, c in parts_modules()]
    exp += [(stl(os.path.join(V2, "openpin_lid_v2.stl")) + np.array([0, 0, 30.0]), C_LID),
            (placed(os.path.join(V2, "openpin_cap_v2.stl"),
                    (CAP_XY[0], CAP_XY[1], CAP_Z + 42.0)), C_CAP),
            (placed(os.path.join(V2, "openpin_lightpipe_v2.stl"),
                    (PIPE_XY[0], PIPE_XY[1], PIPE_Z + 42.0)), C_PIPE)]
    R.render_view(exp, 24, -62, os.path.join(OUT, "v2_exploded.png"),
                  "open-pin enclosure v2 — exploded (display gaps added)",
                  "55 x 32 x 16 mm envelope · shell / modules / lid / cap",
                  "Display gaps: modules +12, lid +30, cap +42 mm. The printed clip "
                  "(openpin_clip_v2.stl) and the light pipe are exported separately; "
                  "the assembly carries the metal clip.",
                  [((25.0, 16.0, 4.0), "shell", (120, 40), "left"),
                   ((30.0, 16.0, 20.0), "modules", (120, -20), "left"),
                   ((25.0, 16.0, 45.0), "lid", (120, -30), "left"),
                   ((45.1, 20.38, 58.0), "cap", (90, -40), "left"),
                   ((45.1, 11.38, 58.0), "light pipe", (90, 40), "left")],
                  fit=(0.62, 0.78))

    files = ["v2_iso.png", "v2_top.png", "v2_side.png", "v2_back.png",
             "v2_internals.png", "v2_lid_underside.png", "v2_exploded.png"]
    tw, th = 900, 675
    sheet = Image.new("RGB", (3 * tw + 40, 3 * th + 30), "white")
    for i, f in enumerate(files):
        im = Image.open(os.path.join(OUT, f)).resize((tw, th), Image.LANCZOS)
        sheet.paste(im, (10 + (i % 3) * (tw + 10), 10 + (i // 3) * (th + 10)))
    sheet.save(os.path.join(OUT, "contact_sheet.png"))
    tmp = os.path.join(OUT, "_wordmark_display.stl")
    if os.path.exists(tmp):
        os.remove(tmp)
    print("wrote", os.path.join(OUT, "contact_sheet.png"))


if __name__ == "__main__":
    main()
