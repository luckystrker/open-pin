# App setup

The Android app is the hub: it is the Bluetooth central, it owns the archive,
it makes every cloud call and it runs the agent gateway. The pin has no
network of its own. The UI is Russian-first.

## 1. Build the app

Requirements: JDK 17, the Gradle wrapper that ships with the repository, and
an Android SDK with platform 34 and build-tools 34.0.0.

```
cd app-v2
./gradlew assembleDebug
./gradlew test
```

The debug package lands in
`app-v2/app/build/outputs/apk/debug/app-debug.apk`. The JVM suite needs no
device: 230 tests cover the protocol, crypto-adjacent token rules, gateway
safety rules, endpoint persistence, the intent router, archive Q&A, ADPCM and
the screen formatters. The platform suite runs on an emulator or phone:

```
./gradlew :archive:connectedDebugAndroidTest :ble:connectedDebugAndroidTest
```

If your default `java` is older than 17, point Gradle at a JDK 17:

```
./gradlew -Dorg.gradle.java.home=/path/to/jdk-17 assembleDebug
```

## 2. Install and pair

1. Install the package on a phone with Android 10 or newer and Bluetooth 5.
   The 2M PHY and a 247-byte MTU are what make live audio possible; a phone
   without them still works, but the pin records to flash instead of
   streaming.
2. **Hold the pin's button** until the LED blinks. That opens the pairing
   window, which lasts 60 seconds. A bond created while the window is closed
   is discarded and the connection is dropped, so the app will tell you to
   hold the button and try again.
3. In the app, press **Сканировать**, pick the pin, and press **Подключить**.
   The pairing is "just works": the pin has no display and no keyboard, so
   there is no number to compare and no protection against a man in the
   middle during pairing. See
   [the threat model](privacy-and-threat-model.md).
4. Open **Настройки → Токен приложения → Выдать токен**. The app generates a
   32-byte token, stores it encrypted with an Android Keystore key, writes it
   to the pin over the encrypted link and re-authenticates. The token is never
   shown and never leaves the phone in clear text.

The link runs in a foreground service, so a capture is not interrupted when
the app goes to the background.

## 3. Configure the provider

Open **Настройки**. The app talks to an OpenAI-compatible endpoint with the
common `/chat/completions`, `/audio/transcriptions` and `/audio/speech` request
shape.

| Field | Meaning |
|---|---|
| Base URL | e.g. `https://api.openai.com/v1` or your own gateway |
| Token | API key; stored with an Android Keystore key, shown only masked |
| Model | chat model used for routing, answers and summaries |
| TTS model / voice | speech synthesis used for pin playback |
| Speech model | transcription model, default `whisper-1` |
| Speech recognition | **streaming** (live partials) or **after recording** (batch) |

The capability flag is explicit, never guessed. If a streaming session cannot
be opened, the adapter falls back to one batch upload and tells the UI. A
missing key fails closed: the gateway never sends an unauthenticated request.

## 4. What the screens show

| Tab | Contents |
|---|---|
| **Пин** | Connection state, battery, firmware, offline-buffer occupancy, link quality, scan results, offline sessions |
| **Запись** | Recording indicator and timer, capture mode, live partial transcript, final transcript |
| **Архив** | FTS4 search and Q&A with cited sessions, session cards, detail with playback, summary, manual transcription and deletion |
| **Команды** | Dry-run switch, endpoint list with add/edit/enable/delete, command history with retry and audit |
| **Настройки** | Cloud provider, app token, security notes |

A short press on the pin is a **dictation**: the transcript is archived. A long
press is a **command**: the transcript is routed to one of the configured
endpoints after the confirmation policy. The app never records on its own.

## 5. Agent gateway

A command-mode capture goes through a strict router: the model sees only the
endpoint ids, names and types, never a URL or a secret. The router returns
strict JSON; an invented endpoint or unreadable answer is treated as a note, so
it can never dispatch by accident.

Two endpoint types exist:

- **Webhook** — a templated JSON POST. The default template sends the
  utterance, intent, arguments, session id and transcript. A JSONPath can
  extract the result text.
- **Agent** — `POST {base_url}/chat/completions` with an optional system
  prompt. The cloud API key is used unless an endpoint-specific secret is set.

Safety rules:

- the endpoint must exist and be enabled; the router can never invent a URL;
- the confirmation policy is per endpoint — none, in-app, or on the pin — and
  any endpoint that does not state one defaults to the on-device policy;
- a global dry-run logs the intended request with the credentials masked and
  makes zero network calls;
- at most one dispatch every five seconds per endpoint, a queue depth of one
  and one command at a time;
- no automatic retries: a failed command is only re-run when you ask;
- arguments are sanitised to strings, numbers and booleans with size caps, and
  the transcript is truncated to 2000 characters;
- every submission, decision and dispatch is written to an audit table with
  the credentials masked;
- a link drop during a confirmation cancels it, and it is never dispatched
  automatically when the link comes back.

The endpoint list is editable from **Команды → Добавить**. Auth secrets are
write-only; the editor shows a mask and keeps the existing secret when the
field is left empty.

## 6. Offline sessions

Press **Проверить офлайн-сессии** on the pin tab to page through what the pin
has stored. Pick one and press **Скачать**. The app resumes from the last
offset it received, verifies the per-frame and whole-session checksums,
acknowledges, and only then asks the pin to delete the session. If three
consecutive attempts fail, the session is marked corrupt and the app says so.

The ADPCM payload is decoded to a 16 kHz mono WAV and stored in app-private
storage **before** the delete request goes out. If a provider is configured,
the app transcribes it immediately; otherwise the recording is still in the
archive with a **Распознать** action. Live captures are saved the same way,
so a speech-provider outage does not lose the audio.

Deleting an archive entry removes the WAV, transcript, FTS rows, notes,
commands and their audit rows together.

## 7. Emulator screenshots

The screenshot scenarios run the app's actual protocol, speech adapter, Room
archive and UI. Only the pin and speech provider are scripted; the activity is
labelled **Demo**, and no cloud credentials or physical pin are required.
Scripted transports are excluded from the release APK.

On the Windows test host, with the API 34 emulator running:

```
cd app-v2
./gradlew :app:installDebug :ble:installDebugAndroidTest
cd ..
python scripts/capture_app.py --serial emulator-5554
```

The screenshot harness and the accessibility trees are kept in the internal
`docs/evidence/` folder; the published images live in `screenshots/`.

| Device and scan | Connected pin | Live capture |
|---|---|---|
| ![Device and scan](screenshots/01-device.png) | ![Connected pin](screenshots/02-device-connected.png) | ![Live capture](screenshots/03-capture.png) |

| Final transcript | Archive | Q&A with citations |
|---|---|---|
| ![Final transcript](screenshots/04-transcript.png) | ![Archive](screenshots/05-archive.png) | ![Archive Q&A](screenshots/09-answer.png) |

| Offline detail | Commands and endpoints | Settings | Command confirmation |
|---|---|---|---|
| ![Offline detail](screenshots/06-offline.png) | ![Endpoint editor](screenshots/07-commands.png) | ![Settings](screenshots/08-settings.png) | ![Confirmation](screenshots/10-confirmation.png) |
