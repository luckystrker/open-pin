# case-v2 revision request (owner, 2026-12-06)

Status: QUEUED — runs after the running firmware stage finishes (one Implementation turn at a time).

## Owner decisions
1. **Enclosure height 16 mm -> 18 mm.** Reason: the full-size INMP441 breakout (MAX envelope 16 x 14 x 2.2 mm) must fit. The current v2 uses a 13 x 9 mm clone envelope because 16 x 14 does not fit the 55 x 32 x 16 cavity. With H = 18 mm the MAX envelope must be used, no shrinking of the part.
2. **XIAO antenna clearance >= 5 mm from the battery.** Currently 0.50 mm above the cell. The antenna keep-out must be respected by layout (move the cell, shorten it, or relocate the XIAO), not by ignoring it.
3. **Real module geometry instead of bounding-box primitives.** The internals assembly must no longer be plain boxes.

## Scope of the revision stage- Re-run the parametric case at 55 x 32 x 18 mm; update every dependent dimension (wall, floor, lid dome, crown plateau, bosses, slots, cutouts).
- Update `scripts/check_enclosure.py` TARGETS to the new height and re-verify (manifold, volume, dims within 0.15 mm).
- Regenerate STL/STEP exports, the internals assembly, the interference report, and all renders under `renders/v2/`.
- Replace primitive module bodies with real-geometry models:
  - XIAO ESP32-S3: board outline with castellated pads, USB-C receptacle, antenna area, BAT pads, mounting holes.
  - INMP441 breakout: board with the acoustic port hole, header pads, and the MEMS can.
  - MAX98357A breakout: board with terminal block / solder pads, IC, and the SD/GAIN jumpers.
  - Speaker 20 mm: basket, cone, surround, magnet.
  - LiPo 502535: pouch with protection PCB strip, leads and JST-PH plug.
  - SS-12D00 slide switch: body, actuator, pins.
  - Tactile switch 6x6x5: body, plunger, pins.
  - 3 mm LED: dome, flange, leads.
  - M2 heat-set insert: knurled body.
  - JST-PH mated pair, metal clip, lanyard cord.
- Preferred source for real geometry: freely licensed vendor or KiCad-library STEP models where they can be fetched without a purchase and without a heavy toolchain install; otherwise accurate parametric CadQuery geometry built from the datasheet drawings. State per module which of the two it is. Never present a primitive as a real model.
- Envelope and interference numbers must be recomputed from the new geometry; the report must state the antenna-to-cell clearance explicitly.

## Follow-up stage: slicing verification (owner has a Bambu Lab printer)
Owner asked to slice the model and see whether it actually prints. Separate narrow stage after the revision geometry lands.

- Install a Bambu-compatible slicer on C: (Bambu Studio preferred; OrcaSlicer or PrusaSlicer CLI acceptable if Bambu Studio has no usable command line). Installs on C: are pre-approved; no purchases, no GPU.
- Slice shell, lid, cap, light pipe and clip at 0.4 mm nozzle, 0.2 mm layers, PETG, in the orientations documented in `enclosure/v2/DESIGN_NOTES.md` (shell opening up, lid dome up, cap barb down, clip profile on the bed, light pipe flange down).
- Report per part: print time, filament mass, support volume, layer count, and every slicer warning that matters — thin walls, unsupported overhangs, bridges, gaps that close up, features too small to resolve (mic port, LED window, grille slots, wordmark relief, USB-C and switch slots).
- Verify the 1.2 mm wall actually resolves to 3 perimeters and that the M2 insert holes and counterbores survive slicing.
- Save a ready-to-print project (3MF) per part plus a short SLICING.md with the settings and findings. Do not commit machine-specific G-code.
- Printer: **Bambu Lab A1 mini** (owner, confirmed 2026-12-06). 0.4 mm nozzle, build volume 180 x 180 x 180 mm, bed-slinger (moving bed), open frame, AMS lite available for multi-colour. Use the A1 mini 0.4 mm machine profile, not an X1C/P1S one.
- A1 mini specifics to respect in the slice report: bed-slinger means tall or thin parts can wobble, so report per-part print height and note any part that would benefit from a lower layer height or a brim; open frame means PETG needs the standard draft/enclosure-free PETG settings; two-tone (shell in body colour, lid/cap/light pipe in accent) is achievable with AMS lite and should be checked as a single multi-colour plate if the parts fit together on 180 x 180 mm.
- Envelope check: 55 x 32 x 18 mm fits the 180 x 180 mm bed with room for all five parts on one plate; verify and report the actual plate layout.
- The stage must not claim the part was printed. Slicing evidence only.
