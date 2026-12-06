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
    "openpin_case_a.stl": (85.0, 40.0, 22.0),
    "openpin_case_b.stl": (55.0, 32.0, 16.0),
}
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
    for p in sorted(enc.glob("*.stl")):
        if p.name not in TARGETS:
            all_errors += check(p, None)
    if all_errors:
        print("\n".join(all_errors), file=sys.stderr)
        return 1
    print("enclosure verification: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())