# open-pin

**An open-source wearable AI secretary.** A clip-on pendant that records conversations at the press of a button, transcribes them live, summarizes and remembers what matters, answers questions out loud, and dispatches voice commands to *your own* AI agents and automations.

No account, no vendor lock-in, no cloud of ours: you bring the keys, you pick the providers, you own the archive.

## Highlights

- **Bluetooth LE link to your phone.** The pin is a BLE peripheral; the Android companion app is the hub. No home server required.
- **Your AI, your keys.** Speech-to-text, summaries, Q&A and speech output run against any OpenAI-compatible API you configure.
- **Offline-first.** No phone nearby? The pin records to flash and syncs when you reconnect. Nothing is silently lost.
- **Agent gateway.** Route voice commands to HTTP webhooks (n8n, Home Assistant, custom servers) or OpenAI-compatible agent APIs. Per-endpoint confirmation (voice / in-app / none), dry-run mode, rate limits, full audit log. No automatic retries.
- **Privacy by design.** Recording starts only on a button press and a hardware LED stays lit for the entire capture. The archive lives on your phone.

## Architecture

```
[ open-pin pendant ]  --BLE-->  [ Android app ]  --HTTPS-->  [ OpenAI-compatible cloud ]
  mic / button / LED             archive + UI                 STT / LLM / TTS
  flash offline buffer           agent gateway  ----------->  [ your webhooks / agents ]
```

## Repository layout

| Path | Contents |
|---|---|
| `enclosure/` | Parametric CadQuery case model + exported STL / STEP (print-ready) |
| `renders/` | Renders of the actual exported geometry + mesh verification |
| `scripts/` | Verification tooling (manifold / dimension checks) |
| `firmware/` | ESP32-S3 BLE firmware *(in development)* |
| `android/` | Kotlin companion app *(in development)* |
| `docs/` | Product documentation: build guide, BOM, protocol reference *(expanding)* |

## Status

| Component | State |
|---|---|
| Case rev A (DevKit-class board) | Released — STL/STEP in `enclosure/` |
| Case rev B (compact board) | In progress |
| BLE firmware + offline buffer | In development |
| Android companion app | In development |
| Hardware BOM (USD) | Coming with `docs/` |

## Quick start

1. Print the case from `enclosure/` (FDM, 0.4 mm nozzle, 0.2 mm layers; PETG recommended for the clip).
2. Assemble the electronics per the hardware build guide *(landing in `docs/`)*.
3. Flash the firmware and pair the Android app *(landing shortly)*.

## Contributing

Issues and pull requests are welcome — see [CONTRIBUTING.md](CONTRIBUTING.md).

## License

[MIT](LICENSE)