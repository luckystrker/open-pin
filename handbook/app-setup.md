# App setup

The Android app is the hub: it is the Bluetooth central, it owns the archive, it
makes every provider call, it runs reminders and it hosts the local MCP server.
The pin has no network of its own. The app opens in **English**; a complete
Russian locale is switchable in Settings or on the first-run screen.

## 1. Build the app

For a quick test, install the **-preview.apk** from [GitHub releases](https://github.com/luckystrker/open-pin/releases). The current build appears as **open-pin 0.6 Preview**. Its signing key is temporary. Each version has a separate app ID so you can keep earlier previews installed. Data, pairing and downloaded models stay with each installation. Uninstalling an app erases its private archive. Keep valuable recordings in a build signed with a persistent key.

Requirements: JDK 17, the Gradle wrapper in `app-v2/`, and an Android SDK with
platform 34 and build-tools 34.0.0.

```bash
cd app-v2
./gradlew test assembleDebug
```

The debug package lands in
`app-v2/app/build/outputs/apk/debug/app-debug.apk`. A signed release build reads
the keystore from environment variables (omit them and Gradle produces an
unsigned release APK):

```bash
export OPENPIN_KEYSTORE=/path/to/release.jks
export OPENPIN_KEYSTORE_PASSWORD=...
export OPENPIN_KEY_ALIAS=openpin
export OPENPIN_KEY_PASSWORD=...
./gradlew assembleRelease
```

The app version comes from the repository root `VERSION` file; the release
workflow builds the same value into the firmware. Prebuilt APKs are attached to
[GitHub releases](https://github.com/luckystrker/open-pin/releases), and the
tag/release process is documented in [releases and CI/CD](releases.md).

The JVM suite covers the
protocol, MCP core, smart parser, archive, chat context, reminders, gateway
safety and formatting. The Android suite covers the Room migration and cascade,
MCP data source, reminder scheduling and the Compose screens:

```bash
./gradlew :archive:connectedDebugAndroidTest \
          :ble:connectedDebugAndroidTest \
          :app:connectedDebugAndroidTest \
          :ui:connectedDebugAndroidTest
```

If your default `java` is older than 17, point Gradle at a JDK 17:

```bash
./gradlew -Dorg.gradle.java.home=/path/to/jdk-17 assembleDebug
```

## 2. First run and pairing

1. Install the package on a phone with Android 10 or newer and Bluetooth 5.
2. The Welcome screen explains the three-step product: press the pin, the
   phone writes it down, ask any time. Choose **Connect your pin** or skip.
3. Hold the button for five seconds and release when the LED blinks.
   Select the pin within 60 seconds. Holding for ten seconds resets credentials.
4. Pair with the system prompt. The phone provisions the 32-byte token
   automatically on a new pin and waits for authenticated status. When
   reconnecting, select the saved pin. For BAD_TOKEN use the original phone
   or follow the reset notes in the [build guide](build-guide.md).
5. The link runs in a foreground service, so capture is not interrupted when
   the app goes to the background.

Pairing uses "just works" bonding: the pin has no display and no keyboard, so
there is no number to compare. See the
[threat model](privacy-and-threat-model.md).

## 3. Configure the provider

Open **Pin → Settings → Speech recognition**. For [local GigaAM v4](local-stt.md), choose **On phone** and download the 252 MB model. New installations start in phone mode and save audio without transcription until you download the model. An existing cloud speech setup is preserved on upgrade. Switching from phone to cloud requires confirmation.

Cloud speech and other AI features use an OpenAI-compatible endpoint with
the common `/chat/completions`, `/audio/transcriptions` and `/audio/speech`
shapes.

| Field | Meaning |
|---|---|
| Base URL | e.g. `https://api.openai.com/v1` or your own gateway |
| API key | Keystore-backed, shown only masked; changing the URL requires entering a key |
| Chat model | cards, tasks, memory, recap and archive chat |
| Speech model | transcription, default `whisper-1` |
| Speech recognition | **streaming** (live captions) or **after recording** (batch) |
| TTS model / voice | speech synthesis used for pin playback |

Use the matching source build for 0.6.0 prototypes. The handshake was introduced in 0.4.0. Cloud transcription defaults to batch. Cloud streaming requires a compatible
custom WebSocket endpoint at /audio/transcriptions/stream. A standard REST
endpoint alone does not provide live captions. In cloud speech mode with credentials configured,
recordings are sent for transcription even when auto-analysis is disabled.
Select HTTPS. Plain HTTP transmits credentials and data without encryption.

The provider is optional. Without one, capture, transcript storage, playback
and the local archive still work. Home hides cloud actions until setup.
Expand **AI provider** in Settings to add credentials when using phone speech.

After the first save the app asks once whether transcripts may be sent to the
provider for structured analysis. Auto-analysis stays off until the consent is
granted and its own toggle is on. Manual cloud analysis requires a transcript and a configured provider.

## 4. Screens

The bottom bar has four tabs. Details, Assistant, Settings, Agents and sync are
drill-ins, so the bar is hidden there.

| Screen | Contents |
|---|---|
| **Home** | On-air hero and live transcript sheet, today's rows, day recap, memory summary, ask row, offline/provider banners |
| **Recordings** | Highlighted full-text search results, day groups, titles, summaries and processing status |
| **Recording detail** | Card, key points, decisions, open questions, tasks, memories, collapsible transcript, player, share, re-analyze, transcribe, delete |
| **Memory** | Suggested / saved / archived, kind filters, add sheet, detail with source link, reminder sheet, save/dismiss/restore/delete |
| **Assistant** | Persisted multi-turn chat, grounded answers with citation chips, clear, provider-missing state |
| **Pin** | Device state, battery, firmware, MTU, pairing, automatic pairing key and local key removal, AI access, recent clients, Settings and Agents links |
| **Settings** | Speech recognition, phone storage, provider form, consent and auto-analysis, language, theme, privacy, about |
| **Agents & commands** | Endpoint list, dry-run, command history, detail with audit and retry |
| **Pairing / Sync** | Scan and connect; offline session list, progress, resume, corrupt state |
| **Welcome** | Three steps, language switch, privacy line, connect or returning-user skip |

A short press on the pin is a **dictation**: the transcript is archived and can
be analysed into a card, tasks and suggested memory. A long press is a
**command**: it is routed to one of the configured endpoints under its
confirmation policy. The app never records on its own and never opens the
microphone.

### Find, listen and export

Search **Recordings** with one or more words. Each result shows a short matching passage. Open it to see the first matching block in the transcript. A hit from a task, summary or note may have no corresponding spoken phrase.

In a new **On phone** transcript, tap a timestamp or a phrase to play. The player stays at the top as you scroll. Long-press a phrase to select it. Earlier transcripts and cloud results without timing remain readable and searchable.

Use the recording menu **⋮** to save a WAV or a UTF-8 TXT file with the system document picker. Choose a local folder if you want to keep the export on your phone. The destination can be a cloud drive. Copies are independent of the app archive.

**Settings → Phone storage** shows audio files, temporary transfer files, model files and the size of the transcript text. Text size excludes database pages, search indexes and derived data. To keep a transcript while freeing space, open **⋮ → Delete audio only** and check the size before confirming. This permanently deletes the WAV. The full **Delete recording** action removes the entire entry.

## 5. AI access (MCP)

Open **Pin → Advanced → AI access**. Enable it on local Wi-Fi, then use
**Copy setup** to copy a ready `mcpServers` JSON block with the live token, or
**Reset token** to invalidate every old client. The full guide, tool list and
security limits are in [mcp.md](mcp.md).

## 6. Reminders and archive chat

A saved memory can carry a local reminder. The app uses an inexact alarm, so it
does not request `SCHEDULE_EXACT_ALARM`; Doze can delay delivery by a few
minutes. Reminders are restored after boot, timezone changes and process start.
Tap the notification to open the memory.

Assistant questions retrieve local FTS rows first; only the question, the
cited rows and a short chat history reach your provider. Chat rows are excluded
from retrieval so the model cannot answer from an earlier conversation without
a recording. Every message is stored on the phone until you clear the chat.

## 7. Language and theme

English is the default on a fresh install. Switch to Russian in **Settings →
Language** or on the Welcome screen; the activity recreates without a process
restart and the AI prompt language follows. Existing cards keep the language
they were created in; re-analysis uses the current one.

Theme choices are **System**, **Light** and **Dark**. The B · On air world uses
broadcast red only for the live signal, black lower-thirds and square controls.

## 8. Agent gateway

A command-mode capture goes through a strict router: the model sees only the
endpoint ids, names and types, never a URL or a secret. The router returns
strict JSON; an invented endpoint or unreadable answer is treated as a note.

- **Webhook** — a templated JSON POST with an optional JSONPath result.
- **Agent** — `POST {base_url}/chat/completions` with the provider key.

Safety rules: per-endpoint confirmation (none, in-app, on the pin), a blocking
countdown for app-policy commands, global dry-run, one dispatch at a time, no
automatic retries, masked credentials in the audit table and cancellation on a
link drop. Endpoint secrets are write-only and kept when the field is left
blank.

## 9. Offline sessions

Press **Offline sync** on Pin to page through what the pin stored. Pick one and
download. The app resumes from the last offset, verifies the per-frame and
whole-session checksums, saves a WAV **before** asking the pin to delete its
copy, then transcribes it using the selected local model or cloud provider if ready. Three consecutive
failures mark the session corrupt. Use **Retry from the beginning** to discard only the partial transfer on the phone and fetch the original again. An ordinary disconnect keeps the saved offset.

The top panel counts pending pin recordings and saved offline recordings. Open an audio-only row on the phone to listen or retry recognition. The list includes pending items and the five most recent completed transcripts.

Deleting a recording removes the WAV, transcript, card, tasks, memories, FTS
rows, notes, commands and audit rows together.

## 10. Privacy

Recording starts only from the pin; the LED is solid for the whole capture.
The archive is stored in app-private storage. The app and provider tokens use Keystore-backed storage. The WAV and database rely on the app sandbox. There is no vendor cloud in the loop: the
provider is the one you configure, and MCP is local, read-only and Wi-Fi-only.

## 11. Troubleshooting

| Symptom | Next step |
|---|---|
| No pin in the scan | Hold the button until the LED blinks; check Bluetooth permission and that the pin is not already connected to another phone |
| Pairing fails | Move closer, retry the pairing window; forget the bond on the phone if it is stale |
| Live transcript empty | Streaming needs a streaming-capable STT endpoint; switch to batch and transcribe from the recording |
| Analyze does nothing | Configure the provider and grant the one-time consent; the error is shown as a snackbar |
| AI access will not start | Enable Wi-Fi; the MCP server refuses cellular and stops when Wi-Fi is lost |
| Old MCP client stopped | The token was rotated; copy the new setup from Pin |
| Reminder is late | Inexact alarms are intentionally used; battery savers can delay delivery |

## 12. Screenshots

The screenshot galleries from earlier versions predate this interface update.
The 0.4.0 screens still require device verification.
