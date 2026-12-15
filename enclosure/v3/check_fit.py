"""Measure the shipped STEP independently of build.py. Requires CadQuery 2.8.

Optional --xiao accepts Seeed's unmodified XIAO-ESP32S3 v2.step (not Sense).
All dimensions in mm. No allowance inferred for cables, solder or print errors.
"""
import argparse
from itertools import combinations
from pathlib import Path

import cadquery as cq

HERE = Path(__file__).resolve().parent
EPS = 1e-5


def block(x, y, z, w, d, h):
    return cq.Solid.makeBox(w, d, h, (x, y, z))


def no_overlap(a, b, label):
    left, right = a.BoundingBox(), b.BoundingBox()
    if any(
        getattr(left, axis + 'max') <= getattr(right, axis + 'min') + EPS
        or getattr(right, axis + 'max') <= getattr(left, axis + 'min') + EPS
        for axis in 'xyz'
    ):
        return
    volume = a.intersect(b).Volume()
    if volume > EPS:
        raise ValueError(f"{label}: overlap {volume:.6f} mm³")


def at_least(label, distance, minimum):
    if distance < minimum - EPS:
        raise ValueError(f"{label}: {distance:.4f} mm, require {minimum:.3f}")
    print(f"{label}: {distance:.3f} mm")


def check_vendor(path, parts):
    raw = cq.importers.importStep(str(path)).solids().vals()
    pcb = max(raw, key=lambda x: x.Volume()).BoundingBox()
    if abs(pcb.zlen - 17.78) > .01 or abs(pcb.xlen - 20.955) > .01:
        raise ValueError("Unexpected XIAO STEP orientation or revision")
    # Seeed uses +X towards USB, +Y up, -Z to our right.
    frame = cq.Plane(origin=(35 + pcb.center.z, 2.4 + pcb.xmax, 13.6 - pcb.ymin),
                     xDir=(0, -1, 0), normal=(-1, 0, 0))
    board = cq.Compound.makeCompound(raw).moved(cq.Location(frame))
    ext = board.BoundingBox()
    print(f"XIAO with USB: {ext.xlen:.3f} × {ext.ylen:.3f} × {ext.zlen:.3f} mm")
    for name, part in parts.items():
        if name not in ("board", "usb"):
            no_overlap(board, part, f"Seeed/{name}")
    for name, limit in [('lid', 1.9), ('tray', .3), ('speaker', 1.1), ('shell', .6)]:
        at_least('Seeed/' + name, board.distance(parts[name]), limit)


def check(parts):
    if len(parts) != 20 or not all(p.isValid() and len(p.Solids()) == 1 for p in parts.values()):
        raise ValueError('Expected 20 valid single-solid components')
    for (a, first), (b, second) in combinations(parts.items(), 2):
        no_overlap(first, second, a + '/' + b)
    print('190 STEP pairs checked')
    for a, b, limit in [('cell', 'tray', 2.2), ('cell', 'amp', .65), ('amp', 'shell', .5),
                        ('mic', 'shell', .47), ('speaker', 'board', 1.1), ('board', 'lid', 1.9),
                        ('actuator_sweep', 'shell', .5), ('led', 'lid', .3),
                        ('key', 'plunger', .1)]:
        at_least(a + '/' + b, parts[a].distance(parts[b]), limit)

    # Exclude the 0.5 mm floor pad when measuring lateral clearance.
    side = parts['shell'].intersect(block(64, 10, 2.3, 10, 20, 4))
    at_least('amp/rail', side.distance(parts['amp']), .65)

    # Move the key and plunger together after taking up the free play.
    for stroke in (0, .1, .2, .3, .4):
        key = parts['key'].translate((0, 0, -(.1 + stroke)))
        plunger = parts['plunger'].translate((0, 0, -stroke))
        if abs(key.BoundingBox().zmin - plunger.BoundingBox().zmax) > EPS:
            raise ValueError("Key does not contact plunger at expected height")
        for name, part in parts.items():
            if name != 'key':
                no_overlap(key, plunger if name == 'plunger' else part, 'key/' + name)
    at_least('pressed key/button', key.distance(parts['button']), .3)

    # XIAO v1.1 DXF layer 16. Board centre X=8.255, USB edge Y=34.29.
    # Pad outer bounds mapped to our USB-facing assembly. Include 0.5 mm
    # lateral margin all around for access, not an assumed solder profile.
    for y in (23.622, 25.527):
        pads = block(35 + 8.255 - 4.826 - .5, 2.4 + 34.29 - y - 1.016 - .5,
                     10, 3.032, 2.016, 3.6)
        no_overlap(pads, parts['tray'], 'battery pad window')
    print("Both battery pads accessible with 0.5 mm margin")

    # USB overmould test gauge, centred at Seeed contact plane Z=16.455.
    plug = block(29, -8, 16.455 - 3.2, 12, 8.85, 6.4)
    for name in ('lid', 'shell', 'tray'):
        at_least('USB gauge/' + name, plug.distance(parts[name]), .3)


def probe_extensions(parts):
    """Illustrative bounding boxes only, not a second board profile."""
    mic = block(26, 24.6, 17.3, 16, 14, 2.2)
    sd = block(26, 25, 12.4, 16, 16, 3.2)
    small_parts = block(46, 31, 2.3, 17, 5, 6)
    for name, shape in [('mic2', mic), ('microSD', sd), ('passives', small_parts)]:
        for other, part in parts.items():
            no_overlap(shape, part, name + '/' + other)
    at_least('microSD/mic2', sd.distance(mic), 1.7)
    at_least('microSD/tray', sd.distance(parts['tray']), .3)
    # Demonstrate what still needs rerouting or machining.
    coax = block(34.4, 24, 18, 1.2, 19, 1.2)
    card_path = block(28.5, 41, 13.8, 11, 16, 1)
    for label, probe, other in [('straight coax/mic2', coax, mic),
                                ('card path/shell', card_path, parts['shell'])]:
        print(f"Concept only, {label} overlap: {probe.intersect(other).Volume():.3f} mm³")


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--xiao', type=Path)
    parser.add_argument('--probe-extensions', action='store_true')
    args = parser.parse_args()
    assembly = cq.Assembly.load(str(HERE / 'assembly.step'))
    components = {child.name: child.toCompound() for child in assembly.children}
    check(components)
    if args.probe_extensions:
        probe_extensions(components)
    if args.xiao:
        check_vendor(args.xiao, components)
