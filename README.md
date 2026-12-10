<div align="center">
  <img src="handbook/brand/hero.png" alt="open-pin — a wearable AI secretary" width="100%" />
</div>

<div align="center">
  <br/>

  <img src="https://img.shields.io/badge/STATUS-SOFTWARE%20COMPLETE-0F766E?style=for-the-badge" alt="Software complete" />
  <img src="https://img.shields.io/badge/HARDWARE-BENCH%20PENDING-B45309?style=for-the-badge" alt="Hardware bench pending" />
  <img src="https://img.shields.io/badge/TESTS-264%20JVM%20%C2%B7%2039%20ANDROID-15803D?style=for-the-badge" alt="264 JVM tests and 39 Android tests" />
  <img src="https://img.shields.io/badge/LICENSE-MIT-1D4ED8?style=for-the-badge" alt="MIT license" />

  <br/><br/>

  <a href="https://github.com/luckystrker/open-pin/actions/workflows/ci.yml"><img src="https://github.com/luckystrker/open-pin/actions/workflows/ci.yml/badge.svg" alt="CI" /></a>
  <img src="https://img.shields.io/github/last-commit/luckystrker/open-pin?style=flat-square" alt="Last commit" />
  <img src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 10+" />
  <img src="https://img.shields.io/badge/Kotlin-1.9-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 1.9" />
  <img src="https://img.shields.io/badge/Material-3-0F766E?style=flat-square&logo=materialdesign&logoColor=white" alt="Material 3" />
  <img src="https://img.shields.io/badge/ESP32--S3-BLE%205-000000?style=flat-square&logo=espressif&logoColor=white" alt="ESP32-S3 BLE" />
  <img src="https://img.shields.io/badge/Room-FTS4-1D4ED8?style=flat-square" alt="Room and FTS4" />

  <br/><br/>

  <a href="handbook/README.md"><img src="https://img.shields.io/badge/DOCS-HANDBOOK-0F766E?style=for-the-badge" alt="Handbook" /></a>
  <a href="handbook/app-setup.md"><img src="https://img.shields.io/badge/APP-SETUP-115E59?style=for-the-badge" alt="App setup" /></a>
  <a href="handbook/mcp.md"><img src="https://img.shields.io/badge/AI%20ACCESS-MCP-4F46E5?style=for-the-badge" alt="MCP guide" /></a>
  <a href="handbook/bench-test.md"><img src="https://img.shields.io/badge/HARDWARE-BENCH%20CHECKLIST-B45309?style=for-the-badge" alt="Bench checklist" /></a>
  <a href="CONTRIBUTING.md"><img src="https://img.shields.io/badge/PRs-WELCOME-15803D?style=for-the-badge" alt="PRs welcome" /></a>
</div>

<br/>

**open-pin** is an open-source clip-on AI secretary. Press the button, speak, and
the pendant records; your phone transcribes it live, keeps the archive, answers
questions with citations, and routes voice commands to **your own** agents and
automations. No account, no vendor lock-in, no cloud of ours: you bring the
keys, you pick the providers, you own the archive.

> The software stage is complete and tested on an emulator. A physical pin
> (radio, microphone, battery), a real provider run and a routed on-device MCP
> client still need an external pass — those are the honest `pending` items.

---

## ✨ Why open-pin

| Principle | What it means |
|---|---|
| 🎙️ **Button-only capture** | Recording starts on a physical press and a hardware LED stays solid for the whole capture. The firmware refuses to capture if the LED cannot be verified. |
| 🧠 **Your AI, your keys** | Speech-to-text, chat, summaries and TTS use an OpenAI-compatible endpoint you configure in the app. Keys are Keystore-backed and never leave the phone. |
| 📴 **Offline-first** | No phone nearby? The pin records to flash. On reconnect the app resumes from the last offset, verifies per-frame and whole-session CRCs, saves a WAV **before** deleting the pin's copy. |
| 🗂️ **Archive that answers** | Room + FTS4 store every session, note and summary. Ask in natural language and get an answer with the session IDs it came from. |
| ⚡ **Agent gateway** | Voice commands go through a strict allowlist, an LLM router that cannot invent URLs, per-endpoint confirmation, dry-run, rate limits, a full audit log and no automatic retries. |
| 📱 **A real app, not a debug panel** | Four Compose tabs — Home, Recordings, Memory, Pin — with Assistant, Settings, Agents, pairing and sync drill-ins. English is the default; Russian is complete and switchable in-app. Light and dark themes. Live transcript, archive chat with citations, reminders, endpoint editor, countdown confirmation and playback. |
| 🔌 **AI access without a cloud of ours** | A local MCP server runs in a foreground service on your Wi-Fi. Read-only tools expose recordings, tasks, memory, search and day recaps to Claude Code, Codex or any MCP client. Bearer token, rotate action, audit of recent clients, no internet exposure. |

---

## 📸 Screens

<table>
  <tr>
    <td align="center" width="33%">
      <a href="docs/screenshots-v3/02-home-en.png"><img src="docs/screenshots-v3/02-home-en.png" width="240" alt="Home" /></a><br/>
      <sub><b>Home</b> — on air, today, day recap, memory summary</sub>
    </td>
    <td align="center" width="33%">
      <a href="docs/screenshots-v3/03-recordings-en.png"><img src="docs/screenshots-v3/03-recordings-en.png" width="240" alt="Recordings" /></a><br/>
      <sub><b>Recordings</b> — search, day groups, cards, transcript</sub>
    </td>
    <td align="center" width="33%">
      <a href="docs/screenshots-v3/04-memory-en.png"><img src="docs/screenshots-v3/04-memory-en.png" width="240" alt="Memory" /></a><br/>
      <sub><b>Memory</b> — facts, promises, decisions, reminders</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="33%">
      <a href="docs/screenshots-v3/05-assistant-en.png"><img src="docs/screenshots-v3/05-assistant-en.png" width="240" alt="Assistant" /></a><br/>
      <sub><b>Assistant</b> — grounded answers with cited recordings</sub>
    </td>
    <td align="center" width="33%">
      <a href="docs/screenshots-v3/06-pin-en.png"><img src="docs/screenshots-v3/06-pin-en.png" width="240" alt="Pin" /></a><br/>
      <sub><b>Pin</b> — device, battery, AI access, recent clients</sub>
    </td>
    <td align="center" width="33%">
      <a href="docs/screenshots-v3/08-agents-en.png"><img src="docs/screenshots-v3/08-agents-en.png" width="240" alt="Agents" /></a><br/>
      <sub><b>Agents</b> — endpoints, dry-run, command history</sub>
    </td>
  </tr>
</table>

<p align="center">
  <a href="docs/screenshots-v3/01-welcome-en.png"><img src="https://img.shields.io/badge/VIEW-WELCOME-0F766E?style=flat-square" alt="Welcome" /></a>
  <a href="docs/screenshots-v3/07-settings-en.png"><img src="https://img.shields.io/badge/VIEW-SETTINGS-115E59?style=flat-square" alt="Settings" /></a>
  <a href="docs/screenshots-v3/09-endpoint-editor-en.png"><img src="https://img.shields.io/badge/VIEW-ENDPOINT%20EDITOR-1D4ED8?style=flat-square" alt="Endpoint editor" /></a>
  <a href="docs/screenshots-v3/13-home-ru-dark.png"><img src="https://img.shields.io/badge/VIEW-%D0%A2%D0%81%D0%9C%D0%9D%D0%90%D0%AF%20%D0%A0%D0%A3%D0%A1%D0%A1%D0%9A%D0%90%D0%AF-111827?style=flat-square" alt="Dark Russian home" /></a>
</p>

---

## 🧩 How it works

```mermaid
flowchart LR
    subgraph PIN["open-pin pendant · ESP32-S3"]
        direction TB
        MIC["INMP441 mic"]
        BTN["button + privacy LED"]
        FLASH["flash ring<br/>offline ADPCM buffer"]
        AMP["MAX98357A speaker"]
    end

    subgraph PHONE["Android app · the hub"]
        direction TB
        BLE["BLE central<br/>GATT + bonding + token"]
        STT["speech-to-text<br/>streaming or batch"]
        DB["Room archive<br/>FTS4 + WAV files"]
        GW["agent gateway<br/>allowlist · dry-run · audit"]
        TTS["TTS downlink"]
    end

    CLOUD["your OpenAI-compatible<br/>STT · LLM · TTS"]
    AGENTS["your webhooks<br/>and agents"]

    MIC --> BLE
    FLASH --> BLE
    BLE --> STT
    BTN -.->|"button + LED"| BLE
    STT --> DB
    DB --> GW
    GW --> AGENTS
    GW --> TTS
    TTS --> AMP
    STT --> CLOUD
    GW --> CLOUD

    classDef pin fill:#CCFBF1,stroke:#0F766E,stroke-width:2px,color:#042F2E
    classDef phone fill:#E0F2FE,stroke:#0369A1,stroke-width:2px,color:#082F49
    classDef cloud fill:#FEF3C7,stroke:#B45309,stroke-width:2px,color:#451A03
    class MIC,BTN,FLASH,AMP pin
    class BLE,STT,DB,GW,TTS phone
    class CLOUD,AGENTS cloud
```

The pin is a **BLE peripheral only** — no Wi-Fi, no IP, no cloud credentials.
The phone is the central and the whole hub: all network calls, the archive, the
intent router and the gateway live there.

---

## 🚀 Quick start

| Step | Do this |
|---|---|
| **1. Read** | [Build guide](handbook/build-guide.md) — parts, pin map, wiring, printing notes. |
| **2. Print** | `enclosure/v2/print/` — 0.4 mm nozzle, 0.2 mm layers, PETG. |
| **3. Assemble** | [Assembly instruction](handbook/assembly.md) — 17 steps, each with a check. |
| **4. Flash & pair** | [App setup](handbook/app-setup.md) — flash the firmware, scan, pair, provision the token. |
| **5. Bring-up** | [Bench checklist](handbook/bench-test.md) — radio, audio, battery, offline buffer, acceptance. |

### Build the app

```bash
cd app-v2
./gradlew assembleDebug          # debug APK
./gradlew test                   # 264 JVM tests
./gradlew :app:lintDebug         # 0 errors
```

The debug APK lands in `app-v2/app/build/outputs/apk/debug/app-debug.apk`.
The emulator screenshot harness is `python scripts/capture_app.py`.

### Verify the firmware and the loopback

```bash
python firmware-v2/host_tests/run_host_tests.py   # 831 host checks
python sim-v2/run_harness.py                      # 40 loopback checks
```

---

## 📦 Repository map

| Path | What is inside |
|---|---|
| 🏠 **`handbook/`** | Public docs: build guide, wiring, assembly, bench checklist, BOM, BLE protocol, app setup, threat model, screenshots |
| 📱 **`app-v2/`** | Kotlin Android app: protocol, BLE, foreground services, Compose v3 UI, Room archive, gateway, cloud settings, reminders, local MCP, offline sync |
| 🧠 **`firmware-v2/`** | ESP32-S3 NimBLE firmware: transport-abstracted core, host tests, three build variants, offline ADPCM ring |
| 🧊 **`enclosure/v2/`** | Parametric 55 × 32 × 18 mm case, exported STL/STEP and sliced 3MF print projects |
| 🖼️ **`renders/v2/`** | Renders of the actual exported geometry |
| 🔁 **`sim-v2/`** | Loopback harness: a fake phone driving the firmware core and the app protocol layer through the same scenarios |
| 🛠️ **`scripts/`** | Mesh checks, screenshot capture, README hero generation |

---

## 🗺️ Status

| Area | State |
|---|---|
| 🧊 **Case v2** — 55 × 32 × 18 mm | ✅ Released — STL/STEP and print projects |
| 🧠 **Firmware** — BLE, offline ring, privacy LED | ✅ Built and host-tested — 831 checks |
| 📱 **Android app** — UI, archive, gateway, cloud, sync, MCP | ✅ Software complete — 264 JVM + 39 platform tests |
| 🔁 **Loopback harness** | ✅ 40 / 40 checks |
| 🎨 **UI** | ✅ Compose v3, four tabs, EN/RU, light/dark, 16 screenshots |
| 🔌 **Real radio / mic / battery / print** | ⏳ Physical bench pending |
| ☁️ **Real provider** | ⏳ Local OpenAI-compatible stub only |
| 🔗 **MCP client** | ✅ Official SDK against the server core; routed on-device client pending |

> The firmware host tests and the loopback harness prove the protocol and state
> machine. They do **not** prove RF range, throughput, microphone acoustics,
> battery behaviour or print fit. Those are [bench items](handbook/bench-test.md),
> and the repository is honest about them.

---

## 🧊 Hardware

<p align="center">
  <img src="renders/v2/contact_sheet.png" alt="open-pin v2 enclosure parts and internals" width="90%" />
</p>

The v2 case is a parametric 55 × 32 × 18 mm pebble: XIAO ESP32-S3, INMP441
microphone, MAX98357A amplifier and a 502535 LiPo on a printed seat, with a
sunburst speaker grille, a lanyard ear and a metal clip recess. STL/STEP,
three print projects and a two-tone plate live in
[`enclosure/v2/`](enclosure/v2/). The [wiring diagram](handbook/wiring-diagram.png)
is generated from the same pin map as the firmware.

---

## 🔐 Privacy by design

- Recording starts **only** on a button press.
- A hardware LED is **solid for the entire capture**; a failed readback aborts
  the capture. The phone cannot turn the microphone on.
- The archive and its WAV files stay in app-private storage on the phone.
- API keys and app tokens are encrypted with Android Keystore; the UI only ever
  shows a mask. Endpoint secrets are write-only.
- The gateway defaults every new endpoint to **voice confirmation**, makes zero
  network calls in dry-run, masks auth in the audit log, and never retries
  automatically.
- The pin never sees a cloud key, a webhook token or an archive.

Read the full [privacy and threat model](handbook/privacy-and-threat-model.md).

---

## 📚 Documentation

<p>
  <a href="handbook/build-guide.md"><img src="https://img.shields.io/badge/READ-BUILD%20GUIDE-0F766E?style=flat-square" alt="Build guide" /></a>
  <a href="handbook/assembly.md"><img src="https://img.shields.io/badge/READ-ASSEMBLY-115E59?style=flat-square" alt="Assembly" /></a>
  <a href="handbook/ble-protocol.md"><img src="https://img.shields.io/badge/READ-BLE%20PROTOCOL-1D4ED8?style=flat-square" alt="BLE protocol" /></a>
  <a href="handbook/app-setup.md"><img src="https://img.shields.io/badge/READ-APP%20SETUP-7F52FF?style=flat-square" alt="App setup" /></a>
  <a href="handbook/privacy-and-threat-model.md"><img src="https://img.shields.io/badge/READ-THREAT%20MODEL-B45309?style=flat-square" alt="Threat model" /></a>
</p>

---

## 🤝 Contributing

Issues and pull requests are welcome. Keep changes focused and tested:

- firmware logic has host-side unit tests;
- the app has JVM and instrumented tests;
- the case model has manifold and dimension checks;
- every export must regenerate from the parametric scripts.

See [CONTRIBUTING.md](CONTRIBUTING.md) for style and workflow.

---

<div align="center">
  <sub>Built in the open. No account. No vendor lock-in. No cloud of ours.</sub>
  <br/><br/>
  <a href="LICENSE"><img src="https://img.shields.io/badge/LICENSE-MIT-1D4ED8?style=flat-square" alt="MIT" /></a>
</div>
