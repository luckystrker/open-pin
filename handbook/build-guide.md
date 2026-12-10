# Build guide

The device is a clip-on pendant built around a small ESP32-S3 development
board. It captures audio on a button press, streams it to a phone over
Bluetooth Low Energy, and plays spoken answers back through a small speaker.
When no phone is in range it records to on-board flash and syncs later.

The enclosure is 55 x 32 x 18 mm.

## 1. Parts

The full list with estimated prices is in
[the bill of materials](bill-of-materials.md). In short:

- an ESP32-S3 development board with an integrated battery charger and a
  USB-C connector, 8 MB flash, 21 x 17.8 mm;
- an I2S MEMS microphone breakout;
- an I2S class-D amplifier breakout;
- a 20 mm speaker, 4 ohm 3 W (an 8 ohm 1 W part also works);
- a 500 mAh protected lithium pouch cell, 5 x 25 x 35 mm, with a 2-pin
  JST-PH lead;
- a slide switch, two 6 x 6 x 5 mm tactile switches (one is a spare), a 3 mm
  red LED and a 330 ohm resistor;
- three 100 kohm resistors and two 100 nF capacitors;
- 30 AWG silicone wire, heat-shrink, a JST-PH 2-pin pigtail;
- four M2 x 4 screws and four M2 heat-set inserts;
- a 25 mm spring-steel clip, a lanyard cord and a cord lock;
- PETG filament, about 50 g.

The step-by-step assembly is in [assembly.md](assembly.md) and the bring-up
in [bench-test.md](bench-test.md). The wiring is drawn in
[wiring-diagram.png](wiring-diagram.png), which is generated from the
firmware's own pin map.

## 2. Pin map

| Signal | GPIO | Board pin | Notes |
|---|---|---|---|
| Microphone bit clock | 4 | D3 | I2S receive |
| Microphone word select | 5 | D4 | |
| Microphone data | 6 | D5 | tie the module's left/right select to ground |
| Amplifier bit clock | 7 | D8 | I2S transmit |
| Amplifier word select | 8 | D9 | |
| Amplifier data | 9 | D10 | |
| Button | 2 | D1 | internal pull-up, active low; short press under 800 ms, long press 800 ms or more; a 10 s hold wipes the bonds and the stored settings |
| Status LED | 43 | D6 | the console runs over USB, which frees this pin for the LED |
| Battery sense | 1 | D0 | analog input, see the divider below |
| Spare | 3, 44 | D2, D7 | GPIO 3 is a strapping pin, leave it unconnected |

Audio is 16 kHz, 16-bit, mono, left slot. The microphone is muted while the
speaker is playing.

## 3. Power path

```
cell (+) ─ slide switch ─ board BAT+ pad ─ integrated charger and power path ─ 3V3 rail
                    └── amplifier VIN (raw switched battery voltage, 3.0-4.2 V)
board USB-C ─ 5 V supply (the board charges the cell itself)
battery sense: switched BAT+ ─ 100 kohm ─┬─ 100 kohm ─ ground
                                        ├─ 100 nF ─ ground
                                        └─ board D0
```

- Solder the battery lead through the switch to the board's battery pads.
  **Check the polarity against the board documentation** - there is no
  standard for these pads.
- The divider sits on the switched side, so nothing drains when the device is
  off.
- The board charges the cell at about 50 mA, which is far below the 500 mA
  that a 500 mAh cell allows. A full charge therefore takes around ten hours.
  Verify the charge current on the board you bought; if it is higher, keep it
  at or below 500 mA.
- Never charge a swollen or damaged cell.

## 4. Assembly order

The full instruction with a check after every step is in
[assembly.md](assembly.md). In outline:

1. **Print the case** (section 5) and clean the support material out of the
   clip recess, the speaker bracket and the screw bosses.
2. **Prepare the board.** Solder the battery pigtail to the battery pads
   after the slide switch. Confirm the polarity before you connect the cell.
3. **Wire the microphone** to GPIO 4, 5 and 6, and tie its channel-select pin
   to ground.
4. **Wire the amplifier** to GPIO 7, 8 and 9 and feed its supply from the
   switched battery voltage.
5. **Wire the button** between GPIO 2 and ground, and the **LED** with its
   330 ohm resistor to GPIO 43.
6. **Build the battery divider** on the switched battery rail and connect the
   midpoint to GPIO 1.
7. **Flash the firmware** over USB before the board goes into the case; the
   USB connector stays reachable through the case opening. Use the merged
   image from the [latest release](releases.md) or build it with
   `python firmware-v2/build_all.py xiao_i2s`; flash the merged image at
   offset `0x0`.
8. **Seat the modules.** The cell sits on the floor between two printed ribs,
   the microphone board sits on the cell with its sound port facing up under
   the lid port, the amplifier sits at the opposite end, and the board rides
   on two printed wall ledges above the cell.
9. **Seat the speaker on its printed bracket.** The lid carries a bracket on
   the side of the speaker: the speaker drops into the ring and its magnet face
   rests on the bracket's shelf, so the lid carries the speaker when you lift
   it. No foam or separate spacer is needed.
10. **Fit the lid**, press the four heat-set inserts into the bosses with a
    soldering iron, and close the case with the M2 screws.
11. **Glue the clip** into the floor recess, or print the alternative clip and
    use that instead.
12. **Pair the app** (see [app setup](app-setup.md)): hold the button until
    the LED blinks, then connect from the phone.

## 5. Printing

The exported print projects are in `enclosure/v2/print/` - one 3MF per part
plus a combined two-tone plate. They were sliced for a **180 x 180 x 180 mm
bed-slinger with a 0.4 mm nozzle, 0.2 mm layers and PETG**. Nothing was
printed; the numbers below are slicing evidence only.

| Part | Orientation | Notes |
|---|---|---|
| Shell | opening up | 16.4 mm tall, 28 m 45 s, 7.13 g with support |
| Lid | dome up | 8.2 mm tall, 20 m 18 s, 5.42 g with support |
| Button cap | barb down | 3 mm tall, 2 m 58 s, 0.24 g with support |
| Clip | profile on the bed | 14 mm tall, 14 m 10 s, 1.19 g, no support |
| Light pipe | as exported | 1.8 mm tall, 38 s with a brim, 0.05 g |

Things worth knowing before you print:

- **The lid needs support.** Printed dome up, the whole inner face of the lid
  is a 6.6 mm high overhang, and the speaker bracket hangs from the lid plate
  as well. The support also fills the four screw-boss pockets **and** the
  screw clearance holes, so clear both before you press the inserts in - a
  3.3 mm pocket and a 2.2 mm hole, both a few millimetres deep.
- **The shell needs support for the clip recess.** The 26 x 14 x 0.7 mm recess
  on the back leaves a 0.5 mm roof that would otherwise be a bridge.
- **The button cap needs support** for its flange, which overhangs the plunger
  by 1.5 mm.
- **The light pipe does not sit on its flange.** As exported it rests on a
  0.2 mm stub, so the flange's 0.35 mm step lands on the second layer. Print it
  with a brim, or trim the stub if you edit the model.
- **Walls are not 1.2 mm.** The floor is 1.2 mm, but the side walls measure
  1.37 mm at 4 mm height and 1.95 mm at the parting line. The slicer fills
  them with four to five variable-width beads; setting the perimeter count to
  2, 3 or 4 does not change that.
- **Two-tone is possible but not the cheapest route.** Printing all five parts
  on one plate with two filaments takes 2 h 9 m and 29 g, of which about 15 g
  is prime tower and purge. Two single-colour plates take about 66 minutes and
  14 g in total.
- A lower layer height (0.12 mm) would improve the light pipe and the button
  cap; it is not needed for the shell, the lid or the clip.
