#!/usr/bin/env python3
"""Generate the wiring diagram from the firmware's own pin map.

The diagram is not drawn from memory: the pin data is parsed out of
firmware-v2/main/pinmap.h and asserted against the net list below. If the
header gains, loses or renames a pin, this script fails instead of producing a
picture that no longer matches the firmware.

Usage:
    python handbook/wiring_diagram.py [--out handbook/wiring-diagram.png]
"""
from __future__ import annotations

import argparse
import os
import re
import sys

from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, ".."))
PINMAP = os.path.join(ROOT, "firmware-v2", "main", "pinmap.h")

# The board's own pin labels for the GPIOs this design uses. The header carries
# the same mapping in its comments; the script checks the two agree.
BOARD_LABELS = {1: "D0", 2: "D1", 3: "D2", 4: "D3", 5: "D4", 6: "D5",
                43: "D6", 44: "D7", 7: "D8", 8: "D9", 9: "D10", 38: "D11", 39: "D12", 40: "D13"}

# Net list: (module, module pin, board pin, signal name, colour key)
# "board pin" is a pinmap.h define, a rail, or None for a module-only net.
NETS = [
    ("INMP441", "SCK", "PIN_MIC_SCK", "I2S0 BCLK", "signal"),
    ("INMP441", "WS", "PIN_MIC_WS", "I2S0 LRCL", "signal"),
    ("INMP441", "SD", "PIN_MIC_SD", "I2S0 data, 100k to GND", "signal"),
    ("INMP441", "VDD", "3V3", "3.3 V, 100nF to GND", "power"),
    ("INMP441", "GND", "GND", "ground", "ground"),
    ("INMP441", "L/R", "GND", "left slot select", "ground"),
    ("MAX98357A", "BCLK", "PIN_AMP_BCLK", "I2S1 BCLK", "signal"),
    ("MAX98357A", "LRC", "PIN_AMP_LRC", "I2S1 LRCL", "signal"),
    ("MAX98357A", "DIN", "PIN_AMP_DIN", "I2S1 data", "signal"),
    ("MAX98357A", "VIN", "SW_BAT", "switched battery", "power"),
    ("MAX98357A", "SD_MODE", "left slot", "see breakout datasheet", "signal"),
    ("MAX98357A", "GND", "GND", "ground", "ground"),
    ("SPEAKER", "+", "AMP_OUT_P", "speaker drive", "signal"),
    ("SPEAKER", "-", "AMP_OUT_N", "speaker return", "signal"),
    ("CELL", "+", "SWITCH COM", "cell positive", "power"),
    ("CELL", "-", "GND", "cell negative", "ground"),
    ("SWITCH", "COM", "CELL+", "cell positive", "power"),
    ("SWITCH", "NO", "SW_BAT", "switched battery", "power"),
    ("BUTTON", "A", "PIN_BUTTON", "active low", "signal"),
    ("BUTTON", "B", "GND", "ground", "ground"),
    ("LED", "A", "R330", "anode via 330 ohm", "signal"),
    ("LED", "K", "Q1 base", "current sense", "signal"),
    ("Q1 NPN", "B", "LED K", "also 10k to GND", "signal"),
    ("Q1 NPN", "C", "PIN_LED_SENSE", "internal pull-up", "signal"),
    ("Q1 NPN", "E", "GND", "emitter", "ground"),
    ("R330", "2", "PIN_LED", "LED drive", "signal"),
    ("DIVIDER", "R1 top", "SW_BAT", "R1 = R2 = 100k", "power"),
    ("DIVIDER", "node", "PIN_BAT_ADC", "R1 / R2, 100nF to GND", "signal"),
    ("DIVIDER", "R2 bottom", "GND", "ground", "ground"),
    ("JST-PH", "check +", "CELL+", "cell lead", "power"),
    ("JST-PH", "check -", "GND", "cell lead", "ground"),
    ("BOARD", "BAT+", "SW_BAT", "board battery pad", "power"),
    ("BOARD", "BAT-", "GND", "board battery pad", "ground"),
]

COLOURS = {
    "signal": (31, 78, 121),
    "power": (176, 58, 46),
    "ground": (60, 60, 60),
}


def parse_pinmap(path: str) -> dict[str, tuple[int, str]]:
    """Return {define: (gpio, board label from the comment)}."""
    text = open(path, encoding="utf-8").read()
    out: dict[str, tuple[int, str]] = {}
    for m in re.finditer(
        r"#define\s+(PIN_[A-Z0-9_]+)\s+(\d+)\s*(?:/\*\s*([A-Za-z0-9]+)[^*]*\*/)?",
        text,
    ):
        name, gpio, label = m.group(1), int(m.group(2)), (m.group(3) or "")
        out[name] = (gpio, label)
    return out


def assert_matches(pins: dict[str, tuple[int, str]]) -> list[str]:
    """The diagram must use every pin in the header and no other pin."""
    problems: list[str] = []
    used = {net[2] for net in NETS if net[2] and net[2].startswith("PIN_")}
    declared = set(pins)
    if len({gpio for gpio, _ in pins.values()}) != len(pins):
        problems.append("GPIO collision in pinmap.h")
    for name in sorted(declared - used):
        problems.append(f"{name} is in pinmap.h but not in the diagram")
    for name in sorted(used - declared):
        problems.append(f"{name} is in the diagram but not in pinmap.h")
    for name, (gpio, label) in sorted(pins.items()):
        want = BOARD_LABELS.get(gpio)
        if label != want:
            problems.append(
                f"{name}: header says {label}, the board table says {want}"
            )
        if not label:
            problems.append(f"{name}: no board label in the header comment")
    return problems


def build_modules() -> list[tuple[str, list[tuple[str, str, str]]]]:
    """(module, [(pin, net, destination)]) in drawing order."""
    order = ["BOARD", "INMP441", "MAX98357A", "SPEAKER", "CELL", "SWITCH",
             "BUTTON", "LED", "R330", "Q1 NPN", "DIVIDER", "JST-PH"]
    if any(n[0] == "INMP441 R" for n in NETS):
        order.extend(["INMP441 R", "Adafruit 4682"])
    rows: dict[str, list[tuple[str, str, str]]] = {m: [] for m in order}
    for mod, pin, board, sig, _kind in NETS:
        dest = board
        rows[mod].append((pin, sig, dest))
    return [(m, rows[m]) for m in order]


def render(pins: dict[str, tuple[int, str]], out: str) -> None:
    dual = "PIN_SD_CLK" in pins
    width, height = 2200, 1740 if dual else 1680
    img = Image.new("RGB", (width, height), (250, 250, 250))
    d = ImageDraw.Draw(img)
    try:
        title = ImageFont.truetype("FreeSansBold.ttf", 34)
        head = ImageFont.truetype("FreeSansBold.ttf", 22)
        body = ImageFont.truetype("FreeSans.ttf", 19)
        small = ImageFont.truetype("FreeSans.ttf", 16)
    except OSError:
        title = head = body = small = ImageFont.load_default()

    d.text((40, 26), "open-pin v4  /  XIAO ESP32S3 Plus  /  Dual I2S + microSD" if dual else "open-pin wiring - generated from firmware-v2/main/pinmap.h",
           fill=(20, 20, 20), font=title)
    d.text((40, 74),
           ("Plus only. INMP441 = left. INMP441 R = right. " if dual else "XIAO ESP32-S3 primary build. ") + "Red = power, blue = signal, grey = "
           "ground. Every pin below is asserted against the firmware header.",
           fill=(70, 70, 70), font=body)

    # ---- power path strip
    y0 = 120
    d.text((40, y0), "Power path", fill=(20, 20, 20), font=head)
    chain = [("CELL +", 40), ("SWITCH", 260), ("SW_BAT", 480),
             ("BOARD BAT+", 700), ("3V3 rail", 940), ("MIC VDD", 1180)]
    for i, (label, x) in enumerate(chain):
        d.rectangle([x, y0 + 36, x + 180, y0 + 96], outline=(176, 58, 46),
                    width=2, fill=(255, 255, 255))
        d.text((x + 12, y0 + 54), label, fill=(176, 58, 46), font=body)
        if i + 1 < len(chain):
            d.line([x + 180, y0 + 66, chain[i + 1][1], y0 + 66],
                   fill=(176, 58, 46), width=3)
    # the switched cell voltage also feeds the amplifier and the divider
    d.line([570, y0 + 96, 570, y0 + 140], fill=(176, 58, 46), width=3)
    d.line([480, y0 + 140, 700, y0 + 140], fill=(176, 58, 46), width=3)
    for label, x in (("AMP VIN", 480), ("DIVIDER top", 700)):
        d.rectangle([x, y0 + 140, x + 180, y0 + 200], outline=(176, 58, 46),
                    width=2, fill=(255, 255, 255))
        d.text((x + 12, y0 + 158), label, fill=(176, 58, 46), font=body)
    d.text((940, y0 + 158),
           "The 3V3 rail comes from the board regulator; the divider node "
           "goes to D0; the ground return is the board ground pad.",
           fill=(70, 70, 70), font=small)

    # ---- module grid
    modules = build_modules()
    columns = [
        ["BOARD", "CELL", "SWITCH", "JST-PH", "DIVIDER"],
        ["INMP441", "MAX98357A", "SPEAKER"],
        ["BUTTON", "LED", "R330", "Q1 NPN"],
    ]
    if dual:
        columns[1].append("INMP441 R")
        columns[2].append("Adafruit 4682")
    by_name = dict(modules)
    col_x = [40, 780, 1520]
    row_h = 26
    for c, names in enumerate(columns):
        y = 380
        for name in names:
            rows = by_name[name]
            h = 44 + row_h * len(rows)
            d.rectangle([col_x[c], y, col_x[c] + 660, y + h],
                        outline=(40, 40, 40), width=2, fill=(255, 255, 255))
            d.text((col_x[c] + 12, y + 8), name, fill=(20, 20, 20), font=head)
            for i, (pin, sig, dest) in enumerate(rows):
                py = y + 40 + i * row_h
                kind = "signal"
                for mod, p2, b2, s2, k2 in NETS:
                    if mod == name and p2 == pin:
                        kind = k2
                        break
                d.text((col_x[c] + 14, py), pin, fill=(30, 30, 30), font=body)
                d.text((col_x[c] + 150, py), "->", fill=(120, 120, 120), font=body)
                d.text((col_x[c] + 190, py), dest, fill=COLOURS[kind], font=body)
                d.text((col_x[c] + 400, py), sig, fill=(90, 90, 90), font=small)
            y += h + 22

    # ---- pin map table
    px, py = 40, 1260
    d.text((px, py), "Pin map, asserted against pinmap.h", fill=(20, 20, 20),
           font=head)
    py += 36
    for name, (gpio, label) in sorted(pins.items(), key=lambda kv: kv[1][0]):
        d.text((px, py), name, fill=(30, 30, 30), font=body)
        d.text((px + 220, py), f"GPIO {gpio}", fill=COLOURS["signal"], font=body)
        d.text((px + 380, py), f"board pin {label}", fill=(70, 70, 70), font=body)
        py += 26

    d.text((40, height - 46),
           "Rails: 3V3 from the board, SW_BAT = cell positive after the slide "
           "switch, AMP_OUT_P/N from the amplifier output. Regenerate with "
           "python handbook/wiring_diagram.py" + (" --dual" if dual else ""),
           fill=(70, 70, 70), font=small)
    img.save(out)
    print(f"wrote {out}")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dual", action="store_true")
    ap.add_argument("--out")
    args = ap.parse_args()

    pins = parse_pinmap(PINMAP)
    if args.dual:
        pins.update(parse_pinmap(os.path.join(os.path.dirname(PINMAP), "pinmap_plus.h")))
        NETS.extend([
            ("INMP441 R", "SCK", "PIN_MIC_SCK", "shared BCLK", "signal"),
            ("INMP441 R", "WS", "PIN_MIC_WS", "shared WS", "signal"),
            ("INMP441 R", "SD", "PIN_MIC_SD", "shared data, one 100k", "signal"),
            ("INMP441 R", "VDD", "3V3", "100nF to GND", "power"),
            ("INMP441 R", "GND", "GND", "ground", "ground"),
            ("INMP441 R", "L/R", "3V3", "right slot select", "power"),
            ("Adafruit 4682", "3V", "3V3", "3.3 V only", "power"),
            ("Adafruit 4682", "GND", "GND", "ground", "ground"),
            ("Adafruit 4682", "CLK", "PIN_SD_CLK", "SDMMC clock", "signal"),
            ("Adafruit 4682", "CMD / SI", "PIN_SD_CMD", "command", "signal"),
            ("Adafruit 4682", "D0 / SO", "PIN_SD_DAT0", "data", "signal"),
            ("Adafruit 4682", "D1, D2, D3", "no GPIO", "see pull-ups in v4 guide", "signal"),
        ])
    if not args.out:
        args.out = os.path.join(HERE, "wiring-v4.png" if args.dual else "wiring-diagram.png")
    if not pins:
        print("no PIN_ defines found in pinmap.h", file=sys.stderr)
        return 1
    problems = assert_matches(pins)
    if problems:
        print("the diagram does not match the firmware pin map:", file=sys.stderr)
        for p in problems:
            print("  " + p, file=sys.stderr)
        return 1
    print(f"asserted {len(pins)} pins from {PINMAP}")
    render(pins, args.out)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
