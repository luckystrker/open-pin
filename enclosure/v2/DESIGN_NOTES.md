# open-pin enclosure v2 — design notes

Pebble redesign of the wearable enclosure for the XIAO-primary rev B build.
Envelope **55 x 32 x 18 mm** (outer bounding box). The height was raised from
16 mm to 18 mm so that the INMP441 fits at its MAX envelope and the XIAO
antenna end can sit >= 5 mm above the cell. The v1 sources and exports under
`enclosure/` are untouched.

## 1. Envelope, walls, fasteners

| item | value |
|---|---|
| outer envelope | 55.0 x 32.0 x 18.0 mm (verified, +/- 0.15 mm) |
| wall | **1.37 to 1.95 mm** from the floor to the parting line (measured on the exported mesh; the cavity is a straight prism while the outer wall is drafted). The slicer fills it with 4 to 5 variable-width beads at a 0.4 mm nozzle - it is not three 0.4 mm perimeters. |
| floor | **1.2 mm** - the only 1.2 mm section in the part |
| lid plate | 1.1 mm at the rim, rising to a 17.65 mm crown plateau |
| cavity | 48.3 x 27.24 x 15.2 mm, corner fillet r4.0 (needed for a 1.2 mm corner wall) |
| parting line | z = 16.4 mm |
| fasteners | 4 x M2 heat-set inserts, boss **OD 5.0 mm**, boss height 4.5 mm, insert hole ⌀3.3 x 4.0 deep, counterbore ⌀4.2 x 0.8 |
| lanyard | protruding ear at the +X end, cord hole ⌀2.2 (cord <= ⌀2.0), ear adds 4.3 mm and stays inside the 55 mm envelope |
| USB-C | 12.6 x 6.4 mm slot in the -Y wall, aligned with the XIAO receptacle; open at the parting line, the lid rim closes it |
| slide switch | 5.4 x 2.9 mm slot in the +Y wall |
| mic port | ⌀1.5 in the lid, above the INMP441 bottom port |
| speaker grille | ⌀20 sunburst over the ⌀21 speaker |
| LED | ⌀3.4 window with a printed light-pipe plug (⌀3.3 body, ⌀4.0 flange) |
| button | ⌀9.6 recess in the lid, ⌀6.4 stem hole, printed cap |

## 2. Form language

* **Plan** — superellipse (n = 8), so the corners are soft but the long walls
  stay straight enough to carry the USB-C and switch slots.
* **Draft** — the long walls are drafted to 0.95x at the floor, while the
  cavity stays a straight prism, so the side wall grows from about 1.2 mm at
  the bottom to 1.95 mm at the parting line. The X direction is deliberately
  **not** drafted: a draft there would thin the wall below 1.2 mm at the floor
  where the cavity is already at its smallest.
* **Lid** — a domed crown (cylinder of large radius intersected with the
  superellipse prism) truncated at 17.65 mm; the plateau carries the raised
  `open-pin` wordmark (0.35 mm relief) up to exactly 18.0 mm. The wordmark is
  centred at x = 32 mm, between the speaker grille and the button recess. The
  0.12 mm top chamfer is skipped by the build: it fails on the font outline, so
  the relief is a plain extrusion.
* **Speaker** — 12 radial slots (7.0 x 1.6 mm) plus a ⌀2.4 centre dot.
* **Grip** — 10 ribs per long wall, 0.4 mm proud, ending 2.4 mm below the
  parting line.
* **Two-tone split** — shell in the body colour, lid + button cap + light pipe
  in the accent colour; the parting line is the visual break.

## 3. Internals layout (three layers)

The cavity is 15.2 mm high and the modules do not fit in one layer, so the
design stacks them:

* **Floor layer** — 502535 cell, **35 mm length variant** (35.0 x 25.5 x 5.5),
  held by two printed ribs and foam tape; JST-PH mated connector
  (6.0 x 4.5 x 8.0) and the slide switch (8.5 x 3.8 x 4.0, 2.8 mm actuator
  through the +Y wall) in the +X strip.
* **Middle layer** — INMP441 at its **MAX envelope (16 x 14 x 2.2)** on the
  cell, sound port up under the ⌀1.5 lid port, with its +X end carried by a
  printed shelf on the +X wall; MAX98357A (19 x 20 x 3.0) on the cell at the
  -X end.
* **Upper layer** — XIAO ESP32-S3 (17.8 x 21.0 x 4.25, USB facing the -Y wall)
  on two printed 45 deg wall ledges, **5.05 mm above the cell**; ⌀21 x 5.5
  speaker in a lid-hung ring under the grille, **carried by a printed seat**.
  The seat is a bracket that hangs from the lid plate on the -Y side of the
  speaker, runs down beside the basket and ends in a 0.8 mm shelf under the
  magnet face. It stops 0.4 mm above the amplifier board and stays 8.5 mm from
  the XIAO board, so it does not enter the antenna keep-out. The ring and the
  seat are one printed body.
* **+X end** — tactile switch (6 x 6 x 5) and LED (⌀3 x 5.0) on a lid-hung UI
  plate with two ⌀2.0 posts; the button cap plunges onto the switch.
* **Fasteners** — the four M2 bosses **hang from the lid** (the floor corners
  are taken by the cell footprint).
* **Back** — 26 x 14 x 0.7 mm floor recess for the 25 mm metal clip, adhesive
  only, no through-holes near the cell.

Clearances are in `INTERFERENCE.md`: 445 pairs, **0 FAIL**, worst 0.0 mm = 32
designed resting contacts, smallest positive clearance 0.030 mm, 19 pairs
tighter than 0.2 mm. **Antenna region to cell: 5.05 mm** (requirement >= 5 mm).

## 4. Printing

| part | orientation | notes |
|---|---|---|
| `openpin_shell_v2.stl` | opening up | no supports. The USB-C slot is open at the parting line, so there is no bridge over it. The XIAO wall ledges, the mic shelf and the battery ribs all have 45 deg chamfers underneath and are self-supporting. |
| `openpin_lid_v2.stl` | dome up | 8.2 mm tall. Supports under the 4 bosses, the speaker ring and its seat, the UI plate and its 2 posts (they hang below the plate). The support also fills the four M2 insert pockets and the screw clearance holes - clear both before pressing the inserts in. |
| `openpin_cap_v2.stl` | barb down (as exported) | 3.0 mm tall, no supports |
| `openpin_clip_v2.stl` | profile on the bed | printable alternative to the metal clip |
| `openpin_lightpipe_v2.stl` | flange down | ⌀3.3 body, ⌀4.0 x 0.4 mm flange, 1.85 mm tall |

Two-tone: print the shell in the body colour, then the lid, cap and light pipe
in the accent colour. 0.4 mm nozzle, 0.2 mm layers, 3 wall loops requested.
The floor is 1.2 mm and the side walls are 1.37 to 1.95 mm, so the slicer
resolves them with 4 to 5 variable-width beads rather than three perimeters;
raising or lowering the wall-loop count does not change that at the wall
itself. The 2.2 mm cord hole in the lanyard ear and the ⌀1.5 mic port print
without supports at this layer height.

## 5. Deviations and recommendations

1. **Cell length.** The design uses the **35 mm** variant of the 502535 pack,
   not the 37.5 mm one: with the r4.0 cavity corner fillet the switch at the
   +Y wall leaves 45.7 mm of cavity length, and 1.5 + 37.5 + 0.3 + 8.5 =
   47.8 mm does not fit while 1.7 + 35.0 + 0.3 + 8.5 = 45.5 mm does. The 35 mm
   length is inside the pack envelope range of the module table. A 37.5 mm pack
   needs the slide switch moved to the +X end, which conflicts with the lanyard
   ear.
2. **Antenna keep-out.** The >= 5 mm requirement is met against the cell
   (5.05 mm) by re-stacking the XIAO onto printed ledges. Six other parts stay
   inside the keep-out and cannot be moved out by layout: tactile switch
   1.00 mm, insert_4 2.90 mm, speaker 3.15 mm, screw_4 3.75 mm, INMP441
   4.06 mm, MAX98357A 4.87 mm. Options: accept and test the RF range, move the
   tactile switch and the button to the -X end and re-plan the speaker, or fit
   a smaller cell and pull the +X strip away from the antenna.
3. **Speaker seat** — the speaker is carried by the printed bracket described
   in section 3; the ring only locates it radially (0.15 mm). No foam ring and
   no separate spacer part is needed.
4. **Second tactile switch** is a spare (quantity 2) and is not installed.
5. **Printed clip vs metal clip** — both use the floor recess and are mutually
   exclusive; the assembly carries the metal clip.

## 6. Files

```
enclosure/v2/openpin_case_v2.py       parametric source (shell, lid, cap, clip, light pipe)
enclosure/v2/openpin_modules_v2.py    real-geometry module models (parametric, datasheet dimensions)
enclosure/v2/openpin_assembly_v2.py   internals assembly + interference report
enclosure/v2/openpin_*_v2.stl|step    exported parts
enclosure/v2/openpin_assembly_v2.*    assembly (STEP + combined STL)
enclosure/v2/modules/*.stl            every module at its final position
enclosure/v2/INTERFERENCE.md          pairwise clearance report
enclosure/v2/verification.json        mesh verification of the exported parts
renders/v2/render_v2.py               renders (reuses renders/render_views.py)
scripts/check_enclosure.py            manifold / volume / dimension verifier
```

Rebuild:

```
python enclosure/v2/openpin_case_v2.py --report enclosure/v2/verification.json
python enclosure/v2/openpin_assembly_v2.py
python scripts/check_enclosure.py
python renders/v2/render_v2.py
```
