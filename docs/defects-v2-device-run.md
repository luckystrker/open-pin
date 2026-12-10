# open-pin v2 — first run of the Android app on a device (internal)

Date: 2026-12-07. Not for publication; `docs/` stays untracked.

## Fix verification — 2026-12-07

The original first-run report below is preserved as historical evidence. The
existing working-tree changes were continued without resetting Git or clearing
application data.

* **D-02:** Android-compatible FTS4 with `unicode61`, `matchinfo` ranking and
  Unicode-normalized, parameterized search. Platform tests cover creation,
  ranking, limits, escaped queries, deletion and reopening without data loss.
* **D-04:** The GATT client receives the hub's PCM sink. Control envelopes own
  capture boundaries; a serial consumer preserves start/chunk/end order even
  with a slow provider. Completed transcripts and their FTS entries are written
  in one Room transaction. The real HTTP path now declares `INTERNET` and sends
  the WAV as multipart data with its actual boundary, not as JSON.
* **D-03:** Endpoint, command, dry-run and offline-sync flows feed the panels.
  Capture state and per-session counters come from the link snapshot, including
  reconnects and repeated captures. UI sampling avoids redrawing on every audio
  frame, and foreground notifications update only when their contents change.
* The device run also exposed an Android ICU regex incompatibility in gateway
  placeholder parsing. Closing braces are now escaped, with platform regression
  coverage for templating and Room-backed, zero-network dry-run dispatch.
* Android Lint's notification/location permission errors were fixed. Notification
  permission is optional and does not block Bluetooth capture when denied.

| Verification | Result |
|---|---|
| Protocol JVM tests | 196 passed |
| Panel JVM tests | 10 passed in debug and 10 in release |
| Android archive tests, API 34 | 6 passed |
| Android HTTP/STT and gateway tests, API 34 | 4 passed |
| Firmware host checks | 831 passed |
| Firmware/Android loopback harness | 40 passed |
| Debug and unsigned release APK | Built successfully |
| Android Lint debug | 0 errors, 5 warnings |
| Release isolation | No scripted GATT or STT transport in release DEX |
| Emulator UI checks | 38 passed; no fatal exceptions or FTS5 errors |
| Screenshots | All 9 requested states plus final transcript; 10 native 1080×2400 PNGs |

Final screenshots are in `handbook/screenshots/`, linked from
`handbook/app-setup.md`. Assertions and matching accessibility hierarchies are
in `docs/evidence/android-v2/ui-checks.json` and the adjacent XML files. The run
covers increasing counters, live/final transcription, the current capture's
archive entry, empty searches, dry-run toggling, confirm/cancel, offline transfer
progress/completion, a degraded link, and archive survival after process restart.

Debug APK SHA-256:
`d04de643ec33098ad99350e4070a236c291ca1b36bdebc2e026b8413e83ae42e`.
Unsigned release APK SHA-256:
`86dc7d64e1122db61f88d906ee9e1459cfd978f4867e20d0755c13715de6f7f1`.

No physical pin or real cloud speech provider was used. HTTP upload was verified
against a local test server. The emulator uses `swiftshader_indirect` software
rendering, without host GPU work. Tooling, caches and output remain on C:; the
existing Git Bash installation was the user-authorized exception.

## How the app was run

* Android emulator 34.1.19.0, AVD `openpin`, system image
  `system-images/android-34/google_apis/x86_64` (API 34), WHPX, software
  rendering only (`-gpu swiftshader_indirect`, `-no-window`, `-no-audio`).
* Debug APK `app-v2/app/build/outputs/apk/debug/app-debug.apk`, installed with
  `adb install -r`, runtime permissions granted with `adb shell pm grant`.
* Driven with `adb shell input tap` / `input text` / `input swipe`, observed
  with `adb shell uiautomator dump`, captured with `adb exec-out screencap -p`.
* No physical pin was connected. A scripted pin (`DemoGattTransport`) spoke the
  real wire format so the app's own link state machine produced the UI state.

## Result

The app installs, starts and renders. The scan/pair, device-status, capture and
link-quality panels work end to end. Five of the nine screenshot states cannot
be produced, because of three defects in the app itself. All three were found by
running the app; none of them is caused by the screenshot harness.

## D-02 (blocking) — the archive database cannot be created on Android

`app-v2/archive/src/main/kotlin/com/openpin/archive/OpenPinDatabase.kt:55`
creates the full-text index with `ArchiveSql.CREATE_FTS`, which is an **FTS5**
virtual table. The SQLite build that ships with Android has FTS3/FTS4 but not
FTS5, so the Room `onCreate` callback throws on every device:

```
android.database.sqlite.SQLiteException: no such module: fts5 (code 1 SQLITE_ERROR)
    at com.openpin.archive.OpenPinDatabase$Companion$build$1.onCreate(OpenPinDatabase.kt:55)
    at androidx.room.RoomOpenHelper.onCreate(RoomOpenHelper.kt:79)
```

Consequences:

* Archive search returns nothing. `MainViewModel.searchArchive` opens the
  database inside `runCatching`, so the exception is swallowed and the panel
  stays empty (`E SQLiteLog: no such module: fts5` in logcat, no crash).
* Any *write* path is not swallowed and kills the process. Seeding the index
  crashed the app:
  `at com.openpin.archive.ArchiveIndex.insert(ArchiveIndex.kt:17)`.
* The gateway command store (`RoomGatewayStore`) and the offline-sync store
  (`RoomSyncStore`) use the same database, so the agent gateway and the offline
  sync path cannot run at all.

The unit tests pass because they execute the same SQL against a JVM SQLite that
does have FTS5. The defect is invisible to CI.

Fix direction (product decision, not taken here): either bundle a SQLite with
FTS5, or drop to FTS4/`matchinfo`, or fall back to a `LIKE` index. All three
change the search semantics and need new tests in `:protocol` and `:archive`.

## D-03 — several UI panels are never fed

`MainViewModel` declares `endpoints`, `commandLine`, `syncLine`, `dryRun`,
`chunks` and `bytes` state flows, and `activity_main.xml` binds them to
`text_endpoints`, `text_command`, `text_sync` and `text_capture_detail`, but
nothing ever writes to them:

* `_endpoints`, `_commandLine`, `_syncLine` are only declared
  (`MainViewModel.kt:64-72`); the hub's `commands`, `syncSessions` and
  `syncProgress` flows are never collected.
* `_chunks` / `_bytes` are reset on `audio_start` and only set from the
  `audio_end` envelope, so a live capture always reads `0 chunks - 0 bytes`.

Observed on the device: the agent-gateway panel shows only the dry-run
checkbox, the offline-sync panel shows only its button, and the capture detail
line shows `Session demo-session 0 chunks - 0 bytes` while recording.

## D-04 (blocking for live transcript) — audio never reaches speech-to-text

`PinGattClient` builds its uplink with the default sink
(`PinGattClient.kt:62`: `val audio = AudioUplink()`), and
`PinLinkManager.pcmSink` (`PinLinkManager.kt:55,71`) is assigned but never
attached to `client.audio`. The pin's audio therefore goes to `PcmSink.Noop`,
`HubServices.pcmSink` is never called, and the speech-to-text adapter never
opens a stream: no partials, no final transcript, no archive rows.

Observed on the device: a live capture with 143 Hz of audio frames and both
transcript fields empty for the whole session.

Fix direction: give `PinGattClient` the sink (constructor parameter or a
settable property) and attach `PinLinkManager.pcmSink` to it in `init`.

## What the screenshot stage needs

1. D-02 fixed, otherwise archive search, agent gateway and offline sync cannot
   be shown at all.
2. D-04 fixed, otherwise the live transcript cannot be shown.
3. D-03 decided: either wire the panels or accept screenshots that show empty
   panels.

The scripted-pin mechanism itself works and is preserved here:

* `docs/demo-mechanism/tracked-changes.patch` — the tracked-file diff
  (`HubServices.kt`, `PinLinkManager.kt`, `PinScanner.kt`, `MainActivity.kt`).
* `docs/demo-mechanism/DemoGattTransport.kt`, `DemoSttTransport.kt` — the two
  new files.
* `docs/screenshots-app-draft/` — the four states that do render today, taken
  from the build with the mechanism applied. They are drafts, not published
  screenshots.

The mechanism is debug-only: it is enabled by `am start ... --es demo all`, it
is refused unless the app is debuggable, and with no extra every code path is
the production one. One caveat for the next run: `OpenPinApp.onCreate` already
calls `PinLinkManager.init`, so the activity has to `PinLinkManager.release()`
before it sets the scenario, otherwise the real transport is already built.
