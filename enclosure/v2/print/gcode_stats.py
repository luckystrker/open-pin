#!/usr/bin/env python3
"""Minimal G-code reader for slicer output analysis.

Only what the slicing report needs: per-feature extruded volume, layer
bookkeeping and two geometric probes (a straight probe line for wall
thickness, a radial probe for holes).

Filament volume is derived from the extruded length: a 1.75 mm filament has a
cross-section of pi * (1.75 / 2)^2 = 2.4053 mm^2.
"""
from __future__ import annotations

import math
import re
from collections import defaultdict

FILAMENT_D = 1.75
FILAMENT_AREA = math.pi * (FILAMENT_D / 2.0) ** 2      # mm^2

FEATURE_RE = re.compile(r"^; FEATURE: (.+)$")
ZHEIGHT_RE = re.compile(r"^; Z_HEIGHT: ([0-9.]+)")
LINEWIDTH_RE = re.compile(r"^; LINE_WIDTH: ([0-9.]+)")


class Move:
    __slots__ = ("feat", "z", "x0", "y0", "x1", "y1", "e")

    def __init__(self, feat, z, x0, y0, x1, y1, e):
        self.feat = feat
        self.z = z
        self.x0 = x0
        self.y0 = y0
        self.x1 = x1
        self.y1 = y1
        self.e = e

    @property
    def volume(self) -> float:
        return self.e * FILAMENT_AREA

    @property
    def length(self) -> float:
        return math.hypot(self.x1 - self.x0, self.y1 - self.y0)


class GCode:
    def __init__(self, path: str):
        self.path = path
        self.header: dict[str, str] = {}
        self.moves: list[Move] = []
        self.z_heights: list[float] = []
        self.line_widths: dict[str, float] = {}
        self._parse(path)

    # ------------------------------------------------------------------ parse
    def _parse(self, path: str) -> None:
        feat = "Unknown"
        lw = 0.0
        x = y = z = 0.0
        e = 0.0
        absolute_e = True
        in_header = False
        with open(path, "r", encoding="utf-8", errors="replace") as fh:
            for raw in fh:
                line = raw.strip()
                if not line:
                    continue
                if line.startswith(";"):
                    m = FEATURE_RE.match(line)
                    if m:
                        feat = m.group(1).strip()
                        continue
                    m = ZHEIGHT_RE.match(line)
                    if m:
                        self.z_heights.append(float(m.group(1)))
                        continue
                    m = LINEWIDTH_RE.match(line)
                    if m:
                        lw = float(m.group(1))
                        self.line_widths[feat] = lw
                        continue
                    if line.startswith("; HEADER_BLOCK_START"):
                        in_header = True
                        continue
                    if line.startswith("; HEADER_BLOCK_END"):
                        in_header = False
                        continue
                    if in_header and ":" in line:
                        k, _, v = line[1:].partition(":")
                        self.header[k.strip()] = v.strip()
                    continue
                for cut in (";", "("):
                    i = line.find(cut)
                    if i > 0:
                        line = line[:i]
                if line.startswith("M82"):
                    absolute_e = True
                    continue
                if line.startswith("M83"):
                    absolute_e = False
                    continue
                if line.startswith("G92"):
                    for tok in line.split()[1:]:
                        if tok[0] == "E":
                            e = float(tok[1:])
                    continue
                if not (line.startswith("G0") or line.startswith("G1")
                        or line.startswith("G2") or line.startswith("G3")):
                    continue
                nx, ny, nz, ne = x, y, z, e
                ii = jj = rr = None
                turns = 1
                for tok in line.split()[1:]:
                    c = tok[0]
                    if c == "X":
                        nx = float(tok[1:])
                    elif c == "Y":
                        ny = float(tok[1:])
                    elif c == "Z":
                        nz = float(tok[1:])
                    elif c == "E":
                        ne = float(tok[1:])
                    elif c == "I":
                        ii = float(tok[1:])
                    elif c == "J":
                        jj = float(tok[1:])
                    elif c == "R":
                        rr = float(tok[1:])
                    elif c == "P":
                        turns = int(float(tok[1:]))
                if absolute_e:
                    de = ne - e
                else:
                    de = ne
                if de > 1e-9:
                    if line.startswith("G2") or line.startswith("G3"):
                        self._arc(feat, x, y, z, nx, ny, nz, de, ii, jj, rr,
                                  line.startswith("G3"), turns)
                    elif nx != x or ny != y:
                        self.moves.append(Move(feat, z, x, y, nx, ny, de))
                x, y, z, e = nx, ny, nz, ne

    def _arc(self, feat, x0, y0, z0, x1, y1, z1, de, ii, jj, rr, ccw, turns):
        """Expand a G2/G3 arc into straight sub-moves (for the probes)."""
        if ii is None and jj is None:
            if rr is None:
                return
            # centre from the radius: two solutions, pick the shorter arc
            dx, dy = x1 - x0, y1 - y0
            d = math.hypot(dx, dy)
            if d == 0:
                return
            h = math.sqrt(max(rr * rr - (d / 2) ** 2, 0.0))
            mx, my = (x0 + x1) / 2, (y0 + y1) / 2
            sgn = 1 if (rr > 0) == ccw else -1
            cx = mx - sgn * h * dy / d
            cy = my + sgn * h * dx / d
        else:
            cx = x0 + (ii or 0.0)
            cy = y0 + (jj or 0.0)
        r0 = math.hypot(x0 - cx, y0 - cy)
        r1 = math.hypot(x1 - cx, y1 - cy)
        if r0 == 0:
            return
        a0 = math.atan2(y0 - cy, x0 - cx)
        a1 = math.atan2(y1 - cy, x1 - cx)
        sweep = a1 - a0
        if ccw:
            while sweep <= 0:
                sweep += 2 * math.pi
        else:
            while sweep >= 0:
                sweep -= 2 * math.pi
        if abs(sweep) < 1e-9:
            sweep = 2 * math.pi if ccw else -2 * math.pi
        sweep *= max(turns, 1)
        n = max(2, int(math.ceil(abs(sweep) * r0 / 0.05)))
        px, py, pz = x0, y0, z0
        for k in range(1, n + 1):
            t = k / n
            ang = a0 + sweep * t
            qx = cx + r0 * math.cos(ang)
            qy = cy + r0 * math.sin(ang)
            if k == n:
                qx, qy = x1, y1
            qz = z0 + (z1 - z0) * t
            self.moves.append(Move(feat, pz, px, py, qx, qy, de / n))
            px, py, pz = qx, qy, qz
        _ = r1

    # ----------------------------------------------------------------- stats
    def feature_volumes(self) -> dict[str, float]:
        out: dict[str, float] = defaultdict(float)
        for m in self.moves:
            out[m.feat] += m.volume
        return dict(out)

    def feature_lengths(self) -> dict[str, float]:
        out: dict[str, float] = defaultdict(float)
        for m in self.moves:
            out[m.feat] += m.length
        return dict(out)

    def layer_zs(self) -> list[float]:
        zs = sorted({round(m.z, 3) for m in self.moves})
        return zs

    def moves_at(self, z: float, tol: float = 0.01) -> list[Move]:
        return [m for m in self.moves if abs(m.z - z) <= tol]

    def support_volume(self) -> float:
        return sum(v for k, v in self.feature_volumes().items()
                   if "support" in k.lower())

    def total_volume(self) -> float:
        return sum(m.volume for m in self.moves)

    def bbox(self, feats: tuple[str, ...] | None = None) -> tuple:
        xs, ys, zs = [], [], []
        for m in self.moves:
            if feats and m.feat not in feats:
                continue
            xs += [m.x0, m.x1]
            ys += [m.y0, m.y1]
            zs.append(m.z)
        if not xs:
            return (0, 0, 0, 0, 0, 0)
        return (min(xs), min(ys), min(zs), max(xs), max(ys), max(zs))

    # ---------------------------------------------------------------- probes
    def probe_x(self, x: float, y_lo: float, y_hi: float,
                z: float | None = None, tol: float = 0.01) -> list[tuple]:
        """Crossings of the vertical line X = x inside y in [y_lo, y_hi].

        Returns a sorted list of (y, feature) tuples, one per crossing."""
        hits = []
        for m in self.moves:
            if z is not None and abs(m.z - z) > tol:
                continue
            x0, x1 = m.x0, m.x1
            if x0 == x1:
                continue
            if not (min(x0, x1) <= x <= max(x0, x1)):
                continue
            t = (x - x0) / (x1 - x0)
            yy = m.y0 + t * (m.y1 - m.y0)
            if y_lo <= yy <= y_hi:
                hits.append((yy, m.feat))
        hits.sort()
        return hits

    def probe_y(self, y: float, x_lo: float, x_hi: float,
                z: float | None = None, tol: float = 0.01) -> list[tuple]:
        """Crossings of the horizontal line Y = y inside x in [x_lo, x_hi]."""
        hits = []
        for m in self.moves:
            if z is not None and abs(m.z - z) > tol:
                continue
            y0, y1 = m.y0, m.y1
            if y0 == y1:
                continue
            if not (min(y0, y1) <= y <= max(y0, y1)):
                continue
            t = (y - y0) / (y1 - y0)
            xx = m.x0 + t * (m.x1 - m.x0)
            if x_lo <= xx <= x_hi:
                hits.append((xx, m.feat))
        hits.sort()
        return hits

    def radial_profile(self, cx: float, cy: float, rmax: float,
                       z: float | None = None, tol: float = 0.01,
                       step: float = 0.02) -> dict[str, list[tuple]]:
        """Radius bands covered by extrusion around (cx, cy).

        Returns {feature: [(r_lo, r_hi), ...]} with the bands merged."""
        bands: dict[str, list[tuple]] = defaultdict(list)
        for m in self.moves:
            if z is not None and abs(m.z - z) > tol:
                continue
            for (px, py) in ((m.x0, m.y0), (m.x1, m.y1),
                             ((m.x0 + m.x1) / 2, (m.y0 + m.y1) / 2)):
                r = math.hypot(px - cx, py - cy)
                if r <= rmax:
                    bands[m.feat].append((r, r))
        out: dict[str, list[tuple]] = {}
        for feat, rs in bands.items():
            rs.sort()
            merged = []
            for lo, hi in rs:
                if merged and lo - merged[-1][1] <= step:
                    merged[-1] = (merged[-1][0], max(merged[-1][1], hi))
                else:
                    merged.append((lo, hi))
            out[feat] = merged
        return out
