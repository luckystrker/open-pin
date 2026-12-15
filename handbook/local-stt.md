# Live transcription on Android

**Available in the 0.6.0 app.** Open **Pin → Settings → Speech recognition → On phone**, download **GigaAM v4** once (252 MB) and wait for the progress indicator to disappear. A fresh installation uses the phone by default. Upgrades with a configured provider keep cloud transcription until you switch. No API key is required for local speech recognition.

| Action | What happens in phone mode |
|---|---|
| Start a recording from the pin | Tap the live recording on Home to see Russian or English captions. The first caption includes model startup latency |
| Stop the recording | Remaining frames are decoded. The app saves the transcript and WAV |
| Sync a recording from flash or microSD | The phone decodes ADPCM to WAV and runs the same recognizer |
| Open an older recording | Choose **Transcribe on phone** to process its saved WAV |
| Cancel a download or delete the model | Keep existing recordings. New audio can be saved without transcription. The app never switches to a cloud speech provider on failure |

### Phrase playback

Version 0.6 saves approximate phrase times from the streaming model for both live and archived audio. The decoder groups words at pauses, sentence endings and longer phrases. Playback starts up to 480 ms before the first token emission to preserve the beginning of a word. These are listening cues. Emission latency varies with speech, so a cue may include part of the preceding phrase.

Existing text stays intact. A recording that already has an untimed transcript does not acquire timestamps automatically. Recordings without audio keep their text and search results.

Changing the provider API key for chat does not change the speech selection. Cloud mode requires explicit confirmation when leaving phone mode. Only STT runs locally. Summaries, chat, commands, agent calls, TTS and optional automatic analysis can still send **text** to configured services. Check those settings separately before working with private material. The model download contacts Hugging Face without sending provider credentials or audio.

## Try it before assembling the pin

Download the [GigaAM reference WAV](https://cdn.chatwm.opensmodel.sberdevices.ru/GigaAM/example.wav) to your phone. After installing the model, disconnect from the network and choose **Test with a WAV file**. Select the local file. The result shows the transcript, audio length and elapsed time, including model loading on a cold start. Try it twice to compare cold and warm runs. No archive row is created and this action cannot invoke the cloud recognizer. Use a standard 44-byte PCM WAV header, mono 16 kHz, 16-bit, up to 60 seconds. A file test measures throughput. Live caption latency also includes BLE delivery and UI updates.

## Implementation

- [GigaAM](https://github.com/salute-developers/GigaAM) v4 streaming RNN-T, formatted RU/EN output. [INT8 ONNX conversion by Maksim Popkov](https://huggingface.co/ai-babai/gigaam-v4-onnx/tree/b383b237364db47ff2e0682cde51be5396c97b7b/rnnt-streaming-640ms) with [ONNX Runtime](https://onnxruntime.ai/docs/get-started/with-mobile.html) 1.23.2. The app verifies the pinned lengths and SHA-256 digests before loading the four graphs and vocabulary from private storage excluded from backup.
- The [Kotlin engine](../app-v2/speech/src/main/kotlin/com/openpin/speech/) consumes mono 16 kHz PCM in 240-byte BLE payloads. A 320-sample Hann window advances by 160 samples. Each group of 64 log-mel frames runs one step with carried encoder and RNN-T state. The final partial block uses explicit valid lengths. The 640 ms context is a model setting. Actual caption latency also depends on the device.
- One set of weights can serve independent streams. Idle sessions release native weights after a minute. The BLE callback saves the WAV independently of inference. Only final, complete commands are eligible for routing.
- [Licenses and notices](../app-v2/ble/src/main/assets/licenses/) are included in the APK. The reference audio and weights are external downloads.

## Reproduce the speech test

With JDK 17, Python 3 and FFmpeg, run the following from the repository root. The optional integration test downloads about 252 MB and uses the public sample from the GigaAM project. Standard CI runs the smaller routing, integrity and framing tests without model downloads.

```bash
export OPENPIN_SPEECH_FIXTURE="$(mktemp -d)"
python scripts/speech_fixture.py "$OPENPIN_SPEECH_FIXTURE"
cd app-v2
./gradlew -c ci/settings.gradle.kts :speech:test :protocol:test --rerun-tasks --info
```

The test checks live partials, expected Russian words, identical decoding of a saved WAV, and silence immediately after speech. Timing printed by the desktop JVM is specific to that machine.

## Device checks still required

On a vivo X300, download the model, disable mobile data and Wi-Fi, leave Bluetooth on and record a minute. Repeat with the screen locked, after a cold start, and after syncing a recording from the pin. Check for missing words during fast speech, partial text lag, peak memory, battery drain and thermal throttling. Verify that changing the chat provider, removing the model and retrying an old recording never trigger a speech upload in phone mode.
