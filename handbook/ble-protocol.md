# BLE protocol reference

This page describes the wire format the firmware and the app actually speak.
Where the shipped implementation differs from the original written contract,
the difference is listed in [section 9](#9-deviations-from-the-original-contract).

All multi-byte values are little-endian. All strings are UTF-8.

## 1. Service and characteristics

Service `F000AA00-0451-4000-B000-000000000000`:

| Characteristic | Properties | Direction | Payload |
|---|---|---|---|
| `F000AA01-...` | notify | pin to phone | 244-byte audio frames |
| `F000AA02-...` | write, notify | both | control envelopes, JSON |
| `F000AA03-...` | write without response, notify | phone to pin | speaker audio, same framing as AA01 |
| `F000AA04-...` | read, notify | pin to phone | 16-byte status struct |
| `F000AA05-...` | write, notify | both | offline sync: 20-byte resume request out, bulk frames in |
| `F000AA06-...` | write | phone to pin | the 32-byte app token |
| `F000AA07-...` | write | phone to pin | provisioning JSON |

The standard Device Information Service (`0x180A`) and Battery Service
(`0x180F`) are also present. The DIS firmware revision is the product `VERSION`
of the release (`0.3.0`, for example), so the app's Pin screen and the release
tag cannot disagree. Every notify characteristic carries a client
characteristic configuration descriptor; the pin only notifies a peer that has
enabled it.

Every custom characteristic rejects access unless the link is **bonded and
encrypted**.

## 2. Link parameters

Live audio needs:

| Parameter | Value |
|---|---|
| ATT MTU | 247 (notify payload 244) |
| Link-layer payload | 251 octets |
| PHY | LE 2M |
| Connection interval | 15 ms |
| Slave latency | 0 while capturing |
| Supervision timeout | 4 s |

**Degrade rule.** If the negotiated MTU is below 247, or only the 1M PHY is
available, the link cannot carry 32 kB/s. The pin routes the capture to flash
and sends `link_degraded` with `reason` set to `mtu_<n>` or `phy_1m` and
`action` set to `offline_buffer`. Verify the saved recording. Offline transfers of full-sized frames also require MTU 247.

## 3. Audio framing (AA01 and AA03)

A notify payload is exactly 244 bytes:

```
[ seq : u16 ][ flags : u16 ][ 240 bytes of PCM ]
```

240 bytes is 120 samples, that is 7.5 ms of 16 kHz / 16-bit / mono audio, so a
healthy link delivers about 133 notifications per second.

| Flag | Value | Meaning |
|---|---|---|
| FIRST | 0x0001 | first chunk of a session |
| LAST | 0x0002 | final chunk of a session |
| GAP | 0x0004 | one or more chunks were lost before this one |
| OVERRUN | 0x0008 | the capture ring overran and samples were dropped |
| OFFLINE | 0x0010 | the chunk was produced on the offline path |

Unknown flag bits are zero on send and ignored on receive.

**Sequence tracking.** `seq` is a 16-bit counter that wraps. A receiver
compares the modular distance to the expected value: a forward jump of *n*
counts *n* lost frames and one gap event; a backward jump is a duplicate or a
reordered frame and is rejected. The same framing and the same sequence rules
are used for the speaker path on AA03.

## 4. Status struct (AA04)

16 bytes:

| Offset | Field | Type | Notes |
|---|---|---|---|
| 0 | state | u8 | 0 idle, 1 capturing, 2 waiting, 3 playing, 4 confirm, 5 syncing, 6 error |
| 1 | battery_mv | u16 | |
| 3 | battery_pct | u8 | |
| 4 | buffer_used_pct | u8 | offline ring occupancy |
| 5 | flags | u8 | bit0 bonded, bit1 charging, bit2 LED ok, bit3 2M link, bit4 authenticated app token |
| 6 | fw_major | u8 | |
| 7 | fw_minor | u8 | |
| 8 | uptime_s | u32 | |
| 12 | reserved | u16 | |
| 14 | padding | u16 | always zero |

The named fields sum to 14 bytes; the two trailing bytes are zero padding so
the struct is 16 bytes as the contract states. A reader may ignore the tail.

## 5. Control envelopes (AA02)

Every envelope is a JSON object with `"v":2` and a `"type"` string. A control
envelope travels in one notification, so it never exceeds 244 bytes.

| Type | Direction | Required fields | Optional fields |
|---|---|---|---|
| `hello` | both | - | `token` (64 hex chars), `battery_mv`, `buffer_used_pct`, `transport`, `low_battery_mv`, `refuse_mv`, `device_id`, `fw`, `board` |
| `hello_ack` | phone to pin | `ok` | `config.max_session_s` |
| `audio_start` | pin to phone | - | `session_id`, `mode`, `trigger` |
| `audio_end` | pin to phone | - | `session_id`, `chunks`, `duration_ms`, `reason`, `stored_offline` |
| `command_confirm` | pin to phone | `command_id`, `accepted` | - |
| `confirm_request` | phone to pin | `command_id` | `prompt`, `timeout_s` |
| `tts_start` | phone to pin | `playback_id` | `reason`, `ok` |
| `tts_end` | phone to pin | `playback_id` | `ok` |
| `offline_list` | both | - | `sessions`, `offset`, `next` |
| `sync_request` | phone to pin | `session_id`, `offset` | - |
| `sync_ack` | phone to pin | `session_id`, `received_bytes`, `crc_ok` | - |
| `delete_session` | phone to pin | `session_id` | - |
| `buffer_full` | pin to phone | - | `used_pct`, `oldest_session` |
| `link_degraded` | pin to phone | `reason` | `action` |
| `error` | both | `code`, `message` | `session_id` |

Common optional fields accepted on any type: `session_id`, `device_id`,
`reason`, `code`, `board`, `fw`.

**Parsing rules.** A missing `v`, a `v` other than 2, a missing or unknown
`type`, or a present field of the wrong JSON type is a protocol error; the
envelope is rejected whole. An absent optional field is not an error. A string
longer than its buffer is truncated, not rejected. Numbers must be in
`0 .. 4294967295`.

**Handshake.** The pin sends its own `hello` when the link becomes usable
(connected, bonded and encrypted). The phone answers `hello_ack` and must send
its own `hello` carrying the app token. Once a token has been provisioned on
the pin, a `hello` without it, or with a token that does not match, is refused
with `error{code:"BAD_TOKEN"}` and the session stays unauthenticated. If no
token has been provisioned yet, the pin answers `error{code:"TOKEN_REQUIRED"}`
and live audio stays locked until a 32-byte token is written to AA06 and
presented again. The app initiates hello after subscriptions even if the early
pin hello went out before CCCD setup. Readiness requires bit4 as well as bit0.
Offline recording remains available without a phone.

## 6. Offline sync (AA05)

**Listing.** The phone sends `offline_list` with an `offset` (default 0) on
AA02. The pin answers with `sessions` and, when the list did not fit one
notification, `next` - the index of the first session that did not fit. The
phone asks again from `next`. Each entry carries `session_id`, `codec`,
`bytes`, `duration_ms`, `crc32` and `synced`.

**Fetching.** The phone writes a 20-byte binary request to AA05:

```
[ session_id : 16 bytes ][ offset : u32 ]
```

The pin answers with bulk frames on AA05:

```
[ session_id : 16 ][ offset : u32 ][ len : u16 ][ crc32 : u32 ][ payload ]
```

26 bytes of header plus up to 218 bytes of payload at MTU 247. `crc32` covers
the payload of that frame only. Each request yields at most eight frames.
If data remains, the central writes another request with the new offset.

**Acknowledging.** The phone verifies the per-frame CRC-32 and, once the whole
session has arrived, the session CRC-32 from the listing. It saves the WAV
and archive row before sending
`sync_ack{session_id, received_bytes, crc_ok}`. The pin marks a session synced
**only** on `crc_ok:true`. Only then may the phone send
`delete_session{session_id}`; the pin refuses a delete before the
acknowledgement with `error{code:"DELETE_BEFORE_ACK"}`.

**Resume.** The phone persists the offset it has received. After a disconnect
it writes a new 20-byte request with that offset, so nothing is re-sent from
the start.

**Failures.** A frame that fails its CRC is re-requested from the last good
offset. Three failed attempts mark the session corrupt; a corrupt
session is never offered for sync again and the phone alerts the user.

## 7. Checksums

CRC-32 as used everywhere in this protocol is the IEEE 802.3 reflected
polynomial `0xEDB88320` with the register inverted on entry and on exit, so
chaining two calls equals one call over the concatenation. The check value for
the ASCII string `123456789` is `0xCBF43926`.

## 8. Stored session header

On v4 the wire format stays the same. Card files under `OPENPIN` use a
32-byte OPC1 header followed by continuous IMA-ADPCM. The header holds ASCII
`OPC1`, 16 binary session ID bytes, payload length, payload CRC-32 and CRC-32
of the first 28 bytes. The last three fields are little-endian uint32.
Only payload bytes count for transfer offsets. The [WAV extractor](../scripts/card_to_wav.py)
validates both checksums. The rest of this section describes internal flash.

Each flash session starts with a 64-byte header on its own erase sector:

| Field | Notes |
|---|---|
| magic | `OPIN` |
| version | 1 |
| codec | 0 PCM, 1 IMA-ADPCM, 2 Opus |
| sample rate | 16000 |
| session id | 16 bytes |
| start timestamp | |
| duration | |
| chunk count | |
| payload bytes | |
| payload CRC-32 | over the whole payload |
| flags | bit0 synced, bit1 partial, bit2 corrupt |

The header is written twice: once when the session begins, with the partial
bit set and zero payload bytes, and once when it ends, with the final counters
and the partial bit cleared. A power loss in between leaves a header that is
either still partial or fails its own checksum, and the boot scan discards
both.

## 9. Deviations from the original contract

Every item below is deliberate and none of them moves a named field, offset or
envelope type.

1. **Status struct.** The named fields sum to 14 bytes while the contract line
   states 16. The offsets are unchanged; bytes 14 and 15 are zero padding.
2. **AA03 direction.** A notification only travels from the peripheral to the
   central, so a phone could never deliver audio over a notify-only
   characteristic. The build keeps the notify property and adds
   write-without-response.
3. **`hello` token.** The contract's example carries no token while the
   security section requires one. `token` is optional in the parser and
   required once a token has been provisioned. The pin's own `hello` also
   publishes `low_battery_mv` and `refuse_mv`.
4. **`offline_list` paging.** A whole session list does not fit one 244-byte
   notification, so the request takes an `offset` and the reply carries
   `next`. Both fields are optional; a phone that ignores them still gets the
   first page.
5. **`crc32` in `offline_list`.** The session CRC travels as a JSON **number**,
   like every other numeric field. A phone that reads it must also accept the
   8-hex-digit string form that an earlier firmware build emitted, and must
   reject anything else rather than defaulting to zero.
6. **`tts_end` `ok`.** `ok` is optional: an absent field means a normal end and
   only an explicit `"ok":false` is a failed pipeline.
7. **Header additions.** A header CRC-32 at header offset 52 and the corrupt
   flag at bit2 of `flags` are additions; both live in bytes the contract
   leaves unspecified.
