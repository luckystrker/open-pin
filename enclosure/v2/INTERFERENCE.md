# open-pin enclosure v2 — internals interference / clearance report

Envelope 55 x 32 x 16 mm (rev B, XIAO ESP32-S3 primary). All dimensions in mm, global enclosure coordinates.

## Method

* Every module is placed at its **MAX** envelope from the module dimension table (battery 37.5 x 25.5 x 5.5, XIAO 21 x 17.8 x 3.5, INMP441 13 x 9 x 2.2 (rotated), MAX98357A 19 x 20 x 3.0, speaker ⌀21 x 5.5, switch 8.5 x 3.8 x 4.0, tact 6 x 6 x 5, LED ⌀3 x 5.0, JST-PH mated 4.5 x 8.0, M2 insert OD 3.6 x 4.0, metal clip 25 x 8 x 0.6, lanyard cord ⌀2.0).
* Clearance = axis-aligned bounding-box (AABB) gap; the reported value is the largest separation along any axis (>= 0 means no overlap). Cylinders are tested with the AABB of their cylinder, except the speaker locating ring (radial test) and the cord (radial test in the ear hole).
* **PASS** = no overlap. **PASS (TIGHT)** = separated by < 0.2 mm. **PASS (CONTACT)** = 0.0 mm, i.e. a designed resting contact (module on the floor, in its pocket, or on its support plate). **FAIL** = AABB overlap.
* Module vs `shell_walls+lid_face` = distance from the module AABB to the cavity box (48.3 x 27.24 x 12.9).

## Internal volume

* available cavity volume: **16972 mm³** (48.30 x 27.24 x 12.90)
* module volume (AABB sum): **10961 mm³** = **64.6 %** of the cavity

## Pairwise clearances

| A | B | clearance (mm) | result | note |
|---|---|---|---|---|
| battery_502535 | mic_INMP441 | 0.4 | PASS | axis x |
| battery_502535 | jst_ph_mated | 3.1 | PASS | axis x |
| battery_502535 | slide_switch | 1.5 | PASS | axis x |
| battery_502535 | xiao_esp32s3 | 0.5 | PASS | axis z |
| battery_502535 | amp_MAX98357A | 4.2 | PASS | axis z |
| battery_502535 | speaker_20mm | 1.4 | PASS | axis z |
| battery_502535 | tact_button | 3.0 | PASS | axis x |
| battery_502535 | led_3mm | 4.5 | PASS | axis x |
| battery_502535 | insert_1 | 2.9 | PASS | axis z |
| battery_502535 | insert_2 | 2.9 | PASS | axis z |
| battery_502535 | insert_3 | 6.0 | PASS | axis x |
| battery_502535 | insert_4 | 6.0 | PASS | axis x |
| mic_INMP441 | jst_ph_mated | 2.1 | PASS | axis y |
| mic_INMP441 | slide_switch | 3.2 | PASS | axis y |
| mic_INMP441 | xiao_esp32s3 | 3.8 | PASS | axis z |
| mic_INMP441 | amp_MAX98357A | 7.5 | PASS | axis z |
| mic_INMP441 | speaker_20mm | 17.0 | PASS | axis x |
| mic_INMP441 | tact_button | 5.6 | PASS | axis z |
| mic_INMP441 | led_3mm | 5.2 | PASS | axis z |
| mic_INMP441 | insert_1 | 34.0 | PASS | axis x |
| mic_INMP441 | insert_2 | 34.0 | PASS | axis x |
| mic_INMP441 | insert_3 | 6.2 | PASS | axis z |
| mic_INMP441 | insert_4 | 6.2 | PASS | axis z |
| mic_INMP441 | metal_clip | 1.8 | PASS | axis x |
| jst_ph_mated | slide_switch | 18.3 | PASS | axis y |
| jst_ph_mated | xiao_esp32s3 | 1.8 | PASS | axis x |
| jst_ph_mated | amp_MAX98357A | 1.7 | PASS | axis z |
| jst_ph_mated | speaker_20mm | 19.7 | PASS | axis x |
| jst_ph_mated | tact_button | 10.1 | PASS | axis y |
| jst_ph_mated | led_3mm | 2.6 | PASS | axis y |
| jst_ph_mated | insert_1 | 36.7 | PASS | axis x |
| jst_ph_mated | insert_2 | 36.7 | PASS | axis x |
| jst_ph_mated | insert_3 | 0.4 | PASS | axis z |
| jst_ph_mated | insert_4 | 18.04 | PASS | axis y |
| jst_ph_mated | metal_clip | 4.72 | PASS | axis y |
| slide_switch | xiao_esp32s3 | 2.0 | PASS | axis z |
| slide_switch | amp_MAX98357A | 5.7 | PASS | axis z |
| slide_switch | speaker_20mm | 18.1 | PASS | axis x |
| slide_switch | tact_button | 3.8 | PASS | axis z |
| slide_switch | led_3mm | 12.7 | PASS | axis y |
| slide_switch | insert_1 | 35.1 | PASS | axis x |
| slide_switch | insert_2 | 35.1 | PASS | axis x |
| slide_switch | insert_3 | 18.9 | PASS | axis y |
| slide_switch | insert_4 | 4.4 | PASS | axis z |
| slide_switch | metal_clip | 5.58 | PASS | axis y |
| xiao_esp32s3 | amp_MAX98357A | 0.2 | PASS (TIGHT) | axis z |
| xiao_esp32s3 | speaker_20mm | 0.1 | PASS (TIGHT) | axis x |
| xiao_esp32s3 | tact_button | 1.7 | PASS | axis x |
| xiao_esp32s3 | led_3mm | 3.2 | PASS | axis x |
| xiao_esp32s3 | insert_1 | 17.1 | PASS | axis x |
| xiao_esp32s3 | insert_2 | 17.1 | PASS | axis x |
| xiao_esp32s3 | insert_3 | 4.7 | PASS | axis x |
| xiao_esp32s3 | insert_4 | 4.7 | PASS | axis x |
| xiao_esp32s3 | metal_clip | 6.1 | PASS | axis z |
| amp_MAX98357A | speaker_20mm | 0.2 | PASS (TIGHT) | axis x |
| amp_MAX98357A | tact_button | 0.4 | PASS | axis x |
| amp_MAX98357A | led_3mm | 1.9 | PASS | axis x |
| amp_MAX98357A | insert_1 | 17.2 | PASS | axis x |
| amp_MAX98357A | insert_2 | 17.2 | PASS | axis x |
| amp_MAX98357A | insert_3 | 3.4 | PASS | axis x |
| amp_MAX98357A | insert_4 | 3.4 | PASS | axis x |
| amp_MAX98357A | metal_clip | 9.8 | PASS | axis z |
| speaker_20mm | tact_button | 19.6 | PASS | axis x |
| speaker_20mm | led_3mm | 21.1 | PASS | axis x |
| speaker_20mm | insert_1 | 1.576 | PASS | radial |
| speaker_20mm | insert_2 | 1.576 | PASS | radial |
| speaker_20mm | insert_3 | 24.329 | PASS | radial |
| speaker_20mm | insert_4 | 24.329 | PASS | radial |
| speaker_20mm | metal_clip | 7.0 | PASS | axis z |
| tact_button | led_3mm | 4.5 | PASS | axis y |
| tact_button | insert_1 | 36.6 | PASS | axis x |
| tact_button | insert_2 | 36.6 | PASS | axis x |
| tact_button | insert_3 | 10.7 | PASS | axis y |
| tact_button | insert_4 | 1.94 | PASS | axis y |
| tact_button | metal_clip | 7.9 | PASS | axis z |
| led_3mm | insert_1 | 38.1 | PASS | axis x |
| led_3mm | insert_2 | 38.1 | PASS | axis x |
| led_3mm | insert_3 | 3.2 | PASS | axis y |
| led_3mm | insert_4 | 12.44 | PASS | axis y |
| led_3mm | metal_clip | 7.5 | PASS | axis z |
| insert_1 | insert_2 | 18.64 | PASS | axis y |
| insert_1 | insert_3 | 39.6 | PASS | axis x |
| insert_1 | insert_4 | 39.6 | PASS | axis x |
| insert_1 | metal_clip | 8.5 | PASS | axis z |
| insert_2 | insert_3 | 39.6 | PASS | axis x |
| insert_2 | insert_4 | 39.6 | PASS | axis x |
| insert_2 | metal_clip | 8.5 | PASS | axis z |
| insert_3 | insert_4 | 18.64 | PASS | axis y |
| insert_3 | metal_clip | 8.5 | PASS | axis z |
| insert_4 | metal_clip | 8.5 | PASS | axis z |
| battery_502535 | boss_1 | 2.9 | PASS | axis z |
| battery_502535 | boss_2 | 2.9 | PASS | axis z |
| battery_502535 | boss_3 | 5.3 | PASS | axis x |
| battery_502535 | boss_4 | 5.3 | PASS | axis x |
| battery_502535 | ui_plate | 2.6 | PASS | axis x |
| battery_502535 | ui_post_1 | 2.8 | PASS | axis x |
| battery_502535 | ui_post_2 | 2.8 | PASS | axis x |
| battery_502535 | batt_rib_1 | 0.0 | PASS (CONTACT) | axis y |
| battery_502535 | batt_rib_2 | 0.0 | PASS (CONTACT) | axis y |
| battery_502535 | switch_wall_1 | 0.5 | PASS | axis x |
| battery_502535 | switch_wall_2 | 10.0 | PASS | axis x |
| mic_INMP441 | boss_1 | 33.3 | PASS | axis x |
| mic_INMP441 | boss_2 | 33.3 | PASS | axis x |
| mic_INMP441 | boss_3 | 6.2 | PASS | axis z |
| mic_INMP441 | boss_4 | 6.2 | PASS | axis z |
| mic_INMP441 | ui_plate | 4.8 | PASS | axis z |
| mic_INMP441 | ui_post_1 | 5.6 | PASS | axis z |
| mic_INMP441 | ui_post_2 | 5.6 | PASS | axis z |
| mic_INMP441 | batt_rib_1 | 6.13 | PASS | axis y |
| mic_INMP441 | batt_rib_2 | 6.37 | PASS | axis y |
| mic_INMP441 | switch_wall_1 | 2.2 | PASS | axis y |
| mic_INMP441 | switch_wall_2 | 2.2 | PASS | axis y |
| jst_ph_mated | boss_1 | 36.0 | PASS | axis x |
| jst_ph_mated | boss_2 | 36.0 | PASS | axis x |
| jst_ph_mated | boss_3 | 0.4 | PASS | axis z |
| jst_ph_mated | boss_4 | 17.34 | PASS | axis y |
| jst_ph_mated | ui_plate | 5.7 | PASS | axis y |
| jst_ph_mated | ui_post_1 | 6.6 | PASS | axis y |
| jst_ph_mated | ui_post_2 | 17.6 | PASS | axis y |
| jst_ph_mated | batt_rib_1 | 5.0 | PASS | axis x |
| jst_ph_mated | batt_rib_2 | 21.47 | PASS | axis y |
| jst_ph_mated | switch_wall_1 | 17.3 | PASS | axis y |
| jst_ph_mated | switch_wall_2 | 17.3 | PASS | axis y |
| slide_switch | boss_1 | 34.4 | PASS | axis x |
| slide_switch | boss_2 | 34.4 | PASS | axis x |
| slide_switch | boss_3 | 18.2 | PASS | axis y |
| slide_switch | boss_4 | 4.4 | PASS | axis z |
| slide_switch | ui_plate | 3.0 | PASS | axis z |
| slide_switch | ui_post_1 | 8.7 | PASS | axis y |
| slide_switch | ui_post_2 | 3.8 | PASS | axis z |
| slide_switch | batt_rib_1 | 22.33 | PASS | axis y |
| slide_switch | batt_rib_2 | 3.4 | PASS | axis x |
| slide_switch | switch_wall_1 | 0.0 | PASS (CONTACT) | axis x |
| slide_switch | switch_wall_2 | 0.0 | PASS (CONTACT) | axis x |
| xiao_esp32s3 | boss_1 | 16.4 | PASS | axis x |
| xiao_esp32s3 | boss_2 | 16.4 | PASS | axis x |
| xiao_esp32s3 | boss_3 | 4.0 | PASS | axis x |
| xiao_esp32s3 | boss_4 | 4.0 | PASS | axis x |
| xiao_esp32s3 | ui_plate | 1.3 | PASS | axis x |
| xiao_esp32s3 | ui_post_1 | 1.5 | PASS | axis x |
| xiao_esp32s3 | ui_post_2 | 1.5 | PASS | axis x |
| xiao_esp32s3 | batt_rib_1 | 4.8 | PASS | axis z |
| xiao_esp32s3 | batt_rib_2 | 4.8 | PASS | axis z |
| xiao_esp32s3 | switch_wall_1 | 1.6 | PASS | axis z |
| xiao_esp32s3 | switch_wall_2 | 8.7 | PASS | axis x |
| amp_MAX98357A | boss_1 | 16.5 | PASS | axis x |
| amp_MAX98357A | boss_2 | 16.5 | PASS | axis x |
| amp_MAX98357A | boss_3 | 2.7 | PASS | axis x |
| amp_MAX98357A | boss_4 | 2.7 | PASS | axis x |
| amp_MAX98357A | ui_plate | 1.9 | PASS | axis z |
| amp_MAX98357A | ui_post_1 | 0.2 | PASS | axis x |
| amp_MAX98357A | ui_post_2 | 0.2 | PASS | axis x |
| amp_MAX98357A | batt_rib_1 | 8.5 | PASS | axis z |
| amp_MAX98357A | batt_rib_2 | 8.5 | PASS | axis z |
| amp_MAX98357A | switch_wall_1 | 5.3 | PASS | axis z |
| amp_MAX98357A | switch_wall_2 | 7.4 | PASS | axis x |
| speaker_20mm | boss_1 | 0.876 | PASS | radial |
| speaker_20mm | boss_2 | 0.876 | PASS | radial |
| speaker_20mm | boss_3 | 23.629 | PASS | radial |
| speaker_20mm | boss_4 | 23.629 | PASS | radial |
| speaker_20mm | ui_plate | 19.2 | PASS | axis x |
| speaker_20mm | ui_post_1 | 19.4 | PASS | axis x |
| speaker_20mm | ui_post_2 | 19.4 | PASS | axis x |
| speaker_20mm | batt_rib_1 | 5.7 | PASS | axis z |
| speaker_20mm | batt_rib_2 | 5.7 | PASS | axis z |
| speaker_20mm | switch_wall_1 | 17.1 | PASS | axis x |
| speaker_20mm | switch_wall_2 | 26.6 | PASS | axis x |
| tact_button | boss_1 | 35.9 | PASS | axis x |
| tact_button | boss_2 | 35.9 | PASS | axis x |
| tact_button | boss_3 | 10.0 | PASS | axis y |
| tact_button | boss_4 | 1.24 | PASS | axis y |
| tact_button | ui_plate | 0.0 | PASS (CONTACT) | axis z |
| tact_button | ui_post_1 | 0.5 | PASS | axis y |
| tact_button | ui_post_2 | 1.5 | PASS | axis y |
| tact_button | batt_rib_1 | 14.13 | PASS | axis y |
| tact_button | batt_rib_2 | 6.6 | PASS | axis z |
| tact_button | switch_wall_1 | 3.4 | PASS | axis z |
| tact_button | switch_wall_2 | 3.4 | PASS | axis z |
| led_3mm | boss_1 | 37.4 | PASS | axis x |
| led_3mm | boss_2 | 37.4 | PASS | axis x |
| led_3mm | boss_3 | 2.5 | PASS | axis y |
| led_3mm | boss_4 | 11.74 | PASS | axis y |
| led_3mm | ui_plate | 0.1 | PASS (TIGHT) | axis y |
| led_3mm | ui_post_1 | 1.0 | PASS | axis y |
| led_3mm | ui_post_2 | 12.0 | PASS | axis y |
| led_3mm | batt_rib_1 | 6.63 | PASS | axis y |
| led_3mm | batt_rib_2 | 15.87 | PASS | axis y |
| led_3mm | switch_wall_1 | 11.7 | PASS | axis y |
| led_3mm | switch_wall_2 | 11.7 | PASS | axis y |
| insert_1 | boss_2 | 17.94 | PASS | axis y |
| insert_1 | boss_3 | 38.9 | PASS | axis x |
| insert_1 | boss_4 | 38.9 | PASS | axis x |
| insert_1 | ui_plate | 36.2 | PASS | axis x |
| insert_1 | ui_post_1 | 36.4 | PASS | axis x |
| insert_1 | ui_post_2 | 36.4 | PASS | axis x |
| insert_1 | batt_rib_1 | 7.2 | PASS | axis z |
| insert_1 | batt_rib_2 | 22.07 | PASS | axis y |
| insert_1 | switch_wall_1 | 34.1 | PASS | axis x |
| insert_1 | switch_wall_2 | 43.6 | PASS | axis x |
| insert_2 | boss_1 | 17.94 | PASS | axis y |
| insert_2 | boss_3 | 38.9 | PASS | axis x |
| insert_2 | boss_4 | 38.9 | PASS | axis x |
| insert_2 | ui_plate | 36.2 | PASS | axis x |
| insert_2 | ui_post_1 | 36.4 | PASS | axis x |
| insert_2 | ui_post_2 | 36.4 | PASS | axis x |
| insert_2 | batt_rib_1 | 22.07 | PASS | axis y |
| insert_2 | batt_rib_2 | 7.2 | PASS | axis z |
| insert_2 | switch_wall_1 | 34.1 | PASS | axis x |
| insert_2 | switch_wall_2 | 43.6 | PASS | axis x |
| insert_3 | boss_1 | 38.9 | PASS | axis x |
| insert_3 | boss_2 | 38.9 | PASS | axis x |
| insert_3 | boss_4 | 17.94 | PASS | axis y |
| insert_3 | ui_plate | 6.3 | PASS | axis y |
| insert_3 | ui_post_1 | 7.2 | PASS | axis y |
| insert_3 | ui_post_2 | 18.2 | PASS | axis y |
| insert_3 | batt_rib_1 | 7.9 | PASS | axis x |
| insert_3 | batt_rib_2 | 22.07 | PASS | axis y |
| insert_3 | switch_wall_1 | 17.9 | PASS | axis y |
| insert_3 | switch_wall_2 | 17.9 | PASS | axis y |
| insert_4 | boss_1 | 38.9 | PASS | axis x |
| insert_4 | boss_2 | 38.9 | PASS | axis x |
| insert_4 | boss_3 | 17.94 | PASS | axis y |
| insert_4 | ui_plate | 0.6 | PASS | axis z |
| insert_4 | ui_post_1 | 8.44 | PASS | axis y |
| insert_4 | ui_post_2 | 0.2 | PASS | axis x |
| insert_4 | batt_rib_1 | 22.07 | PASS | axis y |
| insert_4 | batt_rib_2 | 7.9 | PASS | axis x |
| insert_4 | switch_wall_1 | 4.5 | PASS | axis x |
| insert_4 | switch_wall_2 | 4.0 | PASS | axis z |
| metal_clip | boss_1 | 8.5 | PASS | axis z |
| metal_clip | boss_2 | 8.5 | PASS | axis z |
| metal_clip | boss_3 | 8.5 | PASS | axis z |
| metal_clip | boss_4 | 8.5 | PASS | axis z |
| metal_clip | ui_plate | 7.1 | PASS | axis z |
| metal_clip | ui_post_1 | 7.9 | PASS | axis z |
| metal_clip | ui_post_2 | 7.9 | PASS | axis z |
| metal_clip | batt_rib_1 | 8.75 | PASS | axis y |
| metal_clip | batt_rib_2 | 8.75 | PASS | axis y |
| metal_clip | switch_wall_1 | 4.58 | PASS | axis y |
| metal_clip | switch_wall_2 | 11.4 | PASS | axis x |
| battery_502535 | shell_walls+lid_face | 0.0 | PASS (CONTACT) | inside cavity |
| mic_INMP441 | shell_walls+lid_face | 0.0 | PASS (CONTACT) | inside cavity |
| jst_ph_mated | shell_walls+lid_face | 0.0 | PASS (CONTACT) | inside cavity |
| slide_switch | shell_walls+lid_face | 0.0 | PASS (CONTACT) | inside cavity |
| xiao_esp32s3 | shell_walls+lid_face | 3.12 | PASS | inside cavity |
| amp_MAX98357A | shell_walls+lid_face | 0.2 | PASS | inside cavity |
| speaker_20mm | shell_walls+lid_face | 0.3 | PASS | inside cavity |
| tact_button | shell_walls+lid_face | 0.1 | PASS (TIGHT) | inside cavity |
| led_3mm | shell_walls+lid_face | 0.5 | PASS | inside cavity |
| insert_1 | shell_walls+lid_face | 0.5 | PASS | inside cavity |
| insert_2 | shell_walls+lid_face | 0.5 | PASS | inside cavity |
| insert_3 | shell_walls+lid_face | 0.5 | PASS | inside cavity |
| insert_4 | shell_walls+lid_face | 0.5 | PASS | inside cavity |
| speaker_20mm | speaker_ring | 0.2 | PASS (TIGHT) | radial |
| lanyard_cord | ear_hole | 0.1 | PASS (TIGHT) | radial |
| metal_clip | clip_recess | 0.5 | PASS | recess fit |

## Summary

* pairs checked: **256**
* worst clearance: **0.0 mm**
* FAIL pairs: **0**
* TIGHT pairs (< 0.2 mm): **7**
  * TIGHT xiao_esp32s3 vs amp_MAX98357A: 0.200 mm
  * TIGHT xiao_esp32s3 vs speaker_20mm: 0.100 mm
  * TIGHT amp_MAX98357A vs speaker_20mm: 0.200 mm
  * TIGHT led_3mm vs ui_plate: 0.100 mm
  * TIGHT tact_button vs shell_walls+lid_face: 0.100 mm
  * TIGHT speaker_20mm vs speaker_ring: 0.200 mm
  * TIGHT lanyard_cord vs ear_hole: 0.100 mm

## Documented deviations / open items

1. **Antenna vs battery metal** — the XIAO antenna end sits 0.50 mm above the 502535 cell (foam only). The module dimension table asks for >= 5 mm of metal-free space at the antenna. Not achievable inside 55 x 32 x 16 with a 37.5 mm cell and a 21 mm XIAO; **verify RSSI on the bench** or fit a 35 mm cell.
2. **INMP441 at MAX (16 x 14 x 2.2) does not fit** — the cavity is 48.3 x 27.24; battery + XIAO + speaker + amp consume the whole layer. The design therefore uses the documented **13 x 9 mm** clone envelope (rotated to 9 x 13) in the +X strip. A 16 x 14 breakout needs **H = 18 mm** (3-high stack) — see DESIGN_NOTES.md.
3. **Second tactile switch** is a spare part (BOM quantity 2) and is not installed in the enclosure.
4. **Printed clip vs metal clip** — the exported `openpin_clip_v2.stl` is the printable alternative; the assembly carries the metal clip. They share the floor recess and are mutually exclusive.

