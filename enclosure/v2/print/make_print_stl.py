#!/usr/bin/env python3
"""Derive print-oriented meshes from the exported v2 STL files.

The exported STLs are NOT modified.  This script writes a copy of each
printable part into enclosure/v2/print/stl/, translated so that the part sits
on the bed (min z = 0) and is centred on the plate origin.  The orientation
documented in DESIGN_NOTES.md is the exported orientation for every part, so
the only operation here is a translation - no rotation, no scaling.

Usage: python enclosure/v2/print/make_print_stl.py
"""
from __future__ import annotations

import os
from pathlib import Path

import numpy as np
from stl import mesh as stl_mesh

HERE = Path(__file__).resolve().parent
V2 = HERE.parent
OUT = HERE / "stl"

# part -> exported file, orientation (all "as exported" except the lid, which is
# exported in assembled coordinates and therefore only needs its z offset
# removed; the dome stays up)
PARTS = {
    "shell": "openpin_shell_v2.stl",
    "lid": "openpin_lid_v2.stl",
    "cap": "openpin_cap_v2.stl",
    "clip": "openpin_clip_v2.stl",
    "lightpipe": "openpin_lightpipe_v2.stl",
}


def main() -> int:
    OUT.mkdir(parents=True, exist_ok=True)
    for name, src in PARTS.items():
        m = stl_mesh.Mesh.from_file(str(V2 / src))
        v = np.asarray(m.vectors, dtype=float)
        flat = v.reshape(-1, 3)
        lo, hi = flat.min(axis=0), flat.max(axis=0)
        shift = np.array([-(lo[0] + hi[0]) / 2.0, -(lo[1] + hi[1]) / 2.0, -lo[2]])
        out = stl_mesh.Mesh(np.zeros(len(v), dtype=stl_mesh.Mesh.dtype))
        out.vectors = (v + shift).astype(out.vectors.dtype)
        dst = OUT / f"{name}_print.stl"
        out.save(str(dst))
        d = hi - lo
        print(f"{name:10s} {src:26s} -> {dst.name:22s} "
              f"size {d[0]:.2f} x {d[1]:.2f} x {d[2]:.2f} mm  "
              f"shift ({shift[0]:.2f}, {shift[1]:.2f}, {shift[2]:.2f})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
