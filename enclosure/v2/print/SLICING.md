# open-pin enclosure v2 — slicing verification

Slicing evidence for the five printable parts of the 55 x 32 x 18 mm pebble
enclosure. **Nothing was printed** — every number below comes from the slicer
and from an analysis of the G-code it produced.

Slicer: Bambu Studio 02.09.02.63, command line, on Windows. Project files are
written as 3MF; the machine-specific G-code is stripped from them, so each 3MF
re-slices on the printer's own machine. The round trip was checked: re-slicing
the delivered `shell.3mf` and `cap.3mf` reproduces the same layer count, mass
and time as the original slice.

## 1. Settings

| item | value |
|---|---|
| machine | 180 x 180 x 180 mm bed-slinger, open frame, 0.4 mm nozzle |
| bed plate | textured PEI, 70 °C (the stock machine profile defaults to a cool plate at 35 °C, which is wrong for PETG — `curr_bed_type` is overridden) |
| process | 0.20 mm layers, **3 wall loops**, Arachne wall generator, 20 % cubic infill, 4 top / 3 bottom shell layers |
| material | PETG, 245 °C nozzle, 1.75 mm, density 1.25 g/cm³ |
| supports (where enabled) | normal (auto), build plate only, 30° threshold, 0.2 mm top/bottom distance, 0.35 mm XY distance |
| brim (light pipe variant) | outer brim, 5 mm |

The process preset is the stock 0.20 mm profile for this machine with only
`wall_loops` raised from 2 to 3 and the wall generator set to Arachne, so the
design intent of "3 perimeters" is actually requested.

## 2. Per-part results

Orientations are exactly the ones documented in `DESIGN_NOTES.md`: shell opening
up, lid dome up, cap barb down, clip profile on the bed, light pipe flange
down. The print meshes in `print/stl/` are the exported STLs translated onto
the bed — no rotation, no scaling.

| part | variant | print time | filament | layers | height | support | slicer warning |
|---|---|---|---|---|---|---|---|
| shell | no support | 27 m 1 s | 6.61 g | 82 | 16.40 mm | 0 | *floating regions* |
| **shell** | **support** | **28 m 46 s** | **7.13 g** | 111 | 16.40 mm | 0.431 cm³ | – |
| lid | no support | 13 m 39 s | 2.35 g | 41 | 8.20 mm | 0 | *floating regions* |
| **lid** | **support** | **19 m 42 s** | **5.32 g** | 57 | 8.20 mm | 2.407 cm³ | – |
| cap | no support | 2 m 5 s | 0.12 g | 15 | 3.00 mm | 0 | – |
| **cap** | **support** | **2 m 58 s** | **0.24 g** | 19 | 3.00 mm | 0.095 cm³ | – |
| **clip** | **no support** | **14 m 10 s** | **1.19 g** | 70 | 14.00 mm | 0 | – |
| light pipe | no support | 29 s | 0.02 g | 9 | 1.80 mm | 0 | – |
| **light pipe** | **brim** | **38 s** | **0.05 g** | 9 | 1.80 mm | 0 | – |

Bold rows are the variants delivered as `<part>.3mf`. The layer count is the
slicer's total: with supports enabled the support material adds intermediate
layers (shell 82 → 111, lid 41 → 57) while the part's own layers stay at
0.2 mm.

Extruded volume by feature (mm³), no-support variants:

| part | outer wall | inner wall | infill | top/bottom | bridge | overhang wall | floating shell |
|---|---|---|---|---|---|---|---|
| shell | 1760.1 | 1923.7 | 1002.2 | 483.1 | 126.5 | 6.6 | 14.5 |
| lid | 410.5 | 263.7 | 697.9 | 249.6 | 178.7 | 85.2 | – |
| cap | 26.8 | 22.8 | 23.9 | 11.1 | 7.3 | 5.0 | – |
| clip | 535.4 | 444.7 | – | 7.2 | – | – | – |
| light pipe | 5.7 | 6.8 | 1.7 | 1.2 | – | – | – |

## 3. Verification 1 — does the 1.2 mm wall resolve to 3 perimeters?

**No, and the wall is not 1.2 mm either.** Measured from the exported shell
mesh along a vertical probe at part x = 14.5 mm (between two grip ribs) on the
-Y long wall:

| height (print z) | wall thickness in the mesh | beads the slicer lays down | bead widths |
|---|---|---|---|
| 4.0 mm | 1.374 mm | 4 | 0.336 / 0.289 / 0.288 / 0.336 mm |
| 8.0 mm | 1.578 mm | 4 | 0.336 / 0.385 / 0.386 / 0.336 mm |
| 12.0 mm | 1.768 mm | – | – |
| 16.0 mm | 1.954 mm | 5 | 0.336 / 0.336 / 0.440 / 0.336 / 0.336 mm |

The cavity is a straight prism while the outer wall is drafted 0.95x, so the
side wall grows from about 1.2 mm at the bottom of the wall to 1.95 mm at the
parting line; only the floor is exactly 1.2 mm thick. The wall is nevertheless **fully resolved** — the
beads cover the whole section with ~0.02 mm gaps between them and no void — but
it resolves as 4 beads (1.37–1.58 mm wall) and 5 beads (1.95 mm wall) with
Arachne variable widths, not as three 0.4 mm perimeters. Setting `wall_loops`
to 2, 3 or 4 does not change the beads at this probe (the thin-wall handler
caps them); it only changes the total mass (6.46 / 6.64 / 6.69 g).

`DESIGN_NOTES.md` states "wall 1.2 mm = 3 perimeters at a 0.4 mm nozzle". That
should be corrected to "floor 1.2 mm, side walls 1.2–1.95 mm, fully resolved
with 4–5 variable-width beads".

## 4. Verification 2 — do the M2 insert holes and counterbores survive?

**Yes — with one caveat.** Radial probes around the boss axis (part 4.25,
5.43 mm) in the sliced G-code:

| feature | modelled radius | measured bead radius | result |
|---|---|---|---|
| M2 insert pocket ⌀3.3 | 1.65 mm | 1.834–1.886 mm | open, nothing inside |
| screw clearance hole ⌀2.2 | 1.10 mm | 1.265–1.314 mm | open |
| counterbore ⌀4.2 | 2.10 mm | 2.263–2.315 mm | open |
| boss OD ⌀5.0 | 2.50 mm | 2.235–2.293 mm | present |

(Bead centres sit 0.2 mm inside the modelled surface, so a measured bead radius
of r + 0.2 means the hole is exactly on size.)

The caveat: in the documented dome-up orientation the insert pocket opens
**downwards**, so with support generation enabled the slicer puts support
material inside the ⌀3.3 bore (measured support beads at r = 0.86 mm and
1.10–1.14 mm). That support has to be dug out before the heat-set inserts are
pressed in. Without supports the pocket is clear, but then the whole lid
underside is unsupported (see below).

Other small features, same method:

| feature | modelled | measured | result |
|---|---|---|---|
| mic port ⌀1.5 | r 0.75 | bead r 0.914–0.959 | open |
| LED window ⌀3.4 | r 1.70 | bead r 1.866–1.914 | open |
| speaker grille slot | 7.0 x 1.6 mm | no extrusion along the slot ray | open |
| wordmark relief 0.35 mm | top at 8.20 mm | 107 / 168 outer-wall moves at z = 8.0 / 8.2 | printed as 2 layers |
| USB-C slot 12.6 x 6.4 | open at the parting line | no extrusion in the slot at z = 12 | open, no bridge |
| slide-switch slot 5.4 x 2.9 | +Y wall | no extrusion in the slot at z = 4 | open |

## 5. Findings that need a decision before printing

1. **The lid cannot be printed without supports in the documented
   orientation.** Printed dome-up, the whole inner face of the lid plate is a
   6.6 mm high overhang; the slicer warns "floating regions" and bridges
   178.7 mm³ between the bosses, the speaker ring and the UI posts. With
   supports it costs 2.407 cm³ of support material and 5.32 g instead of
   2.35 g. Printing it dome-down is blocked by the 0.35 mm wordmark relief,
   which would then be the only thing touching the bed.
2. **Support material inside the M2 insert pockets** (see §4). A support
   blocker around the four bosses, or a lid variant without the wordmark
   printed dome-down, removes the problem.
3. **The shell's metal-clip recess** (26 x 14 x 0.7 mm on the back face) leaves
   a 0.5 mm roof that the slicer prints as a 126.5 mm³ bridge and warns about
   as a floating region. Enabling supports fills the recess (0.431 cm³) and
   gives a clean pocket for the clip; the support is only 0.7 mm deep and easy
   to remove.
4. **The cap's ⌀9.0 flange overhangs the ⌀6.0 plunger by 1.5 mm** at z = 2.0 mm
   and its ⌀4.0 bore is a 4 mm bridge (5.0 mm³ overhang wall, 7.3 mm³ bridge).
   Supports (0.095 cm³) remove the droop; without them PETG will sag on the
   flange underside, which is the face that seats in the lid recess.
5. **The light pipe does not sit on its flange.** As exported, the ⌀4.0 flange
   starts 0.2 mm above the bottom of the ⌀3.3 body, so the part rests on a
   0.2 mm stub and the flange's 0.35 mm radial step lands on layer 2 as an
   overhang. Trimming the stub would let it print flange-down as documented.
6. **The wall thickness claim** in `DESIGN_NOTES.md` (§3 above).

## 6. Plate layout and two-tone

All five parts fit on one 180 x 180 mm plate with room to spare. The layout
below is the one actually sliced (plate coordinates of each part's bounding-box
centre, bed origin front-left):

| part | centre (x, y) | bounding box |
|---|---|---|
| shell | 109.25, 113.30 | x 81.75–136.75, y 97.30–129.30 |
| lid | 109.25, 66.30 | x 83.88–134.63, y 50.71–81.90 |
| clip | 56.25, 66.30 | x 43.25–69.25, y 62.85–69.75 |
| cap | 56.25, 101.30 | x 51.75–60.75, y 96.80–105.80 |
| light pipe | 56.25, 116.30 | x 54.25–58.25, y 114.30–118.30 |

The group spans 93.5 x 78.6 mm; the smallest gap is 8.5 mm (cap to light
pipe) and the closest part to the bed edge is 43 mm away. The prime tower of
the two-tone slice is placed at x 16.8–47.7, y 141.8–172.3 (measured in the
sliced G-code), clear of every part; the whole plate including the tower spans
x 16.8–140.0, y 47.0–172.3.

**Two-tone on one plate works, but it is not the cheapest way to print this.**
The single multi-colour plate (shell + clip in the body colour, lid + cap +
light pipe in the accent colour, one AMS-lite-class unit, prime tower enabled)
slices successfully:

| | two-tone single plate | five parts on single-colour plates |
|---|---|---|
| print time | 2 h 8 m 24 s | 66 m 14 s (sum of the per-part slices) |
| filament | 29.04 g (14.93 g body + 14.11 g accent) | 13.93 g |
| of which parts | 13.82 g | 13.93 g |
| of which prime tower | 3.26 g | – |
| of which purge at the 42 filament changes | 11.96 g | – |
| layers | 82 (max z 16.4 mm) | – |
| support | 2.901 cm³ | 2.933 cm³ |

The two colours alternate through the build (42 filament changes over 82
layers), so the prime tower and the purge consume more filament than the parts
themselves. Recommendation: print the shell and the clip on one plate in the
body colour, and the lid, cap and light pipe on a second plate in the accent
colour — no multi-colour unit needed, about half the time and less than half
the filament. The two-tone plate is delivered as `plate_two_tone.3mf` for the
case where a single-plate build is wanted anyway.

## 7. Bed-slinger notes

* Tallest part: shell, 16.40 mm (111 layers with supports); then the clip at
  14.00 mm, the lid at 8.20 mm, the cap at 3.00 mm and the light pipe at
  1.80 mm. None of them is tall enough for bed wobble to matter, and no part
  is thin and tall.
* The light pipe's first layer is a ⌀3.3 mm disc (8.5 mm²). A brim is worth it:
  +9 s and +0.03 g. The brim variant is the delivered `lightpipe.3mf`.
* A 0.12 mm layer height would improve the light pipe (9 → 15 layers) and the
  cap dome; it is not needed for the shell, lid or clip.

## 8. Files

```
enclosure/v2/print/<part>.3mf            project per part, no G-code
enclosure/v2/print/plate_two_tone.3mf    all five parts, two filaments
enclosure/v2/print/slice_results.json    every number quoted above
enclosure/v2/print/make_print_stl.py     exported STL -> print-oriented copy
enclosure/v2/print/flatten_preset.py     preset flattening helpers
enclosure/v2/print/gcode_stats.py        G-code reader and probes
enclosure/v2/print/slice_all.py          slices everything and writes the 3MFs
enclosure/v2/print/stl/*.stl             print-oriented meshes (translation only)
```

Rebuild:

```
python enclosure/v2/print/make_print_stl.py
python enclosure/v2/print/slice_all.py
```

The slicer writes its scratch output to a temporary directory outside the
repository; no G-code is committed.
