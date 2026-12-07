#!/usr/bin/env python3
"""
open-pin enclosure v2 — real-geometry module models.

Every module is built as real geometry, not a bounding box: board outlines with
pads and holes, the USB-C shell, the MEMS can with its acoustic port, the
speaker basket / cone / surround / magnet, the pouch cell with its protection
strip and leads, the switch actuator, the tactile plunger, the LED dome and
flange, the knurled insert, the mated JST-PH pair.

Source of every model
---------------------
All models are **parametric CadQuery geometry dimensioned from the datasheet
drawing** recorded in docs/module-dimensions.md.  No vendor STEP model is
shipped: the one manufacturer 3D model that could be fetched for the XIAO
(17.8 x 22.48 x 4.46 mm, 37 bodies) carries no licence file in its archive, so
it was used only to cross-check the envelope and is not redistributed here.
Dimensions that the module table does not pin down are marked ASSUMED in the
SOURCES table below and in INTERFERENCE.md.

Conventions
-----------
Box-like modules are built in a module-local frame whose origin is the minimum
x / y / z corner of the module, +x = length, +y = width, +z = up.  Axisymmetric
modules (speaker, LED, insert, cord) use the axis as the local origin with z = 0
at the lowest point.  `place()` moves a model to its cavity-local slot.
"""
import math

import cadquery as cq

# ---------------------------------------------------------------------------
# helpers
# ---------------------------------------------------------------------------


def box(l, w, h, pos=(0.0, 0.0, 0.0)):
    return (cq.Workplane("XY").box(l, w, h, centered=(False, False, False))
            .translate(pos))


def cyl(d, h, c=(0.0, 0.0), z=0.0):
    return cq.Workplane("XY", origin=(c[0], c[1], z)).circle(d / 2).extrude(h)


def cone(d0, d1, h, c=(0.0, 0.0), z=0.0):
    return cq.Workplane(obj=cq.Solid.makeCone(
        d0 / 2, d1 / 2, h, cq.Vector(c[0], c[1], z), cq.Vector(0, 0, 1)))


def sphere(d, c=(0.0, 0.0), z=0.0, a0=-90.0, a1=90.0):
    return cq.Workplane(obj=cq.Solid.makeSphere(
        d / 2, cq.Vector(c[0], c[1], z), cq.Vector(0, 0, 1), a0, a1))


def torus(R, r, c=(0.0, 0.0), z=0.0):
    return cq.Workplane(obj=cq.Solid.makeTorus(
        R, r, cq.Vector(c[0], c[1], z), cq.Vector(0, 0, 1)))


def union(*parts):
    out = parts[0]
    for p in parts[1:]:
        out = out.union(p)
    return out


# ---------------------------------------------------------------------------
# XIAO ESP32-S3
# ---------------------------------------------------------------------------
XIAO_W, XIAO_L, XIAO_PCB_T = 17.8, 21.0, 1.0
XIAO_PAD_PITCH, XIAO_PAD_N = 2.54, 7
XIAO_PAD_Y0 = (XIAO_L - (XIAO_PAD_N - 1) * XIAO_PAD_PITCH) / 2
XIAO_PAD_HOLE_D = 1.0
XIAO_USB_W, XIAO_USB_L, XIAO_USB_H = 8.94, 7.30, 3.20
XIAO_USB_OVERHANG = 1.48            # shell overhangs the board edge (vendor STEP)
XIAO_SHIELD = (12.7, 10.9, 2.2, 2.55, 6.5)     # l, w, h, x0, y0
XIAO_UFL = (3.0, 3.0, 1.2, 0.8, 17.6)          # l, w, h, x0, y0
XIAO_BAT_PAD = (1.6, 1.2, 0.05)                # two pads on the underside
ANTENNA_LEN = 5.0                   # ASSUMED: PCB antenna keep-out length


def xiao_esp32s3():
    """Board outline, 14 castellated pads with through-holes, USB-C shell,
    module shield can, U.FL connector, BAT pads on the underside.

    Local frame: x = board width (17.8), y = board length (21.0) with the USB
    end at y = 0 and the antenna end at y = 21, z = 0 at the BAT pads.
    """
    z_pcb = XIAO_BAT_PAD[2]
    pcb = box(XIAO_W, XIAO_L, XIAO_PCB_T, (0, 0, z_pcb))

    # castellated pads: gold tab + through-hole, 7 per long edge
    parts = [pcb]
    for i in range(XIAO_PAD_N):
        y = XIAO_PAD_Y0 + i * XIAO_PAD_PITCH
        for x0 in (0.0, XIAO_W - 1.5):
            parts.append(box(1.5, 1.6, 0.05, (x0, y - 0.8, z_pcb + XIAO_PCB_T)))
    board = union(*parts)
    for i in range(XIAO_PAD_N):
        y = XIAO_PAD_Y0 + i * XIAO_PAD_PITCH
        for x in (0.9, XIAO_W - 0.9):
            board = board.cut(cyl(XIAO_PAD_HOLE_D, XIAO_PCB_T + 0.2, (x, y),
                                 z_pcb - 0.1))

    # USB-C receptacle: stadium section, mouth open at the board edge
    ux = (XIAO_W - XIAO_USB_W) / 2
    usb = (box(XIAO_USB_W, XIAO_USB_L, XIAO_USB_H,
               (ux, -XIAO_USB_OVERHANG, z_pcb + XIAO_PCB_T))
           .edges("|Y").fillet(1.5))
    usb = usb.cut(box(6.69, 4.0, 2.56,
                      (ux + (XIAO_USB_W - 6.69) / 2, -XIAO_USB_OVERHANG - 0.1,
                       z_pcb + XIAO_PCB_T + (XIAO_USB_H - 2.56) / 2)))
    board = board.union(usb)

    # ESP32-S3 module shield can and the U.FL antenna connector
    sl, sw, sh, sx, sy = XIAO_SHIELD
    board = board.union(box(sl, sw, sh, (sx, sy, z_pcb + XIAO_PCB_T)))
    ul, uw, uh, uxx, uyy = XIAO_UFL
    board = board.union(box(ul, uw, uh, (uxx, uyy, z_pcb + XIAO_PCB_T)))

    # BAT pads on the underside, next to the USB end
    bl, bw, bh = XIAO_BAT_PAD
    for x0 in (7.0, 9.2):
        board = board.union(box(bl, bw, bh, (x0, 1.5, 0.0)))
    return board


def xiao_antenna_region():
    """Keep-out volume of the PCB antenna: full board width over the last
    ANTENNA_LEN of the board, through the whole board thickness."""
    z_pcb = XIAO_BAT_PAD[2]
    return box(XIAO_W, ANTENNA_LEN, XIAO_PCB_T,
               (0.0, XIAO_L - ANTENNA_LEN, z_pcb))


# ---------------------------------------------------------------------------
# INMP441 breakout at its MAX envelope (16 x 14 x 2.2)
# ---------------------------------------------------------------------------
MIC_L, MIC_W, MIC_PCB_T = 16.0, 14.0, 1.0
MIC_CAN = (4.72, 3.76, 1.2)        # MEMS can on the top face
MIC_PORT_OFFSET = 3.5              # port centre from the +X short edge
MIC_PORT_D = 1.0
MIC_HDR_PITCH, MIC_HDR_N = 2.54, 6


def mic_inmp441():
    """Breakout PCB, 6-pin header row, MEMS can and the acoustic port hole.

    The module is modelled **as mounted**: this breakout has its sound port on
    the underside of the board, under the MEMS can, so it is fitted with the
    can hanging down and the port hole opening upward, directly under the
    enclosure's mic port in the lid.

    Local frame: x = 16.0, y = 14.0, z = 0 at the bottom of the MEMS can (the
    face that looks at the cell), z = 2.2 at the top of the PCB.  The port is
    at `mic_port_xy()`.
    """
    cl, cw, ch = MIC_CAN
    z_pcb = ch                          # the PCB sits on top of the can
    pcb = box(MIC_L, MIC_W, MIC_PCB_T, (0, 0, z_pcb))
    px = MIC_L - MIC_PORT_OFFSET
    py = MIC_W / 2
    board = pcb.cut(cyl(MIC_PORT_D, MIC_PCB_T + 0.2, (px, py), z_pcb - 0.1))
    board = board.union(box(cl, cw, ch, (px - cl / 2, py - cw / 2, 0.0)))
    # 6-pin header: plated through-holes along the -Y edge, 2.54 mm apart
    for i in range(MIC_HDR_N):
        x = 1.6 + i * MIC_HDR_PITCH
        board = board.cut(cyl(1.0, MIC_PCB_T + 0.2, (x, 1.6), z_pcb - 0.1))
    return board


def mic_port_xy():
    """Module-local (x, y) of the acoustic port."""
    return MIC_L - MIC_PORT_OFFSET, MIC_W / 2


# ---------------------------------------------------------------------------
# MAX98357A breakout (19 x 20 x 3.0, no screw terminal)
# ---------------------------------------------------------------------------
AMP_L, AMP_W, AMP_PCB_T = 19.0, 20.0, 1.0
AMP_IC = (3.0, 3.0, 0.8)           # TQFN-16
AMP_IND = (2.5, 2.5, 2.0)          # output inductor, sets the 3.0 mm height
AMP_MOUNT_D = 2.2


def amp_max98357a():
    """Breakout PCB with 4 mounting holes, the TQFN-16 amplifier, the output
    inductor, the SD / GAIN solder-jumper pads and the input / output pads."""
    board = box(AMP_L, AMP_W, AMP_PCB_T)
    for (x, y) in ((2.0, 2.0), (AMP_L - 2.0, 2.0),
                   (2.0, AMP_W - 2.0), (AMP_L - 2.0, AMP_W - 2.0)):
        board = board.cut(cyl(AMP_MOUNT_D, AMP_PCB_T + 0.2, (x, y), -0.1))
    il, iw, ih = AMP_IC
    board = board.union(box(il, iw, ih, (8.0, 8.5, AMP_PCB_T)))
    nl, nw, nh = AMP_IND
    board = board.union(box(nl, nw, nh, (13.0, 3.0, AMP_PCB_T)))
    # SD and GAIN: three-pad solder jumpers
    for y0 in (13.5, 16.5):
        for k in range(3):
            board = board.union(box(1.6, 1.6, 0.1,
                                    (2.2 + k * 2.54, y0, AMP_PCB_T)))
    # input pads (VIN, GND, DIN, BCLK) along the -X edge
    for k in range(4):
        board = board.union(box(1.6, 1.6, 0.1, (0.6, 4.0 + k * 2.54, AMP_PCB_T)))
    # speaker output pads along the +X edge
    for k in range(2):
        board = board.union(box(2.0, 2.0, 0.1,
                                (AMP_L - 2.6, 8.0 + k * 3.0, AMP_PCB_T)))
    return board


# ---------------------------------------------------------------------------
# Speaker ⌀21 x 5.5
# ---------------------------------------------------------------------------
SPK_D, SPK_H = 21.0, 5.5
SPK_MAGNET_D, SPK_MAGNET_H = 11.0, 2.0
SPK_BASKET_D0, SPK_BASKET_D1, SPK_BASKET_H = 11.0, 20.6, 2.6
SPK_RIM_H = 0.9
SPK_CONE_D0, SPK_CONE_D1 = 6.0, 17.6
SPK_SURROUND_R, SPK_SURROUND_r = 8.45, 0.75


def speaker_20mm():
    """Magnet, basket, frame rim, cone and half-roll surround.

    Local frame: axis = z, z = 0 at the magnet face (the face that looks at the
    cell), the frame rim at z = 5.5 faces the grille.
    """
    z1 = SPK_MAGNET_H
    z2 = z1 + SPK_BASKET_H
    z3 = z2 + SPK_RIM_H
    body = union(
        cyl(SPK_MAGNET_D, SPK_MAGNET_H, (0, 0), 0.0),
        cone(SPK_BASKET_D0, SPK_BASKET_D1, SPK_BASKET_H, (0, 0), z1),
        cyl(SPK_D, SPK_RIM_H, (0, 0), z2),
    )
    # cone / surround cavity, then the diaphragm and the half-roll surround
    depth = SPK_H - (z1 + 1.2)
    body = body.cut(cone(SPK_CONE_D0, SPK_CONE_D1, depth,
                         (0, 0), SPK_H - depth))
    body = body.union(cone(SPK_CONE_D0, 16.2, depth - 0.45,
                           (0, 0), SPK_H - depth + 0.3))
    body = body.union(torus(SPK_SURROUND_R, SPK_SURROUND_r, (0, 0),
                            SPK_H - 0.8))
    assert abs(body.val().BoundingBox().zlen - SPK_H) < 1e-3
    return body


# ---------------------------------------------------------------------------
# LiPo 502535 pack (35.0 x 25.5 x 5.5)
# ---------------------------------------------------------------------------
BAT_L, BAT_W, BAT_H = 35.0, 25.5, 5.5
BAT_PCM = (1.3, 22.0, 0.8)
BAT_LEAD_D, BAT_LEAD_L = 1.0, 1.5
# pouch length = overall length - protection strip - the part of the leads
# that sticks out past the strip
BAT_POUCH_L = BAT_L - BAT_PCM[0] - (BAT_LEAD_L - 0.3)


def battery_502535():
    """Pouch cell with rounded long edges, protection-circuit strip at the +X
    end and the two leads leaving the strip."""
    pouch = box(BAT_POUCH_L, BAT_W, BAT_H).edges("|X").fillet(1.5)
    pl, pw, ph = BAT_PCM
    pcm = box(pl, pw, ph, (BAT_POUCH_L, (BAT_W - pw) / 2, 0.6))
    out = union(pouch, pcm)
    for y in (11.0, 14.0):                    # the two leads leave the strip
        out = out.union(cq.Workplane(obj=cq.Solid.makeCylinder(
            BAT_LEAD_D / 2, BAT_LEAD_L,
            cq.Vector(BAT_POUCH_L + pl - 0.3, y, 1.4), cq.Vector(1, 0, 0))))
    return out


# ---------------------------------------------------------------------------
# SS-12D00 slide switch (body 8.5 x 3.8 x 4.0, actuator 2.8 mm)
# ---------------------------------------------------------------------------
SW_L, SW_W, SW_H = 8.5, 3.8, 4.0
SW_PIN_PITCH, SW_PIN_L, SW_PIN_D = 2.5, 0.6, 0.5
SW_ACT_L, SW_ACT_W, SW_ACT_H, SW_ACT_LEN = 2.0, 2.5, 2.6, 2.8


def slide_switch():
    """Body, side actuator at the ON end and three pins on the underside.

    Local frame: x = 8.5 (slide direction), y = 3.8 body width with the
    actuator leaving along +y, z = 0 at the pin tips.
    """
    body = box(SW_L, SW_W, SW_H, (0, 0, SW_PIN_L)).edges("|Z").fillet(0.3)
    act = box(SW_ACT_L, SW_ACT_LEN, SW_ACT_H,
              (SW_L - 1.5 - SW_ACT_L, SW_W, SW_PIN_L + (SW_H - SW_ACT_H) / 2))
    out = union(body, act)
    for k in range(3):
        out = out.union(box(0.6, SW_PIN_D, SW_PIN_L,
                            (1.75 + k * SW_PIN_PITCH, (SW_W - SW_PIN_D) / 2, 0)))
    return out


# ---------------------------------------------------------------------------
# Tactile switch 6 x 6 x 5
# ---------------------------------------------------------------------------
TACT_L, TACT_W, TACT_BODY_H, TACT_PLUNGER_H = 6.0, 6.0, 4.3, 0.7
TACT_PLUNGER_D = 3.5
TACT_PIN_L, TACT_PIN_D = 0.8, 0.5


def tact_button():
    """Body, plunger and four through-hole pins on the underside.

    Local frame: x = 6.0, y = 6.0, z = 0 at the pin tips; the plunger top is at
    z = TACT_PIN_L + 5.0.
    """
    z0 = TACT_PIN_L
    out = box(TACT_L, TACT_W, TACT_BODY_H, (0, 0, z0)).edges("|Z").fillet(0.3)
    out = out.union(cyl(TACT_PLUNGER_D, TACT_PLUNGER_H,
                        (TACT_L / 2, TACT_W / 2), z0 + TACT_BODY_H))
    for (x, y) in ((1.5, 0.35), (4.5, 0.35), (1.5, 5.65), (4.5, 5.65)):
        out = out.union(cyl(TACT_PIN_D, TACT_PIN_L, (x, y), 0.0))
    return out


# ---------------------------------------------------------------------------
# 3 mm LED (⌀3.0 body, ⌀4.5 flange, 2.54 mm lead pitch, 5.0 mm overall)
# ---------------------------------------------------------------------------
LED_BODY_D, LED_FLANGE_D, LED_H = 3.0, 4.5, 5.0
LED_LEAD_L, LED_LEAD_D, LED_PITCH = 2.0, 0.5, 2.54
LED_FLANGE_T = 1.0
# The dome apex is truncated to a ⌀0.1 mm flat.  A revolve that ends exactly on
# its axis leaves a pole in the mesh, and the pole tessellates into degenerate
# triangles that the manifold scan in scripts/check_enclosure.py rejects.  The
# flat is 0.0008 mm below the ideal apex: below the tolerance of the drawing.
LED_APEX_FLAT_R = 0.05


def led_3mm():
    """Dome, flange and two leads.  Local frame: axis = z, z = 0 at the lead
    tips, the dome apex at z = 5.0.

    The flange, the body cylinder and the dome are one revolve of a single
    profile, so the body is a single closed solid; the leads are sunk 0.1 mm
    into the flange so that no union is coplanar (a coplanar union leaves
    non-manifold edges in the exported mesh)."""
    rb, rf = LED_BODY_D / 2, LED_FLANGE_D / 2
    z0 = LED_LEAD_L                       # flange underside
    z1 = z0 + LED_FLANGE_T                # flange top / body cylinder start
    zc = LED_H - rb                       # dome centre
    ra = LED_APEX_FLAT_R                  # apex flat radius
    zt = zc + math.sqrt(rb * rb - ra * ra)
    a0 = math.atan2(math.sqrt(rb * rb - ra * ra), ra)
    am = (rb * math.cos(a0 / 2), zc + rb * math.sin(a0 / 2))
    out = (cq.Workplane("XZ")
           .moveTo(0, z0).lineTo(rf, z0).lineTo(rf, z1).lineTo(rb, z1)
           .lineTo(rb, zc).threePointArc(am, (ra, zt)).lineTo(0, zt).close()
           .revolve(360, (0, 0), (0, 1)))
    for sx in (-1, 1):
        out = out.union(cyl(LED_LEAD_D, LED_LEAD_L + 0.1,
                            (sx * LED_PITCH / 2, 0), 0.0))
    return out


# ---------------------------------------------------------------------------
# M2 heat-set insert (OD 3.6 x 4.0)
# ---------------------------------------------------------------------------
INSERT_OD, INSERT_BODY_D, INSERT_L = 3.6, 3.3, 4.0
INSERT_BORE_D = 2.0
INSERT_KNURL = ((0.3, 0.6), (1.7, 0.6), (3.1, 0.6))     # z0, height


def insert_m2():
    """Knurled brass body with three knurl bands and the M2 bore."""
    out = cyl(INSERT_BODY_D, INSERT_L, (0, 0), 0.0)
    for (z0, h) in INSERT_KNURL:
        out = out.union(cyl(INSERT_OD, h, (0, 0), z0))
    out = out.cut(cyl(INSERT_BORE_D, INSERT_L + 0.2, (0, 0), -0.1))
    return out


# ---------------------------------------------------------------------------
# JST-PH 2-pin mated pair (6.0 x 4.5 x 8.0)
# ---------------------------------------------------------------------------
JST_L, JST_W, JST_H = 6.0, 4.5, 8.0
JST_PITCH = 2.0


def jst_ph_mated():
    """Header shroud on the board with the plug mated into it.

    Local frame: x = 6.0 (pitch direction), y = 4.5, z = 0 at the header
    underside, the plug flange at z = 8.0.
    """
    shroud = box(JST_L, JST_W, 3.5, (0, 0, 0))
    shroud = shroud.cut(box(5.2, 3.4, 3.0, (0.4, 0.55, 0.5)))
    plug = box(5.0, 3.2, 4.5, (0.5, 0.65, 3.0))
    flange = box(5.9, JST_W, 0.5, (0.05, 0.0, 7.5))
    out = union(shroud, plug, flange)
    for k in range(2):
        out = out.union(cyl(0.5, 7.0, (2.0 + k * JST_PITCH, JST_W / 2), 0.5))
    return out


# ---------------------------------------------------------------------------
# Metal clothing clip (25 x 8 x 0.6) and lanyard cord (⌀2.0)
# ---------------------------------------------------------------------------
CLIP_L, CLIP_W, CLIP_T = 25.0, 8.0, 0.6
CORD_D, CORD_L = 2.0, 7.0


def metal_clip():
    return box(CLIP_L, CLIP_W, CLIP_T).edges("|Z").fillet(0.6)


def lanyard_cord():
    return cyl(CORD_D, CORD_L, (0, 0), 0.0)


# ---------------------------------------------------------------------------
# M2 pan-head screw (used for the antenna keep-out measurement)
# ---------------------------------------------------------------------------
SCREW_SHANK_D, SCREW_SHANK_L = 1.9, 5.0
SCREW_HEAD_D, SCREW_HEAD_T = 3.8, 0.8


def screw_m2():
    """Head at the top, shank pointing down.  z = 0 at the head underside."""
    out = cyl(SCREW_HEAD_D, SCREW_HEAD_T, (0, 0), 0.0)
    out = out.union(cyl(SCREW_SHANK_D, SCREW_SHANK_L, (0, 0), -SCREW_SHANK_L))
    return out


# ---------------------------------------------------------------------------
# Source table
# ---------------------------------------------------------------------------
SOURCES = {
    "xiao_esp32s3": ("parametric",
                     "board 17.8 x 21.0, 14 pads @ 2.54, USB-C 8.94 x 7.3 x 3.2 "
                     "overhanging 1.48 (module table); PCB 1.0, shield can "
                     "12.7 x 10.9 x 2.2, U.FL 3.0 x 3.0 x 1.2, BAT pads ASSUMED"),
    "mic_INMP441": ("parametric",
                    "MAX envelope 16 x 14 x 2.2 (module table); can 4.72 x 3.76, "
                    "PCB 1.0 and can height 1.2 ASSUMED"),
    "amp_MAX98357A": ("parametric",
                      "19 x 20 x 3.0 no-terminal variant (module table); TQFN-16 "
                      "3.0 x 3.0 x 0.8, inductor 2.5 x 2.5 x 2.0, pad sizes ASSUMED"),
    "speaker_20mm": ("parametric",
                     "⌀21 x 5.5 (module table); magnet ⌀11.0 x 2.0, basket cone "
                     "⌀11.0 -> ⌀20.6, rim 0.9, surround torus R8.45 r0.75 ASSUMED"),
    "battery_502535": ("parametric",
                       "pack 35.0 x 25.5 x 5.5 (module table allows 35-37.5 mm); "
                       "pouch 32.5 long with r1.5 long-edge fillet, PCM strip "
                       "1.3 x 22.0 x 0.8, leads ⌀1.0 ASSUMED"),
    "slide_switch": ("parametric",
                     "body 8.5 x 3.8 x 4.0, 3 pins @ 2.5, actuator 2.0 x 2.5, "
                     "handle 2.8 mm (module table allows 2-7) ASSUMED"),
    "tact_button": ("parametric",
                    "6 x 6 x 5 with a 4.3 mm body + 0.7 mm ⌀3.5 plunger and four "
                    "⌀0.5 x 0.8 pins (module table)"),
    "led_3mm": ("parametric",
                "⌀3.0 x 5.0, flange ⌀4.5 x 1.0, lead pitch 2.54 (module table)"),
    "insert_1": ("parametric",
                 "M2 heat-set insert OD 3.6 x 4.0, three knurl bands, bore ⌀2.0 "
                 "(module table)"),
    "jst_ph_mated": ("parametric",
                     "2-pin JST-PH, 2.0 pitch, mated height 8.0, width 4.5 "
                     "(module table); housing wall sizes ASSUMED"),
    "metal_clip": ("parametric", "25 x 8 x 0.6 spring-steel strip (module table)"),
    "lanyard_cord": ("parametric", "⌀2.0 cord (module table)"),
}
SOURCES["insert_2"] = SOURCES["insert_3"] = SOURCES["insert_4"] = SOURCES["insert_1"]
