# open-pin Android app v2 — stage status

Stage: Implementation, Android app v2 (BLE central, protocol, UI skeleton).
Contract: `docs/spec-v2.md` sections 1, 2, 7.2 and the streaming interface in
4.1, with `firmware-v2/` as the authority wherever the two differ.

## Toolchain

- JDK 17 (Temurin 17.0.21) unpacked to `C:\tools\jdk-17.0.21.1+2`.
- Gradle 8.7 unpacked to `C:\tools\gradle-8.7`; the wrapper is committed.
- Android SDK already present at `%LOCALAPPDATA%\Android\Sdk` (platform 34,
  build-tools 34.0.0). Nothing was installed into the SDK.
- AGP 8.5.2, Kotlin 1.9.24, compileSdk/targetSdk 34, minSdk 26.

## Modules

| module | kind | contents |
|---|---|---|
| `:protocol` | JVM library, no Android | framing, status struct, envelopes, sync frames, CRC-32, link rule, token gate, GATT transport interface, connection state machine, audio uplink |
| `:ble` | Android library | `AndroidGattTransport`, scanner with the service-UUID filter, Keystore token store, process-wide link manager |
| `:service` | Android library | foreground service that keeps the link alive |
| `:ui` | Android library | scan/pair, device status, capture and link-quality panels (Views + XML), English and Russian strings |
| `:app` | Android application | manifest, application class, APK |

## Verification

- `gradle assembleDebug` — builds `app/build/outputs/apk/debug/app-debug.apk`.
- `gradle :protocol:test` — 93 JVM tests, 0 failures.
- No phone, no real BLE radio, no on-device run: the fake transport is the
  only evidence for GATT behaviour. Instrumented tests were not run because
  there is no device or emulator attached.

## Not done (deliberately stubbed for the next stage)

- Streaming speech-to-text adapter behind `PcmSink` — interface only.
- LLM / agent gateway, TTS content generation, Room archive and the
  offline-sync consumer: the envelopes and the AA05 frames are implemented,
  the consumers are not.
