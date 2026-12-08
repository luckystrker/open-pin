# open-pin firmware-v2 — build status (durable progress log)

NimBLE peripheral firmware for the v2 architecture (BLE pin <-> Android <-> cloud).
ESP-IDF v5.3.2 @ `C:\Espressif\esp-idf`.

## Stage scope

- GATT service `F000AA00-0451-4000-B000-000000000000` (AA01..AA07) + SIG DIS 0x180A + BAS 0x180F.
- Audio uplink framing: 244 B notify = `[seq:u16][flags:u16][240 B PCM]`, 16 kHz s16le mono.
- Control envelopes `{"v":2,"type":...}` (15 types) and the 16-byte status struct.
- Bonding gate (LESC Just Works, button-gated pairing window, 32-byte app token, factory reset).
- Transport-abstracted core (`core/`), host-testable without a radio.
- Hardware layer for XIAO ESP32-S3 (I2S0 RX / I2S1 TX, button, privacy LED, battery ADC).
- Offline store-and-forward buffer: IMA-ADPCM, flash ring on `audio_buf`, NVS superblock,
  power-loss-safe scan, AA05 sync protocol, buffer-full / link-degraded / no-link behaviour.
- Hardening from the first-generation review: C1, M2, M3, M4, M5, contract errata.

## Progress

| Step | State |
|---|---|
| core/ (framing, envelopes, status, link, sync, adpcm, ring, battery, bond, state machine, runtime) | done |
| host_tests (38 test groups) | done — see below |
| hw/ + ble/ + main (target build) | done |
| offline buffer wired into the device build (no stub in the capture path) | done |
| per-variant IDF build + size/sha256 | all three variants PASS, hashes reproduced on a clean rebuild — see below |
| commit + push | done |

## Target layer (main/)

| File | Purpose |
|---|---|
| `pinmap.h` | XIAO ESP32-S3 pin map (I2S0 RX 4/5/6, I2S1 TX 7/8/9, button 2, LED 43, battery ADC 1) |
| `hw/audio_i2s.c` | INMP441 + MAX98357A on the IDF v5.3 `i2s_std` driver, 16 kHz s16le mono |
| `hw/audio_mock.c` | synthetic tone, same chunk size and pacing; no asset files |
| `hw/audio_if.c` | `op2_audio_if_t` adapter |
| `hw/led.c` | privacy LED on GPIO43 with level readback |
| `hw/button.c` | debounced button: short / long 1.5 s / pairing 5 s / factory 10 s |
| `hw/battery_adc.c` | ADC1_CH0, 100k/100k divider, curve-fitting calibration with a linear fallback |
| `ble/ble_nimble.c` | AA00 service + AA01..AA07, DIS, BAS, CCCDs, bonding gate, link preferences |
| `ble/ble_mock.c` | radio-less console stand-in (never claims to transmit) |
| `nvs_store.c` | create-or-open NVS namespace, token + name, ring superblock blob, factory reset |
| `flash_ring.c` | `esp_partition` flash seam + NVS superblock seam for `core/op2_ring.c` |
| `speech_none.c` | local spoken-notice hook (confirm prompts/answers come from the phone over AA03) |
| `main.c` | bring-up + the single device loop |
| `Kconfig.projbuild` | audio / BLE choice + session, confirm and watchdog budgets |
| `partitions.csv` | nvs, phy_init, factory, coredump, audio_buf, spare |
| `build_all.py` | per-variant `-B` and `-DSDKCONFIG`, stale sdkconfig removed first |

## Offline buffer

| File | Purpose |
|---|---|
| `core/op2_adpcm.c/.h` | IMA-ADPCM 4:1, integer only, measured error bounds asserted by the tests |
| `core/op2_ring.c/.h` | sector ring, 64-byte headers, two-phase commit, boot scan, real `op2_offline_t` |
| `core/op2_nvs_policy.c/.h` | create-or-open / erase-retry decision, host-tested |
| `main/flash_ring.c/.h` | target seams; refuses to boot when `audio_buf` is unusable |

Capacity: `audio_buf` = 0x500000 = 5 242 880 B, 1280 sectors of 4 kB. At 8 000 B/s
that is 655 s ≈ 10.9 min of audio, about 10.7 min after the per-session header
sector. Wear: one full ring cycle per ~11 min of continuous recording, so
100 k erase cycles per sector is roughly two years of continuous recording.

## Hardening items

| Item | Implementation |
|---|---|
| C1 first-boot NVS | `op2_nvs_policy_open_mode()` always opens read-write (create-or-open); `op2_nvs_policy_init_action()` decides erase-retry vs fatal. `nvs_store_init()` calls both. Host test `nvs_policy`. |
| M2 confirm prompt playback | `tts_start` with `reason:"confirm_prompt"` is accepted in `confirm_wait` and played without leaving the state, so accept / cancel / timeout keep working. Host test `core_confirm_prompt_playback`. |
| M3 no dangling session | `audio_end` is sent whenever `audio_start` actually reached the phone, even if the link dropped meanwhile; a capture that never announced itself (offline, no link) deliberately sends nothing and is found through `offline_list`. Host test `core_abort_always_notifies`. |
| M4 no dead-button state | `OP2_EV_PIPELINE_FAIL` covers an inbound phone `error`, an explicit `tts_end ok:false`, and a speaker opened but not fed for 5 s; the watchdog returns the device to idle and reports the error. Host test `core_pipeline_fail_and_tts_stall`. |
| M5 one low-battery boundary | `op2_battery.h` is the single source (warn 3500 mV / refuse 3300 mV, both inclusive, hysteresis 3600 / 3350 mV) and `hello` publishes `low_battery_mv` / `refuse_mv`. Host test `battery` covers the boundary case. |
| Privacy invariant | unchanged and still green: LED solid before the mic starts, re-verified per chunk, capture aborted on a readback fault. |

## Contract errata (documented in the headers and in README.md)

1. The status struct field list sums to 14 bytes while the contract states 16 B.
   Named fields keep their offsets; bytes 14-15 are zero padding.
2. The contract lists AA03 (TTS downlink) as "Notify, phone -> pin". A
   notification only travels peripheral -> central, so this build keeps the
   notify property and adds write-without-response.
3. The contract's `hello` example has no token while section 2.4 requires one.
   `token` is optional in the parser and required once provisioned. `hello` also
   publishes `low_battery_mv` and `refuse_mv`.
4. `offline_list` is paginated: the request accepts `offset` and the reply
   carries `next`, because a full session list does not fit one 244-byte
   notification. Both fields are optional.
5. `ok` is optional on `tts_end`; only an explicit `"ok":false` is a failure.
6. The session header adds `hdr_crc32` at offset 52 and a corrupt flag at bit2
   of `flags`; both live in bytes the contract leaves unspecified and no named
   field moved.

## Target build

`python firmware-v2/build_all.py` (clean rebuild, then a second run to confirm
the hash is reproduced).

| Variant | App image | Size | sha256 |
|---|---|---|---|
| `xiao_i2s` | `build_xiao_i2s/openpin_v2.bin` | 632 640 B (0x9A740) | `5bac8bfc5d81452a0439d69387518aab2d57a806c40162def95a0cd1f7d7a84c` |
| `xiao_mock` | `build_xiao_mock/openpin_v2.bin` | 613 344 B (0x95BE0) | `be445c52a1f39576edebd2382f5c6696b03ec052eb84d3baa1e7e588edb3e357` |
| `qemu_mock` | `build_qemu_mock/openpin_v2.bin` | 321 200 B (0x4E6B0) | `0599653d7aa59062d3ec4c0e8d790175e1e8a180ecc9e309e3254ad3f046d347` |

All three hashes are reproduced by a second `--clean` rebuild:
`CONFIG_APP_COMPILE_TIME_DATE=n` keeps the app descriptor free of `__DATE__` /
`__TIME__`, so the artifact is byte-identical across clean builds.

## Known gaps

- No on-device run: nothing here was flashed or exercised on real silicon. BLE
  RF behaviour is never simulated and no claim is made about it. The flash ring
  has never been exercised against real NOR flash — the tests use a RAM model
  that enforces the write discipline.
- Spoken prompts are a hook: `speech_none.c` logs the requested prompt. The
  M2 change plays the prompt through the speaker path when TTS audio arrives;
  there are no built-in prompt assets.
- `overwrite_oldest_synced` is off and has no provisioning path to turn it on.
- The sync flow is driven by the phone; the firmware has no autonomous
  re-push of buffered sessions after a reconnect beyond answering `offline_list`
  and `sync_request`.
- Advertising uses the whitelist only while a bond exists and the pairing
  window is closed; if no central connects within 20 s it falls back to
  unfiltered advertising, because this IDF build exposes no resolving-list API
  and a bonded phone using a resolvable private address would otherwise be
  filtered out.
- Battery "charging" is approximated by the USB link being enumerated: this
  board revision does not route the charger status pin to a GPIO.
- The pairing gate rejects a bond created outside the button window at the
  encryption-change event (bond deleted, connection dropped). NimBLE gives no
  earlier hook to refuse the pairing exchange itself.
- ADPCM quality is characterised only by the round-trip error bounds in
  `op2_adpcm.h`; intelligibility and recognition accuracy were not measured.

## Host unit tests

`python firmware-v2/host_tests/run_host_tests.py`

Last run: **HOST TESTS: ALL PASS (828 checks)** across 38 groups — framing,
envelopes, status struct, link degrade, sync/CRC, IMA-ADPCM, offline ring,
power loss, resume, delete-after-ack, buffer full, battery, bonding gate, state
machine, privacy LED invariant, core. No target-only header is included by the
host tests.
