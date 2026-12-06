# App setup

The Android app is the hub: it is the Bluetooth central, it owns the archive,
it makes every cloud call and it runs the agent gateway. The pin has no
network of its own.

## 1. Build the app

Requirements: JDK 17, the Gradle wrapper that ships with the repository, and
an Android SDK with platform 34 and build-tools 34.0.0.

```
cd app-v2
./gradlew assembleDebug
./gradlew :protocol:test
```

The debug package lands in
`app-v2/app/build/outputs/apk/debug/app-debug.apk`. The unit tests run on a
plain JVM; there are 169 of them and they need no device.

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
3. In the app, press **Scan**, pick the pin, and press **Connect**. The
   pairing is "just works": the pin has no display and no keyboard, so there
   is no number to compare and no protection against a man in the middle
   during pairing. See [the threat model](privacy-and-threat-model.md).
4. Press **Provision app token**. The app generates a 32-byte token, stores it
   encrypted with an Android Keystore key, writes it to the pin over the
   encrypted link and re-authenticates. The token is never shown and never
   leaves the phone in clear text.

The link runs in a foreground service, so a capture is not interrupted when
the app goes to the background.

## 3. What the screens show

| Panel | Contents |
|---|---|
| Scan and pair | Discovered pins filtered by the service UUID, signal strength, bond state |
| Device status | State, battery voltage and percentage, offline buffer occupancy, flags, firmware version, uptime |
| Capture | Recording indicator, session id, chunk and byte counters |
| Link quality | Negotiated MTU, PHY, notify rate, dropped frames and gap events |
| Transcript | Live partial text while you speak, then the final transcript |
| Archive | Search box that queries the full-text index over transcripts, notes and summaries |
| Agent gateway | Dry-run switch, configured endpoints and the last command |
| Offline sync | The sessions stored on the pin, and the progress of the one being fetched |

## 4. Cloud configuration

The app talks to a chat, transcription and speech endpoint that follows the
common `/v1/chat/completions`, `/v1/audio/transcriptions` and
`/v1/audio/speech` request shape. The base URL, the API key, the model names
and the transcription mode are held by `CloudConfigStore` in
`app-v2/ble/src/main/kotlin/com/openpin/ble/CloudConfigStore.kt`: the key is
encrypted with an Android Keystore key and is only ever resolved at call time.

**There is no settings screen for this yet.** The store and the client exist
and are exercised by the test suite and the loopback harness, but the values
have to be written through code until the screen lands. That is the largest
remaining gap between "the app builds" and "the app is usable".

The transcription mode is an explicit capability flag, never a guess: a
provider either declares streaming or it does not. When a streaming session
cannot be opened the adapter falls back to a single batch upload and tells the
UI, so "live" versus "after recording" is always visible.

## 5. Agent gateway

The gateway routes a voice command to an endpoint you configure. Two endpoint
types exist: a templated JSON webhook with an optional result path, and a
chat-completions agent. The safety rules are:

- the endpoint must exist and be enabled; the router can never invent a URL;
- the confirmation policy is per endpoint - none, in-app, or on the pin - and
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

**The endpoint list is not editable from the UI yet**; the model, the store
and every rule above are implemented and tested.

## 6. Offline sessions

Press **List offline sessions** to page through what the pin has stored, then
pick one. The app resumes from the last offset it received, verifies the
per-frame and whole-session checksums, acknowledges, and only then asks the
pin to delete the session. If three consecutive attempts fail, the session is
marked corrupt and the app says so.
