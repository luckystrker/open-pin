# Privacy and threat model

open-pin records conversations. This page says plainly what is protected, what
is not, and where the limits are.

## 1. What the device does

- The pin has no microphone permission to grant and no network of its own. It
  captures audio only while its button has been pressed and it has told the
  phone a session started.
- A hardware LED is driven solid before the microphone starts and is
  re-verified for every captured chunk. If the LED cannot be verified the
  capture is aborted and the pin sends an end-of-session message. A capture
  never stops silently, and it never runs with the LED off.
- The archive lives on the phone in app-private storage. Nothing is uploaded
  anywhere unless you configure a provider, and there is no cloud sync of the
  archive.
- The app never sends your API key to the pin.

## 2. What is protected

| Boundary | Protection |
|---|---|
| Pin to phone | Bluetooth LE secure connections with bonding, link encryption, an app-level 32-byte token written over the encrypted link, and a pairing window that only opens while the button is held |
| Phone to provider | HTTPS; the key is held in Android Keystore-backed storage and is resolved only when a call is made |
| Phone to your agents | The gateway rules in [app setup](app-setup.md): allowlist, confirmation, dry-run, rate limit, no automatic retries, redacted audit |
| Archive at rest | Application sandbox on the phone; no cloud copy |

## 3. What is not protected

- **Pairing has no protection against a man in the middle.** The pin has no
  display and no keyboard, so pairing uses the "just works" association model:
  there is no number to compare and no way for you to detect an impostor
  during pairing. Bonding and encryption protect the link afterwards, not the
  moment the bond is created. Pair in a place where you trust who is nearby.
- **A bonded phone is trusted.** Anyone who can unlock the phone can read the
  archive and issue commands.
- **The audio leaves the device.** Live capture streams to the phone, and the
  phone sends it to the provider you configured for transcription. The pin
  itself never talks to a network, but the phone does.
- **Offline audio is not encrypted at rest on the pin.** It sits in a flash
  partition as compressed audio. Someone with physical access to the board
  and a flash reader can recover it.

## 4. The offline buffer, honestly

The pin records to a 5,242,880-byte flash partition using 4:1 compressed audio
at 8,000 bytes per second. That is about **10.7 minutes** of audio, not tens
of hours. One erase sector per session is the price of a header that can be
rewritten without touching the audio.

When the buffer is full a new capture is refused, the LED blinks fast, the pin
notifies the phone and every existing session is preserved. Un-synced data is
never overwritten.

## 5. Recording law

Recording conversations is regulated differently in different places, and in
many of them all parties have to consent. The LED is on while recording, but
that is a technical signal, not a legal one. Check what applies where you are
before you use the device on other people.

## 6. What has been verified, and what has not

Verified locally: the wire format on both sides, the framing and sequence
rules, the checksum and sync behaviour, the bonding and token gates, the
gateway safety rules, the archive index, and the cloud request shape against a
local stub.

Not verified: no real Bluetooth radio, no real phone, no real provider, no
real flash chip, and no printed case were used. The Bluetooth link, the
throughput, the range and the on-device user experience are hardware-bench
work that has not been done yet.
