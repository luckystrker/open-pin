# Bring-up and bench-test checklist

This is the list to work through once the device is assembled and powered. It
covers flashing, first boot, pairing, the privacy invariant, audio, the
offline buffer, the battery measurement and the acceptance numbers.

**Every expected value on this page is a target, not a measurement.** Nothing
has been assembled, powered or measured on the machine this repository was
built on: no radio, no phone, no provider, no printer. Treat the numbers as
what to look for, and record what you actually observe.

## 1. Flashing

- [ ] Build the primary variant: `python firmware-v2/build_all.py xiao_i2s`.
- [ ] Flash over USB-C with the device unpowered from the cell.
- [ ] Confirm the console runs on USB and the status LED pin is free.

**Expected (target):** the boot banner, then `audio transport: i2s
(I2S0 RX GPIO4/5/6, I2S1 TX GPIO7/8/9)`, `button on GPIO2 (active low,
pull-up)`, `battery ADC on GPIO1 (ADC1_CH0, 100k/100k divider)`.

## 2. First boot

- [ ] Switch the device on from the cell.
- [ ] Watch the status LED.
- [ ] Press the button briefly and watch the LED.

**Expected (target):** no LED while idle; a short press starts a capture and
the LED goes solid.

## 3. The privacy invariant

This is the rule that matters most: the LED must be solid before the
microphone starts, and it is re-verified for every captured chunk.

- [ ] Start a capture and confirm the LED is solid, not blinking.
- [ ] Disconnect the LED's anode lead (or lift one leg) and start a capture.

**Expected (target):** the capture aborts and the pin sends an end-of-session
message. A capture never runs with the LED off and never stops silently.

## 4. Pairing with the phone

- [ ] Hold the button until the LED blinks - that opens the 60-second pairing
      window.
- [ ] In the app, scan, select the pin and connect.
- [ ] If the bond is refused, hold the button again and retry.

**Expected (target):** the bond is stored and the link reconnects encrypted
after a power cycle. A bond created while the pairing window is closed is
discarded and the connection is dropped.

- [ ] Write the 32-byte app token (the app's **Provision app token** button).
- [ ] Confirm the pin accepts `hello` with the token.

**Expected (target):** the status notification shows the bonded flag and the
app reports the session as authenticated.

## 5. The Bluetooth link parameters

These are what the firmware asks for; they decide whether live audio works at
all.

| Parameter | Target |
|---|---|
| ATT MTU | 247 (notify payload 244) |
| Link-layer payload (DLE) | 251 octets |
| PHY | LE 2M |
| Connection interval | 15 ms |
| Slave latency | 0 while capturing |
| Supervision timeout | 4 s |
| Notify rate on the audio characteristic | about 133 per second |

- [ ] Read the negotiated MTU and PHY from the app's link-quality panel or a
      BLE explorer.
- [ ] Record the sustained notify rate during a capture.

**If the MTU is below 247 or only the 1M PHY is available:** the link cannot
carry 32 kB/s. The pin records to flash and sends `link_degraded` with
`reason` `mtu_<n>` or `phy_1m` and `action` `offline_buffer`. That is correct
behaviour, not a fault.

## 6. Audio capture

- [ ] Short-press, speak for five seconds, short-press again.

**Expected (target):** the LED goes solid within 200 ms; the audio
characteristic delivers notifications of exactly 244 bytes
(`[seq u16][flags u16][240 bytes PCM]`) at about 133 per second; the pin sends
`audio_start` and then `audio_end` with a duration of about 5000 ms +/- 200.

- [ ] Check the sequence numbers and the gap counter in the app's link-quality
      panel while speaking.

**Expected (target):** no gap events in the room; dropped frames at zero.

## 7. Audio playback

- [ ] Send a short text to the pin through the app and let it speak.
- [ ] Confirm the speaker is driven and the answer is audible.

**Expected (target):** `tts_start`, then 244-byte chunks on the speaker
characteristic with write-without-response, then `tts_end`. The microphone is
muted while the speaker plays.

## 8. The offline buffer

- [ ] Disconnect the phone, press the button, record for 60 seconds, press
      again.
- [ ] Reconnect and list the offline sessions in the app.

**Expected (target):** one session appears with the compressed-audio codec and
about 480 kB for 60 seconds. The pin stores about 10.7 minutes in total, not
hours.

- [ ] Sync the session.

**Expected (target):** the app resumes from the last offset it received,
verifies the per-frame and whole-session checksums, sends `sync_ack` with
`crc_ok: true`, and only then sends `delete_session`. The pin refuses a delete
before the acknowledgement.

- [ ] Interrupt a sync by disconnecting, then reconnect.

**Expected (target):** the sync resumes from the persisted offset instead of
restarting.

- [ ] Force a checksum failure three times.

**Expected (target):** the session is marked corrupt, is no longer offered for
sync, and the app alerts you.

## 9. Buffer full

- [ ] Fill the buffer (or record until it refuses), then press the button.

**Expected (target):** the capture is refused, the LED blinks fast, the pin
sends `buffer_full`, and every existing session is preserved. Un-synced data
is never overwritten.

## 10. Battery

- [ ] Measure the cell with a multimeter and compare with the status
      notification.

**Expected (target):** the reported millivolts are within 100 mV of twice the
divider midpoint (the divider is 100 kohm over 100 kohm, so the pin sees half
the cell voltage). The firmware warns at 3.5 V and refuses at 3.3 V.

- [ ] Measure the charge current.

**Expected (target):** about 50 mA, and in any case at or below 500 mA for a
500 mAh cell. A full charge therefore takes around ten hours.

## 11. Factory reset

- [ ] Hold the button for ten seconds.

**Expected (target):** the bonds and the stored settings are cleared and the
device returns to an unpaired state.

## 12. Record what you see

For every line above, write down the observed value next to the target. That
record is the acceptance evidence; this page is only the list of things to
look for.
