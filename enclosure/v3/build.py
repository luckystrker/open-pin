"""Parametric fit prototype. Run with CadQuery 2.8 and trimesh, dimensions in mm."""
import json
from itertools import combinations
from pathlib import Path

import cadquery as cq
import trimesh

OUT = Path(__file__).resolve().parent
L, W, Z = 70, 43, 20
SCREWS = [(x, y) for x in (4.6, L-4.6) for y in (4.6, W-4.6)]
KEY, LED, MIC, SPK = (55, 13), (47, 19.5), (58.5, 30), (14.5, 21.5)
PILOT = 3.3  # adjust to the actual insert supplier's specification


def box(x, y, z, l, w, h, radius=0):
    p = cq.Workplane("XY", origin=(x, y, z)).box(l, w, h, centered=False)
    return p.edges("|Z").fillet(radius) if radius else p


def disc(xy, z, d, h):
    return cq.Workplane("XY", origin=(*xy, z)).circle(d/2).extrude(h)


def shell():
    body = box(0, 0, 0, L, W, Z, 7).edges("<Z").fillet(1.5)
    body = body.cut(box(1.8, 1.8, 1.8, L-3.6, W-3.6, Z, 5.2))
    for x, y in SCREWS:
        # Posts reach the floor and fuse with the side wall along their height.
        body = body.union(disc((x, y), 1.6, 6.4, Z-1.6))
        body = body.cut(disc((x, y), Z-4.4, PILOT, 5))
    # Tray rails on the short ends leave a clear path for cell insertion.
    for x in (1.5, 65.8):
        body = body.union(box(x, 10, 1.6, 2.7, 23, 8.9))
    # USB overmould, slide travel, coax exit to an external flexible antenna.
    body = body.cut(box(28, -1, 13.3, 14, 4, 8))
    body = body.cut(box(51, 40, 3.4, 6.5, 4, 3.6))
    body = body.cut(box(33.5, 40, 17.4, 3, 4, 4))
    # Vertical eyelet with a through bore that stays clear of the wall.
    body = body.union(box(69, 16, 5, 6.5, 11, 11, 2))
    return body.cut(disc((72.7, 21.5), 4, 2.6, 13))


def tray():
    # A removable bridge avoids compression of the pouch by the speaker or key.
    p = box(8.5, 2.3, 10.5, 53, 29.7, 1.6)
    p = p.union(box(2.3, 9, 10.5, 65.4, 23, 1.6))
    # Power and audio feedthroughs, underside battery-pad access.
    for x, y, l, w in [(27, 24, 16, 5), (46, 18, 13, 4), (29, 5, 12, 8)]:
        p = p.cut(box(x, y, 10, l, w, 3, 1))
    # XIAO rails plus 0.3 mm adhesive. Keep solder clear of the underside.
    for x in (27, 41.5):
        p = p.union(box(x, 3, 12, 1.5, 19, 1.3))
    # Switch sits on a flat pedestal, leads run in the two side channels.
    p = p.union(box(52, 11, 12, 6, 4, 2.2))
    return p


def lid():
    p = box(0, 0, Z, L, W, 2, 7).edges(">Z").chamfer(0.65)
    for xy in SCREWS:
        p = p.cut(disc(xy, Z-1, 2.4, 4)).cut(disc(xy, Z+1.4, 4.5, 1))
    for xy, d in ((KEY, 10.6), (LED, 3.6), (MIC, 2)):
        p = p.cut(disc(xy, Z-1, d, 4))
    # Broad sound openings with rounded ends and 1 mm webs.
    for n, length in enumerate((6, 11, 15, 17, 18, 17, 15, 11, 6)):
        slot = cq.Workplane("XY", origin=(SPK[0]+(n-4)*2, SPK[1], Z-1))
        p = p.cut(slot.slot2D(length, 1, 90).extrude(4))
    # Recessed record halo, shallow enough to keep the roof continuous.
    p = p.cut(disc(KEY, 21.6, 14, 1).cut(disc(KEY, 21.5, 12.4, 2)))
    return p


def key():
    # Insert from below. At rest the plunger meets the flange, which can
    # travel 0.4 mm without colliding with the body of the tactile switch.
    return disc(KEY, 19.3, 12.6, .7).union(disc(KEY, 19.8, 10, 3.1)).edges(">Z").fillet(.9)


def envelopes():
    parts = {
        "cell": box(8.5, 8.5, 2.3, 37, 26, 6),
        "amp": box(46.5, 10, 2.3, 19, 20, 4),
        "connector": box(11, 2.4, 2.3, 15, 5.5, 6),
        "switch": box(49.75, 37.2, 3.2, 8.5, 3.8, 4),
        "actuator_sweep": box(51.5, 41, 3.9, 5.5, 2.8, 2.6),
        "board": box(26.1, 2.4, 13.6, 17.8, 21, 4.25),
        "usb": box(30.53, .92, 14.65, 8.94, 1.48, 3.2),
        "speaker": disc(SPK, 14, 21, 5.5),
        "mic": box(46, 23, 17.3, 16, 14, 2.2),
        "button": box(52, 10, 14.3, 6, 6, 4.3),
        "plunger": disc(KEY, 18.6, 3.5, .7),
        "led": disc(LED, 16.7, 4.5, 1).union(disc(LED, 17.7, 3, 4)),
    }
    for i, xy in enumerate(SCREWS):
        parts[f"screw{i}"] = disc(xy, 17.4, 2, 4).union(disc(xy, 21.4, 4, 1.2))
    return parts


def main():
    printed = dict(shell=shell(), tray=tray(), lid=lid(), key=key())
    parts = {**printed, **envelopes()}
    for name, part in parts.items():
        assert len(part.solids().vals()) == 1 and part.val().isValid(), name
    pairs = list(combinations(parts, 2))
    for a, b in pairs:
        overlap = parts[a].intersect(parts[b]).val().Volume()
        assert overlap < 1e-5, (a, b, overlap)
    pressed = parts["key"].translate((0, 0, -.4))
    for name, part in parts.items():
        if name not in ("key", "plunger"):
            assert pressed.intersect(part).val().Volume() < 1e-5, name
    report = {"nominal_pairs": len(pairs), "key_travel_mm": .4, "print_mm": {}}
    assembly = cq.Assembly()
    for name, part in parts.items():
        assembly.add(part, name=name)
        if name in printed:
            cq.exporters.export(part, str(OUT / (name + ".step")))
            mesh = OUT / (name + ".stl")
            cq.exporters.export(part, str(mesh), tolerance=.025, angularTolerance=.1)
            model = trimesh.load_mesh(mesh)
            assert model.is_volume and model.body_count == 1, name
            report["print_mm"][name] = model.extents.round(3).tolist()
            model.apply_translation(-model.bounds[0])
            model.export(OUT / (name + ".3mf"))
    assembly.export(str(OUT / "assembly.step"))
    (OUT / "checks.json").write_text(json.dumps(report, indent=2) + "\n")
    print(report)


if __name__ == "__main__":
    main()
