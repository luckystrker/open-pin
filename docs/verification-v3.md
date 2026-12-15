> Historical reference. For version 0.4.0 see the [current build guide](../handbook/build-guide.md).

# open-pin app v3 verification

Date: 2026-12-10 · Build: `0.3.0` (versionCode 3) · Emulator: `openpin`, API 34,
1080 × 2400, Android 14.

This file records the gates for the Compose v3 app. Hardware items that still
need a physical pin are listed at the end; they are not claimed as verified.

## Build and test gates

| Gate | Result |
|---|---|
| `./gradlew test` | 264 JVM test executions, 0 failures |
| `./gradlew assembleDebug` | debug APK built, 20.0 MB |
| `./gradlew :app:lintDebug` | 0 errors, 8 warnings |
| `./gradlew lintDebug` (all modules) | 0 errors |
| `:archive:connectedDebugAndroidTest` | 18/18 |
| `:ble:connectedDebugAndroidTest` | 9/9 |
| `:app:connectedDebugAndroidTest` | 4/4 |
| `:ui:connectedDebugAndroidTest` | 8/8 |

The UI suite renders the real screens, checks the Home plural path, Welcome,
Agents and the endpoint editor, tab back/state restoration with 40 seeded
memories, persisted Welcome language, and that an old retried command does not
expire its confirmation immediately.

## Startup baseline

Measured with `am start -W` on the debug build after reinstall:

| Run | TotalTime |
|---|---|
| first cold start | 3.46 s |
| second cold start | 2.34 s |
| review reruns | 2.57–2.74 s |

This is a **debug** build on an emulator with JIT and no baseline profile. The
release measurement is below. No Room query or provider call runs on the main
thread: archive, chat, reminders, provider/endpoint secret writes and MCP run
on `Dispatchers.IO`. The only main-thread configuration reads are small
`SharedPreferences` lookups; provider-key, endpoint-secret and MCP-token masks
are decrypted in `LaunchedEffect`/IO, not during composition.

## Release build

`assembleRelease` with a keystore supplied through `OPENPIN_KEYSTORE`,
`OPENPIN_KEYSTORE_PASSWORD`, `OPENPIN_KEY_ALIAS` and `OPENPIN_KEY_PASSWORD`
produces a signed `app-release.apk` (12.8 MB). The release manifest contains
only `com.openpin.ui.MainActivity` plus the service/receiver components; no
debug preview activity is present. The version is `0.3.0` (versionCode 3 in
this pre-CI verification build; the shared release scheme in
[releases](../handbook/releases.md) now derives versionCode 300 for `0.3.0`).

| Release run | TotalTime |
|---|---|
| first cold start | 1.43 s |
| second cold start | 1.02 s |

The deep link `openpin://recording/...` opens `MainActivity` with the saved
theme, and the release logcat has no fatal exception.

## Localization

| Resource set | English | Russian | Gap |
|---|---|---|---|
| `ui` | 576 | 576 | 0 |
| `ble` | 39 | 39 | 0 |
| `service` | 17 | 17 | 0 |

- English is `values/`; Russian is `values-ru/`; a fresh install applies `en`
  explicitly even on a Russian system.
- `AppCompatDelegate.setApplicationLocales` recreates the activity without a
  process restart. The Welcome switch persists `AppPrefs.language` before the
  recreate.
- Dates are locale-aware; the unit test asserts `10 дек., 03:40` for Russian.
- Plurals use Android quantity strings: recordings, tasks, open tasks, promises,
  memories.
- RU screenshots: Home, Settings, Agents, dark Home and dark Agents in
  `docs/screenshots-v3/`.
- Long chip rows use horizontal scrolling; the app was checked at 320–420 dp.

## Accessibility

- Minimum touch target is 44 dp for chips, secondary/text buttons, icon buttons,
  copy actions, row toggles, collapsible rows and task checkboxes.
- Bottom bars and full-screen roots consume the navigation-bar inset; the tab
  labels are no longer drawn under 3-button navigation.
- Inactive tabs use the muted token directly (4.97 light / 8.41 dark), not an
  alpha blend; both pass AA.
- Icon-only controls expose content descriptions: Back, Close, Copy, More
  actions, Send, Clear chat.
- Switches expose the row/endpoint/AI-access name; task boxes use the checkbox
  role and state.
- Font scale 1.3 smoke test: Welcome renders without clipping or crash; the app
  uses `sp` and flexible rows.
- Contrast (WCAG 2.1): light ink/paper 16.94, muted/paper 4.97, red/paper 4.66,
  blue/paper 5.96, white/red 5.09; dark ink/paper 17.32, muted/paper 8.41,
  red/paper 6.15, ink/red 6.02. No app text pair is below AA.
- Reduced motion: `ValueAnimator.areAnimatorsEnabled()` and the system scale
  stop the waveform and skeleton animation.

## Security and privacy

- Recording starts only from the pin; the app has no microphone permission or
  capture path of its own. The merged manifest declares Bluetooth scan/connect,
  legacy Bluetooth/location with `maxSdkVersion=30`, and the connected-device
  foreground-service permission; an instrumented test asserts the set.
- Provider key and MCP token are Keystore-backed and shown only masked. No
  `Log.*` call exists in the app modules; a logcat scan after launch shows no
  token or key.
- The MCP server is local-Wi-Fi only, bearer-authenticated, read-only, audited
  with no arguments/transcripts, and stops when Wi-Fi is lost.
- Token rotation invalidates old clients; the setup snippet is copied to the
  clipboard, never displayed.
- `allowBackup=false`; cloud backup and device transfer exclude the app root.
- HTTP provider URLs are allowed for local gateways, with a visible warning
  that HTTP is unencrypted.
- DB v2 → v3 migration is additive and covered by an instrumented test; delete
  cascades audio, transcript, card, tasks, memories, FTS, commands and audit.

## Screenshots

`docs/screenshots-v3/` contains 16 current captures:

- Welcome, Home, Recordings, Memory, Assistant, Pin, Settings, Agents and
  endpoint editor in English light.
- Home and Settings in Russian light.
- Settings, Home and Agents in Russian dark.
- Home and Agents in English dark.

No fake recordings, metrics or participants appear; empty states are real.

## MCP interoperability

The manual MCP-09 check used the official
`@modelcontextprotocol/sdk` 1.32.2 Streamable HTTP client against the shipped
`McpHttpServer` and `McpServerCore` (the same code the Android service hosts):

- `initialize` returned `open-pin` 0.3.0.
- `tools/list` returned all seven read-only tools.
- `tools/call get_recording` returned the expected card, decisions, tasks,
  saved memory and transcript envelope.
- The Android service wrapper was verified separately over adb for
  `initialize`, `tools/list`, `tools/call`, health and 401 auth.

A routed host-to-emulator on-device client pass is still pending because the
emulator's Wi-Fi address sits behind the emulator NAT; the server core and the
service wrapper are each verified, but not through one routed socket.

## Acceptance checklist

| Plan item | State |
|---|---|
| Compose launches from `MainActivity`; no legacy XML route | ✅ Compose `MainActivity`; legacy fragments unreachable |
| Welcome, Home, Recordings, detail, Memory, Assistant, Pin, Settings, Agents, pairing, sync | ✅ |
| Smart analysis, tasks, memory, reminders, day recap, chat with degradation | ✅ stub-tested; real provider run pending |
| MCP local-only, authenticated, read-only, audited, real client | ✅ server core + official MCP SDK client; Android wrapper via adb |
| English default, Russian complete and switchable | ✅ |
| Light/dark contrast, TalkBack labels, 44 dp targets | ✅ code + emulator pass |
| Existing and new tests green | ✅ 264 JVM, 39 instrumented |
| DB v2 → v3 migration and delete cascade | ✅ instrumented |
| `assembleDebug`, `test`, `lintDebug` on JDK 17 | ✅ |
| README, setup, MCP guide, screenshots, DESIGN.md | ✅ |
| Final acceptance on emulator + hardware bench checklist | ✅ emulator; hardware remaining |

## Hardware pending

The following still need a physical pin and are not claimed as verified in this
document:

- BLE radio range, MTU/2M behavior and bonding on real phones;
- microphone capture, LED privacy indication and button feel;
- battery runtime and charging;
- offline ring sync over a real link;
- TTS playback on the MAX98357A speaker;
- the bench checklist in [handbook/bench-test.md](../handbook/bench-test.md).

## Known follow-ups

From the M2/M3 reviews, still open for a later hardening pass:

- per-IP limiter for 404/405/slow-header paths;
- Wi-Fi handoff generation/race in the MCP controller;
- per-session audit client identity;
- controller/service/token-rotation instrumentation tests;
- Android 15 `dataSync` timeout and notification-permission flow;
- FTS ranking beyond the documented 1,000-match cap.
