# open-pin firmware-v2

NimBLE peripheral firmware for the v2 architecture: a BLE pin that streams
microphone audio to a phone, receives TTS audio back, and records to an
on-flash offline ring when the link cannot carry live audio.

Target: XIAO ESP32-S3, ESP-IDF v5.3.2.

The [v4 prototype](../enclosure/v4/README.md) adds the `xiao_dual_sd` target
for XIAO ESP32S3 Plus. The second I²S slot feeds `op2_voice`. The output is
still 16 kHz mono. `op2_card` stores offline clips on FAT32 with the flash
ring available when starting a session without writable card space.

## Layout

```
core/         transport-abstracted runtime — pure C, host-testable
  op2_frame   244-byte uplink framing, sequence numbers, gap flags
  op2_json    control envelopes (v:2), strict parsing, hex/UUID helpers
  op2_status  16-byte status struct
  op2_link    link-parameter evaluation and the degrade rule
  op2_sync    offline-sync frames + CRC-32, offline buffer hook interface
  op2_adpcm   IMA-ADPCM 4:1 codec, integer only
  op2_ring    flash ring on the audio_buf partition + the real offline hook
  op2_bond    bonding gate, pairing window, app token, factory reset
  op2_sm      device state machine (states map 1:1 onto status.state)
  op2_battery battery thresholds with hysteresis
  op2_nvs_policy  create-or-open / erase-retry decision for NVS bring-up
  op2_core    the runtime that wires it all together
main/         ESP-IDF target layer
  hw/         I2S audio, mock audio, privacy LED, button, battery ADC
  ble/        NimBLE peripheral and a radio-less console mock
  nvs_store   app token / device name / ring superblock persistence
  flash_ring  esp_partition + NVS seams for the offline ring
host_tests/   host unit tests for core/
```

The core never touches a radio, a GPIO or a file: it talks to
`op2_transport_t`, `op2_audio_if_t`, `op2_led_if_t`, `op2_speech_t`,
`op2_offline_t`, `op2_store_t`, `op2_flash_if_t` and `op2_sb_if_t`. That is what
makes the privacy invariant, the bonding gate and the whole offline buffer
testable on a development machine — including power loss, which the tests
simulate by handing the ring a partly written flash image.

## Building

```
python firmware-v2/build_all.py            # all variants
python firmware-v2/build_all.py xiao_i2s   # one variant
python firmware-v2/build_all.py --clean    # drop the build directories
```

The script works on Windows (it calls `export.bat`) and on Linux/macOS
(source ESP-IDF's `export.sh` first, or use the `espressif/idf` container where
`idf.py` is already on `PATH`).

The product version comes from the repository root `VERSION` file: CMake sets
the ESP-IDF `PROJECT_VER` before `project()`, so the app descriptor and the BLE
Device Information Service report exactly the released version (for example
`0.3.0`). There is no separate firmware version string.

After a target build, `make_release.py` packages the flashable images:

```
python firmware-v2/make_release.py --out dist
```

It reads each `build_<variant>/flasher_args.json`, merges the bootloader,
partition table and application into one image at `0x0`, verifies the version
embedded in the app descriptor and writes the zip, per-variant `FLASH.md` and a
manifest with SHA-256 hashes. The release workflow runs this in the pinned
`espressif/idf:v5.3.2` container. See
[releases and CI/CD](../handbook/releases.md) for the tag flow.

| Variant | Audio | BLE | Notes |
|---|---|---|---|
| `xiao_i2s` | I2S (INMP441 + MAX98357A) | NimBLE | primary hardware build |
| `xiao_mock` | synthetic tone | NimBLE | hardware build without a microphone |
| `qemu_mock` | synthetic tone | console mock | no radio, no PSRAM |

Each variant gets its own `-B build_<name>` and `-DSDKCONFIG=build_<name>/sdkconfig`;
the driver deletes the generated `sdkconfig` first, because SDKCONFIG_DEFAULTS
does not override an existing file and a shared root `sdkconfig` would make
every variant identical. `CONFIG_APP_COMPILE_TIME_DATE` is off so a clean
rebuild reproduces the same `sha256`; the firmware version in the app
descriptor is unaffected.

## Host tests

```
python firmware-v2/host_tests/run_host_tests.py
```

38 groups. They cover framing (244-byte chunks, sequence wrap, gap detection),
envelope round-trip and malformed rejection, the status struct layout, link
degrade, sync frames and CRC-32, the IMA-ADPCM codec against measured error
bounds, the offline ring (record / list / frame / power loss / resume /
delete-after-ack / buffer full / paging), NVS create-or-open, battery
thresholds, the bonding and token gate, the state machine, and the runtime core
— including the privacy-LED invariant, the confirm-prompt playback, the
always-notify abort rule and the pipeline-failure watchdog.

The host tests compile `core/` and cJSON only. No target-only header is
included anywhere in them.

## Offline buffer

`audio_buf` is `0x500000` = 5 242 880 bytes at offset `0x220000`, 1280 erase
sectors of 4 kB. The ring (`core/op2_ring.c`) treats it as a flat array of
sectors; a session owns `[header sector][payload sector]…` so it is contiguous
and every header starts on a sector boundary.

**Codec.** IMA-ADPCM, 4:1, integer only (no FPU, no division, no floating
point): 32 000 B/s PCM becomes 8 000 B/s. Nibble order is low-nibble-first,
which the on-flash format depends on.

**Session header** (64 bytes, little-endian): magic `OPIN`, version, codec,
sample rate, 16-byte session id, start timestamp, duration, chunk count,
payload bytes, payload CRC-32, flags (bit0 synced, bit1 partial). The named
field list fills 49 of the 64 bytes; bytes 49–51 and 56–63 are zero padding.
Byte 52 carries a header CRC-32 over bytes 0..51 — an extension, added so a
torn header is detectable rather than merely improbable. Bit2 of `flags` is a
second extension: three consecutive failed sync attempts mark the session
corrupt so a reboot cannot resurrect it.

**Two-phase commit.** `begin()` erases the header sector and writes the header
with the partial bit set and `payload_bytes = 0`. `write()` appends ADPCM
payload sector by sector. `end()` erases the header sector again and writes the
final header with the partial bit cleared. A power loss anywhere in between
leaves a header that either still has the partial bit or fails the header CRC;
the boot scan discards both and never offers the session for sync. The host
tests drive a RAM flash model that rejects any write which would set a bit, so
the erase-before-write discipline is genuinely exercised.

**Boot scan.** Every sector start is read and checked for magic + header CRC.
The scan does not trust the superblock pointers, so a torn superblock cannot
hide a session. A session whose payload CRC does not match is marked corrupt,
stays in the table (occupying space, excluded from `offline_list`) until the
phone deletes it.

**NVS superblock.** Write pointer, read pointer, generation and a CRC, stored as
one blob. `load` returns −1 when nothing is stored yet and the ring then
creates a fresh superblock instead of failing the boot.

**Sync protocol** on AA05:

| Envelope | Direction | Meaning |
|---|---|---|
| `offline_list` | phone → pin | request a page of stored sessions (`offset`, default 0) |
| `offline_list` | pin → phone | `{sessions:[…], next}` — `next` is the first index that did not fit, absent when complete |
| `sync_request` | phone → pin | `{session_id, offset}` — resume point |
| bulk frame | pin → phone | `[session_id:16][offset:u32][len:u16][crc32:u32][payload]`, up to 218 B payload |
| `sync_ack` | phone → pin | `{session_id, received_bytes, crc_ok}` |
| `delete_session` | phone → pin | `{session_id}` — refused until the session is synced |

A session is marked synced **only** on `crc_ok:true`, and `delete_session` is
refused with `DELETE_BEFORE_ACK` while the session is neither synced nor
corrupt. Three consecutive failed acknowledgements mark it corrupt and raise an
error. A reconnect resumes from the last offset the phone reports, so nothing
is re-sent from the start.

**Behaviour.**

- Link degraded mid-capture → the capture is re-routed to flash and
  `link_degraded` is notified; it is no longer aborted.
- No bonded link at all → offline recording with the privacy LED solid and
  `audio_end{stored_offline:true}`.
- Buffer full → a new capture is refused, the LED blinks fast, `buffer_full` is
  notified and every existing session is preserved. Un-synced data is never
  overwritten; `overwrite_oldest_synced` is off by default and, when enabled,
  only ever reclaims acknowledged sessions.

**Capacity and wear.** 5 242 880 B at 8 000 B/s is 655 s ≈ 10.9 minutes of
audio; one header sector per session brings the usable figure to about
10.7 minutes for sessions of a few seconds or longer. That is the honest v2
capacity — it is not tens of hours. 1280 sectors, one full ring cycle per
~11 minutes of continuous recording, so each sector is erased once per cycle;
100 k erase cycles per sector is roughly two years of continuous recording and
far longer at a few minutes a day. Writes are sequential, so there is no
hot-spotting.

## GATT

Service `F000AA00-0451-4000-B000-000000000000`:

| Char | Properties | Direction | Payload |
|---|---|---|---|
| `AA01` | notify | pin → phone | 244 B: `[seq:u16][flags:u16][240 B PCM]` |
| `AA02` | write + notify | both | JSON envelopes `{"v":2,"type":…}` |
| `AA03` | write-no-rsp + notify | phone → pin | speaker PCM |
| `AA04` | read + notify | pin → phone | 16-byte status struct |
| `AA05` | write + notify | both | sync resume request / session frames |
| `AA06` | write | phone → pin | 32-byte app token |
| `AA07` | write | phone → pin | provisioning JSON |

Plus the SIG Device Information Service (0x180A) and Battery Service (0x180F).
Every notify characteristic carries a CCCD; notifications are only sent to a
peer that has enabled them.

## Security

- LE Secure Connections with the Just Works association model. The pin has no
  display and no keyboard, so pairing offers no MITM protection and the
  firmware does not claim any.
- Every custom characteristic rejects access unless the link is both bonded and
  encrypted.
- Pairing is gated by a physical hold: a bond created while the pairing window
  is closed is deleted and the connection is dropped.
- The 32-byte app token is written on `AA06` over the encrypted link and is
  required in `hello`.
- A 10-second hold clears bonds and settings. Offline audio remains accessible after pairing again.

## Hardware

| Signal | GPIO |
|---|---|
| Mic SCK / WS / SD (I2S0 RX) | 4 / 5 / 6 |
| Amp BCLK / LRC / DIN (I2S1 TX) | 7 / 8 / 9 |
| Button | 2 |
| Privacy LED drive and Q1 collector feedback | 43 and 44 |
| Battery ADC (100k/100k divider) | 1 |

The console runs on USB Serial/JTAG, which is what frees GPIO43 for the LED.

## Privacy invariant

The LED must be solid before the microphone starts, and it is re-verified for
every captured chunk via Q1. This checks electrical continuity. Inspect the LED visually before use.

## Contract errata and deviations

Everything below is a deliberate, documented deviation from the written
contract. No named field, offset or envelope type was moved.

1. **Status struct.** The field list sums to 14 bytes while the same line states
   16 B. Named fields keep their offsets; bytes 14–15 are zero padding so the
   struct is 16 B as stated.
2. **AA03.** The contract lists the TTS downlink as "Notify, phone → pin". A
   notification only travels peripheral → central, so this build keeps the
   notify property and adds write-without-response.
3. **`hello` token.** The contract's `hello` example carries no token while
   section 2.4 requires one. `token` is optional in the parser and required
   once provisioned. `hello` also publishes `low_battery_mv` and `refuse_mv`.
4. **`offline_list` paging.** A whole session list does not fit one 244-byte
   notification, so the request accepts an `offset` and the reply carries
   `next` (the first index that did not fit). Both fields are optional; a
   phone that ignores them still gets the first page.
5. **`tts_end` `ok`.** `ok` is optional on `tts_end`: an absent field means a
   normal end, and only an explicit `"ok":false` is treated as a failed
   pipeline.
6. **Header extensions.** `hdr_crc32` at header offset 52 and the corrupt flag
   at bit2 of `flags` are additions to the session header; both live in bytes
   the contract leaves unspecified, and no named field moved.
