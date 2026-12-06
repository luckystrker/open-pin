# Bill of materials

Estimated prices in USD, December 2026. Ranges are the spread between
listings; shipping is not included. **No purchases were made** - treat every
row as a planning figure and re-check before you buy. Sources are general
electronics distributors and the board manufacturer's own store; no regional
marketplace is assumed.

## Base build

| # | Part | Qty | Key specification | Role | USD (est.) |
|---|---|---|---|---|---|
| 1 | ESP32-S3 development board, 21 x 17.8 mm | 1 | 8 MB flash, 8 MB PSRAM, USB-C, integrated charger and power path, battery pads | microcontroller, Bluetooth LE, charger, offline storage | 7.50 - 9.50 |
| 2 | I2S MEMS microphone breakout | 1 | 3.3 V, bottom sound port, channel select | voice capture | 1.00 - 3.00 |
| 3 | I2S class-D amplifier breakout | 1 | 2.5 - 5.5 V supply, 3 W into 4 ohm | speaker drive | 1.50 - 3.00 |
| 4 | Speaker, 20 mm | 1 | 4 ohm 3 W (8 ohm 1 W also works), solder tabs | spoken answers | 0.80 - 1.50 |
| 5 | Lithium pouch cell, protected | 1 | 502535, 500 mAh, 3.7 V, 2-pin JST-PH lead | battery | 3.00 - 4.50 |
| 6 | Slide switch, SPDT | 1 | body 8.5 x 3.8 x 4 mm | power switch in series with the cell | 0.20 - 0.50 |
| 7 | Tactile switch | 2 | 6 x 6 x 5 mm, through-hole | user button; one spare | 0.10 - 0.30 |
| 8 | Red LED and 330 ohm resistor | 1 set | 3 mm, forward voltage about 2 V | privacy and status indicator | 0.10 - 0.30 |
| 9 | Passives | 1 set | 3 x 100 kohm, 2 x 100 nF | battery divider and amplifier pull-up | 0.20 - 0.50 |
| 10 | Silicone wire, 30 AWG, and heat-shrink | 1 set | about 3 x 2 m, stranded | permanent wiring | 2.00 - 3.00 |
| 11 | JST-PH 2.0 two-pin pigtail | 1 | 15 cm leads | cell to board battery pads | 0.30 - 0.70 |
| 12 | M2 x 4 screws and M2 heat-set inserts | 1 set | 4 of each, insert hole 3.3 mm | lid fastening | 0.80 - 1.50 |
| 13 | Spring-steel clip, 25 mm | 1 | badge or alligator style | clothing clip, glued into the floor recess | 0.50 - 1.00 |
| 14 | Lanyard cord and cord lock | 1 | cord 2 mm or thinner, about 1 m | carrying | 0.30 - 0.70 |
| 15 | PETG filament, 1.75 mm | about 50 g | from a 1 kg spool | shell, lid, cap, clip, light pipe | 1.00 - 1.50 |

## Bench and spare items

| # | Item | Qty | Role | USD (est.) |
|---|---|---|---|---|
| 16 | Jumper leads, 20 cm | 1 set | bench prototype only; the closed build is soldered | 1.00 - 2.00 |
| 17 | USB-C data cable | 1 | flashing, charging, console | 1.00 - 2.00 |
| 18 | Foam or double-sided tape | 1 | cell and module retention | 0.50 - 1.00 |
| 19 | Spare microphone breakout | 1 | recommended spare | 1.00 - 3.00 |

## Totals

| | Low | Typical | High |
|---|---|---|---|
| Base build (rows 1-15) | about $19 | **about $25** | about $32 |
| With bench and spare items | about $23 | **about $31** | about $40 |

## Notes

- The board's integrated charger replaces the separate charger and
  buck-converter modules an earlier revision needed, so the offline buffer and
  the Bluetooth link add no new components: the board's own flash and radio
  cover both.
- The cell is the 35 mm variant of the 502535 pack. The enclosure is sized for
  it; a longer cell does not fit beside the power switch.
- The printed clip is a zero-cost alternative to the steel one. The two share
  the same floor recess, so pick one.
- Verify the cell's connector polarity and the board's battery pad polarity
  before soldering; neither follows a standard.
