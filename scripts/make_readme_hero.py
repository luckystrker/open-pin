#!/usr/bin/env python3
"""Compose handbook/brand/hero-product.png from the Blender dark product shot.

The pin is rendered by renders/blender/render_pin.py on a dark studio sweep:
    blender --background --factory-startup \
        --python renders/blender/render_pin.py -- --only dark

This script only sets the type. It never draws or invents the product.
"""
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "renders" / "blender" / "out" / "pin_dark_hero.png"
OUT = ROOT / "handbook" / "brand" / "hero-product.png"
FONTS = ROOT / "app-v2" / "ui" / "src" / "main" / "res" / "font"
F_BOLD = FONTS / "commissioner_bold.ttf"
F_SEMI = FONTS / "commissioner_semibold.ttf"
F_MED = FONTS / "commissioner_medium.ttf"
F_MONO = FONTS / "ibm_plex_mono.ttf"

PAPER = (245, 245, 241)
MUTED = (167, 174, 176)
DIM = (99, 107, 112)
RED = (255, 90, 78)
INK = (12, 15, 16)


def font(path: Path, size: int) -> ImageFont.FreeTypeFont:
    return ImageFont.truetype(str(path), size)


def tracked(draw, xy, text, f, fill, tracking):
    """Draw uppercase type with manual letter spacing."""
    x, y = xy
    for ch in text:
        draw.text((x, y), ch, font=f, fill=fill)
        x += draw.textlength(ch, font=f) + tracking


def main():
    if not SRC.exists():
        raise SystemExit(
            f"missing {SRC}; render it with:\n"
            "  blender --background --factory-startup "
            "--python renders/blender/render_pin.py -- --only dark"
        )
    img = Image.open(SRC).convert("RGBA")
    draw = ImageDraw.Draw(img)
    w, h = img.size
    scale = w / 2400.0

    # a quiet vertical rule between the type and the pin
    x_rule = int(1090 * scale)
    draw.rectangle([x_rule, 160 * scale, x_rule + 2 * scale, 1040 * scale],
                   fill=(34, 40, 42))
    draw.rectangle([x_rule, 160 * scale, x_rule + 2 * scale, 220 * scale],
                   fill=RED)

    # eyebrow
    dot_r = 5 * scale
    cy = 120 * scale
    draw.ellipse([120 * scale - dot_r, cy - dot_r,
                  120 * scale + dot_r, cy + dot_r], fill=RED)
    tracked(draw, (150 * scale, cy - 12 * scale),
            "OPEN-SOURCE · LOCAL-FIRST · WEARABLE",
            font(F_SEMI, int(23 * scale)), MUTED, 2.4 * scale)

    # wordmark
    title = font(F_BOLD, int(220 * scale))
    draw.text((112 * scale, 430 * scale), "open-pin", font=title,
              fill=PAPER, anchor="ls")

    # tagline
    tag = font(F_SEMI, int(66 * scale))
    draw.text((118 * scale, 565 * scale), "Your conversations,",
              font=tag, fill=PAPER, anchor="ls")
    draw.text((118 * scale, 640 * scale), "remembered.",
              font=tag, fill=PAPER, anchor="ls")

    # what it is
    draw.text((120 * scale, 720 * scale),
              "A clip-on AI secretary for your conversations.",
              font=font(F_MED, int(34 * scale)), fill=PAPER, anchor="ls")

    # how it works
    body = font(F_MED, int(26 * scale))
    draw.text((120 * scale, 780 * scale),
              "Press the pin. The phone writes it down, keeps the archive,",
              font=body, fill=MUTED, anchor="ls")
    draw.text((120 * scale, 815 * scale),
              "and answers with sources.",
              font=body, fill=MUTED, anchor="ls")

    # flow line
    flow_f = font(F_MONO, int(22 * scale))
    flow_y = 935 * scale
    draw.rectangle([120 * scale, flow_y - 16 * scale,
                    122 * scale, flow_y + 6 * scale], fill=RED)
    draw.text((140 * scale, flow_y), "PIN", font=flow_f, fill=PAPER, anchor="ls")
    x = 140 * scale + draw.textlength("PIN", font=flow_f) + 16 * scale
    for label in ("→", "PHONE", "→", "YOUR CLOUD"):
        f = flow_f
        color = RED if label == "→" else PAPER
        draw.text((x, flow_y), label, font=f, fill=color, anchor="ls")
        x += draw.textlength(label, font=f) + 16 * scale

    # dimensions
    draw.text((120 * scale, 1020 * scale),
              "55 × 32 × 18 MM   ·   BLE 5   ·   500 MAH   ·   10.9 MIN OFFLINE",
              font=font(F_MONO, int(22 * scale)), fill=MUTED, anchor="ls")

    # a nearly invisible bottom fade, to match the paper in the README
    fade = Image.new("RGBA", (w, int(60 * scale)), (0, 0, 0, 0))
    fd = ImageDraw.Draw(fade)
    for y in range(fade.height):
        a = int(70 * y / max(1, fade.height - 1))
        fd.line([(0, y), (w, y)], fill=(*INK, a))
    img.alpha_composite(fade, (0, h - fade.height))

    OUT.parent.mkdir(parents=True, exist_ok=True)
    img.convert("RGB").save(OUT, optimize=True)
    print("wrote", OUT)


if __name__ == "__main__":
    main()
