#!/usr/bin/env python3
"""Flatten slicer presets (resolve the `inherits` chain) and apply overrides.

The slicer CLI only resolves `inherits` for presets that live in its own system
profile directories, so a user preset has to be written out fully resolved.

Usage as a module:
    from flatten_preset import flatten
    cfg = flatten("process", "0.20mm Standard @BBL A1M", {"wall_loops": "3"})
"""
from __future__ import annotations

import json
import os
from pathlib import Path

RES = Path(os.environ.get("SLICER_RES",
                          r"C:/tools/BambuStudio/resources/profiles/BBL"))


def _find(kind: str, name: str) -> Path:
    d = RES / kind
    p = d / f"{name}.json"
    if p.exists():
        return p
    hits = list(d.glob(f"{name}*.json"))
    if len(hits) == 1:
        return hits[0]
    raise FileNotFoundError(f"{kind} preset not found: {name}")


def flatten(kind: str, name: str, overrides: dict | None = None) -> dict:
    """Return the fully resolved preset, child overriding parent."""
    chain = []
    cur = name
    seen = set()
    while cur:
        if cur in seen:
            raise RuntimeError(f"inherits loop at {cur}")
        seen.add(cur)
        p = _find(kind, cur)
        cfg = json.loads(p.read_text(encoding="utf-8"))
        chain.append(cfg)
        cur = cfg.get("inherits")
    out: dict = {}
    for cfg in reversed(chain):          # parent first, child last
        for k, v in cfg.items():
            if k == "inherits":
                continue
            out[k] = v
    out.pop("inherits", None)
    if overrides:
        out.update(overrides)
    return out


def write(cfg: dict, path: str | Path) -> Path:
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(cfg, indent=2), encoding="utf-8")
    return path


def apply_resolved(cfg: dict, resolved: dict[str, str]) -> dict:
    """Overlay the values the slicer itself resolves for the stock preset.

    The slicer resolves a preset chain with its own built-in defaults, which
    differ from the raw JSON chain for a handful of keys (wall generator,
    infill density, surface patterns, line widths).  A project file has to
    carry the values the slicer would actually use, so every scalar key of the
    flattened preset is replaced by the value found in a real slice.
    """
    for k, v in list(cfg.items()):
        if isinstance(v, str) and k in resolved:
            cfg[k] = resolved[k]
    return cfg


def read_config_block(gcode_path: str | Path) -> dict[str, str]:
    """Read the ; CONFIG_BLOCK of a sliced G-code file."""
    import re
    txt = Path(gcode_path).read_text(encoding="utf-8", errors="replace")
    m = re.search(r"; CONFIG_BLOCK_START(.*?); CONFIG_BLOCK_END", txt, re.S)
    if not m:
        return {}
    out: dict[str, str] = {}
    for line in m.group(1).splitlines():
        line = line.strip()
        if not line.startswith("; "):
            continue
        k, _, v = line[2:].partition(" = ")
        out[k] = v
    return out


if __name__ == "__main__":
    import sys
    kind, name = sys.argv[1], sys.argv[2]
    cfg = flatten(kind, name)
    print(json.dumps(cfg, indent=2)[:4000])
