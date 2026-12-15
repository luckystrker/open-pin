#!/usr/bin/env python3
"""Verify exported enclosure meshes: manifold edges, positive volume, target dimensions.

Usage: python scripts/check_enclosure.py [--root PATH]
Exits non-zero on any failure. Used by CI and by the CAD stage.
"""
from __future__ import annotations

import argparse
import sys
from collections import defaultdict
from pathlib import Path

import numpy as np
from stl import mesh as stl_mesh

TARGETS = {
    "v4/shell.stl": (81.5, 54.0, 23.0),
    "v4/tray.stl": (71.4, 49.2, 6.7),
    "v4/lid.stl": (76.0, 54.0, 2.0),
    "v4/key.stl": (12.6, 12.6, 3.6),
    "v3/shell.stl": (75.5, 43.0, 20.0),
    "v3/tray.stl": (65.4, 29.7, 3.7),
    "v3/lid.stl": (70.0, 43.0, 2.0),
    "v3/key.stl": (12.6, 12.6, 3.6),
    "openpin_case_a.stl": (85.0, 40.0, 22.0),
    "openpin_case_b.stl": (55.0, 32.0, 16.0),
    # v2 pebble redesign, XIAO-primary rev B (enclosure/v2/)
    "v2/openpin_case_v2.stl": (55.0, 32.0, 18.0),
    "v2/openpin_shell_v2.stl": (55.0, 32.0, 16.4),
    "v2/openpin_lid_v2.stl": (50.75, 31.2, 8.2),
    "v2/openpin_cap_v2.stl": (9.0, 9.0, 3.0),
    "v2/openpin_clip_v2.stl": (26.0, 6.9, 14.0),
    "v2/openpin_lightpipe_v2.stl": (4.0, 4.0, 1.85),
}
# Multi-body display assemblies (several closed solids in one file, deliberately
# touching) are not printable parts and are excluded from the manifold scan.
SKIP = {"openpin_assembly_v2.stl"}
TOL_MM = 0.15


def check(path: Path, target: tuple[float, float, float] | None) -> list[str]:
    errors: list[str] = []
    m = stl_mesh.Mesh.from_file(str(path))
    tris = m.vectors.reshape(-1, 3, 3)
    edges: dict[tuple, int] = defaultdict(int)
    for tri in tris:
        keys = [tuple(np.round(v, 4)) for v in tri]
        for i in range(3):
            a, b = keys[i], keys[(i + 1) % 3]
            edges[tuple(sorted((a, b)))] += 1
    bad = [e for e, c in edges.items() if c != 2]
    if bad:
        errors.append(f"{path.name}: {len(bad)} non-manifold edges")
    vol = float(m.get_mass_properties()[0])
    if vol <= 0:
        errors.append(f"{path.name}: non-positive volume {vol}")
    dims = tris.reshape(-1, 3).max(axis=0) - tris.reshape(-1, 3).min(axis=0)
    if target is not None:
        for got, want, axis in zip(dims, target, "LWH"):
            if abs(got - want) > TOL_MM:
                errors.append(f"{path.name}: {axis}={got:.3f} mm, target {want} +/- {TOL_MM}")
    print(f"{path.name}: triangles={len(tris)} volume={vol:.1f} mm^3 "
          f"dims={dims[0]:.2f}x{dims[1]:.2f}x{dims[2]:.2f} mm "
          f"{'OK' if not errors else 'FAIL'}")
    return errors


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=str(Path(__file__).resolve().parents[1]))
    args = ap.parse_args()
    enc = Path(args.root) / "enclosure"
    all_errors: list[str] = []
    for name, target in TARGETS.items():
        p = enc / name
        if not p.exists():
            all_errors.append(f"missing {p}")
            continue
        all_errors += check(p, target)
    scanned = sorted(enc.glob("*.stl")) + sorted(enc.glob("v2/*.stl")) \
        + sorted(enc.glob("v2/modules/*.stl")) + sorted(enc.glob("v3/*.stl")) + sorted(enc.glob("v4/*.stl"))
    for p in scanned:
        rel = p.relative_to(enc).as_posix()
        if rel in TARGETS or p.name in SKIP:
            continue
        all_errors += check(p, None)
    if all_errors:
        print("\n".join(all_errors), file=sys.stderr)
        return 1
    print("enclosure verification: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())