#!/usr/bin/env python3
"""
open-pin parametric enclosure (CadQuery).

Stage hw-enclosure. Spec baseline: docs/spec.md §9 (enclosure), §4 (modules),
docs/bom.md (module dimensions). Companion wiring/assembly doc: docs/hardware.md.

Parts per variant: shell + lid (with module shelves hanging from the lid),
button cap, printed PETG spring clip (fallback for the metal badge clip).

Design rules
------------
* Outer envelope is FIXED per variant (A: 85x40x22 mm, B: 55x32x16 mm).
  Wall thickness grows INWARD, so `--wall 2.4` re-exports stay in envelope
  (acceptance ENC-01 / ENC-08).
* All internal layout coordinates below are cavity-local: origin at the inner
  floor corner, X = length, Y = width, Z = up. Global = local + (wall, wall, wall).
* 0.2 mm clearance per side for module fit (`--tol`).
* FDM 0.4 mm nozzle / 0.2 mm layers: shell prints opening-up (all features are
  floor-standing posts/ribs/bosses); lid prints inner-face-up (shelves hang on
  posts, plates bridge <= ~17 mm between posts -> no supports); cap prints
  flange-down; clip prints profile-down. See docs/hardware.md for settings.
* Module envelopes are NOMINAL (BOM). Verify purchased modules at the bench
  (ENC-04 is a deferred physical test); every layout constant is a parameter.

Usage
-----
    python openpin_case.py                     # export + verify A and B
    python openpin_case.py --variant b         # only variant B
    python openpin_case.py --variant a --wall 2.4   # ENC-08 wall check
    python openpin_case.py --tol 0.3 --outdir out

Exports (per variant v in {a, b}):
    openpin_case_v.stl/.step    shell+lid assembly (as closed, no cap/clip)
    openpin_shell_v.stl/.step   print-ready shell
    openpin_lid_v.stl/.step     print-ready lid (inner face up = +Z as modeled)
    openpin_cap_v.stl/.step     button cap (flange down, print orientation)
    openpin_clip_v.stl/.step    printed spring clip (profile down)
"""

import argparse
import math
import os
import struct
import sys

import cadquery as cq

# ----------------------------------------------------------------------------
# Parameters
# ----------------------------------------------------------------------------

DEFAULTS = {
    "a": {
        # envelope (fixed) -----------------------------------------------------
        "outer": (85.0, 40.0, 22.0),
        "wall": 2.0,            # default wall; --wall overrides (inward growth)
        "lid_t": 2.0,
        "corner_r": 4.0,
        # module envelopes (nominal, docs/bom.md) ------------------------------
        "devkit": (69.0, 25.5),         # PCB length x width
        "devkit_pcb_t": 1.6,
        "devkit_comp_h": 3.3,           # tallest top component (USB-C shell)
        "battery": (40.0, 30.0, 6.0),   # 603040 800 mAh
        "tp4056": (27.0, 17.0),         # USB-C charger module footprint
        "tp4056_pad": 1.5,              # printed pedestal under charger
        "tps63020": (21.0, 16.0),
        "mic": (14.0, 10.0),            # INMP441 breakout
        "amp": (18.0, 18.0),            # MAX98357A breakout
        "speaker_d": 20.0,
        "speaker_t": 4.0,
        "button": (6.0, 6.0, 5.0),      # 6x6x5 tact switch
        # layout (cavity-local) ------------------------------------------------
        "bat_x0": 8.0,                  # battery pocket origin; y anchored to rear wall
        "devkit_z": 7.5,                # DevKit PCB underside (battery 6 + foam .5 + 1.0)
        "tp_x0": 54.0,                  # charger against USB end wall (+X)
        "tp_y0": 3.0,
        "tps_y0": 20.0,                 # buck-boost against rear wall
        "shelf_x": (26.0, 57.0),        # amp/mic/button/LED shelf (hangs from lid)
        "shelf_z": (12.6, 13.6),
        "amp_pos": (28.0, 14.0),        # amp footprint origin on shelf
        "mic_pos": (42.0, 0.0),         # mic footprint origin on shelf
        "mic_port_off": (7.0, 5.0),     # port offset from mic footprint origin
        "button_pos": (50.0, 24.0),     # button center on shelf
        "led_pos": (50.0, 15.0),        # LED center on shelf
        "spk_center": (71.0, 18.0),     # speaker center (platform hangs from lid)
        "plat_x": (61.0, 80.5),
        "plat_y": (1.5, 30.0),
        "plat_z": (12.6, 13.8),
        "switch_x": (18.0, 26.7),       # SS-12D00 pocket on Y0 wall
        "switch_z": (2.0, 6.5),
        "lanyard": (12.0, 2.6),         # cord tube center (through floor+lid)
        "bosses": [(3.0, 0.5, 6.0), (3.0, 35.5, 6.0), (48.0, 2.0, 6.0), (78.0, 35.5, 5.5)],
        "boss_d": 6.0,
        "usb_cut": (12.0, 7.0, 1.2),    # w, h, z-bottom of TP4056 USB-C cutout (+X wall)
        "usb_y_center": 11.5,
        "clip_recess": (26.0, 14.0, 0.6),
        "clip_center": (40.5, 18.0),    # recess center on floor OUTER face (local)
    },
    "b": {
        "outer": (55.0, 32.0, 16.0),
        "wall": 1.5,            # B default: 3 perimeters x 0.4 mm (see hardware.md)
        "lid_t": 1.5,
        "corner_r": 3.0,
        "devkit": (21.0, 17.5),         # XIAO ESP32-S3 (length along X here)
        "devkit_pcb_t": 1.2,
        "devkit_comp_h": 2.3,
        "battery": (35.0, 25.0, 5.0),   # 502535 500 mAh
        "tp4056": None,                 # integrated on XIAO
        "tp4056_pad": 0.0,
        "tps63020": None,
        "mic": (14.0, 10.0),
        "amp": (18.0, 18.0),
        "speaker_d": 20.0,
        "speaker_t": 4.0,
        "button": (6.0, 6.0, 5.0),
        # layout (cavity-local) ------------------------------------------------
        "bat_x0": 6.0,                  # battery centered in Y
        "xiao_pos": (4.0, 4.0),         # XIAO footprint origin (USB faces -X wall)
        "xiao_z": 8.6,                  # XIAO PCB underside (above amp/mic deck)
        "deck_z": 5.2,                  # amp/mic deck underside (battery 5 + foam .2)
        "deck_t": 2.8,                  # amp/mic envelope thickness
        "amp_pos": (6.0, 3.0),
        "mic_pos": (27.0, 3.0),
        "mic_port_off": (7.0, 2.0),     # port near front edge of mic breakout
        "shelf_x": (28.0, 52.0),        # speaker shelf (hangs from lid)
        "shelf_z": (8.2, 9.0),
        "spk_center": (38.5, 14.5),
        "button_ped": (49.0, 25.5),     # button pedestal center (floor-standing)
        "button_ped_z": 8.0,            # pedestal top = button base
        "led_ped": (48.0, 18.0),        # LED pedestal center
        "led_ped_d": 4.5,
        "switch_y": (6.0, 14.7),        # SS-12D00 pocket on +X end wall
        "switch_z": (2.0, 6.5),
        "lanyard": (3.0, 14.5),
        # (x, y, boss_d): diameters/positions keep >=0.1 mm gap to the battery
        # and avoid tangent contact with walls (manifold tessellation)
        "bosses": [(3.0, 3.0, 5.5), (3.0, 26.0, 5.5), (48.8, 3.2, 5.5), (43.6, 25.8, 5.0)],
        "boss_d": 6.0,
        "usb_cut": (12.0, 5.0, 8.0),    # XIAO USB-C: open-top notch + lid notch
        "usb_y_center": 12.75,
        "clip_recess": (26.0, 14.0, 0.5),
        "clip_center": (26.0, 14.5),
    },
}

# shared fastener / feature parameters -----------------------------------------
INSERT_HOLE_D = 3.3     # M2 brass heat-set insert (OD ~3.5) pilot hole
INSERT_DEPTH = 4.5
SCREW_CLEAR_D = 2.2     # M2 clearance through lid
SCREW_CBORE_D = 4.2     # M2 pan head counterbore
SCREW_CBORE_T = 0.8
LANYARD_ID = 3.2        # accepts <= 2 mm cord (ENC-07)
LANYARD_OD = 5.0
MIC_PORT_D = 1.5        # spec §9 fixed
LED_D = 3.0
GRILLE_D = 20.0         # spec §9 perforated area diameter
GRILLE_HOLE_D = 1.5
GRILLE_PITCH = 3.0
CAP_FLANGE_D = 12.0
CAP_FLANGE_T = 1.0
CAP_PLUNGER_D = 7.6
CAP_BARB_D = 8.6        # snap barb, captive through lid hole
CAP_BARB_T = 0.8
CAP_BORE_D = 4.2        # receives tact-switch stem
CAP_BORE_DEPTH = 1.6
CLIP_W = 14.0           # printed clip width (extrusion)
CLIP_L = 26.0
CLIP_BASE_T = 1.2
CLIP_GAP = 2.7          # fabric gap (2 mm fabric, ENC-07)


def params(variant, wall=None, tol=0.2):
    p = dict(DEFAULTS[variant])
    p["variant"] = variant
    p["tol"] = tol
    if wall is not None:
        p["wall"] = wall
    L, W, H = p["outer"]
    w, lt = p["wall"], p["lid_t"]
    p["cav"] = (L - 2 * w, W - 2 * w, H - w - lt)
    if variant == "a":
        # rear bosses anchored to the OUTER face (global y = W-2.6) so lid
        # counterbores stay inside the lid for any wall thickness
        p["bosses"] = [(x, (W - 2.6 - w) if y > 30 else y, d)
                       for (x, y, d) in p["bosses"]]
    return p


def g(p, x, y, z=0.0):
    """cavity-local -> global"""
    w = p["wall"]
    return (x + w, y + w, z + w)


def rbox(l, w, h, r, pos=(0, 0, 0)):
    """rounded-corner box, corner at pos, vertical edges filleted"""
    b = cq.Workplane("XY").box(l, w, h, centered=(False, False, False))
    if r > 0.05:
        b = b.edges("|Z").fillet(r)
    return b.translate(pos)


def cyl(d, h, center, z0=0.0):
    return (
        cq.Workplane("XY", origin=(center[0], center[1], z0))
        .circle(d / 2.0)
        .extrude(h)
    )


def box_at(x0, y0, z0, x1, y1, z1):
    return cq.Workplane("XY").box(
        x1 - x0, y1 - y0, z1 - z0, centered=(False, False, False)
    ).translate((x0, y0, z0))


# ----------------------------------------------------------------------------
# Shell
# ----------------------------------------------------------------------------

def make_shell(p):
    L, W, H = p["outer"]
    w, lt, tol = p["wall"], p["lid_t"], p["tol"]
    cl, cw, ch = p["cav"]
    r = p["corner_r"]

    shell = rbox(L, W, H, r)
    cavity = rbox(cl, cw, H, max(0.4, r - w), g(p, 0, 0, 0))
    shell = shell.cut(cavity)

    feats = []   # solids unioned into shell (cavity-local builds, translated)
    cuts = []    # solids subtracted (global coords)

    # --- lid-screw bosses with heat-set insert holes --------------------------
    for boss in p["bosses"]:
        bx, by = boss[0], boss[1]
        bd = boss[2] if len(boss) > 2 else p["boss_d"]
        boss_s = cyl(bd, ch, g(p, bx, by), w)
        feats.append(boss_s)
        hole = cyl(INSERT_HOLE_D, INSERT_DEPTH + 0.1,
                   g(p, bx, by), w + ch - INSERT_DEPTH)
        cuts.append(hole)

    # --- battery pocket: perimeter ribs + foam/tape retention (doc) -----------
    bl, bw, bt = p["battery"]
    if p["variant"] == "a":
        bx0 = p["bat_x0"]
        by0 = cw - bw                      # anchored to rear wall
    else:
        bx0 = p["bat_x0"]
        by0 = (cw - bw) / 2.0              # centered
    rib_t, rib_h = 1.2, min(3.0, bt - 2.0)
    px0, py0 = bx0 - tol, by0 - tol
    px1, py1 = bx0 + bl + tol, min(cw, by0 + bw + tol)
    pocket_out = box_at(px0 - rib_t, py0 - rib_t, 0, px1 + rib_t, py1, rib_h)
    pocket_in = box_at(px0, py0, -0.1, px1, py1 + 0.1, rib_h + 0.2)
    feats.append(pocket_out.cut(pocket_in).translate(g(p, 0, 0, 0)))

    # --- lanyard cord tube (floor -> lid line), holes in floor and lid --------
    lx, ly = p["lanyard"]
    tube = cyl(LANYARD_OD, ch, g(p, lx, ly), w)
    tube = tube.cut(cyl(LANYARD_ID, ch + 0.2, g(p, lx, ly), w - 0.1))
    feats.append(tube)
    cuts.append(cyl(LANYARD_ID, w + 0.2, g(p, lx, ly), -0.1))  # floor hole

    if p["variant"] == "a":
        _shell_a(p, feats, cuts)
    else:
        _shell_b(p, feats, cuts)

    for f in feats:
        shell = shell.union(f)
    # clip wall-side bosses/features to the fixed outer envelope
    shell = shell.intersect(rbox(L, W, H, r))
    for c in cuts:
        shell = shell.cut(c)

    # --- clip mounting recess on floor OUTER face (adhesive mount, no holes
    #     into the battery pocket) ---------------------------------------------
    rl, rw, rd = p["clip_recess"]
    cx, cy = p["clip_center"]
    gx, gy, _ = g(p, cx, cy)
    recess = box_at(gx - rl / 2, gy - rw / 2, -0.05, gx + rl / 2, gy + rw / 2, rd)
    shell = shell.cut(recess)
    return shell


def _shell_a(p, feats, cuts):
    w, tol = p["wall"], p["tol"]
    cl, cw, ch = p["cav"]
    dkl, dkw = p["devkit"]
    dz = p["devkit_z"]
    dy0 = (cw - dkw) / 2.0

    # DevKit support: front rail (foam tape 0.5 on top) + 2 rear posts.
    rail_h = dz - 0.5
    rail = box_at(0, dy0 - 2.2, 0, dkl, dy0, rail_h)
    lx, ly = p["lanyard"]
    rail = rail.cut(cyl(LANYARD_OD + 1.0, rail_h + 0.2, (lx, ly), -0.1))
    feats.append(rail.translate(g(p, 0, 0, 0)))
    for (px, py) in [(2.5, cw - 7.0), (52.0, cw - 7.0)]:
        feats.append(cyl(4.0, rail_h, g(p, px, py), w))

    # TP4056 pedestal + USB-C cutout in +X end wall
    tpl, tpw = p["tp4056"]
    tx0, ty0 = p["tp_x0"], p["tp_y0"]
    pad = box_at(tx0, ty0, 0, cl, ty0 + tpw, p["tp4056_pad"])
    feats.append(pad.translate(g(p, 0, 0, 0)))
    uw, uh, uz = p["usb_cut"]
    uc = p["usb_y_center"]
    gx0 = w + cl - 0.1
    cuts.append(box_at(gx0, w + uc - uw / 2, w + uz,
                       gx0 + w + 0.2, w + uc + uw / 2, w + uz + uh))

    # TPS63020 retention ribs (module sits on floor between ribs and rear wall)
    tpsl, tpsw = p["tps63020"]
    tx1 = tx0 + tpsl
    ty1 = p["tps_y0"]
    feats.append(box_at(tx0 - 1.2, ty1 - 1.2, 0, tx0 + 0.4, cw, 3.0).translate(g(p, 0, 0, 0)))
    feats.append(box_at(tx0, ty1 - 1.2, 0, tx1, ty1, 3.0).translate(g(p, 0, 0, 0)))

    # slide-switch pocket on Y0 wall + knob slot through the wall
    sx0, sx1 = p["switch_x"]
    sz0, sz1 = p["switch_z"]
    feats.append(box_at(sx0 - 1.0, 0, 0, sx0, 5.0, sz1 + 0.5).translate(g(p, 0, 0, 0)))
    feats.append(box_at(sx1, 0, 0, sx1 + 1.0, 5.0, sz1 + 0.5).translate(g(p, 0, 0, 0)))
    slot_l = 5.0 + 2 * tol
    slot_h = 2.5 + 2 * tol
    scx = (sx0 + sx1) / 2.0
    scz = (sz0 + sz1) / 2.0
    cuts.append(box_at(w + scx - slot_l / 2, -0.1, w + scz - slot_h / 2,
                       w + scx + slot_l / 2, w + 0.1, w + scz + slot_h / 2))


def _shell_b(p, feats, cuts):
    w, tol = p["wall"], p["tol"]
    cl, cw, ch = p["cav"]

    # XIAO support: foam-pad stack on the battery deck (no printed rails —
    # they would pierce the battery pocket): battery / 0.2 foam / amp+mic /
    # 0.6 foam / XIAO / 0.9 foam / lid inner face. See docs/hardware.md.
    # XIAO USB-C: open-top notch in -X wall (lid carries the matching notch)
    uw, uh, uz = p["usb_cut"]
    uc = p["usb_y_center"]
    cuts.append(box_at(-0.1, w + uc - uw / 2, w + uz,
                       w + 0.1, w + uc + uw / 2, w + ch + 0.1))

    # button pedestal (hollow) — button base at ped_z, stem reaches lid line
    bx, by = p["button_ped"]
    bz = p["button_ped_z"]
    ped = box_at(bx - 3.0, by - 3.0, 0, bx + 3.0, by + 3.0, bz)
    ped = ped.cut(cyl(3.5, bz + 0.2, (bx, by), -0.1))
    feats.append(ped.translate(g(p, 0, 0, 0)))

    # LED pedestal
    ex, ey = p["led_ped"]
    ped2 = cyl(p["led_ped_d"], bz, g(p, ex, ey), w)
    ped2 = ped2.cut(cyl(1.6, bz + 0.2, g(p, ex, ey), w - 0.1))
    feats.append(ped2)

    # slide-switch pocket on +X end wall + knob slot
    sy0, sy1 = p["switch_y"]
    sz0, sz1 = p["switch_z"]
    feats.append(box_at(cl - 5.0, sy0 - 1.0, 0, cl, sy0, sz1 + 0.5).translate(g(p, 0, 0, 0)))
    feats.append(box_at(cl - 5.0, sy1, 0, cl, sy1 + 1.0, sz1 + 0.5).translate(g(p, 0, 0, 0)))
    slot_l = 5.0 + 2 * tol
    slot_h = 2.5 + 2 * tol
    scy = (sy0 + sy1) / 2.0
    scz = (sz0 + sz1) / 2.0
    cuts.append(box_at(w + cl - 0.1, w + scy - slot_l / 2, w + scz - slot_h / 2,
                       w + cl + w + 0.1, w + scy + slot_l / 2, w + scz + slot_h / 2))


# ----------------------------------------------------------------------------
# Lid (with hanging module shelves / speaker platform)
# ----------------------------------------------------------------------------

def _shelf(p, x0, x1, y0, y1, z0, z1, posts, notches=()):
    """plate hanging from lid inner face on posts; posts reach lid inner face"""
    w = p["wall"]
    ch = p["cav"][2]
    plate = box_at(x0, y0, z0, x1, y1, z1)
    for (nx, ny, nd) in notches:
        plate = plate.cut(cyl(nd, z1 - z0 + 0.2, (nx, ny), z0 - 0.1))
    solid = plate
    for (px, py) in posts:
        # local coords: post top must land at cavity ceiling (lid inner face)
        solid = solid.union(cyl(4.0, ch - z1, (px, py), z1))
    return solid.translate(g(p, 0, 0, 0))


def make_lid(p):
    L, W, H = p["outer"]
    w, lt, tol = p["wall"], p["lid_t"], p["tol"]
    cl, cw, ch = p["cav"]
    r = p["corner_r"]
    z0 = H - lt

    lid = rbox(L, W, lt, r, (0, 0, z0))
    feats = []
    cuts = []

    # screw holes + counterbores (from outer face)
    for boss in p["bosses"]:
        bx, by = boss[0], boss[1]
        gx, gy, _ = g(p, bx, by)
        cuts.append(cyl(SCREW_CLEAR_D, lt + 0.2, (gx, gy), z0 - 0.1))
        cuts.append(cyl(SCREW_CBORE_D, SCREW_CBORE_T + 0.05, (gx, gy), H - SCREW_CBORE_T))

    # lanyard hole
    lx, ly = p["lanyard"]
    cuts.append(cyl(LANYARD_ID, lt + 0.2, g(p, lx, ly), z0 - 0.1))

    # speaker grille: hex-packed holes inside GRILLE_D area
    scx, scy = p["spk_center"]
    gx, gy, _ = g(p, scx, scy)
    rmax = GRILLE_D / 2.0 - GRILLE_HOLE_D / 2.0 - 0.3
    dy = GRILLE_PITCH * math.sqrt(3) / 2.0
    n = int(rmax / dy) + 1
    for j in range(-n, n + 1):
        yy = j * dy
        off = (GRILLE_PITCH / 2.0) if (j % 2) else 0.0
        m = int(rmax / GRILLE_PITCH) + 1
        for i in range(-m, m + 1):
            xx = i * GRILLE_PITCH + off
            if xx * xx + yy * yy <= rmax * rmax:
                cuts.append(cyl(GRILLE_HOLE_D, lt + 0.2, (gx + xx, gy + yy), z0 - 0.1))

    # speaker locating / gasket ring on inner face
    ring = cyl(GRILLE_D + 2.4, 0.6, g(p, scx, scy), z0 - 0.6)
    ring = ring.cut(cyl(p["speaker_d"] + 2 * tol + 0.4, 0.8, g(p, scx, scy), z0 - 0.7))
    feats.append(ring)

    # mic port, LED hole, button hole
    if p["variant"] == "a":
        mx, my = p["mic_pos"]
        pox, poy = p["mic_port_off"]
        port = (mx + pox, my + poy)
        led = p["led_pos"]
        btn = p["button_pos"]
        # amp/mic shelf hangs from lid
        sx0, sx1 = p["shelf_x"]
        sz0, sz1 = p["shelf_z"]
        posts = [(x, y) for x in (28.0, 42.0, 55.0) for y in (2.5, 18.0, 33.5)]
        notches = [(b[0], b[1], (b[2] if len(b) > 2 else p["boss_d"]) + 0.6)
                   for b in p["bosses"] if sx0 - 3 < b[0] < sx1 + 3]
        feats.append(_shelf(p, sx0, sx1, 0, cw, sz0, sz1, posts, notches))
        # wire pass-through notches at shelf rear edge
        for nx in (30.0, 48.0):
            cuts.append(box_at(*g(p, nx, cw - 2.0, sz0 - 0.1),
                               *g(p, nx + 6.0, cw + 0.1, sz1 + 0.1)))
        # speaker platform hangs from lid
        px0, px1 = p["plat_x"]
        py0, py1 = p["plat_y"]
        pz0, pz1 = p["plat_z"]
        pposts = [(62.0, 2.5), (77.0, 28.0), (78.5, 8.0)]
        pnotch = [(b[0], b[1], (b[2] if len(b) > 2 else p["boss_d"]) + 0.6)
                  for b in p["bosses"]
                  if px0 - 3 < b[0] < px1 + 3 and py0 - 3 < b[1] < py1 + 3]
        feats.append(_shelf(p, px0, px1, py0, py1, pz0, pz1, pposts, pnotch))
    else:
        mx, my = p["mic_pos"]
        pox, poy = p["mic_port_off"]
        port = (mx + pox, my + poy)
        led = p["led_ped"]
        btn = p["button_ped"]
        # speaker shelf hangs from lid; mic port passes through it
        sx0, sx1 = p["shelf_x"]
        sz0, sz1 = p["shelf_z"]
        posts = [(31.0, 2.5), (43.0, 2.5), (31.0, 14.0),
                 (48.0, 12.0), (31.0, 26.5), (48.5, 26.5)]
        notches = [(b[0], b[1], (b[2] if len(b) > 2 else p["boss_d"]) + 0.6)
                   for b in p["bosses"] if sx0 - 3 < b[0] < sx1 + 3]
        shelf = _shelf(p, sx0, sx1, 0, cw, sz0, sz1, posts, notches)
        # mic port hole through shelf (aligned with lid port)
        shelf = shelf.cut(cyl(MIC_PORT_D + 0.4, sz1 - sz0 + 0.2,
                              g(p, *port), w + sz0 - 0.1))
        feats.append(shelf)
        # XIAO USB notch in lid edge (matches shell open-top notch)
        uw = p["usb_cut"][0]
        uc = p["usb_y_center"]
        cuts.append(box_at(-0.1, w + uc - uw / 2, z0 - 0.1,
                           w + 0.1, w + uc + uw / 2, H + 0.1))

    cuts.append(cyl(MIC_PORT_D, lt + 0.2, g(p, *port), z0 - 0.1))
    cuts.append(cyl(LED_D + 2 * tol, lt + 0.2, g(p, *led), z0 - 0.1))
    btn_hole = CAP_PLUNGER_D + 2 * tol
    cuts.append(cyl(btn_hole, lt + 0.2, g(p, *btn), z0 - 0.1))

    for f in feats:
        lid = lid.union(f)
    for c in cuts:
        lid = lid.cut(c)
    return lid


# ----------------------------------------------------------------------------
# Button cap (print orientation: flange on bed, plunger up)
# ----------------------------------------------------------------------------

def make_cap(p):
    """Cap geometry derived from lid thickness and button stem reach.

    Assembled (global Z): flange sits on lid outer face; plunger passes the lid
    hole; a snap barb below the lid keeps the cap captive; a bore in the plunger
    end receives the tact-switch stem with ~0.2 mm rest gap.
    """
    w, lt = p["wall"], p["lid_t"]
    ch = p["cav"][2]
    H = p["outer"][2]
    lid_inner = w + ch
    if p["variant"] == "a":
        # button on shelf: shelf top + button height
        stem_top = w + p["shelf_z"][1] + p["button"][2]
    else:
        stem_top = w + p["button_ped_z"] + p["button"][2]
    bore_ceiling = stem_top + 0.2
    barb_bottom = bore_ceiling - CAP_BORE_DEPTH
    # build in print orientation: flange bottom at z=0
    total = (H + CAP_FLANGE_T) - barb_bottom
    cap = cyl(CAP_FLANGE_D, CAP_FLANGE_T, (0, 0), 0)
    plunger_len = total - CAP_FLANGE_T
    cap = cap.union(cyl(CAP_PLUNGER_D, plunger_len, (0, 0), CAP_FLANGE_T))
    barb_z = total - CAP_BARB_T
    barb = cq.Workplane("XY", origin=(0, 0, barb_z)).circle(CAP_BARB_D / 2).extrude(CAP_BARB_T)
    barb = barb.edges(">Z").chamfer(0.35)
    cap = cap.union(barb)
    cap = cap.cut(cyl(CAP_BORE_D, CAP_BORE_DEPTH + 0.05, (0, 0), total - CAP_BORE_DEPTH))
    return cap


# ----------------------------------------------------------------------------
# Printed spring clip (PETG fallback; metal badge clip is the durable default)
# ----------------------------------------------------------------------------

def make_clip(p):
    """C-profile spring clip, extruded CLIP_W wide. Prints profile-down.

    Base glues into the floor recess; fabric (<=2 mm) slides between the hook
    lip and the base (CLIP_GAP).
    """
    t = CLIP_BASE_T
    top = t + CLIP_GAP + 1.5 + 1.5   # base + gap + lip + beam thickness
    pts = [
        (0, 0), (CLIP_L, 0), (CLIP_L, top), (3.0, top),
        (3.0, t + CLIP_GAP), (4.5, t + CLIP_GAP), (4.5, top - 1.5),
        (CLIP_L - 1.5, top - 1.5), (CLIP_L - 1.5, t), (0, t),
    ]
    clip = (
        cq.Workplane("XY").polyline(pts).close().extrude(CLIP_W)
    )
    return clip


# ----------------------------------------------------------------------------
# Export + verification
# ----------------------------------------------------------------------------

def export_shape(shape, stem, outdir):
    stl = os.path.join(outdir, stem + ".stl")
    step = os.path.join(outdir, stem + ".step")
    cq.exporters.export(shape, stl, exportType="STL",
                        tolerance=0.05, angularTolerance=0.1)
    cq.exporters.export(shape, step, exportType="STEP")
    return stl, step


def stl_manifold_report(path):
    """Parse binary STL; every undirected edge must be shared by exactly 2
    triangles (watertight/manifold), winding must give positive volume."""
    with open(path, "rb") as f:
        data = f.read()
    n = struct.unpack("<I", data[80:84])[0]
    if len(data) != 84 + 50 * n:
        return {"ok": False, "error": "not a binary STL or truncated"}
    edges = {}
    vol = 0.0
    mins = [1e9] * 3
    maxs = [-1e9] * 3
    for i in range(n):
        rec = struct.unpack("<12fH", data[84 + 50 * i: 84 + 50 * (i + 1)])
        v = [tuple(round(c, 4) for c in rec[3 + 3 * k: 6 + 3 * k]) for k in range(3)]
        for a, b in ((v[0], v[1]), (v[1], v[2]), (v[2], v[0])):
            key = (a, b) if a <= b else (b, a)
            edges[key] = edges.get(key, 0) + 1
        (x1, y1, z1), (x2, y2, z2), (x3, y3, z3) = v
        vol += (x1 * (y2 * z3 - y3 * z2)
                - x2 * (y1 * z3 - y3 * z1)
                + x3 * (y1 * z2 - y2 * z1)) / 6.0
        for vv in v:
            for k in range(3):
                mins[k] = min(mins[k], vv[k])
                maxs[k] = max(maxs[k], vv[k])
    bad = sum(1 for c in edges.values() if c != 2)
    dims = [maxs[k] - mins[k] for k in range(3)]
    return {
        "ok": bad == 0 and vol > 0,
        "triangles": n,
        "non_manifold_edges": bad,
        "volume_mm3": round(vol, 1),
        "bbox_mm": [round(d, 3) for d in dims],
    }


def verify_variant(p, outdir, report):
    v = p["variant"]
    L, W, H = p["outer"]
    case_stl = os.path.join(outdir, f"openpin_case_{v}.stl")
    rep = stl_manifold_report(case_stl)
    dims_ok = all(abs(rep["bbox_mm"][i] - (L, W, H)[i]) <= 1.0 for i in range(3))
    report[f"case_{v}"] = {**rep, "dims_target": [L, W, H], "dims_ok": dims_ok}
    for part in ("shell", "lid", "cap", "clip"):
        path = os.path.join(outdir, f"openpin_{part}_{v}.stl")
        report[f"{part}_{v}"] = stl_manifold_report(path)
    return dims_ok and all(report[k]["ok"] for k in report
                           if k.endswith(f"_{v}"))


def build_variant(variant, wall, tol, outdir):
    p = params(variant, wall, tol)
    shell = make_shell(p)
    lid = make_lid(p)
    cap = make_cap(p)
    clip = make_clip(p)
    for name, s in (("shell", shell), ("lid", lid), ("cap", cap), ("clip", clip)):
        if not s.val().isValid():
            raise RuntimeError(f"variant {variant}: invalid BRep in {name}")
    H = p["outer"][2]
    lt = p["lid_t"]
    # closed assembly exported as ONE fused solid (manifold); print shell/lid
    # separately from their own files
    case = shell.union(lid)
    if not case.val().isValid():
        raise RuntimeError(f"variant {variant}: invalid fused case BRep")
    files = {}
    files["case"] = export_shape(case, f"openpin_case_{variant}", outdir)
    files["shell"] = export_shape(shell, f"openpin_shell_{variant}", outdir)
    files["lid"] = export_shape(lid, f"openpin_lid_{variant}", outdir)
    files["cap"] = export_shape(cap, f"openpin_cap_{variant}", outdir)
    files["clip"] = export_shape(clip, f"openpin_clip_{variant}", outdir)
    return p, files


def main():
    ap = argparse.ArgumentParser(description="open-pin parametric enclosure")
    ap.add_argument("--variant", choices=["a", "b", "all"], default="all")
    ap.add_argument("--wall", type=float, default=None,
                    help="override wall thickness (outer envelope stays fixed)")
    ap.add_argument("--tol", type=float, default=0.2,
                    help="fit clearance per side, mm (default 0.2)")
    ap.add_argument("--outdir", default=os.path.dirname(os.path.abspath(__file__)))
    args = ap.parse_args()

    os.makedirs(args.outdir, exist_ok=True)
    variants = ["a", "b"] if args.variant == "all" else [args.variant]
    report = {}
    all_ok = True
    for v in variants:
        p, files = build_variant(v, args.wall, args.tol, args.outdir)
        ok = verify_variant(p, args.outdir, report)
        all_ok = all_ok and ok
        print(f"[variant {v}] wall={p['wall']} tol={p['tol']} "
              f"cavity={tuple(round(x, 2) for x in p['cav'])}")
        for k, (stl, step) in files.items():
            print(f"  {k:5s} -> {os.path.basename(stl)}, {os.path.basename(step)}")
    print("\nVERIFICATION")
    for k, r in report.items():
        status = "OK " if r.get("ok") else "FAIL"
        extra = ""
        if "dims_ok" in r:
            extra = (f" dims={r['bbox_mm']} target={r['dims_target']}"
                     f" dims_ok={r['dims_ok']}")
        print(f"  [{status}] {k}: tris={r.get('triangles')} "
              f"non_manifold_edges={r.get('non_manifold_edges')} "
              f"vol={r.get('volume_mm3')}mm3{extra}")
    if not all_ok:
        print("\nRESULT: FAIL")
        sys.exit(1)
    print("\nRESULT: PASS (all meshes manifold, case dims within target ±1 mm)")


if __name__ == "__main__":
    main()