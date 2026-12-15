<picture>
  <source media="(prefers-color-scheme: dark)" srcset="handbook/brand/v3/open-pin-dark.jpg">
  <img src="handbook/brand/v3/open-pin.jpg" width="100%" alt="open-pin — an open-source voice recorder with one red button and a searchable Android archive">
</picture>

<p align="center">
  <a href="https://github.com/luckystrker/open-pin/releases/tag/v0.6.0"><strong>Get v0.6.0</strong></a> ·
  <a href="#build-the-pin">Build</a> ·
  <a href="handbook/app-setup.md">Android</a> ·
  <a href="handbook/README.md">Русский</a>
</p>

**open-pin** is a pocket voice recorder you can build yourself. Tap the red button to record. Tap again to stop. Without your phone, the pin saves audio until you sync.

The Android app keeps WAV files on your phone. Search transcripts locally and connect your own AI provider for summaries, tasks and questions about past conversations.

## Inside the Android app

<img src="handbook/brand/v3/android.png" width="100%" alt="Android app screenshots showing Memory in light mode, Agents and commands in dark mode, and speech provider settings">

<p align="center">
  <a href="docs/screenshots-v3/04-memory-en.png">Memory</a> ·
  <a href="docs/screenshots-v3/16-agents-en-dark.png">Agents</a> ·
  <a href="docs/screenshots-v3/07-settings-en.png">Settings</a> ·
  <a href="docs/screenshots-v3/README.md">Gallery</a>
</p>

- **Find a moment.** Search the archive, open a highlighted match and tap a phrase to hear it. New GigaAM transcripts include playback cues.
- **Keep the words.** Export a WAV or a plain text transcript. Once you have the text, you can remove the audio to free up space.
- **Keep a promise.** Review suggested tasks and decisions, save the ones that matter and set reminders. Each saved item can link back to the conversation.
- **Run a command.** Hold the button while connected to send a spoken request to your own webhook or agent. Try it in dry-run mode first, then choose which actions need confirmation.

**Where your audio goes.** Recording, sync and playback work without an AI provider. In cloud speech mode the app sends audio to your configured provider even if automatic analysis is off. Choose [on-device speech recognition](handbook/local-stt.md) to keep audio on your phone. Chat and analysis can still send text to your provider. [Provider setup](handbook/app-setup.md#3-configure-the-provider) · [Privacy and storage](handbook/privacy-and-threat-model.md) · [Local MCP access](handbook/mcp.md)

## Build the pin

<img src="handbook/brand/v3/parts.jpg" width="100%" alt="The four printable enclosure parts in v3 — shell with strap loop, lid with speaker grille, red button and internal tray">

The **70 × 43 × 22 mm** body houses a Seeed Studio XIAO ESP32S3, an INMP441 microphone, a speaker and a protected single-cell battery. The loop, button and external antenna extend beyond the body. Both renders use the printable v3 geometry.

**[Download the hardware kit ↓](https://github.com/luckystrker/open-pin/releases/download/v0.6.0/open-pin-hardware-0.6.0.zip)** &nbsp; [STEP assembly](enclosure/v3/assembly.step) · [STL & 3MF](enclosure/v3/) · [Internal layout](enclosure/v3/layout.png) · [Wiring](handbook/wiring-diagram.png)

> [!IMPORTANT]
> **Bench prototype.** The meshes and nominal clearances have been checked in software. Physical fit, power, audio and Bluetooth still need a bench test. Check module dimensions and battery limits before ordering. Version 0.6.0 requires the D7/Q1 recording indicator circuit and matching app and firmware.

### First recording

1. **Check the parts.** Start with the [parts list](handbook/bill-of-materials.md) and [assembly guide](handbook/assembly.md). Test the electronics on the bench before printing. The detailed hardware guides are in Russian.
2. **Flash the board.** Back up existing recordings and disconnect the battery. Use the [release instructions](https://github.com/luckystrker/open-pin/releases/tag/v0.6.0) with `xiao_i2s` for the microphone or `xiao_mock` for synthetic audio.
3. **Install the app.** [Try the Android preview ↓](https://github.com/luckystrker/open-pin/releases/download/v0.6.0/open-pin-app-0.6.0-preview.apk) in a separate app with a temporary signature. For long-term use, [sign a build with your own key](handbook/app-setup.md#1-build-the-app). In the app, choose **Connect your pin**.
4. **Pair and record.** Hold the idle pin’s button for five seconds and release when the light blinks. Select **open-pin** within a minute. Tap to record, check that the red light stays on, then tap again. Open **Recordings** and play back the clip.

<details>
<summary><strong>Button timing, offline limits and reset</strong></summary>

| Gesture | Result |
| --- | --- |
| Tap for less than 1.5 s | Start or stop a recording. The default limit is 60 seconds. |
| Hold for 1.5 to under 5 s | Start a voice command. Speak while the light is steady and tap to finish. |
| Hold for 5 to under 10 s while idle | Open the pairing window for 60 seconds. |
| Hold for 10 s or longer while idle | Reset settings, keys and bonds. **Stored audio remains on the pin.** |

The pin holds roughly ten minutes of audio, less with many short clips. Open **Pin** to sync and check the WAV files before deleting anything. Offline commands are saved as audio and never executed during sync. Flash recordings are unencrypted.

[Full controls](handbook/build-guide.md) · [Bench checklist](handbook/bench-test.md) · [Interface review](handbook/ui-review-0.5.md)

</details>

## Dual microphone prototype · v4

![Two views of the v4 enclosure with twin microphone ports and a rear microSD slot](enclosure/v4/studio.png)

Two microphone ports sit **48 mm apart**. The ESP32S3 Plus aligns the channels, reduces background noise and sends a single 16 kHz voice track. Away from the phone, recordings go to microSD with internal flash available as a fallback. [Export a WAV](scripts/card_to_wav.py) directly from the card.

**[Build the v4 prototype →](enclosure/v4/README.md)** &nbsp; [STEP assembly](enclosure/v4/assembly.step) · [Print files](enclosure/v4/) · [Wiring](handbook/wiring-v4.png) · [Fit checks](enclosure/v4/checks.json)

> **Bench prototype · 0.6.0** &nbsp; The kit includes both boards. Use the Plus board and `xiao_dual_sd` firmware for v4. Physical fit and voice quality still need bench testing.

### Live captions on your phone

**GigaAM v4 · Russian and English** &nbsp; Choose **On phone** in Speech recognition and download the 252 MB model once. The same recognizer handles live captions, synced sessions and archived WAVs. It works with both hardware versions and never falls back to uploading audio. Optional AI services can still receive text.

[Set up local recognition →](handbook/local-stt.md) · [Kotlin implementation](app-v2/speech/) · [Privacy](handbook/privacy-and-threat-model.md)

## Develop

| Component | Start here |
| --- | --- |
| [Android](app-v2/) | Kotlin, Jetpack Compose and Room · [App guide](handbook/app-setup.md) · [Design](DESIGN.md) |
| [Firmware](firmware-v2/README.md) | ESP-IDF 5.3.2, NimBLE and I²S · [BLE protocol](handbook/ble-protocol.md) |
| [Enclosure](enclosure/v3/build.py) | Parametric CadQuery model · [Clearance report](enclosure/v3/checks.json) |
| [Simulator](sim-v2/README.md) | C and Kotlin loopback with simulated flash and a local provider |

<details>
<summary><strong>Run checks without a board or Android SDK</strong></summary>

Use Python 3.12, a host C compiler, JDK 17 and the checked-in Gradle wrapper. Run from the repository root.

```bash
python scripts/version.py --check
python firmware-v2/host_tests/run_host_tests.py
(cd app-v2 && ./gradlew -c ci/settings.gradle.kts :protocol:test :speech:test)
python sim-v2/run_harness.py
python -m pip install numpy-stl pillow
python scripts/check_enclosure.py
python handbook/wiring_diagram.py --out wiring-check.png
```

</details>

<details>
<summary><strong>Regenerate the enclosure and package the firmware</strong></summary>

Install CadQuery 2.8, trimesh, networkx, Pillow and FreeSans. Use Blender 4.5 for the app illustration.

```bash
python enclosure/v3/build.py
python enclosure/v3/layout.py
python enclosure/v4/build.py
blender -b -t 3 -P enclosure/v4/render.py
blender -b -t 3 -P enclosure/v3/render.py
```

With ESP-IDF 5.3.2 active, build and package the microphone target. A matching APK in `dist/` will be included in the hardware kit.

```bash
python firmware-v2/build_all.py xiao_i2s xiao_dual_sd
python firmware-v2/make_release.py --out dist xiao_i2s xiao_dual_sd
python scripts/package_hardware.py --out dist --dist dist
```

</details>

---

<p align="center">
  <a href="https://github.com/luckystrker/open-pin/actions/workflows/ci.yml"><img src="https://github.com/luckystrker/open-pin/actions/workflows/ci.yml/badge.svg" alt="Continuous integration"></a>
  <a href="https://github.com/luckystrker/open-pin/actions/workflows/release.yml"><img src="https://github.com/luckystrker/open-pin/actions/workflows/release.yml/badge.svg" alt="Release build"></a>
  <br>
  <a href="CONTRIBUTING.md">Contribute</a> ·
  <a href="handbook/releases.md">Release process</a> ·
  <a href="LICENSE">MIT license</a>
</p>
