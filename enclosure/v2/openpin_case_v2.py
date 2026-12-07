#!/usr/bin/env python3
"""
open-pin enclosure v2 — "river pebble" redesign, XIAO ESP32-S3 primary build.

Contract: docs/spec-v2.md §5.3 / §7.4 (V2-ENC), docs/module-dimensions.md.
Envelope: 55 x 32 x 18 mm (outer bounding box), rev B, XIAO primary.
v1 files under enclosure/ are NOT touched; everything lives in enclosure/v2/.

Form language
  * superellipse plan (n=8), long walls drafted (bottom 0.95x), domed lid
  * two-tone split: shell (base) + lid (accent), parting line at z=16.4
  * sculpted sunburst speaker grille (12 radial slots + centre dot)
  * protruding lanyard ear at the +X end with a vertical cord hole
  * domed button cap in accent filament, seated in a lid recess
  * LED window with a printed light-pipe plug
  * raised wordmark on the truncated crown plateau
  * 0.4 mm grip ribs on both long walls
  * 4 x M2 heat-set bosses hanging from the lid (OD 5.0 mm)
  * two 45 deg wall ledges that carry the XIAO 5 mm above the cell

Units: mm. Global origin = outer -X/-Y bottom corner of the body.
Cavity-local origin (used for the module layout) = inner floor corner.
"""
import argparse
import json
import math
import os
import struct
import sys

import cadquery as cq

# ---------------------------------------------------------------------------
# Parameters
# ---------------------------------------------------------------------------
L, W, H = 55.0, 32.0, 18.0          # outer envelope (fixed)
WALL = 1.2                          # 3 perimeters @ 0.4 mm nozzle
FLOOR = 1.2
RIB = 0.4                           # grip-rib relief per side
BODY_L = 50.7                       # body length; the ear adds 4.3 -> 55.0
EAR_L = L - BODY_L                  # 4.3
SE_N = 8.0
TAPER = 0.95                        # bottom width scale (long walls only)
B_HALF = W / 2 - RIB                # 15.6 outer half width at the parting line
CAV_H = 15.2                        # cavity height
PART_Z = FLOOR + CAV_H              # 16.4 parting line / lid inner face
LID_T = 1.1                         # lid plate thickness at the rim
CROWN = H - 0.35                    # 17.65 truncated crown plateau (wordmark relief 0.35)
B_HALF_FLOOR = B_HALF * TAPER - WALL   # 13.62 cavity half width at the floor
CAV_L = BODY_L - 2 * WALL           # 48.3 cavity length
CAV_W = 2 * B_HALF_FLOOR            # 27.24 cavity width at the floor
CAV_X0, CAV_Y0 = WALL, W / 2 - B_HALF_FLOOR   # cavity floor origin (global)

INSERT_D, INSERT_DEPTH = 3.3, 4.0
SCREW_D, CBORE_D, CBORE_T = 2.2, 4.2, 0.8
BOSS_D, BOSS_H = 5.0, 4.5
MIC_PORT_D, LED_D, GRILLE_D = 1.5, 3.0, 20.0
EAR = dict(y0=11.0, y1=21.0, z0=10.0, hole_d=2.2)
FONT = r"C:\Windows\Fonts\arialbd.ttf"

# 6x6x5 tactile switch: 4.3 mm body + 0.7 mm plunger (module table: 4.3-5.5 mm
# overall, plunger travel ~0.25 mm). Used to seat the printed cap above the body.
TACT_BODY_H, TACT_PLUNGER_H = 4.3, 0.7

# light pipe: bottom sits 0.2 mm above the LED dome, flange under the lid rim
PIPE_Z0 = FLOOR + 14.4 + 0.2            # 15.8 global (LED dome top is 15.6)
PIPE_FLANGE_Z = PART_Z - 0.4 - PIPE_Z0  # flange bottom, local to the pipe

# cavity-local module layout (x, y = cavity floor coordinates; z from the floor)
LAYOUT = dict(
    battery=(1.7, 0.87, 35.0, 25.5, 0.0, 5.5),   # 35 mm variant of the 502535 pack
    mic=(29.1, 4.9, 16.0, 14.0, 5.5, 7.7),        # INMP441 at its MAX envelope
    jst=(39.3, 0.3, 6.0, 4.5, 0.0, 8.0),
    switch=(37.0, 23.0, 8.5, 3.8, 0.6, 4.6),      # body box; the actuator leaves +y
    xiao=(22.7, 3.12, 17.8, 21.0, 10.5, 14.75),   # board outline; USB overhangs
    amp=(1.0, 3.6, 19.0, 20.0, 5.5, 8.5),
    speaker=(12.0, 13.62, 21.0, 21.0, 9.7, 15.2),  # centre x, y; bbox of the ⌀21 disc
    tact=(41.5, 14.0, 6.0, 6.0, 8.6, 14.4),       # 0.8 mm pins + 6 x 6 x 5 body
    led=(42.25, 6.25, 4.5, 4.5, 9.4, 14.4),       # ⌀4.5 flange box
    boss=[(3.05, 3.05), (3.05, 24.19), (45.2, 3.0), (45.2, 24.24)],
    ring=dict(c=(12.0, 13.62), id=21.3, od=22.1, z0=12.7, z1=15.2),
    # printed seat that carries the speaker (see speaker_seat()).  Cavity
    # coordinates: the arm hangs from the lid plate at the -Y side of the
    # speaker and the shelf runs under the magnet face.
    speaker_seat=dict(x0=9.8, x1=14.2, arm_y0=0.22, arm_y1=2.82,
                      shelf_y1=10.6, z0=8.9, z1=9.7),
    ui_plate=dict(x0=40.7, x1=47.7, y0=6.0, y1=24.8, z0=8.6, z1=9.4,
                  posts=[(42.1, 21.9), (46.3, 11.5)], post_d=2.0),
    mic_port=(41.6, 11.9),
    cap=(44.5, 17.0),
    # open at the parting line: the lid rim closes the top of the opening
    usb_slot=dict(xc=31.6, w=12.6, z0=8.8, z1=CAV_H + 0.5),
    switch_slot=dict(xc=42.0, zc=3.2, w=5.4, h=2.9),
    clip_recess=(26.0, 14.0, 0.7, 24.0, 13.62),           # l, w, depth, cx, cy
    batt_ribs=[(2.2, 0.0, 34.0, 0.87, 0.0, 1.2),
               (2.2, 26.37, 34.0, 0.87, 0.0, 1.2)],
    # wall ledges under the XIAO board: (depth into the cavity, x0, x1)
    xiao_ledge=dict(depth=4.3, thick=0.8, short_y=1.5),
    # shelf on the +X wall that carries the +X end of the INMP441 board
    mic_ledge=dict(x0=42.5, y0=6.0, y1=18.0, thick=0.8),
)
CAP = dict(flange_d=9.0, flange_t=0.6, dome_rise=0.4, recess_d=9.6,
           recess_z=H - 1.0, plunger_d=6.0, barb_d=6.8, barb_t=0.5,
           bore_d=4.0, bore_depth=1.2, hole_d=6.4)


def G(x, y, z=0.0):
    """cavity-local -> global."""
    return (x + CAV_X0, y + CAV_Y0, z + FLOOR)


def se_points(a, b, cx, cy, np_=140):
    pts = []
    for i in range(np_):
        t = 2 * math.pi * i / np_
        ct, st = math.cos(t), math.sin(t)
        pts.append((cx + a * math.copysign(abs(ct) ** (2.0 / SE_N), ct),
                    cy + b * math.copysign(abs(st) ** (2.0 / SE_N), st)))
    return pts


def se_wire(a, b, z):
    pts = [cq.Vector(x, y, z) for x, y in se_points(a, b, BODY_L / 2, W / 2)]
    return cq.Wire.assembleEdges([cq.Edge.makeSpline(pts, periodic=True)])


def se_loft(a0, b0, z0, a1, b1, z1):
    return cq.Workplane(obj=cq.Solid.makeLoft([se_wire(a0, b0, z0),
                                               se_wire(a1, b1, z1)]))


def se_prism(a, b, z0, z1):
    return cq.Workplane(obj=cq.Solid.makeLoft([se_wire(a, b, z0),
                                               se_wire(a, b, z1)]))


def box_at(x0, y0, z0, x1, y1, z1):
    return (cq.Workplane("XY").box(x1 - x0, y1 - y0, z1 - z0,
                                   centered=(False, False, False))
            .translate((x0, y0, z0)))


def cyl(d, h, c, z0=0.0):
    return cq.Workplane("XY", origin=(c[0], c[1], z0)).circle(d / 2).extrude(h)


def rbox(l, w, h, r, pos):
    b = cq.Workplane("XY").box(l, w, h, centered=(False, False, False))
    if r > 0.05:
        b = b.edges("|Z").fillet(r)
    return b.translate(pos)


def gbox(x, y, l, w, z0, z1):
    """cavity-local box -> global."""
    gx, gy, gz = G(x, y, z0)
    return box_at(gx, gy, gz, gx + l, gy + w, gz + (z1 - z0))


def xiao_ledges():
    """Two ledges on the long cavity walls that carry the XIAO board.

    The board sits 5.0 mm above the 502535 cell (antenna keep-out), so it can
    no longer rest on the cell. Each ledge is 0.8 mm thick and 4.3 mm deep and
    carries a 45 deg chamfer underneath, which keeps it self-supporting when
    the shell is printed opening-up. Plastic only, so the ledge under the
    antenna end does not load the antenna.
    """
    x = LAYOUT["xiao"]
    lg = LAYOUT["xiao_ledge"]
    gx0, gx1 = CAV_X0 + x[0], CAV_X0 + x[0] + x[2]
    zt = FLOOR + x[4]                      # board underside (global)
    zc = zt - lg["thick"]
    zk = zc - lg["depth"]                  # 45 deg run = rise
    out = []
    # the -Y ledge stops short of the board's +X edge so that it stays clear of
    # the JST-PH mated pair in the +X strip
    for yw, sgn, x1 in ((CAV_Y0, 1, gx1 - lg["short_y"]),
                        (CAV_Y0 + CAV_W, -1, gx1)):
        y0 = yw - sgn * 0.3                 # 0.3 mm into the wall for the union
        y1 = yw + sgn * lg["depth"]
        out.append(cq.Workplane("YZ", origin=(gx0, 0, 0))
                   .polyline([(y0, zk), (y1, zc), (y1, zt), (y0, zt)])
                   .close().extrude(x1 - gx0))
    return out


def mic_ledge():
    """Printed shelf on the +X wall that carries the +X end of the INMP441
    board, so the board is not a cantilever past the cell.  0.8 mm thick with a
    45 deg chamfer underneath, which keeps it self-supporting when the shell is
    printed opening-up (the chamfer simply runs into the floor)."""
    ml = LAYOUT["mic_ledge"]
    xw = CAV_X0 + CAV_L                        # +X cavity wall (global)
    x0 = CAV_X0 + ml["x0"]
    zt = FLOOR + LAYOUT["mic"][4]              # board underside (global)
    zc = zt - ml["thick"]
    zk = zc - (xw + 0.3 - x0)                  # 45 deg run = rise
    ym = CAV_Y0 + (ml["y0"] + ml["y1"]) / 2
    return (cq.Workplane("XZ", origin=(0, ym, 0))
            .polyline([(xw + 0.3, zk), (x0, zc), (x0, zt), (xw + 0.3, zt)])
            .close().extrude((ml["y1"] - ml["y0"]) / 2, both=True))


def speaker_seat():
    """Printed bracket that carries the speaker from below.

    The speaker hangs from the lid and the ring only locates it radially, so
    nothing supports it when the lid is lifted.  This bracket hangs from the
    lid plate on the -Y side of the speaker, runs down beside the basket and
    ends in a 0.8 mm shelf under the magnet face.  The shelf stops 0.4 mm
    above the amplifier board and the bracket stays clear of the XIAO board,
    so it does not enter the antenna keep-out any further than the speaker
    itself already does.
    """
    st = LAYOUT["speaker_seat"]
    x0, x1 = CAV_X0 + st["x0"], CAV_X0 + st["x1"]
    y0, y1 = CAV_Y0 + st["arm_y0"], CAV_Y0 + st["arm_y1"]
    ys = CAV_Y0 + st["shelf_y1"]
    z0, z1 = FLOOR + st["z0"], FLOOR + st["z1"]
    arm = box_at(x0, y0, z0, x1, y1, PART_Z)
    shelf = box_at(x0, y0, z0, x1, ys, z1)
    return arm.union(shelf)


def make_ui_plate():
    """Hanging UI plate that carries the tactile switch and the LED, with its
    clearance holes.  Shared by the lid and by the interference report so the
    report measures the real plate, not a plain box."""
    up = LAYOUT["ui_plate"]
    plate = gbox(up["x0"], up["y0"], up["x1"] - up["x0"], up["y1"] - up["y0"],
                 up["z0"], up["z1"])
    mp = LAYOUT["mic_port"]
    plate = plate.cut(cyl(MIC_PORT_D + 1.5, 2.0, G(mp[0], mp[1]),
                          FLOOR + up["z0"] - 0.5))
    # through-holes for the tactile switch pins
    tc = LAYOUT["tact"]
    for (dx, dy) in ((1.5, 0.35), (4.5, 0.35), (1.5, 5.65), (4.5, 5.65)):
        plate = plate.cut(cyl(0.8, 2.0, G(tc[0] + dx, tc[1] + dy),
                              FLOOR + up["z0"] - 0.5))
    return plate


# ---------------------------------------------------------------------------
# Shell
# ---------------------------------------------------------------------------
def make_shell():
    a = BODY_L / 2
    body = se_loft(a, B_HALF * TAPER, 0.0, a, B_HALF, PART_Z)
    cav = rbox(CAV_L, CAV_W, CAV_H + 1.0, 4.0, (CAV_X0, CAV_Y0, FLOOR))
    shell = body.cut(cav)

    feats, cuts = [], []

    # protruding lanyard ear (+X end, inside the envelope) + 45 deg gusset
    e = EAR
    ear = rbox(EAR_L + 0.6, e["y1"] - e["y0"], PART_Z - e["z0"], 1.6,
               (BODY_L - 0.6, e["y0"], e["z0"]))
    for sy, sgn in ((e["y0"], 1), (e["y1"], -1)):
        wedge = (cq.Workplane("XY").polyline([
            (L - 2.2, sy), (L + 0.2, sy), (L + 0.2, sy + sgn * 2.2)])
            .close().extrude(PART_Z))
        ear = ear.cut(wedge.translate((0, 0, e["z0"] - 0.1)))
    feats.append(ear)
    gus = (cq.Workplane("XZ", origin=(0, W / 2, 0)).polyline([
        (BODY_L - 0.5, e["z0"]), (BODY_L + 3.6, e["z0"]),
        (BODY_L - 0.5, e["z0"] - 4.1)]).close().extrude(4.0, both=True))
    feats.append(gus)
    cuts.append(cyl(e["hole_d"], PART_Z, (BODY_L + EAR_L / 2, W / 2), e["z0"] - 0.5))

    # grip ribs, 0.4 mm proud, 10 per long wall
    for i in range(10):
        x = BODY_L * 0.18 + i * (BODY_L * 0.64 / 9)
        yedge = B_HALF * (1 - abs(x - a) ** SE_N / a ** SE_N) ** (1 / SE_N)
        for sgn in (-1, 1):
            yc = W / 2 + sgn * (yedge - 0.05)
            feats.append(box_at(x - 0.6, yc - 0.45, FLOOR + 1.6,
                                x + 0.6, yc + 0.45, PART_Z - 2.4))

    # battery retention ribs (foam tape does the rest)
    for (x, y, l, w, z0, z1) in LAYOUT["batt_ribs"]:
        feats.append(gbox(x, y, l, w, z0, z1))

    # wall ledges carrying the XIAO board 5 mm above the cell
    feats.extend(xiao_ledges())

    # shelf carrying the +X end of the INMP441 board
    feats.append(mic_ledge())

    # switch pocket wall (+X side only: the cell's +X face locates the other
    # side) and knob slot through the +Y wall
    sw = LAYOUT["switch"]
    feats.append(gbox(sw[0] + sw[2], sw[1] - 1.0, 1.0, 5.2, 0.0, sw[5] + 0.4))
    ss = LAYOUT["switch_slot"]
    gx, gy, gz = G(ss["xc"], CAV_W, ss["zc"])
    cuts.append(box_at(gx - ss["w"] / 2, gy - 0.6, gz - ss["h"] / 2,
                       gx + ss["w"] / 2, W + 0.2, gz + ss["h"] / 2))

    # USB-C slot through the -Y wall (slim overmold <= 6 mm)
    us = LAYOUT["usb_slot"]
    gx, _, gz0 = G(us["xc"], 0, us["z0"])
    cuts.append(box_at(gx - us["w"] / 2, -0.2, gz0,
                       gx + us["w"] / 2, CAV_Y0 + 0.6,
                       gz0 + (us["z1"] - us["z0"])))

    # metal-clip recess on the back (adhesive only, no through holes)
    rl, rw, rd, rcx, rcy = LAYOUT["clip_recess"]
    gx, gy, _ = G(rcx, rcy)
    cuts.append(box_at(gx - rl / 2, gy - rw / 2, -0.05,
                       gx + rl / 2, gy + rw / 2, rd))

    for f in feats:
        shell = shell.union(f)
    shell = shell.intersect(box_at(0.0, 0.0, 0.0, L, W, PART_Z))
    for c in cuts:
        shell = shell.cut(c)
    return shell


# ---------------------------------------------------------------------------
# Lid
# ---------------------------------------------------------------------------
def make_lid():
    a = BODY_L / 2
    rise = H - (PART_Z + LID_T)
    R = (B_HALF ** 2 + rise ** 2) / (2 * rise)
    dome = cq.Solid.makeCylinder(R, BODY_L + 4,
                                 cq.Vector(-2, W / 2, H - R), cq.Vector(1, 0, 0))
    lid = se_prism(a, B_HALF, PART_Z, CROWN).intersect(cq.Workplane(obj=dome))

    feats, cuts = [], []

    # raised wordmark on the crown plateau (0.35 mm relief, chamfered so it
    # still reads in a straight top view).  It is centred between the speaker
    # grille (x <= 22.7) and the button recess (x >= 40.9).
    try:
        wm = cq.Workplane("XY", origin=(32.0, W / 2, CROWN)) \
                 .text("open-pin", 3.2, H - CROWN, fontPath=FONT)
        try:
            wm = wm.edges(">Z").chamfer(0.12)
        except Exception as exc:                               # pragma: no cover
            print("wordmark chamfer skipped:", exc)
        feats.append(wm)
    except Exception as exc:                                   # pragma: no cover
        print("wordmark skipped:", exc)

    # screw clearance + counterbores, hanging bosses with insert holes
    for (bx, by) in LAYOUT["boss"]:
        gx, gy, _ = G(bx, by)
        # the clearance hole starts inside the insert pocket so that no solid
        # boss material is left between the pocket and the hole
        cuts.append(cyl(SCREW_D, H, (gx, gy), PART_Z - 0.4))
        cuts.append(cyl(CBORE_D, CBORE_T + 0.1, (gx, gy), H - CBORE_T))
        boss = cyl(BOSS_D, BOSS_H, (gx, gy), PART_Z - BOSS_H)
        boss = boss.cut(cyl(INSERT_D, INSERT_DEPTH + 0.3, (gx, gy),
                            PART_Z - BOSS_H - 0.05))
        feats.append(boss)

    # sunburst grille over the speaker
    sx, sy = LAYOUT["speaker"][0], LAYOUT["speaker"][1]
    gx, gy, _ = G(sx, sy)
    for k in range(12):
        ang = k * 30.0
        cuts.append(cq.Workplane("XY", origin=(gx, gy, PART_Z - 0.5))
                    .center(6.0 * math.cos(math.radians(ang)),
                            6.0 * math.sin(math.radians(ang)))
                    .slot2D(7.0, 1.6, ang).extrude(H - PART_Z + 1))
    cuts.append(cyl(2.4, H - PART_Z + 1, (gx, gy), PART_Z - 0.5))
    rg = LAYOUT["ring"]
    ring = cyl(rg["od"], rg["z1"] - rg["z0"], (gx, gy), FLOOR + rg["z0"])
    ring = ring.cut(cyl(rg["id"], rg["z1"] - rg["z0"] + 0.2, (gx, gy),
                        FLOOR + rg["z0"] - 0.1))
    feats.append(ring)
    feats.append(speaker_seat())

    # mic port, LED window, button recess + hole
    mp = LAYOUT["mic_port"]
    cuts.append(cyl(MIC_PORT_D, H, G(mp[0], mp[1]), PART_Z - 0.5))
    led = LAYOUT["led"]
    lx, ly, _ = G(led[0] + led[2] / 2, led[1] + led[3] / 2)
    cuts.append(cyl(LED_D + 0.4, H, (lx, ly), PART_Z - 0.5))
    cp = LAYOUT["cap"]
    cx_, cy_, _ = G(cp[0], cp[1])
    cuts.append(cyl(CAP["recess_d"], H, (cx_, cy_), CAP["recess_z"]))
    cuts.append(cyl(CAP["hole_d"], H, (cx_, cy_), PART_Z - 0.5))

    # hanging UI plate (supports the tactile switch and the LED) + posts
    up = LAYOUT["ui_plate"]
    feats.append(make_ui_plate())
    for (px, py) in up["posts"]:
        feats.append(cyl(up["post_d"], CAV_H - up["z1"], G(px, py),
                         FLOOR + up["z1"]))

    for f in feats:
        lid = lid.union(f)
    for c in cuts:
        lid = lid.cut(c)
    return lid


# ---------------------------------------------------------------------------
# Cap / light pipe / clip
# ---------------------------------------------------------------------------
def make_cap():
    c = CAP
    stem_top = FLOOR + LAYOUT["tact"][5]          # tactile plunger top (global)
    body_top = stem_top - TACT_PLUNGER_H          # tactile body top
    bottom = body_top + 0.1                       # cap clears the switch body
    cap = cyl(c["barb_d"], c["barb_t"], (0, 0), 0)
    cap = cap.edges(">Z").chamfer(0.2)
    pl = c["recess_z"] - (bottom + c["barb_t"])
    cap = cap.union(cyl(c["plunger_d"], pl, (0, 0), c["barb_t"]))
    fz = c["barb_t"] + pl
    cap = cap.union(cyl(c["flange_d"], c["flange_t"], (0, 0), fz))
    rr, rise = c["flange_d"] / 2, c["dome_rise"]
    R = (rr * rr + rise * rise) / (2 * rise)
    dome = cq.Solid.makeCylinder(R, c["flange_d"] + 2,
                                 cq.Vector(-rr - 1, 0, fz + c["flange_t"] + rise - R),
                                 cq.Vector(1, 0, 0))
    cap = cap.union(cq.Workplane(obj=dome).intersect(
        cyl(c["flange_d"], rise + 0.1, (0, 0), fz + c["flange_t"])))
    cap = cap.cut(cyl(c["bore_d"], c["bore_depth"] + 0.05, (0, 0), 0))
    return cap


def make_lightpipe():
    """Printed light-pipe plug: ⌀3.3 body fills the ⌀3.4 lid window from just
    above the LED dome up to the crown plateau, ⌀4.0 flange seats under the lid.
    Local z 0 is the bottom of the body; the flange sits at PIPE_FLANGE_Z."""
    body = CROWN - PIPE_Z0
    return (cyl(LED_D + 0.3, body, (0, 0), 0)
            .union(cyl(LED_D + 1.0, 0.4, (0, 0), PIPE_FLANGE_Z)))


def make_clip():
    t, gap = 1.2, 2.7
    top = t + gap + 3.0
    pts = [(0, 0), (26, 0), (26, top), (3, top), (3, t + gap),
           (4.5, t + gap), (4.5, top - 1.5), (24.5, top - 1.5),
           (24.5, t), (0, t)]
    return cq.Workplane("XY").polyline(pts).close().extrude(14.0)


# ---------------------------------------------------------------------------
# Export / verification
# ---------------------------------------------------------------------------
def export(shape, stem, outdir):
    stl = os.path.join(outdir, stem + ".stl")
    step = os.path.join(outdir, stem + ".step")
    cq.exporters.export(shape, stl, exportType="STL", tolerance=0.03,
                        angularTolerance=0.08)
    cq.exporters.export(shape, step, exportType="STEP")
    return stl, step


def stl_report(path):
    data = open(path, "rb").read()
    n = struct.unpack("<I", data[80:84])[0]
    if len(data) != 84 + 50 * n:
        return {"ok": False, "error": "not binary STL"}
    edges, vol = {}, 0.0
    lo, hi = [1e9] * 3, [-1e9] * 3
    for i in range(n):
        r = struct.unpack("<12fH", data[84 + 50 * i:84 + 50 * (i + 1)])
        v = [tuple(round(c, 4) for c in r[3 + 3 * k:6 + 3 * k]) for k in range(3)]
        for p, q in ((v[0], v[1]), (v[1], v[2]), (v[2], v[0])):
            k = (p, q) if p <= q else (q, p)
            edges[k] = edges.get(k, 0) + 1
        (x1, y1, z1), (x2, y2, z2), (x3, y3, z3) = v
        vol += (x1 * (y2 * z3 - y3 * z2) - x2 * (y1 * z3 - y3 * z1)
                + x3 * (y1 * z2 - y2 * z1)) / 6
        for p in v:
            for k in range(3):
                lo[k] = min(lo[k], p[k])
                hi[k] = max(hi[k], p[k])
    bad = sum(1 for c in edges.values() if c != 2)
    return {"ok": bad == 0 and vol > 0, "triangles": n,
            "non_manifold_edges": bad, "volume_mm3": round(vol, 1),
            "bbox_mm": [round(hi[k] - lo[k], 3) for k in range(3)],
            "bbox_min": [round(x, 3) for x in lo]}


def build(outdir):
    parts = {"shell": make_shell(), "lid": make_lid(), "cap": make_cap(),
             "clip": make_clip(), "lightpipe": make_lightpipe()}
    for nm, s in parts.items():
        if not s.val().isValid():
            raise RuntimeError(f"{nm}: invalid BRep")
    case = parts["shell"].union(parts["lid"])
    if not case.val().isValid():
        raise RuntimeError("case: invalid fused BRep")
    parts["case"] = case
    files = {}
    for nm, s in parts.items():
        files[nm] = export(s, f"openpin_{nm}_v2", outdir)
    return parts, files


def verify(outdir):
    rep, ok = {}, True
    for nm in ("case", "shell", "lid", "cap", "clip", "lightpipe"):
        rep[nm] = stl_report(os.path.join(outdir, f"openpin_{nm}_v2.stl"))
        ok &= rep[nm]["ok"]
    tgt = (L, W, H)
    rep["case"]["dims_target"] = list(tgt)
    rep["case"]["dims_ok"] = all(abs(rep["case"]["bbox_mm"][i] - tgt[i]) <= 0.15
                                 for i in range(3))
    ok &= rep["case"]["dims_ok"]
    s = cq.importers.importStep(os.path.join(outdir, "openpin_case_v2.step"))
    bb = s.val().BoundingBox()
    rep["step_roundtrip"] = {"ok": bool(s.val().isValid()),
                             "bbox_mm": [round(bb.xlen, 3), round(bb.ylen, 3),
                                         round(bb.zlen, 3)]}
    ok &= rep["step_roundtrip"]["ok"]
    return rep, ok


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--outdir", default=os.path.dirname(os.path.abspath(__file__)))
    ap.add_argument("--report", default=None)
    args = ap.parse_args()
    os.makedirs(args.outdir, exist_ok=True)
    _, files = build(args.outdir)
    rep, ok = verify(args.outdir)
    for k, r in rep.items():
        print(f"  [{'OK ' if r.get('ok') else 'FAIL'}] {k}: "
              f"tris={r.get('triangles')} bad={r.get('non_manifold_edges')} "
              f"vol={r.get('volume_mm3')} bbox={r.get('bbox_mm')} "
              f"{'dims_ok=' + str(r['dims_ok']) if 'dims_ok' in r else ''}")
    if args.report:
        json.dump(rep, open(args.report, "w"), indent=2)
    print("RESULT:", "PASS" if ok else "FAIL")
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
