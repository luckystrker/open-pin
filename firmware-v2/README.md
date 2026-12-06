# open-pin firmware-v2

NimBLE peripheral firmware for the v2 architecture: a BLE pin that streams
microphone audio to a phone, receives TTS audio back, and keeps an offline
buffer hook for when the link cannot carry live audio.

Target: XIAO ESP32-S3, ESP-IDF v5.3.2.

## Layout

```
core/         transport-abstracted runtime — pure C, host-testable
  op2_frame   244-byte uplink framing, sequence numbers, gap flags
  op2_json    control envelopes (v:2), strict parsing, hex/UUID helpers
  op2_status  16-byte status struct
  op2_link    link-parameter evaluation and the degrade rule
  op2_sync    offline-sync frames + CRC-32, offline buffer hook
  op2_bond    bonding gate, pairing window, app token, factory reset
  op2_sm      device state machine (states map 1:1 onto status.state)
  op2_battery battery thresholds with hysteresis
  op2_core    the runtime that wires it all together
main/         ESP-IDF target layer
  hw/         I2S audio, mock audio, privacy LED, button, battery ADC
  ble/        NimBLE peripheral and a radio-less console mock
  nvs_store   app token / device name persistence
host_tests/   host unit tests for core/
```

The core never touches a radio, a GPIO or a file: it talks to
`op2_transport_t`, `op2_audio_if_t`, `op2_led_if_t`, `op2_speech_t`,
`op2_offline_t` and `op2_store_t`. That is what makes the privacy invariant and
the bonding gate testable on a development machine.

## Building

```
python firmware-v2/build_all.py            # all variants
python firmware-v2/build_all.py xiao_i2s   # one variant
```

| Variant | Audio | BLE | Notes |
|---|---|---|---|
| `xiao_i2s` | I2S (INMP441 + MAX98357A) | NimBLE | primary hardware build |
| `xiao_mock` | synthetic tone | NimBLE | hardware build without a microphone |
| `qemu_mock` | synthetic tone | console mock | no radio, no PSRAM |

Each variant gets its own `-B build_<name>` and `-DSDKCONFIG=build_<name>/sdkconfig`;
the driver deletes the generated `sdkconfig` first, because SDKCONFIG_DEFAULTS
does not override an existing file and a shared root `sdkconfig` would make
every variant identical.

## Host tests

```
python firmware-v2/host_tests/run_host_tests.py
```

Covers framing (244-byte chunks, sequence wrap, gap detection), envelope
round-trip and malformed rejection, the status struct layout, link degrade,
sync frames and CRC-32, battery thresholds, the bonding and token gate, the
state machine, and the runtime core — including the privacy-LED invariant and
the bonding gate.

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
- A 10-second hold clears the bonds and the NVS namespace.

## Hardware

| Signal | GPIO |
|---|---|
| Mic SCK / WS / SD (I2S0 RX) | 4 / 5 / 6 |
| Amp BCLK / LRC / DIN (I2S1 TX) | 7 / 8 / 9 |
| Button | 2 |
| Privacy LED | 43 |
| Battery ADC (100k/100k divider) | 1 |

The console runs on USB-CDC, which is what frees GPIO43 for the LED.

## Privacy invariant

The LED must be solid before the microphone starts, and it is re-verified for
every captured chunk. A failed readback aborts the capture and the pin sends
`audio_end` with `reason: "error"` — a capture never stops silently.
