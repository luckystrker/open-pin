# open-pin — Hardware Wiring & Assembly Guide (v1)

Stage: `hw-enclosure` · Date: 2026-12-06 · Baseline: [`docs/spec.md`](spec.md) §4 (hardware), §9 (enclosure), §11.4 (ENC acceptance) · [`docs/bom.md`](bom.md) (modules, prices).
Companion CAD: [`enclosure/openpin_case.py`](../enclosure/openpin_case.py) (parametric CadQuery; STL+STEP exports in `enclosure/`).

**Variant A (ESP32-S3-DevKitC-1 N16R8) is the primary build.** Variant B (XIAO ESP32-S3) is the parametric compact alternative. All coordinates in the layout tables are **cavity-local millimetres**: origin at the inner floor corner, X = length (toward the USB end for A), Y = width, Z = up. Global model coordinates = local + wall thickness on each axis.

---

## 1. Variant A — ESP32-S3-DevKitC-1 baseline

### 1.1 Module ↔ GPIO table (exactly per spec §4.1)

| Signal | GPIO | Direction / peripheral | Notes |
|---|---|---|---|
| INMP441 SCK (BCLK) | **4** | I2S0 RX bit clock | mic on I2S0, RX |
| INMP441 WS (LRCL) | **5** | I2S0 RX word select | |
| INMP441 SD | **6** | I2S0 RX data in | mic `L/R` pin → GND (left slot) |
| MAX98357A BCLK | **15** | I2S1 TX bit clock | amp on I2S1, TX |
| MAX98357A LRC | **16** | I2S1 TX word select | |
| MAX98357A DIN | **17** | I2S1 TX data out | |
| Button | **7** | input, internal pull-up, to GND | RTC-capable → deep-sleep wake (phase 2); debounce 30 ms; short <800 ms, long ≥800 ms |
| Status LED (red) | **8** | output, active high, 330 Ω to GND | solid = capturing (privacy invariant); patterns per spec §5.3 |
| Battery voltage | **1** | ADC1_CH0 | 100 k/100 k divider from VSYS + 100 nF; max 2.1 V at 4.2 V cell; calibrate in firmware |
| Reserved I2C SDA | 9 | — | future expansion, not populated in v1 |
| Reserved I2C SCL | 10 | — | |

Avoided pins: 0, 3 (straps), 19/20 (native USB), 26–32 (flash), 35–37 (octal PSRAM on N16R8), 43/44 (UART0 console), 45/46 (straps). Onboard WS2812 (GPIO48 v1.0 / GPIO38 v1.1) optional, not required.
I2S: 16 kHz, 16-bit, mono, Philips format, left slot. **Half-duplex: mic muted while the speaker plays.**

### 1.2 Power path (spec §4.1 default — implemented as specified)

```
LiPo(+) ─ TP4056 B+ ─ [DW01 protection] ─ OUT+ ─ slide switch ─ VSYS ─┬─ TPS63020 IN → 3.3V OUT ─→ DevKit "3V3" pin
                                                                      └─ MAX98357A VIN (2.5–5.5 V, raw VSYS)
TP4056 USB-C ← 5 V charger (device switch OFF while charging)
Battery sense: VSYS ─ 100k ─┬─ 100k ─ GND,  ┬─ 100nF ─ GND → GPIO1 (ADC1_CH0)
```

- **TP4056 charge current:** replace Rprog **1.2 kΩ → 3 kΩ** (≈400 mA ≈ 0.5 C for the 800 mAh cell). Rprog is the resistor marked `122` next to the TP4056 chip; fit `302` (3 kΩ). Default 1 A modules are only acceptable for ≥1000 mAh cells. **Do this before the first charge.**
- **TPS63020 module: set output to 3.3 V** (jumper/pad per module silkscreen; verify with multimeter before connecting the DevKit). Feed the DevKit `3V3` pin — this bypasses clone LDO variance (some AMS1117-class LDOs drop ~1 V and are unusable from a 3.7 V cell) and keeps regulation down to ~2.7 V cell voltage.
- **MAX98357A VIN on raw VSYS** (battery side of the switch, 3.0–4.2 V) — not the 3.3 V rail: full speaker headroom, and the amp's current spikes do not modulate the MCU rail.
- **Operating rule (kept as spec default): power switch OFF before plugging USB.** TP4056 modules have no power-path/load-sharing; with the switch ON, the DevKit's onboard LDO (from USB 5 V) and the TPS63020 would both drive the 3.3 V rail.
  *Why no series diode was added:* a Schottky in the 3.3 V rail drops ~0.3 V (≈9 %) — outside the required 3.3 V ±5 % under 500 mA bursts; an ideal-diode controller adds cost/complexity for no v1 benefit. The switch-OFF rule is the spec-sanctioned simplest safe solution. Variant B avoids the issue entirely (integrated charger with power path).
- **Battery divider:** 100 kΩ from VSYS to the GPIO1 node, 100 kΩ from node to GND, 100 nF from node to GND. Mount the divider close to the DevKit GPIO1 end; keep the node wire short. 4.2 V cell → 2.1 V at the ADC (within range). Firmware calibrates (FW-01, ±100 mV).
- GND: common star at the TPS63020 GND / DevKit GND; battery B−, TP4056 OUT−, TPS GND, DevKit GND, amp GND, mic GND, button, LED cathode all join it.

### 1.3 MAX98357A SD_MODE / GAIN

- `SD_MODE` must be **high (enabled, ≥1.4 V)**. Most breakouts pull it up to VIN — **verify the purchased module** (measure or inspect the pull-up). If floating, add 100 kΩ from SD_MODE to VIN (spare 100 k in BOM row 11).
- `GAIN`: leave at breakout default (≈9 dB). Do not strap the GAIN pin.
- Speaker: 4 Ω 3 W ⌀20 mm on the amp output tabs (8 Ω 1 W acceptable, quieter). Polarity is not critical for a single speaker.

### 1.4 Internal layout — Variant A (matches `openpin_case.py` defaults)

Cavity: **81 × 36 × 18 mm** (outer 85 × 40 × 22, wall 2.0, lid 2.0).

| Item | Footprint / center (local mm) | Z (local) | Mounting |
|---|---|---|---|
| DevKitC-1 (69 × 25.5) | x 0..69, y 5.25..30.75; **antenna at x=0 end**, USB-C at x=69 end | PCB underside 7.5 | front rail (y 3.05..5.25, z 0..7.0) + 0.5 mm foam tape; rear posts ⌀4 at (2.5, 29), (52, 29) |
| LiPo 603040 (40 × 30 × 6) | x 8..48, y 6..36 (against rear wall) | 0..6 | pocket ribs 1.2 × 3 mm + foam tape on top; DevKit clamps above |
| TP4056 USB-C (27 × 17) | x 54..81, y 3..20; connector faces +X wall | on 1.5 mm printed pedestal | double-sided tape; USB cutout 12 × 7 mm, z 1.2..8.2, centered y 11.5 |
| TPS63020 (21 × 16) | x 54..75, y 20..36 | floor | retention ribs (front + left), tape |
| Slide switch SS-12D00 | body x 18..26.7, y 0..4.3 | 2..6.5 | printed pocket ribs on Y0 wall; knob slot 5.4 × 2.9 mm through wall |
| **Lid shelf** (amp/mic/button/LED) | plate x 26..57, y 0..36 | 12.6..13.6 | hangs from lid on 9 posts ⌀4; wire notches 6 × 2 mm at rear edge (x 30..36, 48..54) |
| MAX98357A (18 × 18) | x 28..46, y 14..32 | on shelf, 13.6..16.6 | tape/hot-glue to shelf |
| INMP441 (14 × 10) | x 42..56, y 0..10; **port at (49, 5)** | on shelf, 13.6..16.6 | tape; ⌀1.5 mm lid port directly above |
| Tact button 6×6×5 | center (50, 24) | on shelf, 13.6..18.6 | stem enters printed cap bore; ⌀8 mm lid hole + snap cap |
| LED red 3 mm | center (50, 15) | on shelf, dome into lid | ⌀3.2 mm lid hole; 330 Ω inline in the wire |
| **Lid speaker platform** | plate x 61..80.5, y 1.5..30 | 12.6..13.8 | hangs from lid on 3 posts ⌀4 |
| Speaker ⌀20 | center (71, 18) | 13.8..17.8 (+gasket) | foam gasket ≤0.5 mm to lid; lid ring ID 20.8 / OD 22.4; ⌀20 mm hex grille (⌀1.5 holes, 3 mm pitch) |
| M2 heat-set bosses ×4 | (3, 0.5), (3, 35.4), (48, 2), (78, 35.4) | 0..18 | ⌀6 (rear-right ⌀5.5); insert hole ⌀3.3 × 4.5 deep; M2×4 screws from lid, counterbore ⌀4.2 × 0.8 |
| Lanyard cord tube | center (12, 2.6), OD 5 / ID 3.2 | floor → lid line | ⌀3.2 holes in floor and lid; accepts ≤2 mm cord |
| Clip recess (floor outer) | center (40.5, 18), 26 × 14 × 0.6 deep | outer face | adhesive-mounted metal badge clip (no through-holes → no battery puncture risk) |

Notes:
- Rear boss Y positions are anchored to the outer face (global Y = 37.4) so lid counterbores stay inside the lid at any wall thickness.
- The DevKit antenna end (x 0..6) is kept clear of metal above it; the battery starts at x 8 and sits ≥3 mm below the antenna plane. Verify RSSI at the bench (FW criteria).
- **No external cutout for the DevKit USB ports** (deviation, see §5): flashing/provisioning is done with the lid open (4 screws). The spec-required USB-C cutout is the TP4056 charge port.

### 1.5 Wiring — Variant A (runs fit the enclosure)

Wire: **30 AWG silicone** for signals, **26 AWG** for power runs (BOM row 13). Solder directly into the DevKit header holes (no tall pin headers in the closed build — Dupont jumpers are bench-prototype only and will not fit). **Trim solder tails flush on the DevKit underside** (≤0.5 mm) — the battery sits 1.0 mm below the PCB.

| Run | From → To | Length (cut) | Qty | Routing |
|---|---|---|---|---|
| Mic I2S | DevKit GPIO4/5/6 → INMP441 SCK/WS/SD | 80 mm | 3 | up through shelf rear notch (x 48..54) |
| Mic power | DevKit 3V3 / GND → INMP441 VDD / GND (+ L/R→GND at the mic) | 80 mm | 2 | same notch |
| Amp I2S | DevKit GPIO15/16/17 → MAX98357A BCLK/LRC/DIN | 70 mm | 3 | up through shelf rear notch (x 30..36) |
| Amp power | VSYS splice → MAX VIN; GND star → MAX GND | 90 mm | 2 | 26 AWG; along Y0 channel, up to shelf |
| Speaker | MAX OUT± → speaker tabs | 60 mm | 2 | twisted pair; shelf → platform gap (x 57..61) |
| Button | DevKit GPIO7 / GND → tact switch | 60 mm | 2 | up through rear notch |
| LED | DevKit GPIO8 → 330 Ω → LED anode; cathode → GND | 60 mm | 2 | resistor inline, heat-shrink |
| Battery sense | VSYS → 100k → GPIO1 node; node → 100k → GND; node → 100nF → GND | 50 mm leads | — | divider mounted near DevKit GPIO1 end |
| Charge path | TP4056 B+/B− → battery JST-PH pigtail | 40 mm | 2 | 26 AWG; **verify polarity** (§3) |
| Switch | TP4056 OUT+ → switch COM; switch NO → VSYS splice | 50 + 30 mm | 2 | 26 AWG; Y0 channel (y 0..6 strip) |
| 3.3 V rail | TPS63020 OUT → DevKit `3V3` pin; TPS IN ← VSYS; GND star | 80 / 30 / 60 mm | 3 | 26 AWG; TPS → DevKit along rear |

Total wire ≈ 1.2 m of 30 AWG + 0.5 m of 26 AWG — inside the BOM 3×2 m set. Keep runs flat against the floor/walls; no wire may cross the battery top face outside the foam tape, and none may pinch at the lid rim (route inside the cavity, through the shelf notches).

---

## 2. Variant B — XIAO ESP32-S3 compact build

### 2.1 Module ↔ GPIO table (exactly per spec §4.2)

| Signal | GPIO | XIAO pin | Notes |
|---|---|---|---|
| INMP441 SCK | 4 | D3 | I2S0 RX |
| INMP441 WS | 5 | D4 | |
| INMP441 SD | 6 | D5 | L/R → GND |
| MAX98357A BCLK | 7 | D8 | I2S1 TX |
| MAX98357A LRC | 8 | D9 | |
| MAX98357A DIN | 9 | D10 | |
| Button | 2 | D1 | pull-up, to GND, RTC wake capable |
| Status LED | 43 | D6 | UART0 TX default — **move console to USB-CDC** (`serialInterface USB_SERIAL_JTAG`) |
| Battery ADC | 1 | D0 | ADC1_CH0, external 100 k/100 k divider from BAT+ (XIAO S3 has no internal VBAT sense) |
| Spare | 3 (D2), 44 (D7) | | GPIO3 is a strapping pin — leave unused |

### 2.2 Power path — Variant B

```
LiPo(+) ─ slide switch ─ BAT+ pad (XIAO) ─ [integrated charger + power path] ─ 3V3 rail ─ DevKit-equivalent loads
                                    └─ MAX98357A VIN (raw switched BAT+, 3.0–4.2 V)
Battery sense: BAT+ (switched side) ─ 100k ─┬─ 100k ─ GND, ┬─ 100nF ─ GND → GPIO1 (D0)
XIAO USB-C ← 5 V charger (onboard charger; no switch-OFF rule needed)
```

- No TP4056 / TPS63020. Slide switch in series with BAT+ (battery → switch → BAT+ pad).
- Divider on the **switched** BAT+ side: no standby drain through the divider when OFF.
- **Verify Seeed's fixed charge current is ≤1 C of the 500 mAh cell (≤500 mA) before purchase** (spec §4.2).
- Amp VIN on raw switched BAT+ (same rationale as A). Mic VDD from XIAO 3V3.
- LED on GPIO43 requires the console on USB-CDC (firmware board profile `xiao_s3` handles this).

### 2.3 Internal layout — Variant B (matches script defaults)

Cavity: **52 × 29 × 13 mm** (outer 55 × 32 × 16, wall **1.5** = 3 × 0.4 mm perimeters, lid 1.5).

| Item | Footprint / center (local mm) | Z (local) | Mounting |
|---|---|---|---|
| LiPo 502535 (35 × 25 × 5) | x 6..41, y 2..27 (centered) | 0..5 | pocket ribs + foam tape |
| MAX98357A (18 × 18) | x 6..24, y 3..21 | 5.2..8.0 | 0.2 mm foam on battery top, taped |
| INMP441 (14 × 10) | x 27..41, y 3..13; **port at (34, 5)** | 5.2..8.0 | same deck; port passes through shelf (⌀1.9) + lid (⌀1.5) |
| XIAO ESP32-S3 (21 × 17.5) | x 4..25, y 4..21.5; **USB faces −X wall**, antenna at x=25 end | PCB underside 8.6, top 12.1 | foam stack: battery / 0.2 / amp+mic / 0.6 / XIAO / 0.9 / lid |
| **Lid speaker shelf** | plate x 28..52, y 0..29 | 8.2..9.0 | hangs from lid on 6 posts ⌀4 |
| Speaker ⌀20 | center (38.5, 14.5) | 9.0..13.0 | 0.3 mm foam gasket (compressed by lid); ⌀20 grille |
| Button pedestal + 6×6×5 | pedestal center (49, 25.5), 6 × 6 hollow | pedestal 0..8.0; button 8..13 | stem reaches lid line; printed cap |
| LED pedestal + 3 mm LED | center (48, 18), ⌀4.5 hollow | pedestal 0..8.0; LED 8..13 | ⌀3.2 lid hole |
| Slide switch SS-12D00 | body x 47.7..52, y 6..14.7 | 2..6.5 | pocket ribs on +X end wall; knob slot 5.4 × 2.9 |
| M2 bosses ×4 | (3, 3) ⌀5.5, (3, 26) ⌀5.5, (48.8, 3.2) ⌀5.5, (43.6, 25.8) ⌀5 | 0..13 | insert ⌀3.3 × 4.5; M2×4 screws |
| Lanyard cord tube | center (3, 14.5), OD 5 / ID 3.2 | floor → lid | ⌀3.2 holes floor + lid |
| XIAO USB-C notch | −X wall, y 6.75..18.75 | z 8..13 (open top) + matching lid edge notch | **slim USB-C cable required: overmold ≤6 mm height** |
| Clip recess (floor outer) | center (26, 14.5), 26 × 14 × 0.5 | outer face | adhesive metal clip |

Notes: the XIAO antenna end (x 25) is ~2 mm from the mic breakout — acceptable for v1, verify RSSI at the bench. The foam stack totals exactly 13.0 mm (5 + 0.2 + 2.8 + 0.6 + 3.5 + 0.9); use compressible foam, not rigid spacers.

### 2.4 Wiring — Variant B

Same signal runs as A but shorter (mic 50 mm, amp 45 mm, button/LED 40 mm, speaker 40 mm). Power: battery JST → switch → BAT+ pad pigtail (solder to BAT pads, 26 AWG, 40 mm); divider at the XIAO D0 end; amp VIN from the switched BAT+ node. Console/flashing via the XIAO USB-C through the wall notch (slim cable).

---

## 3. Assembly procedure (Variant A; B differences in §3.3)

### 3.1 Preparation (bench, before any soldering)

1. **Inspect the LiPo:** no swelling, damage; protection PCB present. Measure cell voltage (3.6–3.9 V typical shipped).
2. **JST polarity check:** multimeter on the battery JST — identify +/−. **There is no polarity standard**; match the TP4056 B+/B− silkscreen, re-pin the connector if needed. Reverse polarity destroys the charger.
3. **TP4056:** replace Rprog 1.2 k → 3 k (§1.2). Verify DW01+FS8205A protection ICs present.
4. **TPS63020:** set/verify 3.3 V output with a bench supply or battery + multimeter **before** connecting the DevKit.
5. **MAX98357A:** verify SD_MODE pull-up (§1.3).
6. Print all parts (§4), install 4× M2 heat-set inserts into the shell bosses (soldering iron ~200 °C PLA / ~220 °C PETG, press flush, let cool).

### 3.2 Assembly order

1. **Shell power bay:** tape TP4056 onto its pedestal (connector toward the +X wall cutout); tape TPS63020 into its rib bay; press the slide switch into its wall pocket (solder its wires first: OUT+ → COM, NO → VSYS lead).
2. **Battery:** foam tape on the pocket floor, seat the cell (JST leads toward the TP4056), solder/attach the JST pigtail to B+/B− **with polarity verified**. Do not connect the cell to the switch chain yet.
3. **Power chain soldering:** VSYS splice → TPS IN + amp VIN lead + divider top; TPS OUT → DevKit 3V3 lead; GND star. Heat-shrink every joint.
4. **DevKit:** solder all signal wires (§1.5) into the header holes; **trim underside tails flush**; foam tape on the front rail and rear posts; seat the DevKit (antenna toward x=0).
5. **Lid subassembly:** tape/hot-glue the MAX98357A and INMP441 onto the shelf (port aligned with the lid ⌀1.5 hole); solder the button and LED (330 Ω inline) at their shelf positions; glue the speaker onto the platform with the foam gasket ring; solder speaker leads.
6. **Interconnect:** route the lid-harness wires through the shelf rear notches; connect mic/amp/button/LED/divider runs to the DevKit and VSYS/GND. Dress wires flat; nothing above the battery except foam.
7. **Close:** connect the battery last; lower the lid (shelf edges locate against the cavity walls); fit 4× M2×4 screws into the heat-set inserts. Do not overtighten (PETG/PLA threads are in the inserts, not the plastic).
8. **Pre-power checks:** continuity — no short between 3.3 V and GND; switch OFF; plug USB-C into the TP4056 port: charge LED behavior normal, measure ≈400 mA charge current (bench supply). Then switch ON: DevKit boots, 3.3 V rail = 3.30 ±0.16 V.
9. **Clip & carry:** glue the metal badge clip into the floor recess (adhesive per BOM; the printed PETG clip is the fallback — glue its base into the same recess). Thread the lanyard cord through the floor+lid cord tube and knot; **remove the cord before opening the lid**.

### 3.3 Variant B differences

- No TP4056/TPS63020 steps. Solder the battery pigtail through the switch to the XIAO BAT pads (verify polarity; BAT pad marking on the XIAO underside).
- Build the foam stack in order: battery → 0.2 foam → amp + mic (taped, port aligned) → 0.6 foam → XIAO (USB toward the −X notch) → 0.9 foam → lid.
- Button and LED sit on the floor pedestals; their stems reach the lid line; fit the printed caps.
- Flashing/provisioning: slim USB-C cable through the wall notch (no need to open the lid).
- Verify charge current ≤500 mA on first USB charge (Seeed fixed design).

### 3.4 Safety notes (both variants)

- **Charge at ≤0.5 C** (A: 400 mA into 800 mAh; B: verify ≤500 mA into 500 mAh). Never charge unattended; never charge a swollen/damaged cell; stop if the cell heats.
- Protected cells only (DW01 on the TP4056 module for A; cell protection PCB for B).
- **Switch OFF before plugging USB (Variant A)** — label the enclosure near the switch.
- Disconnect the battery before any soldering inside the enclosure.
- No sharp edges: deburr printed parts; the grille/mic ports are ⌀1.5 mm (no finger hazard).
- Recording consent: the LED is a hardware privacy indicator — inform conversation participants (spec §3.2, R10).

---

## 4. Enclosure — parts, printing, regeneration

### 4.1 Files (all generated by `enclosure/openpin_case.py`)

| File | Content |
|---|---|
| `openpin_case_a.stl/.step`, `openpin_case_b.stl/.step` | **closed shell+lid assembly, fused single solid** (inspection/acceptance; bounding box = outer envelope) |
| `openpin_shell_a/b.stl/.step` | print-ready shell (opening-up) |
| `openpin_lid_a/b.stl/.step` | print-ready lid with hanging shelves/platform (inner-face-up) |
| `openpin_cap_a/b.stl/.step` | button cap (flange-down; snap barb retains through the ⌀8 lid hole; bore receives the tact stem) |
| `openpin_clip_a/b.stl/.step` | printed PETG spring clip (profile-down; 2.7 mm fabric gap; base glues into the floor recess) |

Cap/clip are accessories: the cap flange stands ~1 mm proud of the lid; the metal clip adds ~2–3 mm on the back. The §9 dimension targets apply to the case body (shell+lid), which is what the exported case files contain.

### 4.2 Recommended print settings (ENC-02/03 bench)

| Setting | Value |
|---|---|
| Nozzle / layer | 0.4 mm / 0.2 mm |
| Perimeters / infill | 3 / 15–20 % (gyroid) |
| Material | PLA or PETG shell/lid/cap; **PETG required for the printed clip** (spring) |
| Shell orientation | opening-up (as modeled, +Z) — **no supports** |
| Lid orientation | inner-face-up (as modeled) — shelves hang on posts; plates bridge ≤ ~17 mm between posts → no supports; enable good bridging (fan 100 % PLA) |
| Cap | flange on bed, plunger up — no supports; 100 % infill (small part) |
| Clip | profile on bed (extrusion axis vertical) — no supports; 3–4 perimeters for spring strength |
| Heat-set inserts | M2, OD ≈3.5 mm; boss holes ⌀3.3 × 4.5 deep; iron 200 °C (PLA) / 220 °C (PETG) |
| Clearance | 0.2 mm per side module fit (`--tol`); lid screws M2×4, counterbore ⌀4.2 × 0.8 |
| Filament | ~50 g per enclosure set (BOM estimate; verify at slicing, ENC-02 ≤60 g) |

### 4.3 Regeneration (parametric checks)

```bash
python enclosure/openpin_case.py                          # A + B, all parts, auto-verify
python enclosure/openpin_case.py --variant a --wall 2.4   # ENC-08 wall check (envelope fixed)
python enclosure/openpin_case.py --variant b --tol 0.3    # fit-tolerance variant
python enclosure/openpin_case.py --outdir <dir>           # alternate output dir
```

The script self-verifies every export: binary-STL manifold check (every edge shared by exactly 2 triangles, positive winding volume) and case bounding box vs target ±1 mm. Outer envelope is fixed per variant; wall thickness grows inward.

---

## 5. Acceptance status & deviations

### 5.1 ENC criteria status (this stage)

| ID | Status | Evidence / bench procedure |
|---|---|---|
| ENC-01 | **Verified programmatically** | All 10 meshes manifold (0 non-manifold edges); case A bbox 85.000 × 40.000 × 22.000, B 55.000 × 32.000 × 16.000; STEP re-import: valid single solids, exact bboxes. Visual FreeCAD/slicer load check deferred to bench (no GUI CAD here). |
| ENC-02 | Deferred (bench) | Slice per §4.2; report print time + filament ≤60 g. Shell/lid designed support-free (bridges ≤ ~17 mm). |
| ENC-03 | Deferred (bench) | Print all 4 parts; lid closes with 4× M2 into heat-set inserts; no cracks. |
| ENC-04 | Deferred (bench) | Insert all modules per §1.4/§2.3; ≤0.5 mm interference; no wire pinch; battery retained. **Module dimensions are BOM nominals — measure purchased modules first.** |
| ENC-05 | Deferred (bench) | ≥20 button presses through cap; switch reachable; USB-C fully inserts with switch OFF (A: TP4056 port; B: slim cable). |
| ENC-06 | Deferred (bench) | Mic port ⌀1.5 unobstructed; speaker loudness vs bare ≤ ~3 dB muffled; LED visible from front when clipped. |
| ENC-07 | Deferred (bench) | Clip on 2 mm fabric + lanyard shake test; cord ≤2 mm through the tube; device hangs mic-up. |
| ENC-08 | **Verified** | `--variant a --wall 2.4` and `--variant b` re-export: all meshes manifold, A stays 85 × 40 × 22, B 55 × 32 × 16, no manual edits. |

### 5.2 Deviations from spec (with justification)

1. **Variant B wall 1.5 mm** (A stays 2.0). Spec §9 fixes only A's wall; B's 16 mm height cannot house the module stack with 2 mm walls. 1.5 mm = 3 × 0.4 mm perimeters, consistent with the FDM constraint.
2. **No DevKit USB cutout (A).** Spec §9 requires only the TP4056 cutout. The speaker platform occupies the end wall above the DevKit USB height; a cutout there would remove its support. Flashing/provisioning (spec §5.1 USB-serial CLI) is done with the lid open — 4 screws, documented in §3.
3. **Lanyard "loop" = reinforced cord tube** through floor+lid (⌀3.2, accepts ≤2 mm cord) instead of a protruding loop, to stay inside the fixed outer envelope. Remove cord before opening the lid.
4. **Metal clip adhesive-mounted** in a 0.6 mm (A) / 0.5 mm (B) floor recess; no screw holes through the floor (battery puncture risk). BOM row 16 allows "glued/screwed". Printed PETG clip included as the zero-cost fallback.
5. **Case export = fused shell+lid** (single manifold solid) for ENC-01; print-ready parts exported separately.
6. **Speaker thickness:** model assumes 4.0 mm; BOM ⌀20 speakers are ~4.5 mm — a 4.5 mm speaker fits with the foam gasket compressed ~0.3 mm under the lid (within ENC-04's 0.5 mm allowance). Parametric (`speaker_t`).
7. **B USB cable:** slim overmold (≤6 mm height) required; lid edge notch provides the clearance.
8. **Wall override shrinks the cavity** (envelope fixed): at non-default wall thickness re-verify module fit at the bench; some clearances shrink (e.g., B battery pocket).

### 5.3 What the next reviewer (hardware bench) needs

- Purchased modules with **measured** dimensions (esp. DevKit clone length/width, TP4056/TPS63020 footprints, speaker thickness, cell thickness).
- Slicer + printer for ENC-02/03; multimeter + bench supply for §3.2 step 8; 2 mm fabric + cord for ENC-07.
- If a module differs from the layout table: edit the corresponding constant in `openpin_case.py` DEFAULTS and re-run — no manual STL edits.