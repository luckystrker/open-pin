"""Compose the README hero image from real emulator screenshots.

Run after `scripts/capture_app.py` has produced the screenshots:

    python scripts/make_readme_hero.py
"""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parents[1]
SHOTS = ROOT / "handbook/screenshots"
OUT = ROOT / "handbook/brand/hero.png"
W, H = 2400, 1100


def font(name, size):
    for candidate in (Path(r"C:\Windows\Fonts") / name, Path(name)):
        if candidate.exists():
            return ImageFont.truetype(str(candidate), size)
    return ImageFont.load_default()


def gradient():
    img = Image.new("RGB", (W, H))
    top = (4, 31, 29)
    bottom = (15, 118, 110)
    for y in range(H):
        t = y / (H - 1)
        c = tuple(int(top[i] + (bottom[i] - top[i]) * t) for i in range(3))
        draw = ImageDraw.Draw(img)
        draw.line([(0, y), (W, y)], fill=c)
    # soft radial glow in the upper right
    glow = Image.new("L", (W, H), 0)
    gd = ImageDraw.Draw(glow)
    gd.ellipse([1450, -350, 2650, 850], fill=90)
    glow = glow.filter(ImageFilter.GaussianBlur(220))
    mint = Image.new("RGB", (W, H), (94, 234, 212))
    img = Image.composite(mint, img, glow.point(lambda v: int(v * 0.45)))
    return img


def rounded_phone(path, height):
    shot = Image.open(path).convert("RGBA")
    width = int(shot.width * height / shot.height)
    shot = shot.resize((width, height), Image.LANCZOS)
    radius = int(width * 0.11)
    mask = Image.new("L", (width, height), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, width - 1, height - 1], radius, fill=255)
    body = Image.new("RGBA", (width + 12, height + 12), (0, 0, 0, 0))
    ImageDraw.Draw(body).rounded_rectangle(
        [0, 0, body.width - 1, body.height - 1], radius + 6, fill=(255, 255, 255, 230)
    )
    body.paste(shot, (6, 6), mask)
    return body


def add_shadow(base, card, xy, angle):
    pad = 80
    shadow = Image.new("RGBA", (card.width + pad * 2, card.height + pad * 2), (0, 0, 0, 0))
    alpha = card.split()[-1]
    shape = Image.new("RGBA", card.size, (0, 0, 0, 0))
    shape.putalpha(alpha.point(lambda v: int(v * 0.55)))
    shadow.paste(shape, (pad, pad), shape)
    shadow = shadow.filter(ImageFilter.GaussianBlur(26)).rotate(angle, resample=Image.BICUBIC, expand=True)
    base.alpha_composite(shadow, (xy[0] - shadow.width // 2 + card.width // 2,
                                  xy[1] - shadow.height // 2 + card.height // 2))


def main():
    OUT.parent.mkdir(parents=True, exist_ok=True)
    img = gradient().convert("RGBA")
    draw = ImageDraw.Draw(img)

    # decorative dot grid
    for y in range(110, 1040, 34):
        for x in range(80, 820, 34):
            draw.ellipse([x, y, x + 3, y + 3], fill=(94, 234, 212, 50))

    # left copy
    draw.rounded_rectangle([120, 220, 640, 278], 29, outline=(94, 234, 212, 180), width=2)
    draw.text((145, 234), "OPEN-SOURCE WEARABLE AI SECRETARY",
              font=font("segoeuib.ttf", 22), fill=(204, 251, 241))

    draw.text((112, 330), "open-pin", font=font("segoeuib.ttf", 190),
              fill=(250, 250, 249))
    draw.text((120, 540), "Record. Transcribe. Remember.",
              font=font("segoeui.ttf", 56), fill=(204, 251, 241))
    draw.text((120, 612), "Ask. Automate.",
              font=font("segoeui.ttf", 56), fill=(204, 251, 241))
    draw.text((122, 720), "A BLE pendant that turns your phone into the hub:",
              font=font("segoeui.ttf", 30), fill=(153, 246, 228))
    draw.text((122, 764), "your keys, your archive, your agents.",
              font=font("segoeui.ttf", 30), fill=(153, 246, 228))

    draw.rounded_rectangle([122, 860, 470, 924], 32, fill=(4, 47, 46, 190))
    draw.text((150, 876), "Pendant  →  Phone  →  Your cloud",
              font=font("segoeuib.ttf", 24), fill=(94, 234, 212))

    # fan of real screens
    specs = [
        ("02-device-connected.png", 740, (1215, 610), -7),
        ("03-capture.png", 760, (1510, 585), -2.5),
        ("05-archive.png", 760, (1805, 580), 2.5),
        ("10-confirmation.png", 740, (2095, 610), 7),
    ]
    for name, height, center, angle in specs:
        card = rounded_phone(SHOTS / name, height).rotate(angle, resample=Image.BICUBIC, expand=True)
        add_shadow(img, card, center, angle)
        img.alpha_composite(card, (center[0] - card.width // 2, center[1] - card.height // 2))

    # fade the bottom edge into the surface colour
    fade = Image.new("RGBA", (W, 120), (0, 0, 0, 0))
    for y in range(120):
        alpha = int(210 * (y / 119))
        ImageDraw.Draw(fade).line([(0, y), (W, y)], fill=(12, 10, 9, alpha))
    img.alpha_composite(fade, (0, H - 120))

    img.convert("RGB").save(OUT, optimize=True)
    print(OUT)


if __name__ == "__main__":
    main()
