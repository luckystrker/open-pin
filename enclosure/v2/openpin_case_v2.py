#!/usr/bin/env python3
"""
open-pin enclosure v2 — creative redesign ("river pebble").

Stage: ad-hoc redesign. Contract unchanged: docs/spec.md §9 + docs/hardware.md.
v1 files are NOT touched; everything lives in enclosure/v2/.

Form language (v2 vs v1 slab):
  * superellipse plan (n=8) — soft river-stone silhouette, no sharp corners
  * tapered walls (~7 deg draft, lofted) — pebble undercut look, FDM-safe
  * softly domed lid with a truncated crown plateau carrying a RAISED
    'open-pin' wordmark (two-tone: accent lid filament)
  * chamfered parting line + reveal groove between shell and lid
  * sculpted sunburst speaker grille (12 radial slots + center dot, >=1.2 mm)
  * INTEGRATED PROTRUDING lanyard loop (sculpted end tab, cord hole ⌀3/2.8,
    gusseted) — replaces v1's flush cord tube; stays inside the envelope
  * domed tactile button cap in accent filament, seated in a lid recess ring
  * LED dot window with countersink + optional printed light-pipe plug
  * 0.4 mm grip ribs on the long side walls
  * metal-clip recess kept (durable default) + sculpted PETG spring clip

Envelopes (acceptance ±0.15): A 85x40x22, B 55x32x16 — FIXED; wall grows inward.
FDM: 0.4 nozzle / 0.2 layers, shell opening-up, lid inner-face-up (shelves hang
on posts, bridges <= ~17 mm), cap barb-down, clip profile-down. Minimal supports.

Usage:
    python openpin_case_v2.py                    # A+B, all parts, verify
    python openpin_case_v2.py --variant b --wall 2.4 --outdir _chk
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
DEF = {
    "a": dict(
        outer=(85.0, 40.0, 22.0), body_l=78.0, wall=1.6, lid_t=1.2,
        floor=1.6, cav_h=17.3, cav_r=4.0, se_n=8.0, taper=0.94,
        b_half=19.6,                      # outer half-width (ribs +0.4 -> 20)
        dome_crown=21.6,                  # truncated crown z (wordmark base)
        loop=dict(x0=78.0, x1=85.0, y0=13.0, y1=27.0, z0=13.5, hole_d=3.0, hx=81.5),
        # cavity-local layout (origin = inner floor corner)
        devkit=(2.4, 5.65, 69.0, 25.5), devkit_z=7.2,
        battery=(6.5, 3.4, 40.0, 30.0, 6.0),
        tp4056=(47.0, 2.5, 27.0, 17.0), tp_pad=1.5,
        usb_cut=(12.0, 7.0, 1.2), usb_y=11.0,
        tps63020=(47.0, 20.0, 21.0, 16.0),
        shelf_x=(24.0, 54.0), shelf_z=(12.3, 13.3),
        amp=(26.0, 13.0), mic=(40.0, 0.0), mic_port=(47.0, 5.0),
        button=(48.0, 23.0), led=(48.0, 14.0),
        spk=(63.0, 18.4), spk_t=4.0,
        plat_x=(52.0, 73.3), plat_y=(4.0, 32.8), plat_z=(12.3, 13.5),
        switch_x=(18.0, 26.7), switch_z=(2.0, 6.5),
        bosses=[(8.0, 2.9), (8.0, 33.9), (68.0, 2.9), (68.0, 33.9)],
        boss_d=5.0, boss_z0=11.3,         # hanging from lid inner face
        clip_recess=(26.0, 14.0, 0.5), clip_center=(39.0, 20.0),
        cap=dict(flange_d=11.6, flange_t=0.8, dome_rise=0.6, recess_d=13.6,
                 recess_z=20.6, plunger_d=7.6, barb_d=8.6, barb_t=0.5,
                 bore_d=4.2, bore_depth=1.8),
    ),
    "b": dict(
        outer=(55.0, 32.0, 16.0), body_l=48.0, wall=1.4, lid_t=1.2,
        floor=1.0, cav_h=12.5, cav_r=3.0, se_n=8.0, taper=0.94,
        b_half=15.6,
        dome_crown=15.7,
        loop=dict(x0=48.0, x1=55.0, y0=9.0, y1=23.0, z0=8.5, hole_d=2.8, hx=51.5),
        devkit=(3.0, 4.5, 21.0, 17.5), devkit_z=8.1,   # XIAO
        battery=(4.0, 1.7, 35.0, 25.0, 5.0),
        tp4056=None, tp_pad=0.0, usb_cut=(12.0, 4.4, 8.1), usb_y=13.25,
        tps63020=None,
        deck_z=5.1, deck_t=2.6,
        amp=(6.0, 3.0), mic=(26.0, 3.0), mic_port=(33.0, 5.0),
        shelf_x=(27.0, 45.2), shelf_z=(7.7, 8.5),
        spk=(36.0, 14.2), spk_t=4.0,
        button_ped=(42.0, 24.0), led_ped=(42.0, 17.0), ped_z=7.5,
        switch_y=(6.0, 14.7), switch_z=(2.0, 6.5),
        bosses=[(3.0, 3.0), (3.0, 25.4), (42.0, 3.0), (42.0, 25.4)],
        boss_d=4.5, boss_z0=8.0,
        clip_recess=(26.0, 14.0, 0.4), clip_center=(24.0, 16.0),
        cap=dict(flange_d=11.0, flange_t=0.8, dome_rise=0.5, recess_d=13.0,
                 recess_z=14.7, plunger_d=7.6, barb_d=8.6, barb_t=0.5,
                 bore_d=4.2, bore_depth=1.8),
    ),
}
INSERT_D, INSERT_DEPTH = 3.3, 4.0
SCREW_D, CBORE_D, CBORE_T = 2.2, 4.2, 0.8
MIC_PORT_D, LED_D, GRILLE_D = 1.5, 3.0, 20.0
CAP_HOLE_D = 8.0
FONT = r"C:\Windows\Fonts\arialbd.ttf"


def params(v, wall=None, tol=0.2):
    p = json.loads(json.dumps(DEF[v]))
    p["variant"], p["tol"] = v, tol
    if wall is not None:
        p["wall"] = wall
    L, W, H = p["outer"]
    p["cav"] = (p["body_l"] - 2 * p["wall"], W - 2 * p["wall"] - 0.8, p["cav_h"])
    # cavity width excludes the 0.4 grip-rib relief per side
    p["cav_w"] = W - 2 * p["wall"] - 0.8
    p["cx"] = p["body_l"] / 2.0
    p["cy"] = W / 2.0
    return p


def g(p, x, y, z=0.0):
    return (x + p["wall"], y + p["wall"] + 0.4, z + p["floor"])


def se_points(a, b, n, cx, cy, scale=1.0, np_=160):
    pts = []
    for i in range(np_):
        t = 2 * math.pi * i / np_
        ct, st = math.cos(t), math.sin(t)
        pts.append((cx + a * scale * math.copysign(abs(ct) ** (2.0 / n), ct),
                    cy + b * scale * math.copysign(abs(st) ** (2.0 / n), st)))
    return pts


def se_loft(a, b, n, cx, cy, z0, h, s0, s1):
    wp = cq.Workplane("XY", origin=(0, 0, z0)).spline(se_points(a, b, n, cx, cy, s0),
                                                     periodic=True)
    wp = wp.workplane(offset=h).spline(se_points(a, b, n, cx, cy, s1), periodic=True)
    return wp.loft()


def rbox(l, w, h, r, pos):
    b = cq.Workplane("XY").box(l, w, h, centered=(False, False, False))
    if r > 0.05:
        b = b.edges("|Z").fillet(r)
    return b.translate(pos)


def box_at(x0, y0, z0, x1, y1, z1):
    return cq.Workplane("XY").box(x1 - x0, y1 - y0, z1 - z0,
                                  centered=(False, False, False)).translate((x0, y0, z0))


def cyl(d, h, c, z0=0.0):
    return cq.Workplane("XY", origin=(c[0], c[1], z0)).circle(d / 2).extrude(h)


# ---------------------------------------------------------------------------
# Shell
# ---------------------------------------------------------------------------
def make_shell(p):
    L, W, H = p["outer"]
    w, fl, ch = p["wall"], p["floor"], p["cav_h"]
    cl, cw = p["cav"][0], p["cav_w"]
    cx, cy = p["cx"], p["cy"]
    part_z = fl + ch                                  # parting line

    shell = se_loft(p["body_l"] / 2, p["b_half"], p["se_n"], cx, cy,
                    0, part_z, p["taper"], 1.0)
    cavity = rbox(cl, cw, ch + 1, p["cav_r"], g(p, 0, 0, 0))
    shell = shell.cut(cavity)

    feats, cuts = [], []

    # --- protruding sculpted lanyard loop (within envelope) ------------------
    lp = p["loop"]
    tab = rbox(lp["x1"] - lp["x0"], lp["y1"] - lp["y0"], part_z - lp["z0"], 2.5,
               (lp["x0"], lp["y0"], lp["z0"]))
    # taper the tab plan toward the tip (sculpted): cut two corner wedges
    wedge = 1.6
    for sy in (lp["y0"], lp["y1"] - wedge):
        cut = cq.Workplane("XY").polyline([
            (lp["x1"] - 3.0, sy), (lp["x1"] + 0.1, sy),
            (lp["x1"] + 0.1, sy + wedge)]).close().extrude(part_z)
        tab = tab.cut(cut.translate((0, 0, lp["z0"] - 0.1)))
    feats.append(tab)
    # 45-deg gusset under the tab (printable, strength)
    gx = lp["x0"]
    gus = cq.Workplane("XZ", origin=(0, cy, 0)).polyline([
        (gx - 4.0, lp["z0"]), (gx + 0.1, lp["z0"]), (gx + 0.1, lp["z0"] - 4.0)
    ]).close().extrude(7.0, both=True)
    feats.append(gus)
    cuts.append(cyl(lp["hole_d"], part_z + 1, (lp["hx"], cy), lp["z0"] - 0.5))

    # --- grip ribs (0.4 proud, within the 40/32 envelope) --------------------
    a = p["body_l"] / 2
    for i in range(10):
        x = p["body_l"] * 0.2 + i * (p["body_l"] * 0.6 / 9)
        yedge = p["b_half"] * (1 - abs(x - cx) ** p["se_n"] / a ** p["se_n"]) ** (1 / p["se_n"])
        for sgn in (-1, 1):
            yc = cy + sgn * (yedge - 0.2)
            feats.append(box_at(x - 0.5, yc - 0.4, fl + 2.0, x + 0.5, yc + 0.4, part_z - 3.0))

    # --- battery pocket ribs + retention (foam tape, doc) --------------------
    bx, by, bl, bw, bt = p["battery"]
    px0, py0 = bx - p["tol"], by - p["tol"]
    px1, py1 = bx + bl + p["tol"], by + bw + p["tol"]
    rib = box_at(px0 - 1.2, py0 - 1.2, 0, px1 + 1.2, py1 + 1.2, 2.6)
    rib = rib.cut(box_at(px0, py0, -0.1, px1, py1, 2.8))
    feats.append(rib.translate(g(p, 0, 0, 0)))

    if p["variant"] == "a":
        _shell_a(p, feats, cuts)
    else:
        _shell_b(p, feats, cuts)

    for f in feats:
        shell = shell.union(f)
    shell = shell.intersect(se_loft(a, p["b_half"], p["se_n"], cx, cy, 0, H, 1.0, 1.0)
                            .union(box_at(lp["x0"], lp["y0"], lp["z0"], lp["x1"], lp["y1"], part_z)))
    for p_ in []:
        pass
    # clip recess on back (adhesive metal clip; no through-holes)
    rl, rw, rd = p["clip_recess"]
    rcx, rcy = p["clip_center"]
    shell = shell.cut(box_at(rcx - rl / 2, rcy - rw / 2, -0.05, rcx + rl / 2, rcy + rw / 2, rd))
    for c in cuts:
        shell = shell.cut(c)
    # chamfered parting line (reveal) — best effort on spline rim
    try:
        shell = shell.edges(">Z").chamfer(0.35)
    except Exception:
        pass
    return shell


def _shell_a(p, feats, cuts):
    w, fl, tol = p["wall"], p["floor"], p["tol"]
    cl, cw, ch = p["cav"][0], p["cav_w"], p["cav_h"]
    dx, dy, dl, dw = p["devkit"]
    dz = p["devkit_z"]
    # DevKit front rail + rear posts (foam 0.5 on top)
    rail_h = dz - 0.5
    feats.append(box_at(dx, dy - 2.2, 0, dx + dl, dy, rail_h).translate(g(p, 0, 0, 0)))
    for px, py in [(dx + 1.0, dy + dw - 2.0), (dx + dl - 3.0, dy + dw - 2.0)]:
        feats.append(cyl(4.0, rail_h, g(p, px, py), fl))
    # TP4056 pedestal + USB cutout (+X wall)
    tx, ty, tl, tw = p["tp4056"]
    feats.append(box_at(tx, ty, 0, tx + tl, ty + tw, p["tp_pad"]).translate(g(p, 0, 0, 0)))
    uw, uh, uz = p["usb_cut"]
    gx0 = w + cl - 0.1
    cuts.append(box_at(gx0, w + 0.4 + p["usb_y"] - uw / 2, fl + uz,
                       gx0 + w + 0.2, w + 0.4 + p["usb_y"] + uw / 2, fl + uz + uh))
    # TPS retention ribs
    sx, sy, sl, sw = p["tps63020"]
    feats.append(box_at(sx - 1.2, sy - 1.2, 0, sx + 0.4, sy + sw, 3.0).translate(g(p, 0, 0, 0)))
    feats.append(box_at(sx, sy - 1.2, 0, sx + sl, sy, 3.0).translate(g(p, 0, 0, 0)))
    # switch pocket + slot (Y0 wall)
    sx0, sx1 = p["switch_x"]
    sz0, sz1 = p["switch_z"]
    feats.append(box_at(sx0 - 1.0, 0, 0, sx0, 5.0, sz1 + 0.5).translate(g(p, 0, 0, 0)))
    feats.append(box_at(sx1, 0, 0, sx1 + 1.0, 5.0, sz1 + 0.5).translate(g(p, 0, 0, 0)))
    scx, scz = (sx0 + sx1) / 2, (sz0 + sz1) / 2
    cuts.append(box_at(w + scx - 2.7, -0.1, fl + scz - 1.45,
                       w + scx + 2.7, w + 0.5, fl + scz + 1.45))


def _shell_b(p, feats, cuts):
    w, fl, tol = p["wall"], p["floor"], p["tol"]
    cl, cw, ch = p["cav"][0], p["cav_w"], p["cav_h"]
    # XIAO USB notch (-X wall, open top + lid notch)
    uw, uh, uz = p["usb_cut"]
    cuts.append(box_at(-0.1, w + 0.4 + p["usb_y"] - uw / 2, fl + uz,
                       w + 0.1, w + 0.4 + p["usb_y"] + uw / 2, fl + ch + 0.1))
    # button + LED pedestals (hollow)
    bx, by = p["button_ped"]
    bz = p["ped_z"]
    ped = box_at(bx - 3, by - 3, 0, bx + 3, by + 3, bz)
    ped = ped.cut(cyl(3.5, bz + 0.2, (bx, by), -0.1))
    feats.append(ped.translate(g(p, 0, 0, 0)))
    ex, ey = p["led_ped"]
    ped2 = cyl(4.5, bz, g(p, ex, ey), fl).cut(cyl(1.6, bz + 0.2, g(p, ex, ey), fl - 0.1))
    feats.append(ped2)
    # switch pocket + slot (+X wall)
    sy0, sy1 = p["switch_y"]
    sz0, sz1 = p["switch_z"]
    feats.append(box_at(cl - 5, sy0 - 1, 0, cl, sy0, sz1 + 0.5).translate(g(p, 0, 0, 0)))
    feats.append(box_at(cl - 5, sy1, 0, cl, sy1 + 1, sz1 + 0.5).translate(g(p, 0, 0, 0)))
    scy, scz = (sy0 + sy1) / 2, (sz0 + sz1) / 2
    cuts.append(box_at(w + cl - 0.1, w + 0.4 + scy - 2.7, fl + scz - 1.45,
                       w + cl + w + 0.1, w + 0.4 + scy + 2.7, fl + scz + 1.45))


# ---------------------------------------------------------------------------
# Lid (domed crown + wordmark + sunburst grille + hanging shelves/bosses)
# ---------------------------------------------------------------------------
def make_lid(p):
    L, W, H = p["outer"]
    w, fl, ch, lt = p["wall"], p["floor"], p["cav_h"], p["lid_t"]
    cx, cy = p["cx"], p["cy"]
    z0 = fl + ch                                   # lid inner face
    a, b = p["body_l"] / 2, p["b_half"]
    rise = H - (z0 + lt)                           # dome edge->crown height
    R = (b * b + rise * rise) / (2 * rise)
    dome = cq.Solid.makeCylinder(R, p["body_l"] + 2,
                                 cq.Vector(-1, cy, H - R), cq.Vector(1, 0, 0))
    plate = se_loft(a, b, p["se_n"], cx, cy, z0, lt, 1.0, 1.0)
    lid = plate.union(cq.Workplane(obj=dome))
    lid = lid.intersect(box_at(-1, -1, z0 - 0.1, L + 1, W + 1, p["dome_crown"]))
    try:
        lid = lid.edges("<Z").chamfer(0.3)           # reveal counterpart
    except Exception:
        pass

    feats, cuts = [], []
    # raised wordmark on the crown plateau
    try:
        txt = (cq.Workplane("XY", origin=(cx, cy, p["dome_crown"]))
               .text("open-pin", 4.6, H - p["dome_crown"], fontPath=FONT))
        feats.append(txt)
    except Exception:
        pass

    # screw counterbores + clearance (bosses hang below)
    for (bx, by) in p["bosses"]:
        gx, gy, _ = g(p, bx, by)
        cuts.append(cyl(SCREW_D, H, (gx, gy), z0 - 0.1))
        cuts.append(cyl(CBORE_D, CBORE_T + 0.05, (gx, gy), H - CBORE_T))

    # sunburst grille over the speaker
    sx, sy = p["spk"]
    gsx, gsy, _ = g(p, sx, sy)
    for k in range(12):
        ang = k * 30.0
        slot = (cq.Workplane("XY", origin=(gsx, gsy, z0 - 0.5))
                .center(6.0 * math.cos(math.radians(ang)), 6.0 * math.sin(math.radians(ang)))
                .slot2D(7.0, 1.6, ang).extrude(lt + rise + 1))
        cuts.append(slot)
    cuts.append(cyl(2.4, lt + rise + 1, (gsx, gsy), z0 - 0.5))
    # speaker locating ring (inner face)
    ring = cyl(GRILLE_D + 2.0, 0.5, (gsx, gsy), z0 - 0.5)
    ring = ring.cut(cyl(GRILLE_D + 0.8, 0.7, (gsx, gsy), z0 - 0.6))
    feats.append(ring)

    # mic port, LED dot window (countersunk), button recess + hole
    mp = p["mic_port"]
    cuts.append(cyl(MIC_PORT_D, H, g(p, *mp), z0 - 0.5))
    lx, ly = p["led"] if p["variant"] == "a" else p["led_ped"]
    gl = g(p, lx, ly)
    cuts.append(cyl(LED_D + 2 * p["tol"], H, gl, z0 - 0.5))
    cuts.append(cq.Workplane("XY", origin=(gl[0], gl[1], H - 0.01))
                .circle(LED_D / 2 + p["tol"]).workplane(offset=-0.5)
                .circle(LED_D / 2 + p["tol"] + 0.9).loft())
    btn = p["button"] if p["variant"] == "a" else p["button_ped"]
    gb = g(p, *btn)
    cp = p["cap"]
    cuts.append(cyl(cp["recess_d"], H, gb, cp["recess_z"]))
    cuts.append(cyl(CAP_HOLE_D + 2 * p["tol"], H, gb, z0 - 0.5))

    # hanging bosses (lid-side, above modules)
    for (bx, by) in p["bosses"]:
        gb2 = g(p, bx, by)
        boss = cyl(p["boss_d"], z0 - p["boss_z0"], gb2, p["boss_z0"])
        boss = boss.cut(cyl(INSERT_D, INSERT_DEPTH + 0.1, gb2, p["boss_z0"] - 0.05))
        feats.append(boss)

    # hanging shelf / platform
    if p["variant"] == "a":
        sx0, sx1 = p["shelf_x"]
        sz0, sz1 = p["shelf_z"]
        posts = [(x, y) for x in (27.0, 39.0, 51.0) for y in (2.5, 18.0, 33.5)]
        feats.append(_shelf(p, sx0, sx1, 0, p["cav_w"], sz0, sz1, posts))
        px0, px1 = p["plat_x"]
        py0, py1 = p["plat_y"]
        pz0, pz1 = p["plat_z"]
        pposts = [(55.0, 6.0), (70.0, 26.0), (72.0, 12.0)]
        plat = _shelf(p, px0, px1, py0, py1, pz0, pz1, pposts)
        for (bx, by) in p["bosses"]:
            if px0 - 3 < bx < px1 + 3 and py0 - 3 < by < py1 + 3:
                plat = plat.cut(cyl(p["boss_d"] + 0.6, pz1 - pz0 + 0.2, g(p, bx, by), pz0 - 0.1))
        feats.append(plat)
        # wire notches at shelf rear edge
        for nx in (28.0, 44.0):
            cuts.append(box_at(*g(p, nx, p["cav_w"] - 2, sz0 - 0.1),
                               *g(p, nx + 6, p["cav_w"] + 0.1, sz1 + 0.1)))
    else:
        sx0, sx1 = p["shelf_x"]
        sz0, sz1 = p["shelf_z"]
        posts = [(30.0, 2.5), (42.0, 2.5), (30.0, 14.0), (43.0, 12.0),
                 (30.0, 25.5), (43.0, 25.5)]
        shelf = _shelf(p, sx0, sx1, 0, p["cav_w"], sz0, sz1, posts)
        shelf = shelf.cut(cyl(MIC_PORT_D + 0.4, sz1 - sz0 + 0.2, g(p, *mp), sz0 - 0.1))
        for (bx, by) in p["bosses"]:
            if sx0 - 3 < bx < sx1 + 3:
                shelf = shelf.cut(cyl(p["boss_d"] + 0.6, sz1 - sz0 + 0.2, g(p, bx, by), sz0 - 0.1))
        feats.append(shelf)
        # lid USB edge notch
        uw = p["usb_cut"][0]
        cuts.append(box_at(-0.1, w + 0.4 + p["usb_y"] - uw / 2, z0 - 0.1,
                           w + 0.1, w + 0.4 + p["usb_y"] + uw / 2, H + 0.1))

    for f in feats:
        lid = lid.union(f)
    for c in cuts:
        lid = lid.cut(c)
    return lid


def _shelf(p, x0, x1, y0, y1, z0, z1, posts):
    ch = p["cav_h"]
    plate = box_at(x0, y0, z0, x1, y1, z1)
    solid = plate
    for (px, py) in posts:
        solid = solid.union(cyl(4.0, ch - z1, (px, py), z1))
    return solid.translate(g(p, 0, 0, 0))


# ---------------------------------------------------------------------------
# Cap (domed, accent; print barb-down) + light pipe + clip
# ---------------------------------------------------------------------------
def make_cap(p):
    cp = p["cap"]
    H = p["outer"][2]
    fl, ch = p["floor"], p["cav_h"]
    if p["variant"] == "a":
        stem_top = fl + p["shelf_z"][1] + 5.0
    else:
        stem_top = fl + p["ped_z"] + 5.0
    bore_ceiling = stem_top + 0.2
    barb_bottom = bore_ceiling - cp["bore_depth"]
    total = H - barb_bottom
    # print orientation: barb on bed (z=0), dome up
    cap = cyl(cp["barb_d"], cp["barb_t"], (0, 0), 0)
    cap = cap.edges(">Z").chamfer(0.25)
    pl_len = (cp["recess_z"] - (barb_bottom + cp["barb_t"]))
    cap = cap.union(cyl(cp["plunger_d"], pl_len, (0, 0), cp["barb_t"]))
    fz = cp["barb_t"] + pl_len
    cap = cap.union(cyl(cp["flange_d"], cp["flange_t"], (0, 0), fz))
    # dome on flange top
    rise = cp["dome_rise"]
    rr = cp["flange_d"] / 2
    R = (rr * rr + rise * rise) / (2 * rise)
    dome = cq.Solid.makeCylinder(R, cp["flange_d"] + 2,
                                 cq.Vector(-rr - 1, 0, fz + cp["flange_t"] + rise - R),
                                 cq.Vector(1, 0, 0))
    dome_wp = cq.Workplane(obj=dome).intersect(
        cyl(cp["flange_d"], rise + 0.1, (0, 0), fz + cp["flange_t"]))
    cap = cap.union(dome_wp)
    cap = cap.cut(cyl(cp["bore_d"], cp["bore_depth"] + 0.05, (0, 0),
                      total - cp["bore_depth"]))
    return cap


def make_lightpipe(p):
    return (cyl(LED_D + 2 * p["tol"] - 0.1, 2.2, (0, 0), 0)
            .union(cyl(LED_D + 2.4, 0.5, (0, 0), 2.2)))


def make_clip(p):
    t, gap = 1.2, 2.7
    top = t + gap + 3.0
    pts = [(0, 0), (26, 0), (26, top), (3, top), (3, t + gap),
           (4.5, t + gap), (4.5, top - 1.5), (24.5, top - 1.5),
           (24.5, t), (0, t)]
    return cq.Workplane("XY").polyline(pts).close().extrude(14.0)


# ---------------------------------------------------------------------------
# Export + verification
# ---------------------------------------------------------------------------
def export(shape, stem, outdir):
    stl = os.path.join(outdir, stem + ".stl")
    step = os.path.join(outdir, stem + ".step")
    cq.exporters.export(shape, stl, exportType="STL", tolerance=0.05, angularTolerance=0.1)
    cq.exporters.export(shape, step, exportType="STEP")
    return stl, step


def stl_report(path):
    data = open(path, "rb").read()
    n = struct.unpack("<I", data[80:84])[0]
    if len(data) != 84 + 50 * n:
        return {"ok": False, "error": "not binary STL"}
    edges, vol = {}, 0.0
    mins, maxs = [1e9] * 3, [-1e9] * 3
    for i in range(n):
        rec = struct.unpack("<12fH", data[84 + 50 * i:84 + 50 * (i + 1)])
        v = [tuple(round(c, 4) for c in rec[3 + 3 * k:6 + 3 * k]) for k in range(3)]
        for a, b in ((v[0], v[1]), (v[1], v[2]), (v[2], v[0])):
            k = (a, b) if a <= b else (b, a)
            edges[k] = edges.get(k, 0) + 1
        (x1, y1, z1), (x2, y2, z2), (x3, y3, z3) = v
        vol += (x1 * (y2 * z3 - y3 * z2) - x2 * (y1 * z3 - y3 * z1)
                + x3 * (y1 * z2 - y2 * z1)) / 6
        for vv in v:
            for k in range(3):
                mins[k] = min(mins[k], vv[k])
                maxs[k] = max(maxs[k], vv[k])
    bad = sum(1 for c in edges.values() if c != 2)
    return {"ok": bad == 0 and vol > 0, "triangles": n, "non_manifold_edges": bad,
            "volume_mm3": round(vol, 1),
            "bbox_mm": [round(maxs[k] - mins[k], 3) for k in range(3)]}


def build(v, wall, tol, outdir):
    p = params(v, wall, tol)
    shell, lid = make_shell(p), make_lid(p)
    cap, clip, pipe = make_cap(p), make_clip(p), make_lightpipe(p)
    for nm, s in (("shell", shell), ("lid", lid), ("cap", cap), ("clip", clip), ("pipe", pipe)):
        if not s.val().isValid():
            raise RuntimeError(f"{v}/{nm}: invalid BRep")
    case = shell.union(lid)
    if not case.val().isValid():
        raise RuntimeError(f"{v}/case: invalid fused BRep")
    files = {}
    for nm, s in (("case", case), ("shell", shell), ("lid", lid),
                  ("cap", cap), ("clip", clip), ("lightpipe", pipe)):
        files[nm] = export(s, f"openpin_{nm}_{v}", outdir)
    return p, files


def verify(p, outdir, rep):
    v = p["variant"]
    tgt = p["outer"]
    r = stl_report(os.path.join(outdir, f"openpin_case_{v}.stl"))
    r["dims_target"] = list(tgt)
    r["dims_ok"] = all(abs(r["bbox_mm"][i] - tgt[i]) <= 0.15 for i in range(3))
    rep[f"case_{v}"] = r
    for nm in ("shell", "lid", "cap", "clip", "lightpipe"):
        rep[f"{nm}_{v}"] = stl_report(os.path.join(outdir, f"openpin_{nm}_{v}.stl"))
    # STEP round-trip
    s = cq.importers.importStep(os.path.join(outdir, f"openpin_case_{v}.step"))
    bb = s.val().BoundingBox()
    rep[f"step_roundtrip_{v}"] = {
        "ok": s.val().isValid(),
        "bbox_mm": [round(bb.xlen, 3), round(bb.ylen, 3), round(bb.zlen, 3)]}
    return r["dims_ok"] and all(rep[k]["ok"] for k in rep if k.endswith(f"_{v}"))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--variant", choices=["a", "b", "all"], default="all")
    ap.add_argument("--wall", type=float, default=None)
    ap.add_argument("--tol", type=float, default=0.2)
    ap.add_argument("--outdir", default=os.path.dirname(os.path.abspath(__file__)))
    ap.add_argument("--report", default=None)
    args = ap.parse_args()
    os.makedirs(args.outdir, exist_ok=True)
    vs = ["a", "b"] if args.variant == "all" else [args.variant]
    rep, ok_all = {}, True
    for v in vs:
        p, files = build(v, args.wall, args.tol, args.outdir)
        ok = verify(p, args.outdir, rep)
        ok_all &= ok
        print(f"[{v}] wall={p['wall']} cavity={tuple(round(x,2) for x in p['cav'])}")
        for nm, (stl, step) in files.items():
            print(f"  {nm:9s} -> {os.path.basename(stl)} / {os.path.basename(step)}")
    print("\nVERIFICATION")
    for k, r in rep.items():
        extra = f" dims={r.get('bbox_mm')} target={r.get('dims_target')} dims_ok={r.get('dims_ok')}" if "dims_ok" in r else ""
        print(f"  [{'OK ' if r.get('ok') else 'FAIL'}] {k}: tris={r.get('triangles')} bad_edges={r.get('non_manifold_edges')} vol={r.get('volume_mm3')}{extra}")
    if args.report:
        json.dump(rep, open(args.report, "w"), indent=2)
    print("\nRESULT:", "PASS" if ok_all else "FAIL")
    sys.exit(0 if ok_all else 1)


if __name__ == "__main__":
    main()