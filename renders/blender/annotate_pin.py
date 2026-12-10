#!/usr/bin/env python3
"""Draw the one-line feature callouts on the Blender annotated render.

The render itself is produced by render_pin.py, which also writes the screen
coordinates of every callout point for the exact camera. This script only adds
type: no geometry, no fake features.
"""
from __future__ import annotations

import json
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "renders" / "blender" / "out"
FONTS = ROOT / "app-v2" / "ui" / "src" / "main" / "res" / "font"
F_SEMI = FONTS / "commissioner_semibold.ttf"
F_MONO = FONTS / "ibm_plex_mono.ttf"

INK = (16, 20, 23)
MUTED = (92, 100, 104)
RED = (201, 43, 34)
LINE = (120, 126, 128)


def font(path: Path, size: float) -> ImageFont.FreeTypeFont:
    return ImageFont.truetype(str(path), max(8, int(round(size))))


def draw_label(draw, point, text, offset, scale, align="left"):
    x, y = point
    tx, ty = x + offset[0] * scale, y + offset[1] * scale
    draw.line([(x, y), (tx, ty)], fill=LINE, width=max(1, int(2 * scale)))
    r = max(2, int(4 * scale))
    draw.ellipse([x - r, y - r, x + r, y + r], fill=INK)
    f = font(F_SEMI, 34 * scale)
    if align == "left":
        draw.text((tx + 10 * scale, ty), text, font=f, fill=INK, anchor="lm")
    elif align == "right":
        draw.text((tx - 10 * scale, ty), text, font=f, fill=INK, anchor="rm")
    else:
        draw.text((tx, ty), text, font=f, fill=INK, anchor="mm")


def annotate_front():
    img = Image.open(OUT / "pin_annotated.png").convert("RGBA")
    data = json.loads((OUT / "pin_annotated_points.json").read_text())
    points = data["points"]
    scale = img.width / 2200.0
    draw = ImageDraw.Draw(img)

    draw_label(draw, points["speaker"], "SPEAKER", (-250, -185), scale, "right")
    draw_label(draw, points["button"], "PRESS TO RECORD", (200, -145), scale)
    draw_label(draw, points["led"], "PRIVACY LED", (200, 45), scale)
    draw_label(draw, points["mic"], "MIC", (0, -180), scale, "center")
    draw_label(draw, points["usb"], "USB-C", (-220, 190), scale, "right")
    draw_label(draw, points["lanyard"], "LANYARD EAR", (190, 150), scale)

    # the one-line fact strip; the figure is deliberately left uncluttered
    w, h = img.size
    f = font(F_MONO, 24 * scale)
    draw.text((70 * scale, h - 58 * scale),
              "55 × 32 × 18 mm   ·   500 mAh   ·   BLE 5   ·   10.9 min offline",
              font=f, fill=MUTED, anchor="lm")
    draw.rectangle([70 * scale, h - 92 * scale, (70 + 18) * scale, h - 88 * scale],
                   fill=RED)

    out = OUT / "pin_annotated.png"
    img.convert("RGB").save(out, optimize=True)
    print("wrote", out)


def annotate_back():
    img = Image.open(OUT / "pin_back.png").convert("RGBA")
    data = json.loads((OUT / "pin_back_points.json").read_text())
    points = data["points"]
    scale = img.width / 1800.0
    draw = ImageDraw.Draw(img)
    draw_label(draw, points["clip"], "METAL CLIP", (-230, 160), scale, "right")
    w, h = img.size
    f = font(F_MONO, 22 * scale)
    draw.text((70 * scale, h - 52 * scale),
              "METAL CLIP SHOWN LIFTED 1.1 MM FOR CLARITY",
              font=f, fill=MUTED, anchor="lm")
    out = OUT / "pin_back.png"
    img.convert("RGB").save(out, optimize=True)
    print("wrote", out)


def crop_detail():
    path = OUT / "pin_detail.png"
    img = Image.open(path).convert("RGB")
    side = img.height
    img.crop((0, 0, side, side)).save(path, optimize=True)
    print("wrote", path, f"({side} x {side})")


def main():
    annotate_front()
    annotate_back()
    crop_detail()


if __name__ == "__main__":
    main()
