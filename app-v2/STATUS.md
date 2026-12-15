> Historical reference. For version 0.4.0 see the [current build guide](../handbook/build-guide.md).

# open-pin Android app v2 — status

Stage: **software complete**. The remaining work in the repository is the
physical bench: a real pin, a real phone radio, a printer and a real cloud
provider have not been used here. The app itself is no longer a scaffold.

Contract: `docs/spec-v2.md` sections 1.1, 3.4, 4, 1 and 7.2, with
`firmware-v2/` as the wire-format authority.

## Toolchain

- JDK 17 (Temurin 17.0.21) at `C:\tools\jdk-17.0.21.1+2`; Gradle 8.7 with a
  committed wrapper; Android SDK at `%LOCALAPPDATA%\Android\Sdk`.
- AGP 8.5.2, Kotlin 1.9.24, Room 2.6.1 (kapt), OkHttp 4.12, Material 3 1.12,
  compileSdk 34, minSdk 26.

## Modules

| module | kind | contents |
|---|---|---|
| `:protocol` | JVM library | framing, status, envelopes, sync, CRC-32, link rule, token gate, GATT state machine, audio uplink with capture mode; HTTP seam, streaming/batch STT, cloud client, TTS downlink, agent gateway, endpoint JSON, intent router, archive Q&A, IMA-ADPCM decoder |
| `:archive` | Android library | Room entities and DAOs, FTS4 index, gateway/sync stores, `ArchiveRepository` (details, deletion, summaries, search), schema v2 with the WAV-path migration |
| `:ble` | Android library | GATT transport, scanner, Keystore token/cloud/endpoint stores, OkHttp HTTP client, STT transport, hub services, live-capture WAV archiver |
| `:service` | Android library | foreground link service with a Russian notification |
| `:ui` | Android library | five screens (Пин, Запись, Архив, Команды, Настройки), Material 3 theme, dark mode, adapters, endpoint editor, confirmation countdown, archive detail/playback/summary/transcription, offline-sync UI |
| `:app` | Android application | manifest, launcher icon, application class, APK |

## What the app does

- Scans and connects to the pin, holds the GATT link in a foreground service.
- Shows state, battery, firmware, offline-buffer occupancy and link quality.
- Streams the live transcript; a capture is also written to an app-private WAV
  before the provider is asked, so a provider failure cannot lose the audio.
- Archives every session, searches it with FTS4 and answers questions with
  citations over the retrieved rows.
- Lets the user configure the OpenAI-compatible provider (base URL, key, chat,
  TTS and STT capability) from the Settings screen. The key is Keystore-backed
  and only shown masked.
- Maintains a persistent endpoint allowlist from the UI: webhook or agent, per
  endpoint confirmation policy, auth secret, TTS result toggle, enable switch.
- Routes a long-press command transcript through the router, enforces the
  gateway safety rules and speaks the result through the pin.
- Shows app-policy confirmations as a blocking dialog with a 60 s countdown;
  voice-policy decisions stay on the pin.
- Lists offline sessions, resumes transfers from a persisted offset, verifies
  per-frame and whole-session CRCs, saves the decoded audio as WAV before the
  pin deletes it, then transcribes it when a provider is configured.
- Allows archive detail playback, manual transcription of an archived WAV,
  summary generation and deletion (audio, transcript, FTS, notes, commands and
  their audit rows are removed together).

## Verification

Last local run, Windows 11 + API 34 emulator:

| Check | Result |
|---|---|
| `gradlew test` | 230 JVM tests, 0 failures (214 protocol + 2 BLE + 14 UI; debug and release variants) |
| `gradlew :archive:connectedDebugAndroidTest :ble:connectedDebugAndroidTest` | 12 platform tests, 0 failures |
| `gradlew assembleDebug` | debug APK built |
| `gradlew :app:lintDebug` | 0 errors (dependency-version notices only) |
| `gradlew assembleRelease` | unsigned release APK built |
| Demo UI run | scan → connect → live capture → final transcript → archive → ask → offline sync, no fatal exceptions |

The emulator run used the scripted pin and scripted STT transport from
`src/debug`; the release APK contains neither. No real BLE radio, phone,
provider or printer was used. The cloud protocol against a real provider, the
streaming WebSocket message shape and the on-device radio behaviour remain
bench work.

## Safety rules and where they are tested

| rule | test |
|---|---|
| allowlist, router cannot invent a URL | `AgentGatewayTest.unknownEndpointIsRejectedAndSpoken`, `theRouterCannotInventAUrl`, `TranscriptRouterTest.anInventedEndpointIsDowngradedToANote` |
| default policy is voice | `anEndpointWithoutAPolicyDefaultsToVoice`, `EndpointJsonTest.aMissingPolicyStaysMissingAndFallsBackToVoice` |
| only the pin accepts a voice command | `onlyThePinCanAcceptAVoiceCommand` |
| dry-run makes zero network calls | `dryRunMakesZeroNetworkCallsAndLogsTheIntendedRequest` |
| auth masked in the audit trail | `dryRunMasksTheAuthHeaderInTheAuditTrail`, `dispatchAuditMasksTheBearerToken` |
| rate limit 1 per 5 s per endpoint | `rateLimitIsOneDispatchPerFiveSecondsPerEndpoint` |
| queue depth 1, one concurrent command | `queueDepthIsOne`, `onlyOneCommandDispatchesAtATime` |
| no automatic retries | `aFailedDispatchIsNotRetriedAutomatically`, `manualRetryRerunsTheConfirmationPolicy` |
| argument sanitisation and caps | `argumentsAreSanitisedAndCapped`, `moreFieldsThanTheCapAreDropped` |
| transcript truncated to 2000 characters | `theTranscriptIsTruncatedToTwoThousandCharacters` |
| link drop cancels a voice confirmation | `aLinkDropCancelsAVoiceConfirmation`, `aCancelledConfirmationIsNeverDispatchedOnReconnect` |
| a missing secret fails closed | `aMissingSecretFailsClosed` |
| endpoint list survives restart without secrets in JSON | `EndpointJsonTest.roundTripsEverySafetyRelevantField` |
| offline audio is archived before delete-after-ack | `ArchiveRepositoryInstrumentedTest`, `CaptureArchiveSink`, sync listener ordering |
| delete removes conversation text from commands/audit | `ArchiveRepositoryInstrumentedTest.deletingASessionAlsoRemovesItsTextCommandsAndAudit` |

## Remaining, honestly

- **Hardware bench:** BLE pairing/throughput/range, real microphone and
  speaker, battery sense, button feel, print fit. These are the user's bench
  items and are listed in `handbook/bench-test.md`.
- **Real providers:** only local fakes exercise the OpenAI-compatible path.
  The streaming STT WebSocket message shape is this app's own; a provider that
  speaks a different shape will fall back to batch, which is the tested path.
- **TTS containers:** the pin expects raw PCM; a provider that only returns a
  container needs a decoder. The app asks for `response_format: "pcm"`.
- **Local pin prompts:** the firmware's own spoken notices are still the
  documented later-stage asset hook; confirmation prompts are spoken by the
  app over AA03.
- **Cloud archive sync:** phase 2 by contract, not implemented.
