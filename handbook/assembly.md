# Assembly instruction

This page takes a builder from a bag of parts to a closed, unpowered device.
Every step ends with a check, so a mistake is caught before the next step
depends on it.

**Nothing in this repository has been assembled, soldered or measured.** The
positions below come from the parametric model and the interference report;
the checks are what to do on the bench, not results that were observed here.

The wiring is in [the wiring diagram](wiring-diagram.png), which is generated
from `firmware-v2/main/pinmap.h` and fails if the header and the diagram
disagree. The parts list is in
[the bill of materials](bill-of-materials.md).

## Tools and consumables

| Item | Use |
|---|---|
| Temperature-controlled soldering iron, fine tip | all solder joints |
| Solder, 0.5 mm, leaded or lead-free | joints |
| Flux pen | the battery pads and the castellated board pads |
| Wire cutters and strippers | 30 AWG wire |
| Heat-shrink, 1.5 mm and 2.5 mm | every joint that can touch something else |
| Multimeter with continuity and DC volts | the checks below |
| Fine tweezers | placing the modules |
| Isopropyl alcohol and a brush | cleaning flux |
| Soldering iron at 220-240 degrees C | the four heat-set inserts |
| Double-sided foam tape, 1 mm | cell and module retention |
| Small flat screwdriver | the M2 screws |

## Positions

Coordinates are millimetres from the outer -X/-Y bottom corner of the case, the
same frame the exported meshes use.

| Part | x | y | z |
|---|---|---|---|
| Cell | 2.9 - 37.9 | 3.2 - 28.8 | 1.2 - 6.7 |
| Amplifier board | 2.2 - 21.2 | 6.0 - 26.0 | 6.7 - 9.7 |
| Microphone board | 30.3 - 46.3 | 7.3 - 21.3 | 6.7 - 8.9 |
| Board | 23.9 - 41.7 | 4.0 - 26.5 | 11.7 - 15.9 |
| Speaker | 2.7 - 23.7 | 5.5 - 26.5 | 10.9 - 16.4 |
| Slide switch | 38.2 - 46.7 | 25.4 - 32.0 | 1.8 - 6.4 |
| JST-PH pair | 40.5 - 46.5 | 2.7 - 7.2 | 1.2 - 9.2 |
| Button | 42.7 - 48.7 | 16.4 - 22.4 | 9.8 - 15.6 |
| LED | 43.5 - 48.0 | 8.6 - 13.1 | 10.6 - 15.6 |

## Steps

### 1. Prepare the case

Clear the support material out of the shell's clip recess, out of the lid's
speaker bracket and out of the four insert pockets. Clear the support out of
the screw clearance holes as well - both are filled in the documented
orientation.

**Check:** hold the shell against a light; no support remains in the recess or
the pockets. Run a 2.2 mm drill bit through each clearance hole by hand to
confirm it is clear.

### 2. Wire the cell to the switch

Cut two 25 mm lengths of 30 AWG wire. Solder one to the cell lead's positive
conductor and one to the switch's common terminal. Sleeve both joints with
1.5 mm heat-shrink.

**Check:** continuity from the cell lead to the switch common; no continuity
from either to the cell's negative conductor.

### 3. Wire the switch to the board

Solder the second wire to the board's `BAT+` pad and the cell's negative
conductor to `BAT-`. **Confirm the pad polarity against the board
documentation before soldering** - these pads are not standardised.

**Check:** with the switch off, no continuity between `BAT+` and `BAT-`. With
the switch on, continuity from the cell positive to `BAT+`.

### 4. Build the battery divider

Solder a 100 kohm resistor from the switched battery node to a free wire, and
a second 100 kohm from that junction to ground. Solder the 100 nF capacitor
across the lower resistor. Sleeve the whole assembly in 2.5 mm heat-shrink and
leave one 40 mm lead for the board's `D0` pad.

**Check:** resistance from the junction to ground is about 100 kohm; resistance
from the junction to the switched battery node is about 100 kohm.

### 5. Wire the microphone

Identify the header row from the board's own silkscreen - the exported model
places it along the short edge, and the module documentation says the long
edge, so do not rely on either. Solder three 30 mm wires to `SCK`, `WS` and
`SD` and two 20 mm wires to `VDD` and `GND`. Tie the `L/R` pad to ground with
a short bridge to `GND` so the module uses the left slot.

**Check:** continuity from `L/R` to `GND`; no continuity between `VDD` and
`GND` on the module.

### 6. Wire the amplifier

Solder three 35 mm wires to `BCLK`, `LRC` and `DIN`, a 30 mm wire to `VIN` and
a 30 mm wire to `GND`. The `VIN` wire goes to the switched battery node, not to
the 3.3 V rail - the amplifier needs the full cell voltage for headroom.
Configure the amplifier's channel-select pad for the left channel, following
the breakout's own documentation; the firmware sends the left slot.

**Check:** continuity from the `VIN` wire to the switched battery node;
no continuity between `VIN` and `GND`.

### 7. Wire the speaker to the amplifier

Solder two 20 mm wires from the amplifier's output pads to the speaker's
terminals. The speaker sits directly above the amplifier, so the run is short.

**Check:** continuity from each output pad to its speaker terminal; no
continuity between the two speaker terminals.

### 8. Wire the button, the LED and the resistor

Solder one 45 mm wire to the button's `A` terminal and one 45 mm wire to `B`.
Solder the 330 ohm resistor to the LED's anode and leave a 45 mm lead on the
resistor's free end; solder a 45 mm wire to the LED's cathode. The LED is
driven active high, so the resistor goes between the board pin and the anode.

**Check:** continuity from the resistor's free lead to the LED anode; no
continuity between the anode and the cathode.

### 9. Solder the board end of every wire

Solder the microphone wires to `D3`, `D4`, `D5`, `3V3` and `GND`; the
amplifier wires to `D8`, `D9`, `D10` and `GND`; the divider lead to `D0`; the
button to `D1` and `GND`; the LED resistor lead to `D6` and the LED cathode to
`GND`. Keep every joint short and sleeve it.

**Check:** with the cell disconnected, measure resistance between the 3.3 V
rail and ground on the board: it must not read as a short (anything above a
few hundred ohms is fine at this stage).

### 10. Flash the firmware before closing the case

Connect USB-C and flash the `xiao_i2s` variant. The USB connector stays
reachable through the case opening, but it is easier now.

**Check:** the console prints the boot banner and the pin assignments
(`audio transport: i2s (I2S0 RX GPIO4/5/6, I2S1 TX GPIO7/8/9)`,
`button on GPIO2`, `battery ADC on GPIO1`).

### 11. Seat the cell and the boards

Put the cell on the shell floor between the two printed ribs and hold it with
foam tape. Put the amplifier on the cell at the -X end and the microphone on
the cell at the +X end, sound port facing up. Slide the board onto the two
printed wall ledges with its USB connector facing the -Y wall.

**Check:** the board's USB connector lines up with the shell's USB opening;
the microphone's sound port is under the lid's port hole.

### 12. Fit the speaker on its printed bracket

The lid carries a bracket on the -Y side of the speaker. Drop the speaker into
the lid's ring with its magnet face down; the magnet face rests on the
bracket's shelf, so the lid carries the speaker when you lift it.

**Check:** with the lid held upside down, the speaker stays in place. It must
not fall out and must not rattle.

### 13. Fit the UI plate parts and the light pipe

Solder the button and the LED to the lid's hanging UI plate - the plate has
clearance holes for the button's pins and a port hole for the microphone.
Press the light pipe into the lid's LED window from below: the flange seats
against the underside of the lid and the body fills the window.

**Check:** the light pipe's flange is flush against the lid; the button's pins
pass through the plate.

### 14. Press the heat-set inserts

Set the iron to 220-240 degrees C. Press one insert into each of the four
bosses with the iron on the insert, straight down, until it is flush with the
boss face. Do not twist it.

**Check:** each insert is flush and square; a screw threads in by hand.

### 15. Close the case

Lower the lid onto the shell, guiding the board's USB connector into the
opening and the switch actuator into its slot. Fit the four M2 screws.

**Check:** the lid sits flat all the way round; the switch actuator moves in
its slot.

### 16. Fit the cap and the clip

Press the button cap into the lid recess until its flange seats. Glue the
spring-steel clip into the floor recess, or print the alternative clip from
`enclosure/v2/print/clip.3mf` and use that instead - the two share the recess.

**Check:** the cap presses and returns; the clip is centred in the recess.

### 17. First power-on

Connect the cell and switch on. Do not connect USB and the cell at the same
time for the first power-on.

**Check:** the board's power LED lights and the console shows the boot banner.
Nothing gets warm. If anything does, switch off immediately and re-check
steps 3, 6 and 9.

## Known modelling inconsistencies

Two things in the exported internals model do not match what the builder must
do. They are reported rather than fixed, because this stage only documents.

1. **Microphone orientation.** `enclosure/v2/openpin_modules_v2.py` documents
   the module as "mounted port-up", but the assembly places it unflipped, so
   the exported mesh has the MEMS can on top and the acoustic port facing the
   cell. The lid's port hole sits directly above the port in plan view, so the
   footprint is right and only the flip is missing. Fit the board port-up as
   described in step 11; the envelope and the clearances are the same either
   way, because the module is 2.2 mm tall in both orientations.
2. **Microphone header row.** The model puts the six header holes at
   `x = 1.6`, `y = 1.6 + i * 2.54`, so the last hole lands at `y = 14.3` on a
   14 mm board and cuts nothing, while the comment in the same file says the
   row runs along the -Y edge. Identify the row from the silkscreen.

## What to do next

Go to [the bench checklist](bench-test.md) for the bring-up and the
acceptance numbers.
