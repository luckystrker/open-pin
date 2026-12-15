> Historical reference. For version 0.4.0 see the [current build guide](../../handbook/build-guide.md).

# Blender product renders

The presentation renders of the v2 enclosure. The geometry is the **actual
exported STL**, imported at 1:1000:

```
enclosure/v2/openpin_shell_v2.stl
enclosure/v2/openpin_lid_v2.stl
enclosure/v2/openpin_cap_v2.stl
enclosure/v2/openpin_lightpipe_v2.stl
enclosure/v2/modules/metal_clip.stl
renders/blender/assets/openpin_wordmark.stl
```

Blender **4.5.2 LTS**, Cycles CPU, AgX, 64–128 samples with OpenImageDenoise.
The scene is a paper cyclorama with a soft key / fill / rim set. A Z-wave bump
suggests the 0.2 mm print layers; the red light pipe is emissive.

The wordmark asset is generated from the same Arial Bold outline as the lid
relief. Regenerate it with CadQuery if the text ever changes:

```python
import cadquery as cq
wm = (cq.Workplane("XY", origin=(32, 16, 17.65))
      .text("open-pin", 3.2, 0.43, fontPath=r"C:\Windows\Fonts\arialbd.ttf"))
cq.exporters.export(wm, "renders/blender/assets/openpin_wordmark.stl",
                    exportType="STL", tolerance=0.02, angularTolerance=0.05)
```

## Build the images

```bash
blender --background --factory-startup --python renders/blender/render_pin.py
python renders/blender/annotate_pin.py
python renders/blender/compose_colorways.py
python scripts/make_readme_hero.py
```

For a fast composition check, add `-- --preview` to the Blender command. To
render one view only:

```bash
blender --background --factory-startup --python renders/blender/render_pin.py -- --only dark
```

Views: `paper`, `annotated`, `detail`, `back`, `colorways`, `dark`.

## Outputs (`out/`)

| File | Use |
|---|---|
| `pin_dark_hero.png` | README hero, pin on the right, type added by `scripts/make_readme_hero.py` |
| `pin_paper_hero.png` | clean paper-studio product shot |
| `pin_annotated.png` | feature callouts, generated from the camera projection JSON |
| `pin_detail.png` | square sunburst-grille macro |
| `pin_back.png` | back / metal clip, clip shown lifted for clarity |
| `pin_colorways.png` | paper + red, signal red, ink + red line-up |

## Honesty notes

- The colourways are **suggested filament combinations** for a printed case.
  The CAD is colour-neutral.
- `pin_back.png` lifts the flat metal clip 1.1 mm out of its recess so it can
  be seen; the image says so.
- The four M2 button-head screws and the dark USB-C liner are render props
  from the documented BOM / assembly, not new case features.
- These are visualisations of the exported mesh. They do not prove print fit,
  RF range, microphone acoustics or battery behaviour; the physical bench
  checklist is in [`handbook/bench-test.md`](../../handbook/bench-test.md).
