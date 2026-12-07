# open-pin enclosure v2 — internals interference / clearance report

Envelope **55 x 32 x 18 mm** (rev B, XIAO ESP32-S3 primary). All dimensions in mm, global enclosure coordinates.

## Method

* Every module is modelled as **real geometry** (board outline, pads, connectors, cans, magnet, plunger, leads) at its **MAX** envelope from the module dimension table, not as a bounding box.
* Clearance = the **true 3D minimum distance between the two solids** (OCCT `BRepExtrema_DistShapeShape`). Round and L-shaped parts are therefore measured correctly; an AABB gap is not used.
* **PASS** = distance > 0. **PASS (TIGHT)** = 0 < distance < 0.2 mm. **PASS (CONTACT)** = distance 0 and the solids share no volume, i.e. a designed resting contact (module on the floor, on the cell, on its support plate, or on the wall ledges). **FAIL** = the solids share volume; the overlap is reported in mm^3.
* `module/enclosure` rows measure the distance to the whole shell solid and the whole lid solid, so the walls, the floor, the battery ribs, the switch pocket, the XIAO wall ledges, the mic shelf, the bosses, the speaker ring, the speaker seat, the UI plate and its posts are all covered. The speaker ring and the speaker seat are one printed body - make_lid() unions the seat's arm with the ring's outer wall - so that one pair is not measured as a clash.
* `feature/enclosure` and `feature/feature` rows check that everything hanging from the lid drops into the shell cavity without touching it, and that the lid features do not touch each other.
* `screw` rows check each M2 screw against the lid, the shell and its insert.
* The four heat-set inserts are pressed into their own bosses with a designed 0.15 mm radial interference, so `insert_i` vs `boss_i` and `insert_i` vs `lid` are not treated as clashes.

## Module geometry sources

| module | source | notes |
|---|---|---|
| amp_MAX98357A | parametric | 19 x 20 x 3.0 no-terminal variant (module table); TQFN-16 3.0 x 3.0 x 0.8, inductor 2.5 x 2.5 x 2.0, pad sizes ASSUMED |
| battery_502535 | parametric | pack 35.0 x 25.5 x 5.5 (module table allows 35-37.5 mm); pouch 32.5 long with r1.5 long-edge fillet, PCM strip 1.3 x 22.0 x 0.8, leads ⌀1.0 ASSUMED |
| insert_1 | parametric | M2 heat-set insert OD 3.6 x 4.0, three knurl bands, bore ⌀2.0 (module table) |
| insert_2 | parametric | M2 heat-set insert OD 3.6 x 4.0, three knurl bands, bore ⌀2.0 (module table) |
| insert_3 | parametric | M2 heat-set insert OD 3.6 x 4.0, three knurl bands, bore ⌀2.0 (module table) |
| insert_4 | parametric | M2 heat-set insert OD 3.6 x 4.0, three knurl bands, bore ⌀2.0 (module table) |
| jst_ph_mated | parametric | 2-pin JST-PH, 2.0 pitch, mated height 8.0, width 4.5 (module table); housing wall sizes ASSUMED |
| lanyard_cord | parametric | ⌀2.0 cord (module table) |
| led_3mm | parametric | ⌀3.0 x 5.0, flange ⌀4.5 x 1.0, lead pitch 2.54 (module table) |
| metal_clip | parametric | 25 x 8 x 0.6 spring-steel strip (module table) |
| mic_INMP441 | parametric | MAX envelope 16 x 14 x 2.2 (module table); can 4.72 x 3.76, PCB 1.0 and can height 1.2 ASSUMED |
| slide_switch | parametric | body 8.5 x 3.8 x 4.0, 3 pins @ 2.5, actuator 2.0 x 2.5, handle 2.8 mm (module table allows 2-7) ASSUMED |
| speaker_20mm | parametric | ⌀21 x 5.5 (module table); magnet ⌀11.0 x 2.0, basket cone ⌀11.0 -> ⌀20.6, rim 0.9, surround torus R8.45 r0.75 ASSUMED |
| tact_button | parametric | 6 x 6 x 5 with a 4.3 mm body + 0.7 mm ⌀3.5 plunger and four ⌀0.5 x 0.8 pins (module table) |
| xiao_esp32s3 | parametric | board 17.8 x 21.0, 14 pads @ 2.54, USB-C 8.94 x 7.3 x 3.2 overhanging 1.48 (module table); PCB 1.0, shield can 12.7 x 10.9 x 2.2, U.FL 3.0 x 3.0 x 1.2, BAT pads ASSUMED |

## Antenna keep-out (>= 5 mm of metal-free space)

Measured from the antenna region (full board width over the last 5.0 mm of the XIAO, through the board thickness) to every metal-bearing part, nearest first.

| part | clearance (mm) | result |
|---|---|---|
| tact_button | 1.0 | PASS (TIGHT) |
| mic_INMP441 | 2.858 | PASS (TIGHT) |
| insert_4 | 2.902 | PASS (TIGHT) |
| speaker_20mm | 3.147 | PASS (TIGHT) |
| screw_4 | 3.752 | PASS (TIGHT) |
| amp_MAX98357A | 4.867 | PASS (TIGHT) |
| battery_502535 | 5.05 | PASS |
| slide_switch | 5.35 | PASS |
| led_3mm | 9.098 | PASS |
| metal_clip | 11.201 | PASS |
| lanyard_cord | 11.433 | PASS |
| jst_ph_mated | 14.545 | PASS |
| insert_3 | 14.991 | PASS |
| screw_3 | 15.542 | PASS |
| insert_2 | 17.85 | PASS |
| screw_2 | 18.299 | PASS |
| insert_1 | 23.584 | PASS |
| screw_1 | 23.902 | PASS |

**Antenna to cell: 5.05 mm** — the requirement is >= 5.0 mm.

## Internal volume

* available cavity volume: **19999 mm^3** (48.30 x 27.24 x 15.20)
* module bounding volume: **11603 mm^3** = **58.0 %** of the cavity

## Pairwise clearances

| A | B | kind | clearance (mm) | result | overlap (mm^3) | note |
|---|---|---|---|---|---|---|
| battery_502535 | mic_INMP441 | module/module | 1.2 | PASS | 0.0 |  |
| battery_502535 | jst_ph_mated | module/module | 3.8 | PASS | 0.0 |  |
| battery_502535 | slide_switch | module/module | 1.5 | PASS | 0.0 |  |
| battery_502535 | xiao_esp32s3 | module/module | 5.0 | PASS | 0.0 |  |
| battery_502535 | amp_MAX98357A | module/module | 0.0 | PASS (CONTACT) | 0.0 |  |
| battery_502535 | speaker_20mm | module/module | 4.2 | PASS | 0.0 |  |
| battery_502535 | tact_button | module/module | 8.276 | PASS | 0.0 |  |
| battery_502535 | led_3mm | module/module | 9.607 | PASS | 0.0 |  |
| battery_502535 | insert_1 | module/module | 5.2 | PASS | 0.0 |  |
| battery_502535 | insert_2 | module/module | 5.2 | PASS | 0.0 |  |
| battery_502535 | insert_3 | module/module | 10.699 | PASS | 0.0 |  |
| battery_502535 | insert_4 | module/module | 10.699 | PASS | 0.0 |  |
| battery_502535 | metal_clip | module/module | 0.55 | PASS | 0.0 | clip on the outside of the floor |
| battery_502535 | lanyard_cord | module/module | 15.835 | PASS | 0.0 |  |
| mic_INMP441 | jst_ph_mated | module/module | 0.1 | PASS (TIGHT) | 0.0 |  |
| mic_INMP441 | slide_switch | module/module | 4.366 | PASS | 0.0 |  |
| mic_INMP441 | xiao_esp32s3 | module/module | 2.8 | PASS | 0.0 |  |
| mic_INMP441 | amp_MAX98357A | module/module | 9.102 | PASS | 0.0 |  |
| mic_INMP441 | speaker_20mm | module/module | 9.334 | PASS | 0.0 |  |
| mic_INMP441 | tact_button | module/module | 0.9 | PASS | 0.0 |  |
| mic_INMP441 | led_3mm | module/module | 1.7 | PASS | 0.0 |  |
| mic_INMP441 | insert_1 | module/module | 24.539 | PASS | 0.0 |  |
| mic_INMP441 | insert_2 | module/module | 25.0 | PASS | 0.0 |  |
| mic_INMP441 | insert_3 | module/module | 3.011 | PASS | 0.0 |  |
| mic_INMP441 | insert_4 | module/module | 4.756 | PASS | 0.0 |  |
| mic_INMP441 | metal_clip | module/module | 6.642 | PASS | 0.0 |  |
| mic_INMP441 | lanyard_cord | module/module | 5.776 | PASS | 0.0 |  |
| jst_ph_mated | slide_switch | module/module | 18.2 | PASS | 0.0 |  |
| jst_ph_mated | xiao_esp32s3 | module/module | 2.55 | PASS | 0.0 |  |
| jst_ph_mated | amp_MAX98357A | module/module | 19.376 | PASS | 0.0 |  |
| jst_ph_mated | speaker_20mm | module/module | 19.295 | PASS | 0.0 |  |
| jst_ph_mated | tact_button | module/module | 9.306 | PASS | 0.0 |  |
| jst_ph_mated | led_3mm | module/module | 3.696 | PASS | 0.0 |  |
| jst_ph_mated | insert_1 | module/module | 34.63 | PASS | 0.0 |  |
| jst_ph_mated | insert_2 | module/module | 39.468 | PASS | 0.0 |  |
| jst_ph_mated | insert_3 | module/module | 2.7 | PASS | 0.0 |  |
| jst_ph_mated | insert_4 | module/module | 17.893 | PASS | 0.0 |  |
| jst_ph_mated | metal_clip | module/module | 5.824 | PASS | 0.0 |  |
| jst_ph_mated | lanyard_cord | module/module | 9.982 | PASS | 0.0 |  |
| slide_switch | xiao_esp32s3 | module/module | 5.35 | PASS | 0.0 |  |
| slide_switch | amp_MAX98357A | module/module | 17.003 | PASS | 0.0 |  |
| slide_switch | speaker_20mm | module/module | 18.658 | PASS | 0.0 |  |
| slide_switch | tact_button | module/module | 4.601 | PASS | 0.0 |  |
| slide_switch | led_3mm | module/module | 13.73 | PASS | 0.0 |  |
| slide_switch | insert_1 | module/module | 38.132 | PASS | 0.0 |  |
| slide_switch | insert_2 | module/module | 32.669 | PASS | 0.0 |  |
| slide_switch | insert_3 | module/module | 19.102 | PASS | 0.0 |  |
| slide_switch | insert_4 | module/module | 5.5 | PASS | 0.0 |  |
| slide_switch | metal_clip | module/module | 5.804 | PASS | 0.0 |  |
| slide_switch | lanyard_cord | module/module | 11.116 | PASS | 0.0 |  |
| xiao_esp32s3 | amp_MAX98357A | module/module | 4.867 | PASS | 0.0 |  |
| xiao_esp32s3 | speaker_20mm | module/module | 2.565 | PASS | 0.0 |  |
| xiao_esp32s3 | tact_button | module/module | 1.0 | PASS | 0.0 |  |
| xiao_esp32s3 | led_3mm | module/module | 1.75 | PASS | 0.0 |  |
| xiao_esp32s3 | insert_1 | module/module | 17.85 | PASS | 0.0 |  |
| xiao_esp32s3 | insert_2 | module/module | 17.85 | PASS | 0.0 |  |
| xiao_esp32s3 | insert_3 | module/module | 2.902 | PASS | 0.0 |  |
| xiao_esp32s3 | insert_4 | module/module | 2.902 | PASS | 0.0 |  |
| xiao_esp32s3 | metal_clip | module/module | 11.1 | PASS | 0.0 |  |
| xiao_esp32s3 | lanyard_cord | module/module | 10.15 | PASS | 0.0 |  |
| amp_MAX98357A | speaker_20mm | module/module | 1.2 | PASS | 0.0 |  |
| amp_MAX98357A | tact_button | module/module | 21.695 | PASS | 0.0 |  |
| amp_MAX98357A | led_3mm | module/module | 22.783 | PASS | 0.0 |  |
| amp_MAX98357A | insert_1 | module/module | 4.2 | PASS | 0.0 |  |
| amp_MAX98357A | insert_2 | module/module | 4.186 | PASS | 0.0 |  |
| amp_MAX98357A | insert_3 | module/module | 23.836 | PASS | 0.0 |  |
| amp_MAX98357A | insert_4 | module/module | 23.837 | PASS | 0.0 |  |
| amp_MAX98357A | metal_clip | module/module | 6.05 | PASS | 0.0 |  |
| amp_MAX98357A | lanyard_cord | module/module | 30.778 | PASS | 0.0 |  |
| speaker_20mm | tact_button | module/module | 19.017 | PASS | 0.0 |  |
| speaker_20mm | led_3mm | module/module | 20.24 | PASS | 0.0 |  |
| speaker_20mm | insert_1 | module/module | 1.55 | PASS | 0.0 |  |
| speaker_20mm | insert_2 | module/module | 1.55 | PASS | 0.0 |  |
| speaker_20mm | insert_3 | module/module | 22.557 | PASS | 0.0 |  |
| speaker_20mm | insert_4 | module/module | 22.557 | PASS | 0.0 |  |
| speaker_20mm | metal_clip | module/module | 10.25 | PASS | 0.0 |  |
| speaker_20mm | lanyard_cord | module/module | 28.15 | PASS | 0.0 |  |
| tact_button | led_3mm | module/module | 3.25 | PASS | 0.0 |  |
| tact_button | insert_1 | module/module | 38.25 | PASS | 0.0 |  |
| tact_button | insert_2 | module/module | 36.909 | PASS | 0.0 |  |
| tact_button | insert_3 | module/module | 9.2 | PASS | 0.0 |  |
| tact_button | insert_4 | module/module | 2.44 | PASS | 0.0 |  |
| tact_button | metal_clip | module/module | 11.081 | PASS | 0.0 |  |
| tact_button | lanyard_cord | module/module | 3.202 | PASS | 0.0 |  |
| led_3mm | insert_1 | module/module | 37.757 | PASS | 0.0 |  |
| led_3mm | insert_2 | module/module | 40.27 | PASS | 0.0 |  |
| led_3mm | insert_3 | module/module | 1.494 | PASS | 0.0 |  |
| led_3mm | insert_4 | module/module | 11.706 | PASS | 0.0 |  |
| led_3mm | metal_clip | module/module | 11.984 | PASS | 0.0 |  |
| led_3mm | lanyard_cord | module/module | 5.544 | PASS | 0.0 |  |
| insert_1 | insert_2 | module/module | 17.54 | PASS | 0.0 |  |
| insert_1 | insert_3 | module/module | 38.55 | PASS | 0.0 |  |
| insert_1 | insert_4 | module/module | 43.577 | PASS | 0.0 |  |
| insert_1 | metal_clip | module/module | 14.594 | PASS | 0.0 |  |
| insert_1 | lanyard_cord | module/module | 46.936 | PASS | 0.0 |  |
| insert_2 | insert_3 | module/module | 43.577 | PASS | 0.0 |  |
| insert_2 | insert_4 | module/module | 38.55 | PASS | 0.0 |  |
| insert_2 | metal_clip | module/module | 14.594 | PASS | 0.0 |  |
| insert_2 | lanyard_cord | module/module | 46.936 | PASS | 0.0 |  |
| insert_3 | insert_4 | module/module | 17.64 | PASS | 0.0 |  |
| insert_3 | metal_clip | module/module | 14.74 | PASS | 0.0 |  |
| insert_3 | lanyard_cord | module/module | 9.625 | PASS | 0.0 |  |
| insert_4 | metal_clip | module/module | 14.74 | PASS | 0.0 |  |
| insert_4 | lanyard_cord | module/module | 9.625 | PASS | 0.0 |  |
| metal_clip | lanyard_cord | module/module | 17.241 | PASS | 0.0 |  |
| battery_502535 | boss_1 | module/feature | 5.2 | PASS | 0.0 |  |
| battery_502535 | boss_2 | module/feature | 5.2 | PASS | 0.0 |  |
| battery_502535 | boss_3 | module/feature | 9.964 | PASS | 0.0 |  |
| battery_502535 | boss_4 | module/feature | 9.964 | PASS | 0.0 |  |
| battery_502535 | ui_plate | module/feature | 7.201 | PASS | 0.0 |  |
| battery_502535 | ui_post_1 | module/feature | 7.926 | PASS | 0.0 |  |
| battery_502535 | ui_post_2 | module/feature | 11.416 | PASS | 0.0 |  |
| battery_502535 | batt_rib_1 | module/feature | 0.03 | PASS (TIGHT) | 0.0 |  |
| battery_502535 | batt_rib_2 | module/feature | 0.03 | PASS (TIGHT) | 0.0 |  |
| battery_502535 | switch_wall | module/feature | 10.0 | PASS | 0.0 |  |
| battery_502535 | mic_ledge | module/feature | 6.44 | PASS | 0.0 |  |
| battery_502535 | xiao_ledge_1 | module/feature | 1.346 | PASS | 0.0 |  |
| battery_502535 | xiao_ledge_2 | module/feature | 1.346 | PASS | 0.0 |  |
| battery_502535 | speaker_ring | module/feature | 7.2 | PASS | 0.0 |  |
| battery_502535 | speaker_seat | module/feature | 3.4 | PASS | 0.0 |  |
| battery_502535 | shell | module/feature | 0.0 | PASS (CONTACT) | 0.0 |  |
| battery_502535 | lid | module/feature | 3.4 | PASS | 0.0 |  |
| battery_502535 | button_cap | module/feature | 10.794 | PASS | 0.0 |  |
| battery_502535 | light_pipe | module/feature | 12.465 | PASS | 0.0 |  |
| mic_INMP441 | boss_1 | module/feature | 23.805 | PASS | 0.0 |  |
| mic_INMP441 | boss_2 | module/feature | 24.268 | PASS | 0.0 |  |
| mic_INMP441 | boss_3 | module/feature | 3.0 | PASS | 0.0 |  |
| mic_INMP441 | boss_4 | module/feature | 4.132 | PASS | 0.0 |  |
| mic_INMP441 | ui_plate | module/feature | 0.9 | PASS | 0.0 |  |
| mic_INMP441 | ui_post_1 | module/feature | 2.625 | PASS | 0.0 |  |
| mic_INMP441 | ui_post_2 | module/feature | 1.712 | PASS | 0.0 |  |
| mic_INMP441 | batt_rib_1 | module/feature | 6.818 | PASS | 0.0 |  |
| mic_INMP441 | batt_rib_2 | module/feature | 9.276 | PASS | 0.0 |  |
| mic_INMP441 | switch_wall | module/feature | 3.558 | PASS | 0.0 |  |
| mic_INMP441 | mic_ledge | module/feature | 0.0 | PASS (CONTACT) | 0.0 |  |
| mic_INMP441 | xiao_ledge_1 | module/feature | 1.871 | PASS | 0.0 |  |
| mic_INMP441 | xiao_ledge_2 | module/feature | 4.508 | PASS | 0.0 |  |
| mic_INMP441 | speaker_ring | module/feature | 7.849 | PASS | 0.0 |  |
| mic_INMP441 | speaker_seat | module/feature | 14.948 | PASS | 0.0 |  |
| mic_INMP441 | shell | module/feature | 0.0 | PASS (CONTACT) | 0.0 |  |
| mic_INMP441 | lid | module/feature | 0.9 | PASS | 0.0 |  |
| mic_INMP441 | button_cap | module/feature | 6.1 | PASS | 0.0 |  |
| mic_INMP441 | light_pipe | module/feature | 6.9 | PASS | 0.0 |  |
| jst_ph_mated | boss_1 | module/feature | 33.908 | PASS | 0.0 |  |
| jst_ph_mated | boss_2 | module/feature | 38.748 | PASS | 0.0 |  |
| jst_ph_mated | boss_3 | module/feature | 2.7 | PASS | 0.0 |  |
| jst_ph_mated | boss_4 | module/feature | 17.154 | PASS | 0.0 |  |
| jst_ph_mated | ui_plate | module/feature | 1.342 | PASS | 0.0 |  |
| jst_ph_mated | ui_post_1 | module/feature | 16.161 | PASS | 0.0 |  |
| jst_ph_mated | ui_post_2 | module/feature | 5.949 | PASS | 0.0 |  |
| jst_ph_mated | batt_rib_1 | module/feature | 3.1 | PASS | 0.0 |  |
| jst_ph_mated | batt_rib_2 | module/feature | 21.792 | PASS | 0.0 |  |
| jst_ph_mated | switch_wall | module/feature | 17.201 | PASS | 0.0 |  |
| jst_ph_mated | mic_ledge | module/feature | 1.2 | PASS | 0.0 |  |
| jst_ph_mated | xiao_ledge_1 | module/feature | 0.35 | PASS | 0.0 |  |
| jst_ph_mated | xiao_ledge_2 | module/feature | 18.219 | PASS | 0.0 |  |
| jst_ph_mated | speaker_ring | module/feature | 18.301 | PASS | 0.0 |  |
| jst_ph_mated | speaker_seat | module/feature | 25.166 | PASS | 0.0 |  |
| jst_ph_mated | shell | module/feature | 0.0 | PASS (CONTACT) | 0.0 |  |
| jst_ph_mated | lid | module/feature | 1.342 | PASS | 0.0 |  |
| jst_ph_mated | button_cap | module/feature | 10.539 | PASS | 0.0 |  |
| jst_ph_mated | light_pipe | module/feature | 6.911 | PASS | 0.0 |  |
| slide_switch | boss_1 | module/feature | 37.395 | PASS | 0.0 |  |
| slide_switch | boss_2 | module/feature | 31.927 | PASS | 0.0 |  |
| slide_switch | boss_3 | module/feature | 18.344 | PASS | 0.0 |  |
| slide_switch | boss_4 | module/feature | 5.5 | PASS | 0.0 |  |
| slide_switch | ui_plate | module/feature | 3.4 | PASS | 0.0 |  |
| slide_switch | ui_post_1 | module/feature | 4.201 | PASS | 0.0 |  |
| slide_switch | ui_post_2 | module/feature | 11.356 | PASS | 0.0 |  |
| slide_switch | batt_rib_1 | module/feature | 22.157 | PASS | 0.0 |  |
| slide_switch | batt_rib_2 | module/feature | 0.8 | PASS | 0.0 |  |
| slide_switch | switch_wall | module/feature | 0.0 | PASS (CONTACT) | 0.0 |  |
| slide_switch | mic_ledge | module/feature | 5.0 | PASS | 0.0 |  |
| slide_switch | xiao_ledge_1 | module/feature | 19.234 | PASS | 0.0 |  |
| slide_switch | xiao_ledge_2 | module/feature | 0.651 | PASS | 0.0 |  |
| slide_switch | speaker_ring | module/feature | 17.434 | PASS | 0.0 |  |
| slide_switch | speaker_seat | module/feature | 26.322 | PASS | 0.0 |  |
| slide_switch | shell | module/feature | 0.0 | PASS (CONTACT) | 0.0 |  |
| slide_switch | lid | module/feature | 3.4 | PASS | 0.0 |  |
| slide_switch | button_cap | module/feature | 8.984 | PASS | 0.0 |  |
| slide_switch | light_pipe | module/feature | 15.761 | PASS | 0.0 |  |
| xiao_esp32s3 | boss_1 | module/feature | 17.15 | PASS | 0.0 |  |
| xiao_esp32s3 | boss_2 | module/feature | 17.15 | PASS | 0.0 |  |
| xiao_esp32s3 | boss_3 | module/feature | 2.202 | PASS | 0.0 |  |
| xiao_esp32s3 | boss_4 | module/feature | 2.202 | PASS | 0.0 |  |
| xiao_esp32s3 | ui_plate | module/feature | 1.167 | PASS | 0.0 |  |
| xiao_esp32s3 | ui_post_1 | module/feature | 0.6 | PASS | 0.0 |  |
| xiao_esp32s3 | ui_post_2 | module/feature | 4.8 | PASS | 0.0 |  |
| xiao_esp32s3 | batt_rib_1 | module/feature | 9.617 | PASS | 0.0 |  |
| xiao_esp32s3 | batt_rib_2 | module/feature | 9.617 | PASS | 0.0 |  |
| xiao_esp32s3 | switch_wall | module/feature | 7.47 | PASS | 0.0 |  |
| xiao_esp32s3 | mic_ledge | module/feature | 5.432 | PASS | 0.0 |  |
| xiao_esp32s3 | xiao_ledge_1 | module/feature | 0.05 | PASS (TIGHT) | 0.0 |  |
| xiao_esp32s3 | xiao_ledge_2 | module/feature | 0.05 | PASS (TIGHT) | 0.0 |  |
| xiao_esp32s3 | speaker_ring | module/feature | 1.1 | PASS | 0.0 |  |
| xiao_esp32s3 | speaker_seat | module/feature | 8.505 | PASS | 0.0 |  |
| xiao_esp32s3 | shell | module/feature | 0.05 | PASS (TIGHT) | 0.0 |  |
| xiao_esp32s3 | lid | module/feature | 0.45 | PASS | 0.0 |  |
| xiao_esp32s3 | button_cap | module/feature | 2.28 | PASS | 0.0 |  |
| xiao_esp32s3 | light_pipe | module/feature | 3.774 | PASS | 0.0 |  |
| amp_MAX98357A | boss_1 | module/feature | 4.2 | PASS | 0.0 |  |
| amp_MAX98357A | boss_2 | module/feature | 4.1 | PASS | 0.0 |  |
| amp_MAX98357A | boss_3 | module/feature | 23.092 | PASS | 0.0 |  |
| amp_MAX98357A | boss_4 | module/feature | 23.093 | PASS | 0.0 |  |
| amp_MAX98357A | ui_plate | module/feature | 20.806 | PASS | 0.0 |  |
| amp_MAX98357A | ui_post_1 | module/feature | 21.298 | PASS | 0.0 |  |
| amp_MAX98357A | ui_post_2 | module/feature | 25.466 | PASS | 0.0 |  |
| amp_MAX98357A | batt_rib_1 | module/feature | 5.093 | PASS | 0.0 |  |
| amp_MAX98357A | batt_rib_2 | module/feature | 5.115 | PASS | 0.0 |  |
| amp_MAX98357A | switch_wall | module/feature | 25.505 | PASS | 0.0 |  |
| amp_MAX98357A | mic_ledge | module/feature | 22.5 | PASS | 0.0 |  |
| amp_MAX98357A | xiao_ledge_1 | module/feature | 3.278 | PASS | 0.0 |  |
| amp_MAX98357A | xiao_ledge_2 | module/feature | 3.294 | PASS | 0.0 |  |
| amp_MAX98357A | speaker_ring | module/feature | 4.794 | PASS | 0.0 |  |
| amp_MAX98357A | speaker_seat | module/feature | 0.4 | PASS | 0.0 |  |
| amp_MAX98357A | shell | module/feature | 0.973 | PASS | 0.0 |  |
| amp_MAX98357A | lid | module/feature | 0.4 | PASS | 0.0 |  |
| amp_MAX98357A | button_cap | module/feature | 22.057 | PASS | 0.0 |  |
| amp_MAX98357A | light_pipe | module/feature | 23.982 | PASS | 0.0 |  |
| speaker_20mm | boss_1 | module/feature | 0.85 | PASS | 0.0 |  |
| speaker_20mm | boss_2 | module/feature | 0.85 | PASS | 0.0 |  |
| speaker_20mm | boss_3 | module/feature | 21.857 | PASS | 0.0 |  |
| speaker_20mm | boss_4 | module/feature | 21.857 | PASS | 0.0 |  |
| speaker_20mm | ui_plate | module/feature | 18.848 | PASS | 0.0 |  |
| speaker_20mm | ui_post_1 | module/feature | 19.718 | PASS | 0.0 |  |
| speaker_20mm | ui_post_2 | module/feature | 22.865 | PASS | 0.0 |  |
| speaker_20mm | batt_rib_1 | module/feature | 11.172 | PASS | 0.0 |  |
| speaker_20mm | batt_rib_2 | module/feature | 11.172 | PASS | 0.0 |  |
| speaker_20mm | switch_wall | module/feature | 25.769 | PASS | 0.0 |  |
| speaker_20mm | mic_ledge | module/feature | 21.85 | PASS | 0.0 |  |
| speaker_20mm | xiao_ledge_1 | module/feature | 5.297 | PASS | 0.0 |  |
| speaker_20mm | xiao_ledge_2 | module/feature | 5.297 | PASS | 0.0 |  |
| speaker_20mm | speaker_ring | module/feature | 0.15 | PASS (TIGHT) | 0.0 |  |
| speaker_20mm | speaker_seat | module/feature | 0.0 | PASS (CONTACT) | 0.0 |  |
| speaker_20mm | shell | module/feature | 1.5 | PASS | 0.0 |  |
| speaker_20mm | lid | module/feature | 0.0 | PASS (CONTACT) | 0.0 |  |
| speaker_20mm | button_cap | module/feature | 17.685 | PASS | 0.0 |  |
| speaker_20mm | light_pipe | module/feature | 20.401 | PASS | 0.0 |  |
| tact_button | boss_1 | module/feature | 37.55 | PASS | 0.0 |  |
| tact_button | boss_2 | module/feature | 36.209 | PASS | 0.0 |  |
| tact_button | boss_3 | module/feature | 8.5 | PASS | 0.0 |  |
| tact_button | boss_4 | module/feature | 1.74 | PASS | 0.0 |  |
| tact_button | ui_plate | module/feature | 0.0 | PASS (CONTACT) | 0.0 |  |
| tact_button | ui_post_1 | module/feature | 0.9 | PASS | 0.0 |  |
| tact_button | ui_post_2 | module/feature | 1.5 | PASS | 0.0 |  |
| tact_button | batt_rib_1 | module/feature | 16.442 | PASS | 0.0 |  |
| tact_button | batt_rib_2 | module/feature | 11.745 | PASS | 0.0 |  |
| tact_button | switch_wall | module/feature | 4.168 | PASS | 0.0 |  |
| tact_button | mic_ledge | module/feature | 3.1 | PASS | 0.0 |  |
| tact_button | xiao_ledge_1 | module/feature | 10.085 | PASS | 0.0 |  |
| tact_button | xiao_ledge_2 | module/feature | 3.191 | PASS | 0.0 |  |
| tact_button | speaker_ring | module/feature | 18.458 | PASS | 0.0 |  |
| tact_button | speaker_seat | module/feature | 27.547 | PASS | 0.0 |  |
| tact_button | shell | module/feature | 0.8 | PASS | 0.0 |  |
| tact_button | lid | module/feature | 0.0 | PASS (CONTACT) | 0.0 |  |
| tact_button | button_cap | module/feature | 0.1 | PASS (TIGHT) | 0.0 |  |
| tact_button | light_pipe | module/feature | 3.669 | PASS | 0.0 |  |
| led_3mm | boss_1 | module/feature | 37.057 | PASS | 0.0 |  |
| led_3mm | boss_2 | module/feature | 39.57 | PASS | 0.0 |  |
| led_3mm | boss_3 | module/feature | 0.794 | PASS | 0.0 |  |
| led_3mm | boss_4 | module/feature | 11.006 | PASS | 0.0 |  |
| led_3mm | ui_plate | module/feature | 0.0 | PASS (CONTACT) | 0.0 |  |
| led_3mm | ui_post_1 | module/feature | 10.363 | PASS | 0.0 |  |
| led_3mm | ui_post_2 | module/feature | 0.249 | PASS | 0.0 |  |
| led_3mm | batt_rib_1 | module/feature | 13.029 | PASS | 0.0 |  |
| led_3mm | batt_rib_2 | module/feature | 20.215 | PASS | 0.0 |  |
| led_3mm | switch_wall | module/feature | 12.975 | PASS | 0.0 |  |
| led_3mm | mic_ledge | module/feature | 3.9 | PASS | 0.0 |  |
| led_3mm | xiao_ledge_1 | module/feature | 4.756 | PASS | 0.0 |  |
| led_3mm | xiao_ledge_2 | module/feature | 12.766 | PASS | 0.0 |  |
| led_3mm | speaker_ring | module/feature | 19.603 | PASS | 0.0 |  |
| led_3mm | speaker_seat | module/feature | 28.101 | PASS | 0.0 |  |
| led_3mm | shell | module/feature | 1.55 | PASS | 0.0 |  |
| led_3mm | lid | module/feature | 0.0 | PASS (CONTACT) | 0.0 |  |
| led_3mm | button_cap | module/feature | 3.175 | PASS | 0.0 |  |
| led_3mm | light_pipe | module/feature | 0.201 | PASS | 0.0 |  |
| insert_1 | boss_2 | module/feature | 16.84 | PASS | 0.0 | insert pressed into its own boss |
| insert_1 | boss_3 | module/feature | 37.85 | PASS | 0.0 | insert pressed into its own boss |
| insert_1 | boss_4 | module/feature | 42.877 | PASS | 0.0 | insert pressed into its own boss |
| insert_1 | ui_plate | module/feature | 36.001 | PASS | 0.0 |  |
| insert_1 | ui_post_1 | module/feature | 40.562 | PASS | 0.0 |  |
| insert_1 | ui_post_2 | module/feature | 41.268 | PASS | 0.0 |  |
| insert_1 | batt_rib_1 | module/feature | 9.515 | PASS | 0.0 |  |
| insert_1 | batt_rib_2 | module/feature | 23.646 | PASS | 0.0 |  |
| insert_1 | switch_wall | module/feature | 45.089 | PASS | 0.0 |  |
| insert_1 | mic_ledge | module/feature | 38.159 | PASS | 0.0 |  |
| insert_1 | xiao_ledge_1 | module/feature | 17.857 | PASS | 0.0 |  |
| insert_1 | xiao_ledge_2 | module/feature | 26.164 | PASS | 0.0 |  |
| insert_1 | speaker_ring | module/feature | 1.0 | PASS | 0.0 |  |
| insert_1 | speaker_seat | module/feature | 4.954 | PASS | 0.0 |  |
| insert_1 | shell | module/feature | 0.856 | PASS | 0.0 |  |
| insert_1 | button_cap | module/feature | 37.461 | PASS | 0.0 |  |
| insert_1 | light_pipe | module/feature | 38.009 | PASS | 0.0 |  |
| insert_2 | boss_1 | module/feature | 16.84 | PASS | 0.0 | insert pressed into its own boss |
| insert_2 | boss_3 | module/feature | 42.877 | PASS | 0.0 | insert pressed into its own boss |
| insert_2 | boss_4 | module/feature | 37.85 | PASS | 0.0 | insert pressed into its own boss |
| insert_2 | ui_plate | module/feature | 35.886 | PASS | 0.0 |  |
| insert_2 | ui_post_1 | module/feature | 36.317 | PASS | 0.0 |  |
| insert_2 | ui_post_2 | module/feature | 42.273 | PASS | 0.0 |  |
| insert_2 | batt_rib_1 | module/feature | 23.646 | PASS | 0.0 |  |
| insert_2 | batt_rib_2 | module/feature | 9.515 | PASS | 0.0 |  |
| insert_2 | switch_wall | module/feature | 41.09 | PASS | 0.0 |  |
| insert_2 | mic_ledge | module/feature | 38.527 | PASS | 0.0 |  |
| insert_2 | xiao_ledge_1 | module/feature | 26.164 | PASS | 0.0 |  |
| insert_2 | xiao_ledge_2 | module/feature | 17.857 | PASS | 0.0 |  |
| insert_2 | speaker_ring | module/feature | 1.0 | PASS | 0.0 |  |
| insert_2 | speaker_seat | module/feature | 13.437 | PASS | 0.0 |  |
| insert_2 | shell | module/feature | 0.856 | PASS | 0.0 |  |
| insert_2 | button_cap | module/feature | 35.796 | PASS | 0.0 |  |
| insert_2 | light_pipe | module/feature | 40.522 | PASS | 0.0 |  |
| insert_3 | boss_1 | module/feature | 37.85 | PASS | 0.0 | insert pressed into its own boss |
| insert_3 | boss_2 | module/feature | 42.877 | PASS | 0.0 | insert pressed into its own boss |
| insert_3 | boss_4 | module/feature | 16.94 | PASS | 0.0 | insert pressed into its own boss |
| insert_3 | ui_plate | module/feature | 1.874 | PASS | 0.0 |  |
| insert_3 | ui_post_1 | module/feature | 16.353 | PASS | 0.0 |  |
| insert_3 | ui_post_2 | module/feature | 5.771 | PASS | 0.0 |  |
| insert_3 | batt_rib_1 | module/feature | 12.165 | PASS | 0.0 |  |
| insert_3 | batt_rib_2 | module/feature | 25.225 | PASS | 0.0 |  |
| insert_3 | switch_wall | module/feature | 18.219 | PASS | 0.0 |  |
| insert_3 | mic_ledge | module/feature | 5.372 | PASS | 0.0 |  |
| insert_3 | xiao_ledge_1 | module/feature | 4.428 | PASS | 0.0 |  |
| insert_3 | xiao_ledge_2 | module/feature | 18.693 | PASS | 0.0 |  |
| insert_3 | speaker_ring | module/feature | 22.007 | PASS | 0.0 |  |
| insert_3 | speaker_seat | module/feature | 29.201 | PASS | 0.0 |  |
| insert_3 | shell | module/feature | 0.855 | PASS | 0.0 |  |
| insert_3 | button_cap | module/feature | 7.843 | PASS | 0.0 |  |
| insert_3 | light_pipe | module/feature | 1.79 | PASS | 0.0 |  |
| insert_4 | boss_1 | module/feature | 42.877 | PASS | 0.0 | insert pressed into its own boss |
| insert_4 | boss_2 | module/feature | 37.85 | PASS | 0.0 | insert pressed into its own boss |
| insert_4 | boss_3 | module/feature | 16.94 | PASS | 0.0 | insert pressed into its own boss |
| insert_4 | ui_plate | module/feature | 1.3 | PASS | 0.0 |  |
| insert_4 | ui_post_1 | module/feature | 1.084 | PASS | 0.0 |  |
| insert_4 | ui_post_2 | module/feature | 9.987 | PASS | 0.0 |  |
| insert_4 | batt_rib_1 | module/feature | 25.225 | PASS | 0.0 |  |
| insert_4 | batt_rib_2 | module/feature | 12.165 | PASS | 0.0 |  |
| insert_4 | switch_wall | module/feature | 5.7 | PASS | 0.0 |  |
| insert_4 | mic_ledge | module/feature | 6.936 | PASS | 0.0 |  |
| insert_4 | xiao_ledge_1 | module/feature | 19.088 | PASS | 0.0 |  |
| insert_4 | xiao_ledge_2 | module/feature | 2.943 | PASS | 0.0 |  |
| insert_4 | speaker_ring | module/feature | 22.007 | PASS | 0.0 |  |
| insert_4 | speaker_seat | module/feature | 32.094 | PASS | 0.0 |  |
| insert_4 | shell | module/feature | 0.855 | PASS | 0.0 |  |
| insert_4 | button_cap | module/feature | 1.573 | PASS | 0.0 |  |
| insert_4 | light_pipe | module/feature | 11.962 | PASS | 0.0 |  |
| metal_clip | boss_1 | module/feature | 14.068 | PASS | 0.0 |  |
| metal_clip | boss_2 | module/feature | 14.068 | PASS | 0.0 |  |
| metal_clip | boss_3 | module/feature | 14.205 | PASS | 0.0 |  |
| metal_clip | boss_4 | module/feature | 14.205 | PASS | 0.0 |  |
| metal_clip | ui_plate | module/feature | 10.068 | PASS | 0.0 |  |
| metal_clip | ui_post_1 | module/feature | 11.772 | PASS | 0.0 |  |
| metal_clip | ui_post_2 | module/feature | 13.283 | PASS | 0.0 |  |
| metal_clip | batt_rib_1 | module/feature | 8.767 | PASS | 0.0 |  |
| metal_clip | batt_rib_2 | module/feature | 8.767 | PASS | 0.0 |  |
| metal_clip | switch_wall | module/feature | 10.23 | PASS | 0.0 |  |
| metal_clip | mic_ledge | module/feature | 7.973 | PASS | 0.0 |  |
| metal_clip | xiao_ledge_1 | module/feature | 11.121 | PASS | 0.0 |  |
| metal_clip | xiao_ledge_2 | module/feature | 11.121 | PASS | 0.0 |  |
| metal_clip | speaker_ring | module/feature | 13.25 | PASS | 0.0 |  |
| metal_clip | speaker_seat | module/feature | 9.45 | PASS | 0.0 |  |
| metal_clip | shell | module/feature | 0.05 | PASS (TIGHT) | 0.0 |  |
| metal_clip | lid | module/feature | 9.45 | PASS | 0.0 |  |
| metal_clip | button_cap | module/feature | 15.069 | PASS | 0.0 |  |
| metal_clip | light_pipe | module/feature | 16.494 | PASS | 0.0 |  |
| lanyard_cord | boss_1 | module/feature | 46.236 | PASS | 0.0 |  |
| lanyard_cord | boss_2 | module/feature | 46.236 | PASS | 0.0 |  |
| lanyard_cord | boss_3 | module/feature | 8.925 | PASS | 0.0 |  |
| lanyard_cord | boss_4 | module/feature | 8.925 | PASS | 0.0 |  |
| lanyard_cord | ui_plate | module/feature | 2.95 | PASS | 0.0 |  |
| lanyard_cord | ui_post_1 | module/feature | 10.64 | PASS | 0.0 |  |
| lanyard_cord | ui_post_2 | module/feature | 3.755 | PASS | 0.0 |  |
| lanyard_cord | batt_rib_1 | module/feature | 20.684 | PASS | 0.0 |  |
| lanyard_cord | batt_rib_2 | module/feature | 20.684 | PASS | 0.0 |  |
| lanyard_cord | switch_wall | module/feature | 9.827 | PASS | 0.0 |  |
| lanyard_cord | mic_ledge | module/feature | 4.318 | PASS | 0.0 |  |
| lanyard_cord | xiao_ledge_1 | module/feature | 14.713 | PASS | 0.0 |  |
| lanyard_cord | xiao_ledge_2 | module/feature | 13.532 | PASS | 0.0 |  |
| lanyard_cord | speaker_ring | module/feature | 27.6 | PASS | 0.0 |  |
| lanyard_cord | speaker_seat | module/feature | 36.572 | PASS | 0.0 |  |
| lanyard_cord | shell | module/feature | 0.1 | PASS (TIGHT) | 0.0 |  |
| lanyard_cord | lid | module/feature | 1.148 | PASS | 0.0 |  |
| lanyard_cord | button_cap | module/feature | 2.409 | PASS | 0.0 |  |
| lanyard_cord | light_pipe | module/feature | 5.794 | PASS | 0.0 |  |
| battery_502535 | shell | module/enclosure | 0.0 | PASS (CONTACT) | 0.0 | distance to the shell solid |
| battery_502535 | lid | module/enclosure | 3.4 | PASS | 0.0 | distance to the lid solid |
| mic_INMP441 | shell | module/enclosure | 0.0 | PASS (CONTACT) | 0.0 | distance to the shell solid |
| mic_INMP441 | lid | module/enclosure | 0.9 | PASS | 0.0 | distance to the lid solid |
| jst_ph_mated | shell | module/enclosure | 0.0 | PASS (CONTACT) | 0.0 | distance to the shell solid |
| jst_ph_mated | lid | module/enclosure | 1.342 | PASS | 0.0 | distance to the lid solid |
| slide_switch | shell | module/enclosure | 0.0 | PASS (CONTACT) | 0.0 | distance to the shell solid |
| slide_switch | lid | module/enclosure | 3.4 | PASS | 0.0 | distance to the lid solid |
| xiao_esp32s3 | shell | module/enclosure | 0.05 | PASS (TIGHT) | 0.0 | distance to the shell solid |
| xiao_esp32s3 | lid | module/enclosure | 0.45 | PASS | 0.0 | distance to the lid solid |
| amp_MAX98357A | shell | module/enclosure | 0.973 | PASS | 0.0 | distance to the shell solid |
| amp_MAX98357A | lid | module/enclosure | 0.4 | PASS | 0.0 | distance to the lid solid |
| speaker_20mm | shell | module/enclosure | 1.5 | PASS | 0.0 | distance to the shell solid |
| speaker_20mm | lid | module/enclosure | 0.0 | PASS (CONTACT) | 0.0 | distance to the lid solid |
| tact_button | shell | module/enclosure | 0.8 | PASS | 0.0 | distance to the shell solid |
| tact_button | lid | module/enclosure | 0.0 | PASS (CONTACT) | 0.0 | distance to the lid solid |
| led_3mm | shell | module/enclosure | 1.55 | PASS | 0.0 | distance to the shell solid |
| led_3mm | lid | module/enclosure | 0.0 | PASS (CONTACT) | 0.0 | distance to the lid solid |
| insert_1 | shell | module/enclosure | 0.856 | PASS | 0.0 | distance to the shell solid |
| insert_1 | lid | module/enclosure | 0.0 | PASS (PRESS FIT) | 0.0 | heat-set insert in its own boss, by design |
| insert_2 | shell | module/enclosure | 0.856 | PASS | 0.0 | distance to the shell solid |
| insert_2 | lid | module/enclosure | 0.0 | PASS (PRESS FIT) | 0.0 | heat-set insert in its own boss, by design |
| insert_3 | shell | module/enclosure | 0.855 | PASS | 0.0 | distance to the shell solid |
| insert_3 | lid | module/enclosure | 0.0 | PASS (PRESS FIT) | 0.0 | heat-set insert in its own boss, by design |
| insert_4 | shell | module/enclosure | 0.855 | PASS | 0.0 | distance to the shell solid |
| insert_4 | lid | module/enclosure | 0.0 | PASS (PRESS FIT) | 0.0 | heat-set insert in its own boss, by design |
| metal_clip | shell | module/enclosure | 0.05 | PASS (TIGHT) | 0.0 | distance to the shell solid |
| metal_clip | lid | module/enclosure | 9.45 | PASS | 0.0 | distance to the lid solid |
| boss_1 | shell | feature/enclosure | 0.156 | PASS (TIGHT) | 0.0 | lid feature inside the cavity |
| boss_2 | shell | feature/enclosure | 0.156 | PASS (TIGHT) | 0.0 | lid feature inside the cavity |
| boss_3 | shell | feature/enclosure | 0.155 | PASS (TIGHT) | 0.0 | lid feature inside the cavity |
| boss_4 | shell | feature/enclosure | 0.155 | PASS (TIGHT) | 0.0 | lid feature inside the cavity |
| ui_plate | shell | feature/enclosure | 0.2 | PASS | 0.0 | lid feature inside the cavity |
| ui_post_1 | shell | feature/enclosure | 0.908 | PASS | 0.0 | lid feature inside the cavity |
| ui_post_2 | shell | feature/enclosure | 1.0 | PASS | 0.0 | lid feature inside the cavity |
| speaker_ring | shell | feature/enclosure | 0.95 | PASS | 0.0 | lid feature inside the cavity |
| speaker_seat | shell | feature/enclosure | 0.22 | PASS | 0.0 | lid feature inside the cavity |
| boss_1 | boss_2 | feature/feature | 16.14 | PASS | 0.0 | both hang from the lid |
| boss_1 | boss_3 | feature/feature | 37.15 | PASS | 0.0 | both hang from the lid |
| boss_1 | boss_4 | feature/feature | 42.177 | PASS | 0.0 | both hang from the lid |
| boss_1 | ui_plate | feature/feature | 35.289 | PASS | 0.0 | both hang from the lid |
| boss_1 | ui_post_1 | feature/feature | 39.862 | PASS | 0.0 | both hang from the lid |
| boss_1 | ui_post_2 | feature/feature | 40.568 | PASS | 0.0 | both hang from the lid |
| boss_1 | speaker_ring | feature/feature | 0.3 | PASS | 0.0 | both hang from the lid |
| boss_1 | speaker_seat | feature/feature | 4.254 | PASS | 0.0 | both hang from the lid |
| boss_2 | boss_3 | feature/feature | 42.177 | PASS | 0.0 | both hang from the lid |
| boss_2 | boss_4 | feature/feature | 37.15 | PASS | 0.0 | both hang from the lid |
| boss_2 | ui_plate | feature/feature | 35.174 | PASS | 0.0 | both hang from the lid |
| boss_2 | ui_post_1 | feature/feature | 35.617 | PASS | 0.0 | both hang from the lid |
| boss_2 | ui_post_2 | feature/feature | 41.573 | PASS | 0.0 | both hang from the lid |
| boss_2 | speaker_ring | feature/feature | 0.3 | PASS | 0.0 | both hang from the lid |
| boss_2 | speaker_seat | feature/feature | 12.713 | PASS | 0.0 | both hang from the lid |
| boss_3 | boss_4 | feature/feature | 16.24 | PASS | 0.0 | both hang from the lid |
| boss_3 | ui_plate | feature/feature | 1.393 | PASS | 0.0 | both hang from the lid |
| boss_3 | ui_post_1 | feature/feature | 15.653 | PASS | 0.0 | both hang from the lid |
| boss_3 | ui_post_2 | feature/feature | 5.071 | PASS | 0.0 | both hang from the lid |
| boss_3 | speaker_ring | feature/feature | 21.307 | PASS | 0.0 | both hang from the lid |
| boss_3 | speaker_seat | feature/feature | 28.501 | PASS | 0.0 | both hang from the lid |
| boss_4 | ui_plate | feature/feature | 1.3 | PASS | 0.0 | both hang from the lid |
| boss_4 | ui_post_1 | feature/feature | 0.384 | PASS | 0.0 | both hang from the lid |
| boss_4 | ui_post_2 | feature/feature | 9.287 | PASS | 0.0 | both hang from the lid |
| boss_4 | speaker_ring | feature/feature | 21.307 | PASS | 0.0 | both hang from the lid |
| boss_4 | speaker_seat | feature/feature | 31.384 | PASS | 0.0 | both hang from the lid |
| ui_plate | ui_post_1 | feature/feature | 0.0 | PASS (CONTACT) | 0.0 | both hang from the lid |
| ui_plate | ui_post_2 | feature/feature | 0.0 | PASS (CONTACT) | 0.0 | both hang from the lid |
| ui_plate | speaker_ring | feature/feature | 17.956 | PASS | 0.0 | both hang from the lid |
| ui_plate | speaker_seat | feature/feature | 26.5 | PASS | 0.0 | both hang from the lid |
| ui_post_1 | ui_post_2 | feature/feature | 9.216 | PASS | 0.0 | both hang from the lid |
| ui_post_1 | speaker_ring | feature/feature | 19.168 | PASS | 0.0 | both hang from the lid |
| ui_post_1 | speaker_seat | feature/feature | 29.101 | PASS | 0.0 | both hang from the lid |
| ui_post_2 | speaker_ring | feature/feature | 22.315 | PASS | 0.0 | both hang from the lid |
| ui_post_2 | speaker_seat | feature/feature | 31.113 | PASS | 0.0 | both hang from the lid |
| button_cap | lid | feature/enclosure | 0.0 | PASS (CONTACT) | 0.0 | printed part seated in the lid |
| light_pipe | lid | feature/enclosure | 0.0 | PASS (CONTACT) | 0.0 | printed part seated in the lid |
| screw_1 | lid | screw | 0.0 | PASS (CONTACT) | 0.0 | M2 screw in the lid counterbore |
| screw_1 | shell | screw | 1.101 | PASS | 0.0 | M2 screw in the lid counterbore |
| screw_1 | insert_1 | screw | 0.05 | PASS (TIGHT) | 0.0 | M2 screw in the lid counterbore |
| screw_2 | lid | screw | 0.0 | PASS (CONTACT) | 0.0 | M2 screw in the lid counterbore |
| screw_2 | shell | screw | 1.101 | PASS | 0.0 | M2 screw in the lid counterbore |
| screw_2 | insert_2 | screw | 0.05 | PASS (TIGHT) | 0.0 | M2 screw in the lid counterbore |
| screw_3 | lid | screw | 0.0 | PASS (CONTACT) | 0.0 | M2 screw in the lid counterbore |
| screw_3 | shell | screw | 1.1 | PASS | 0.0 | M2 screw in the lid counterbore |
| screw_3 | insert_3 | screw | 0.05 | PASS (TIGHT) | 0.0 | M2 screw in the lid counterbore |
| screw_4 | lid | screw | 0.0 | PASS (CONTACT) | 0.0 | M2 screw in the lid counterbore |
| screw_4 | shell | screw | 1.1 | PASS | 0.0 | M2 screw in the lid counterbore |
| screw_4 | insert_4 | screw | 0.05 | PASS (TIGHT) | 0.0 | M2 screw in the lid counterbore |

## Summary

* pairs checked: **468**
* worst clearance: **0.0 mm** (32 designed resting contacts)
* smallest positive clearance: **0.030 mm**
* FAIL pairs: **0**
* TIGHT pairs (< 0.2 mm): **20**
  * TIGHT mic_INMP441 vs jst_ph_mated: 0.100 mm
  * TIGHT battery_502535 vs batt_rib_1: 0.030 mm
  * TIGHT battery_502535 vs batt_rib_2: 0.030 mm
  * TIGHT xiao_esp32s3 vs xiao_ledge_1: 0.050 mm
  * TIGHT xiao_esp32s3 vs xiao_ledge_2: 0.050 mm
  * TIGHT xiao_esp32s3 vs shell: 0.050 mm
  * TIGHT speaker_20mm vs speaker_ring: 0.150 mm
  * TIGHT tact_button vs button_cap: 0.100 mm
  * TIGHT metal_clip vs shell: 0.050 mm
  * TIGHT lanyard_cord vs shell: 0.100 mm
  * TIGHT xiao_esp32s3 vs shell: 0.050 mm
  * TIGHT metal_clip vs shell: 0.050 mm
  * TIGHT boss_1 vs shell: 0.156 mm
  * TIGHT boss_2 vs shell: 0.156 mm
  * TIGHT boss_3 vs shell: 0.155 mm
  * TIGHT boss_4 vs shell: 0.155 mm
  * TIGHT screw_1 vs insert_1: 0.050 mm
  * TIGHT screw_2 vs insert_2: 0.050 mm
  * TIGHT screw_3 vs insert_3: 0.050 mm
  * TIGHT screw_4 vs insert_4: 0.050 mm

## Resolution of every FAIL

* No FAIL pair in this revision.

## Documented deviations / open items

1. **Antenna vs cell — requirement met.** The XIAO board is carried by two printed wall ledges 5.00 mm above the cell instead of resting on it, which gives **5.05 mm** between the antenna region and the cell. The ledges are plastic and sit under the antenna end; they do not load the antenna. The board was re-stacked, not the cell shortened.
2. **Other parts inside the 5 mm antenna keep-out.** The keep-out is met for the cell, but the following sit closer than 5 mm to the antenna region and cannot be moved out by layout: tact_button 1.00 mm, mic_INMP441 2.86 mm, insert_4 2.90 mm, speaker_20mm 3.15 mm, screw_4 3.75 mm, amp_MAX98357A 4.87 mm. The +X strip is only 7.8 mm wide (the board is 17.8 mm and the cavity 48.3 mm), so a 6 mm tactile switch plus a 5 mm keep-out does not fit beside the antenna. Options for the owner: (a) accept it and test the RF range, (b) move the tactile switch and the button to the -X end and re-plan the speaker, (c) fit a smaller 502535 cell and pull the whole +X strip away from the antenna.
3. **The cell is the 35 mm variant of the 502535 pack**, not the 37.5 mm one. The cavity corners are rounded r4.0 (needed for a 1.2 mm corner wall), so the cell cannot start closer than 1.5 mm to the -X wall, and the SS-12D00 slide switch has to sit at the +Y wall where the corner fillet leaves only 45.7 mm of cavity length. 1.5 + 37.5 + 0.3 + 8.5 = 47.8 mm does not fit; 1.7 + 35.0 + 0.3 + 8.5 = 45.5 mm does. The 35 mm length is inside the pack envelope range in the module table. The 37.5 mm pack can be used if the slide switch is moved to the +X end, which conflicts with the lanyard ear.
4. **INMP441 at its MAX envelope (16 x 14 x 2.2)** is fitted port-up: the module is modelled as mounted, with the MEMS can hanging below the PCB and the acoustic port hole opening upward directly under the ⌀1.5 lid port, through the ⌀3.0 hole in the UI plate. Its +X end rests on a printed shelf on the +X wall. Because the can is now the lowest part, the PCB sits 1.2 mm above the cell and needs foam support over the cell (see the assembly instruction).
5. **USB-C slot is open at the parting line** — the plug overmold is up to 6 mm tall and the XIAO now sits high in the cavity, so the shell wall is cut through its top edge and the lid rim closes the opening. A matching lid notch is not needed.
6. **Slide-switch actuator** is 2.8 mm (the module table allows 2-7 mm) so that the knob protrudes ~0.9 mm from the +Y wall. The switch is located by the cell's +X face on one side and a single printed wall on the other; the second pocket wall was removed because it would have cut into the cell.
7. **Speaker axial seat is printed.** The lid ring still only locates the basket radially (0.15 mm), so a printed bracket hangs from the lid plate on the -Y side of the speaker and ends in a 0.8 mm shelf under the magnet face: `speaker_20mm vs speaker_seat` is a resting contact. The shelf stops 0.4 mm above the amplifier board and the bracket stays 8.5 mm from the XIAO board, so it does not enter the antenna keep-out. The ring and the seat are one printed body.
8. **Second tactile switch** is a spare part (BOM quantity 2) and is not installed in the enclosure.
9. **Printed clip vs metal clip** — the exported `openpin_clip_v2.stl` is the printable alternative; the assembly carries the metal clip. They share the floor recess and are mutually exclusive.

