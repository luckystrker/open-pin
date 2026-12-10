#!/usr/bin/env python3
"""Add the colourway names and filament swatches to the Blender line-up."""
from __future__ import annotations

from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "renders" / "blender" / "out"
FONTS = ROOT / "app-v2" / "ui" / "src" / "main" / "res" / "font"
F_SEMI = FONTS / "commissioner_semibold.ttf"
F_MONO = FONTS / "ibm_plex_mono.ttf"

INK = (16, 20, 23)
MUTED = (99, 107, 112)
LINE = (206, 199, 188)
RED = (201, 43, 34)

ROWS = [
    ("PAPER + RED", ("#F0EBE0", "#F7F4EC", "#D2342B")),
    ("SIGNAL RED", ("#D2342B", "#DE392F", "#F5F5F1")),
    ("INK + RED", ("#15191B", "#202629", "#FF5A4E")),
]


def rgb(hex_value: str):
    h = hex_value.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def font(path: Path, size: int):
    return ImageFont.truetype(str(path), size)


def main():
    img = Image.open(OUT / "pin_colorways.png").convert("RGBA")
    draw = ImageDraw.Draw(img)
    w, h = img.size
    cell = w // 3
    scale = w / 2400.0

    # a quiet caption, then a rule, then the three colourway labels
    draw.text((60 * scale, 54 * scale), "SUGGESTED FILAMENT COLOURWAYS",
              font=font(F_MONO, int(26 * scale)), fill=MUTED, anchor="lm")
    draw.rectangle([60 * scale, 84 * scale, (60 + 22) * scale, 88 * scale],
                   fill=RED)
    draw.line([(60 * scale, 820 * scale), (w - 60 * scale, 820 * scale)],
              fill=LINE, width=max(1, int(2 * scale)))

    name_font = font(F_SEMI, int(54 * scale))
    for i, (name, colors) in enumerate(ROWS):
        cx = cell * i + cell // 2
        draw.text((cx, 895 * scale), name, font=name_font, fill=INK, anchor="mm")
        sw = int(28 * scale)
        gap = int(12 * scale)
        total = sw * 3 + gap * 2
        x = cx - total // 2
        y = 975 * scale
        for color in colors:
            draw.rectangle([x, y, x + sw, y + sw], fill=rgb(color))
            draw.rectangle([x, y, x + sw, y + sw], outline=(255, 255, 255, 150),
                           width=max(1, int(scale)))
            x += sw + gap

    out = OUT / "pin_colorways.png"
    img.convert("RGB").save(out, optimize=True)
    print("wrote", out)


if __name__ == "__main__":
    main()
