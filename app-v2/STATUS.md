# open-pin Android app v2 — stage status

Stage: Implementation, Android app v2 stage 2 (cloud paths, archive, agent
gateway, offline-sync consumer, UI wiring). The stage-1 skeleton is commit
9297aa4; this stage extends the same modules.

Contract: `docs/spec-v2.md` sections 1.1, 3.4, 4, 1 and 7.2, with
`firmware-v2/` as the wire-format authority.

## Toolchain

- JDK 17 (Temurin 17.0.21) at `C:\tools\jdk-17.0.21.1+2`; Gradle 8.7 with a
  committed wrapper; Android SDK at `%LOCALAPPDATA%\Android\Sdk`.
- AGP 8.5.2, Kotlin 1.9.24, Room 2.6.1 (kapt), OkHttp 4.12, compileSdk 34,
  minSdk 26.

## Modules

| module | kind | contents |
|---|---|---|
| `:protocol` | JVM library | framing, status struct, envelopes, sync frames, CRC-32, link rule, token gate, GATT transport + state machine, audio uplink; **new**: HTTP seam, streaming STT adapter, cloud client and TTS downlink, the agent gateway and its safety core, the offline-sync consumer, the archive index SQL and query builder |
| `:archive` | Android library | Room entities `Session`, `TranscriptSegment`, `Summary`, `Note`, `Command`, `AuditEntry`, `Device` plus sync state, the FTS5 index, and the gateway/sync stores |
| `:ble` | Android library | GATT transport, scanner, Keystore token store, cloud config store, OkHttp HTTP client, streaming/batch STT transport, the hub services |
| `:service` | Android library | foreground link service |
| `:ui` | Android library | scan/pair, status, capture, link quality, transcript, archive search, agent gateway, offline sync |
| `:app` | Android application | manifest, application class, APK |

## Verification

- `gradle assembleDebug` — `app/build/outputs/apk/debug/app-debug.apk`.
- `gradle test` — 166 JVM tests, 0 failures (93 from stage 1 plus 73 new).
- No phone, no real BLE radio, no on-device run, no real cloud provider call:
  the fake transport, the scripted HTTP fakes and a plain in-memory SQLite are
  the only evidence. The Room DAO layer itself is not executed by a JVM test
  because it needs an Android runtime.

## Safety rules and where they are tested

| rule | test |
|---|---|
| allowlist, router cannot invent a URL | `AgentGatewayTest.unknownEndpointIsRejectedAndSpoken`, `theRouterCannotInventAUrl` |
| default policy is voice | `anEndpointWithoutAPolicyDefaultsToVoice` |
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

## Not done (stubbed for a later stage)

- The streaming STT WebSocket message shape is this app's own; no provider has
  been called from this environment.
- TTS returns raw PCM when the provider supports it; a provider that returns a
  container needs a decoder that does not exist yet.
- The gateway endpoint list is not yet editable from the UI; the store and the
  model are in place.
- No cloud sync of the archive (phase 2 by contract).
