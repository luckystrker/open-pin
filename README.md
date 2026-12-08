# open-pin

**An open-source wearable AI secretary.** A clip-on pendant that records
conversations at the press of a button, transcribes them live, summarizes and
remembers what matters, answers questions out loud, and dispatches voice
commands to *your own* agents and automations.

No account, no vendor lock-in, no cloud of ours: you bring the keys, you pick
the providers, you own the archive.

## Highlights

- **Bluetooth LE link to your phone.** The pin is a BLE peripheral; the
  Android companion app is the hub. No home server required.
- **Your AI, your keys.** Speech-to-text, summaries, Q&A and speech output run
  against an OpenAI-compatible endpoint you configure in the app. Keys never
  leave the phone.
- **Offline-first.** No phone nearby? The pin records to flash and syncs when
  you reconnect. The app saves the decoded audio to its archive before the pin
  deletes its copy. Nothing is silently lost.
- **Agent gateway.** Route voice commands to HTTP webhooks or to a
  chat-completions agent. Endpoints are editable in the app, with per-endpoint
  confirmation, dry-run mode, rate limits, a full audit log, and no automatic
  retries.
- **Private archive.** Recording starts only on a button press and a hardware
  LED stays lit for the entire capture. The archive, its search index and its
  audio files live on your phone.
- **Russian-first UI.** Five screens — pin, capture, archive, commands,
  settings — in a Material 3 theme with dark mode.

## Architecture

```
[ open-pin pendant ]  --BLE-->  [ Android app ]  --HTTPS-->  [ your provider ]
  mic / button / LED             archive + UI                 STT / LLM / TTS
  flash offline buffer           agent gateway  ----------->  [ your webhooks ]
```

## Repository layout

| Path | Contents |
|---|---|
| `handbook/` | Public documentation: build guide, wiring diagram, assembly instruction, bench checklist, bill of materials, protocol reference, app setup, threat model, app screenshots |
| `firmware-v2/` | ESP32-S3 BLE firmware: transport-abstracted core, host tests, three build variants |
| `app-v2/` | Android app: protocol layer, BLE transport, foreground service, five-screen UI, Room archive, agent gateway, cloud settings, offline sync |
| `enclosure/` | Parametric case model and exported STL / STEP; `enclosure/v2/` is the current 55 x 32 x 18 mm case |
| `enclosure/v2/print/` | Sliced print projects (3MF per part plus a two-tone plate) and the slicing report |
| `renders/` | Renders of the actual exported geometry |
| `scripts/` | Verification tooling (manifold, volume and dimension checks) |
| `sim-v2/` | Loopback harness: a fake phone driving the firmware core and the app protocol layer against the same scenarios |

## Status

| Component | State |
|---|---|
| Case v2 (55 x 32 x 18 mm) | Released - STL/STEP in `enclosure/v2/`, print projects in `enclosure/v2/print/` |
| BLE firmware and offline buffer | Built and tested locally - 831 host checks |
| Android app | Complete software stage - 230 JVM tests, 12 platform tests, debug and release APKs |
| Offline buffer | Working - about 10.7 minutes of compressed audio, listed, resumed, checksummed and deleted after acknowledgement |
| Verification harness | Included - 40 loopback checks across both implementations |
| Hardware bench | Not done - no real radio, phone, provider or printer was used |

Nothing here has been tested on real hardware yet: the Bluetooth link, the
throughput, the range and the on-device experience are bench work that has not
happened. See [the threat model](handbook/privacy-and-threat-model.md) and the
[bench checklist](handbook/bench-test.md) for what that means.

## The app at a glance

| Pin | Live capture | Archive |
|---|---|---|
| ![Device and link](handbook/screenshots/01-device.png) | ![Live transcript](handbook/screenshots/03-capture.png) | ![Archive with sessions](handbook/screenshots/05-archive.png) |

| Commands and endpoints | Settings | Command confirmation |
|---|---|---|
| ![Endpoint editor](handbook/screenshots/07-commands.png) | ![Cloud provider settings](handbook/screenshots/08-settings.png) | ![Countdown confirmation](handbook/screenshots/10-confirmation.png) |

## Quick start

1. Read the [build guide](handbook/build-guide.md): parts, pin map, wiring and
   assembly order.
2. Print the case from `enclosure/v2/print/` (0.4 mm nozzle, 0.2 mm layers,
   PETG) and follow the printing notes there.
3. Follow the [assembly instruction](handbook/assembly.md) - 17 steps, each
   with a check.
4. Flash the firmware and pair the app - see [app setup](handbook/app-setup.md).
5. Bring it up with the [bench checklist](handbook/bench-test.md).

## Contributing

Issues and pull requests are welcome - see [CONTRIBUTING.md](CONTRIBUTING.md).

## License

[MIT](LICENSE)
