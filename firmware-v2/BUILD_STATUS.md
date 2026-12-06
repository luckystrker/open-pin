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
- Offline buffer: **hook only** (`op2_offline_t`), stub reports `OP2_OFFLINE_UNSUPPORTED`.

## Progress

| Step | State |
|---|---|
| core/ (framing, envelopes, status, link, sync, battery, bond, state machine, runtime) | done |
| host_tests (22 test groups) | done — see below |
| hw/ + ble/ + main (target build) | done |
| per-variant IDF build + size/sha256 | `xiao_i2s` and `qemu_mock` PASS — see below |
| commit + push | pending |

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
| `nvs_store.c` | create-or-open NVS namespace, token + name, factory reset |
| `speech_none.c` | spoken-prompt hook (assets are a later stage) |
| `main.c` | bring-up + the single device loop |
| `Kconfig.projbuild` | audio / BLE choice + session, confirm and watchdog budgets |
| `partitions.csv` | nvs, phy_init, factory, coredump, audio_buf, spare |
| `build_all.py` | per-variant `-B` and `-DSDKCONFIG`, stale sdkconfig removed first |

## Contract errata (documented in the headers)

1. The status struct field list sums to 14 bytes while the contract states 16 B.
   Named fields keep their offsets; bytes 14-15 are zero padding.
2. The contract lists AA03 (TTS downlink) as "Notify, phone -> pin". A
   notification only travels peripheral -> central, so this build keeps the
   notify property and adds write-without-response.
3. The contract's `hello` example has no token while section 2.4 requires one.
   `token` is optional in the parser and required once provisioned.

## Target build (V2-FW-01)

`python firmware-v2/build_all.py xiao_i2s`

```
openpin_v2.bin binary size 0x988d0 bytes. Smallest app partition is 0x200000
bytes. 0x167730 bytes (70%) free.
=== xiao_i2s: PASS (exit 0) ===
```

| Variant | App image | Size | sha256 |
|---|---|---|---|
| `xiao_i2s` | `build_xiao_i2s/openpin_v2.bin` | 624 848 B (0x988D0) | `6627e9b3031026d16083ade6c217165a7c034c33545b5ce70c68de7d653b55fc` |
| `qemu_mock` | `build_qemu_mock/openpin_v2.bin` | 313 440 B (0x4C860) | `c0e08390be81382347cd41071fdebd0ce5a3f6068296626a037e3b41410ec12a` |

Both variants rebuild to the same sha256 on a second run.

## Known gaps

- No on-device run: nothing here was flashed or exercised on real silicon. BLE
  RF behaviour is never simulated and no claim is made about it.
- The offline audio buffer is a hook only; `op2_offline_stub()` reports
  `OP2_OFFLINE_UNSUPPORTED` and `can_fit() == false`, so a degraded link
  aborts the capture instead of buffering it.
- Spoken prompts are a hook: `speech_none.c` logs the requested prompt.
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


## Host unit tests (V2-SIM-01)

`python firmware-v2/host_tests/run_host_tests.py`

Last run: **HOST TESTS: ALL PASS (386 checks)** — framing (244 B / seq wrap / gap
detection), envelope round-trip + malformed rejection, status struct layout,
link degrade rule, sync frame + CRC32, battery thresholds, bonding/token gate,
state machine, and the core (privacy-LED invariant, bonding gate, offline
routing, status cadence).
