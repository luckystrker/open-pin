"""Generate a top-view assembly key from the CAD component envelopes."""
from PIL import Image, ImageDraw, ImageFont
from build import OUT, SCREWS, L, W, MIC, envelopes

parts = envelopes()
paper, ink, muted, accent = "#FAF7F1", "#222824", "#585C58", "#BD3528"
image = Image.new("RGB", (1700, 850), paper)
d = ImageDraw.Draw(image)


def label(x, y, text, size, color=ink, bold=False, anchor="mm"):
    font = ImageFont.truetype("FreeSansBold.ttf" if bold else "FreeSans.ttf", size)
    d.text((x, y), text, color, font=font, anchor=anchor)


label(50, 64, "open-pin", 42, bold=True, anchor="lm")
label(1648, 64, "КОРПУС  V3     /     ВИД СВЕРХУ     /     ММ", 21, muted, True, "rm")
d.line((50, 110, 1650, 110), "#C8C3B9", 2)
for i, items in enumerate([
    [("cell", "LiPo 1S", "#F8E3B1"), ("connector", "Разъём", "#FFFFFF"),
     ("switch", "Питание", "#FFFFFF"), ("actuator_sweep", "", "#454743"),
     ("amp", "MAX98357A", "#BAE0D6")],
    [("board", "XIAO", "#BAE0D6"), ("usb", "", "#818886"),
     ("speaker", "Динамик", "#D8D6CF"), ("mic", "INMP441", "#BAE0D6"),
     ("button", "", "#CC4332"), ("led", "", "#CC4332")],
]):
    x0, y0 = 50 + 830*i, 654

    def pt(x, y):
        return x0 + round(x*10), y0 - round(y*10)

    def rect(x, y, w, h, color, r=8, border=ink):
        d.rounded_rectangle((pt(x, y+h), pt(x+w, y)), r, color, border, 2)

    def circle(x, y, diam, color, border=ink):
        r = diam/2
        d.ellipse((pt(x-r, y+r), pt(x+r, y-r)), color, border, 2)

    label(x0, 163, ("01    Нижний слой", "02    Настил и крышка")[i], 31, bold=True, anchor="lm")
    rect(69, 16, 6.5, 11, "#DED9D0", 20)
    circle(72.7, 21.5, 2.6, paper)
    rect(0, 0, L, W, "#DED9D0", 70)
    rect(1.8, 1.8, L-3.6, W-3.6, "white", 52, "#A19C92")
    for x, y in SCREWS:
        circle(x, y, 6.4, "#DED9D0", "#A19C92")
        circle(x, y, 3.3, "#A19C92")
    if i == 0:
        for x in (1.8, 65.8):
            rect(x, 10, 2.4, 23, "#DED9D0", 2, "#A19C92")
    else:
        d.polygon([pt(x, y) for x, y in [(2.3,9),(8.5,9),(8.5,2.3),(61.5,2.3),
            (61.5,9),(67.7,9),(67.7,32),(2.3,32)]], "#F1EFE9")
    for name, text, color in items:
        b = parts[name].val().BoundingBox()
        x, y = b.center.x, b.center.y
        if name in ("speaker", "led"):
            circle(x, y, b.xlen, color)
        else:
            rect(b.xmin, b.ymin, b.xlen, b.ylen, color)
        if text:
            if name == "mic":
                y += 3
            label(*pt(x, y), text, 16 if name == "switch" else 23, bold=True)
    label(*pt(35, -3.2), "USB-C", 20, muted, True)
    if i == 1:
        circle(*MIC, 2, ink)
        label(*pt(47, 15.6), "LED", 17, accent, True)
        label(*pt(55, 7.3), "Кнопка", 19, accent, True)
        label(*pt(35, 38), "Выход антенны", 19, muted, True)
        d.line((pt(35, 40), pt(35, 43)), accent, 4)
    for n, note in enumerate([
        ("Проверьте ход выключателя и выход проводов.", "Оставьте зазор между батареей и настилом."),
        ("Микрофон, LED и динамик закрепите на крышке.", "Совместите акустический порт с отверстием Ø2."),
    ][i]):
        label(x0, 750+36*n, note, 24, muted, anchor="lm")

image.save(OUT / "layout.png")
