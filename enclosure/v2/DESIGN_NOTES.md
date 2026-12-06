# open-pin enclosure v2 — design notes

Pebble redesign of the wearable enclosure for the XIAO-primary rev B build.
Envelope **55 x 32 x 16 mm** (outer bounding box), unchanged from the v1 rev B
target; everything else is new. The v1 sources and exports under
`enclosure/` are untouched.

## 1. Envelope, walls, fasteners

| item | value |
|---|---|
| outer envelope | 55.0 x 32.0 x 16.0 mm (verified, +/- 0.15 mm) |
| wall | **1.2 mm** = 3 perimeters at a 0.4 mm nozzle |
| floor | 1.2 mm |
| lid plate | 1.1 mm at the rim, rising to a 15.65 mm crown plateau |
| cavity | 48.3 x 27.24 x 12.9 mm |
| parting line | z = 14.1 mm |
| fasteners | 4 x M2 heat-set inserts, boss **OD 5.0 mm**, boss height 4.5 mm, insert hole ⌀3.3 x 4.0 deep, counterbore ⌀4.2 x 0.8 |
| lanyard | protruding ear at the +X end, cord hole ⌀2.2 (cord <= ⌀2.0), ear adds 4.3 mm and stays inside the 55 mm envelope |
| USB-C | 12.6 x 6.4 mm slot in the -Y wall, aligned with the XIAO receptacle |
| slide switch | 5.4 x 2.9 mm slot in the +Y wall |
| mic port | ⌀1.5 in the lid, above the INMP441 bottom port |
| speaker grille | ⌀20 sunburst over the ⌀21 speaker |
| LED | ⌀3.4 window with a printed light-pipe plug |
| button | ⌀9.6 recess in the lid, ⌀6.4 stem hole, printed cap |

## 2. Form language

* **Plan** — superellipse (n = 8), so the corners are soft but the long walls
  stay straight enough to carry the USB-C and switch slots.
* **Draft** — the long walls are drafted to 0.95x at the floor. The X direction
  is deliberately **not** drafted: a draft there would thin the wall below
  1.2 mm at the floor where the cavity is already at its smallest.
* **Lid** — a domed crown (cylinder of large radius intersected with the
  superellipse prism) truncated at 15.65 mm; the plateau carries the raised
  `open-pin` wordmark (0.35 mm relief) up to exactly 16.0 mm.
* **Speaker** — 12 radial slots (7.0 x 1.6 mm) plus a ⌀2.4 centre dot.
* **Grip** — 10 ribs per long wall, 0.4 mm proud, ending 2.4 mm below the
  parting line.
* **Two-tone split** — shell in the body colour, lid + button cap + light pipe
  in the accent colour; the parting line is the visual break.

## 3. Internals layout (two layers)

The cavity is 12.9 mm high and the modules do not fit in one layer, so the
design stacks them:

* **Floor layer** — 502535 cell (37.5 x 25.5 x 5.5) held by two printed ribs
  and foam tape; INMP441 (9 x 13 x 2.2), JST-PH mated connector (4.5 x 8.0) and
  the slide switch (8.5 x 3.8 x 4.0) in the +X strip.
* **Upper layer** — XIAO ESP32-S3 (17.8 x 21 x 3.5, rotated so the USB faces
  the -Y wall) on 0.5 mm foam above the cell; MAX98357A (19 x 20 x 3.0) taped
  to the lid above the XIAO; ⌀21 x 5.5 speaker seated in a lid-hung ring under
  the grille.
* **+X end** — tactile switch (6 x 6 x 5) and LED (⌀3 x 5.0) on a lid-hung UI
  plate with two ⌀3.0 posts; the button cap plunges onto the switch.
* **Fasteners** — the four M2 bosses **hang from the lid** (the floor corners
  are taken by the MAX battery footprint).
* **Back** — 26 x 14 x 0.7 mm floor recess for the 25 mm metal clip, adhesive
  only, no through-holes near the cell.

Clearances are in `INTERFERENCE.md` (256 pairs, 0 FAIL, worst 0.0 mm = designed
resting contacts, 7 pairs tighter than 0.2 mm).

## 4. Printing

| part | orientation | notes |
|---|---|---|
| `openpin_shell_v2.stl` | opening up | no supports; the USB-C slot top edge is a 12.6 mm bridge |
| `openpin_lid_v2.stl` | dome up | supports under the 4 bosses, the speaker ring and the UI plate (they hang below the plate) |
| `openpin_cap_v2.stl` | barb down (as exported) | 3.0 mm tall, no supports |
| `openpin_clip_v2.stl` | profile on the bed | printable alternative to the metal clip |
| `openpin_lightpipe_v2.stl` | flange down | ⌀3.3 body, 0.4 mm flange |

Two-tone: print the shell in the body colour, then the lid, cap and light pipe
in the accent colour. 0.4 mm nozzle, 0.2 mm layers, 3 perimeters (walls are
exactly 3 perimeters thick).

## 5. Deviations and recommendations

1. **INMP441 at its MAX envelope (16 x 14 x 2.2) does not fit** in 55 x 32 x 16:
   the 48.3 x 27.24 cavity is fully consumed by the cell, the XIAO, the amp and
   the speaker. The design uses the 13 x 9 mm clone envelope (rotated to
   9 x 13). To fit a 16 x 14 breakout the minimal envelope change is
   **H = 18 mm** (a 3-high stack: cell -> XIAO -> amp/mic).
2. **Antenna vs cell metal** — the XIAO antenna end sits 0.5 mm above the cell
   (foam only), where the module table asks for >= 5 mm of metal-free space.
   Not achievable at this envelope with a 37.5 mm cell; verify RSSI on the
   bench or fit a 35 mm cell.
3. **Second tactile switch** is a spare (quantity 2) and is not installed.
4. **Printed clip vs metal clip** — both use the floor recess and are mutually
   exclusive; the assembly carries the metal clip.
5. **Speaker** is modelled at 5.5 mm (the v1 model used 4.0 mm, which is below
   the 4.5-5.5 mm range in the module table).
6. **Wordmark** relief is 0.35 mm on the crown plateau; the crown was lowered
   from 15.9 to 15.65 mm to keep the envelope at exactly 16.0 mm.

## 6. Files

```
enclosure/v2/openpin_case_v2.py       parametric source (shell, lid, cap, clip, light pipe)
enclosure/v2/openpin_assembly_v2.py   internals assembly + interference report
enclosure/v2/openpin_*_v2.stl|step    exported parts
enclosure/v2/openpin_assembly_v2.*    assembly (STEP + combined STL)
enclosure/v2/modules/*.stl            every module at its final position
enclosure/v2/INTERFERENCE.md          pairwise clearance report
enclosure/v2/verification.json        mesh verification of the exported parts
renders/v2/render_v2.py               renders (reuses renders/render_views.py)
```

Rebuild:

```
python enclosure/v2/openpin_case_v2.py --report enclosure/v2/verification.json
python enclosure/v2/openpin_assembly_v2.py
python scripts/check_enclosure.py
python renders/v2/render_v2.py
```
