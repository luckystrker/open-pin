<div align="center">
  <img src="handbook/brand/hero-product.png" alt="open-pin — a cream clip-on AI secretary with a red record button" width="100%" />
</div>

<div align="center">
  <br/>

  <img src="https://img.shields.io/badge/STATUS-SOFTWARE%20COMPLETE-0F766E?style=for-the-badge" alt="Software complete" />
  <img src="https://img.shields.io/badge/HARDWARE-BENCH%20PENDING-B45309?style=for-the-badge" alt="Hardware bench pending" />
  <img src="https://img.shields.io/badge/TESTS-264%20JVM%20%C2%B7%2039%20ANDROID-15803D?style=for-the-badge" alt="264 JVM tests and 39 Android tests" />
  <img src="https://img.shields.io/badge/LICENSE-MIT-1D4ED8?style=for-the-badge" alt="MIT license" />

  <br/><br/>

  <a href="https://github.com/luckystrker/open-pin/actions/workflows/ci.yml"><img src="https://github.com/luckystrker/open-pin/actions/workflows/ci.yml/badge.svg" alt="CI" /></a>
  <a href="https://github.com/luckystrker/open-pin/releases/latest"><img src="https://img.shields.io/github/v/release/luckystrker/open-pin?style=flat-square" alt="Latest release" /></a>
  <img src="https://img.shields.io/github/last-commit/luckystrker/open-pin?style=flat-square" alt="Last commit" />
  <img src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 10+" />
  <img src="https://img.shields.io/badge/Kotlin-1.9-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 1.9" />
  <img src="https://img.shields.io/badge/Compose-On%20air-D32A22?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Compose On air" />
  <img src="https://img.shields.io/badge/ESP32--S3-BLE%205-000000?style=flat-square&logo=espressif&logoColor=white" alt="ESP32-S3 BLE" />
  <img src="https://img.shields.io/badge/Room-FTS4-1D4ED8?style=flat-square" alt="Room and FTS4" />
  <img src="https://img.shields.io/badge/RENDERS-BLENDER%204.5-F5792A?style=flat-square&logo=blender&logoColor=white" alt="Blender 4.5 renders" />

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

> The software stage is complete and tested on an emulator and instrumented
> suites. A physical pin (radio, microphone, battery), a real provider run and a
> routed on-device MCP client still need an external pass — those are the honest
> `pending` items. The product images below are Blender renders of the exported
> STL, not photographs; the LED is shown lit for the shot.

---

## ✨ Why open-pin

| Principle | What it means |
|---|---|
| 🎙️ **Button-only capture** | Recording starts on a physical press and a hardware LED stays solid for the whole capture. The firmware refuses to capture if the LED cannot be verified. |
| 🧠 **Your AI, your keys** | Speech-to-text, chat, summaries and TTS use an OpenAI-compatible endpoint you configure in the app. Keys are Keystore-backed and never leave the phone. |
| 📴 **Offline-first** | No phone nearby? The pin records to flash. On reconnect the app resumes from the last offset, verifies per-frame and whole-session CRCs, saves a WAV **before** deleting the pin's copy. |
| 🗂️ **Archive that answers** | Room + FTS4 store every session, note and summary. Ask in natural language and get an answer with the session IDs it came from. |
| ⚡ **Agent gateway** | Voice commands go through a strict allowlist, an LLM router that cannot invent URLs, per-endpoint confirmation, dry-run, rate limits, a full audit log and no automatic retries. |
| 📱 **A real app, not a debug panel** | Four Compose tabs — Home, Recordings, Memory, Pin — with Assistant, Settings, Agents, pairing and sync drill-ins. Smart cards, tasks, memories, reminders, day recap, archive chat with citations, live transcript, endpoint editor, countdown confirmation and playback. English is the default; Russian is complete and switchable in-app. Light and dark themes. |
| 🔌 **AI access without a cloud of ours** | A local MCP server runs in a foreground service on your Wi-Fi. Read-only tools expose recordings, tasks, memory, search and day recaps to Claude Code, Codex or any MCP client. Bearer token, rotate action, audit of recent clients, no internet exposure. |
| 🖨️ **Open hardware** | A parametric 55 × 32 × 18 mm PETG pebble, STL/STEP, five part print projects plus a two-tone plate, a 445-pair interference report and a purchasable BOM. |

---

## 🧲 Meet the pin

<p align="center">
  <a href="renders/blender/out/pin_annotated.png"><img src="renders/blender/out/pin_annotated.png" alt="open-pin: press-to-record button, privacy LED, speaker grille, mic, USB-C and lanyard ear" width="100%" /></a>
</p>

A 55 × 32 × 18 mm printed pebble with one job: make capture physical. The phone
is the hub; the pin is a BLE peripheral with no IP address and no cloud
credentials.

| | |
|---|---|
| **Capture** | A tactile switch under a ⌀9 mm cap. Short press: dictation. Long press: a spoken command. A red 3 mm LED behind a printed light pipe is solid for the entire capture; a failed readback aborts it. |
| **Sound** | INMP441 I2S microphone behind a ⌀1.5 mm port. A 12-slot sunburst grille over a ⌀20 mm speaker; MAX98357A class-D amp. |
| **Radio** | XIAO ESP32-S3, BLE 5 peripheral only. No Wi-Fi, no cloud keys, no archive on the pin. |
| **Wear** | A 25 mm metal badge clip in a 26 × 14 mm floor recess, or a ⌀2.2 mm lanyard ear. |
| **Power / data** | 500 mAh 502535 LiPo, USB-C, slide switch, four M2 heat-set inserts and screws. |
| **Offline** | 5.2 MB flash ring on the XIAO's 8 MB flash, IMA-ADPCM 4:1 — about 10.9 minutes of audio when the phone is away. |

### Suggested colourways

<p align="center">
  <a href="renders/blender/out/pin_colorways.png"><img src="renders/blender/out/pin_colorways.png" alt="Three suggested open-pin colourways: paper and red, signal red, ink and red" width="100%" /></a>
</p>

<p align="center"><sub>Paper + red, signal red, ink + red. The CAD is colour-neutral; the two-tone split is shell body colour and lid/cap accent. These are filament suggestions, not a shipped finish.</sub></p>

<table>
  <tr>
    <td align="center" width="33%">
      <a href="renders/blender/out/pin_paper_hero.png"><img src="renders/blender/out/pin_paper_hero.png" width="100%" alt="open-pin paper studio product render" /></a><br/>
      <sub><b>Paper studio</b> — the exported mesh under soft key, fill and rim light.</sub>
    </td>
    <td align="center" width="33%">
      <a href="renders/blender/out/pin_detail.png"><img src="renders/blender/out/pin_detail.png" width="100%" alt="Sunburst speaker grille and M2 screws" /></a><br/>
      <sub><b>Sunburst grille</b> — 12 slots over the speaker; M2 screws in the counterbores.</sub>
    </td>
    <td align="center" width="33%">
      <a href="renders/blender/out/pin_back.png"><img src="renders/blender/out/pin_back.png" width="100%" alt="open-pin back with the metal clip" /></a><br/>
      <sub><b>Metal clip</b> — in the floor recess (shown lifted 1.1 mm for clarity).</sub>
    </td>
  </tr>
</table>

<p align="center"><sub>All images are generated from the actual exported STL with Blender 4.5 / Cycles. The scene, materials and camera live in <a href="renders/blender/">renders/blender/</a>.</sub></p>

---

## 📸 Screens

<table>
  <tr>
    <td align="center" width="33%">
      <a href="docs/screenshots-v3/02-home-en.png"><img src="docs/screenshots-v3/02-home-en.png" width="240" alt="Home" /></a><br/>
      <sub><b>Home</b> — today, empty states, day recap, memory summary</sub>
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

<p align="center"><sub>Captured on the API 34 emulator with the scripted pin. Empty states are real; no fake recordings, participants or metrics.</sub></p>

---

## 🧩 How it works

```mermaid
flowchart LR
    subgraph PIN["open-pin pendant · ESP32-S3"]
        direction TB
        MIC["INMP441 mic"]
        BTN["button + privacy LED"]
        FLASH["5.2 MB flash ring<br/>offline ADPCM"]
        AMP["MAX98357A speaker"]
    end

    subgraph PHONE["Android app · the hub"]
        direction TB
        BLE["BLE central<br/>GATT + bonding + token"]
        STT["speech-to-text<br/>streaming or batch"]
        DB["Room archive<br/>FTS4 + WAV files"]
        SMART["smart analysis<br/>cards · tasks · memory · recap"]
        GW["agent gateway<br/>allowlist · dry-run · audit"]
        MCP["local MCP server<br/>read-only · bearer token"]
        TTS["TTS downlink"]
    end

    CLOUD["your OpenAI-compatible<br/>STT · LLM · TTS"]
    AGENTS["your webhooks<br/>and agents"]
    LAPTOP["Claude Code · Codex<br/>on your Wi-Fi"]

    MIC --> BLE
    FLASH --> BLE
    BLE --> STT
    BTN -.->|"button + LED"| BLE
    STT --> DB
    DB --> SMART
    SMART --> DB
    DB --> GW
    GW --> AGENTS
    GW --> TTS
    TTS --> AMP
    STT --> CLOUD
    SMART --> CLOUD
    DB --> MCP
    MCP --> LAPTOP

    classDef pin fill:#CCFBF1,stroke:#0F766E,stroke-width:2px,color:#042F2E
    classDef phone fill:#E0F2FE,stroke:#0369A1,stroke-width:2px,color:#082F49
    classDef cloud fill:#FEF3C7,stroke:#B45309,stroke-width:2px,color:#451A03
    class MIC,BTN,FLASH,AMP pin
    class BLE,STT,DB,SMART,GW,MCP,TTS phone
    class CLOUD,AGENTS,LAPTOP cloud
```

The pin is a **BLE peripheral only** — no Wi-Fi, no IP, no cloud credentials.
The phone is the central and the whole hub: all network calls, the archive, the
smart analysis, the intent router and the gateway live there. MCP exposes the
same archive to your own AI clients on the local network; the server is
read-only in v1.

---

## 🚀 Quick start

| Step | Do this |
|---|---|
| **1. Read** | [Build guide](handbook/build-guide.md) — parts, pin map, wiring, printing notes. |
| **2. Print** | `enclosure/v2/print/` — 0.4 mm nozzle, 0.2 mm layers, PETG. Shell, lid, cap, clip and light pipe, plus a two-tone plate. |
| **3. Assemble** | [Assembly instruction](handbook/assembly.md) — 17 steps, each with a check. |
| **4. Flash & pair** | [App setup](handbook/app-setup.md) — flash the firmware, scan, pair, provision the token. |
| **5. Bring-up** | [Bench checklist](handbook/bench-test.md) — radio, audio, battery, offline buffer, acceptance. |

Prebuilt APKs (signed when the release keystore is configured), flashable
firmware images and the complete print-and-build bundle are attached to every
[release](https://github.com/luckystrker/open-pin/releases). The app and the
firmware share the version in [`VERSION`](VERSION); see
[releases and CI/CD](handbook/releases.md).

### Build the app

```bash
cd app-v2
./gradlew assembleDebug          # debug APK
./gradlew test                   # 264 JVM tests
./gradlew :app:lintDebug         # 0 errors
```

The debug APK lands in `app-v2/app/build/outputs/apk/debug/app-debug.apk`.
The debug build contains the scripted pin and STT transports; the release build
does not. The emulator screenshot harness is `python scripts/capture_app.py`.

The instrumented suite is 39 tests across `:archive`, `:ble`, `:app` and `:ui`
on an API 34 emulator. An `assembleRelease` build is `0.3.0` (12.8 MB); the
shared CI scheme assigns versionCode 300 (the first local verification used 3).
See [verification-v3](docs/verification-v3.md).

### Verify the firmware and the loopback

```bash
python firmware-v2/host_tests/run_host_tests.py   # 831 host checks
python sim-v2/run_harness.py                      # 40 loopback checks
```

### Render the pin

The product images are generated from the exported STL with Blender 4.5+:

```bash
blender --background --factory-startup --python renders/blender/render_pin.py
python renders/blender/annotate_pin.py
python renders/blender/compose_colorways.py
python scripts/make_readme_hero.py
```

Add `-- --preview` to the Blender command for a fast composition pass, or
`-- --only dark` to render one view. The full scene, material and output notes
are in [renders/blender/README.md](renders/blender/README.md).

---

## 📦 Repository map

| Path | What is inside |
|---|---|
| 🏠 **`handbook/`** | Public docs: build guide, wiring, assembly, bench checklist, BOM, BLE protocol, app setup, MCP guide, threat model, brand art |
| 📱 **`app-v2/`** | Kotlin Android app 0.3.0: protocol, BLE, foreground services, Compose v3 UI, Room v3 archive, smart analysis, gateway, cloud settings, reminders, local MCP, offline sync |
| 🧠 **`firmware-v2/`** | ESP32-S3 NimBLE firmware: transport-abstracted core, host tests, three build variants, offline ADPCM ring, privacy LED invariant |
| 🧊 **`enclosure/v2/`** | Parametric 55 × 32 × 18 mm case, exported STL/STEP, module models, interference report, five sliced print projects and a two-tone plate |
| 🖼️ **`renders/blender/`** | The Blender product scene, wordmark asset and final presentation renders |
| 🖼️ **`renders/v2/`** | Technical evidence renders of the exported v2 geometry |
| 🔁 **`sim-v2/`** | Loopback harness: a fake phone driving the firmware core and the app protocol layer through the same scenarios |
| 🛠️ **`scripts/`** | Mesh checks, screenshot capture, README hero composition, contrast checks |
| 📚 **`docs/`** | App v3 verification, decomposition notes, case revision notes, 16 current screenshots |

---

## 🗺️ Status

| Area | State |
|---|---|
| 🧊 **Case v2** — 55 × 32 × 18 mm | ✅ Released — STL/STEP, print projects, 445-pair interference report |
| 🧠 **Firmware** — BLE, offline ring, privacy LED | ✅ Built and host-tested — 831 checks; not yet run on silicon |
| 📱 **Android app 0.3.0** — Compose UI, archive, smart, gateway, MCP | ✅ Software complete — 264 JVM + 39 instrumented; signed release 12.8 MB |
| 🔁 **Loopback harness** | ✅ 40 / 40 checks |
| 🎨 **UI** | ✅ Compose v3, four tabs, EN/RU, light/dark, 16 screenshots |
| 🖼️ **Product renders** | ✅ Six Blender views from the exported STL |
| 🔌 **Real radio / mic / battery / print** | ⏳ Physical bench pending |
| ☁️ **Real provider** | ⏳ Local OpenAI-compatible stub only |
| 🔗 **MCP client** | ✅ Official SDK against the server core; routed on-device client pending |

Release details: `0.3.0`, versionCode 300 (the pre-CI verification build used
3); debug APK 20.0 MB; signed release 12.8 MB; release cold start 1.43 / 1.02 s
on the API 34 emulator; UI strings 576 / 576 in English and Russian; root lint
0 errors.

> The firmware host tests and the loopback harness prove the protocol and state
> machine. They do **not** prove RF range, throughput, microphone acoustics,
> battery behaviour or print fit. Those are [bench items](handbook/bench-test.md),
> and the repository is honest about them.

---

## 📱 What is in 0.3.0

| Area | Shipped |
|---|---|
| **Compose UI** | The “On air” design system; Welcome, Home, Recordings, recording detail, Memory, Assistant, Pin, Settings, Agents, endpoint editor, pairing, sync and confirmation dialog. Four tabs: Home, Recordings, Memory, Pin. English default, complete Russian, light/dark, 44 dp targets and TalkBack labels. |
| **Smart analysis** | Recording cards with summaries, key points, decisions and open questions; suggested tasks and memories; day recap; archive chat with citations; provider consent; manual retry and honest error states. |
| **Capture & sync** | Button-only capture, streaming or batch STT, a WAV written before the provider call, playback, manual transcription, offline resume with per-frame and whole-session CRC checks, WAV-before-delete. |
| **Gateway** | Endpoint allowlist, a router that cannot invent URLs, per-endpoint voice confirmation, dry-run with zero calls, audit log with masked auth, rate limits and no automatic retries. |
| **MCP** | Local read-only server in a foreground service, bearer token, setup snippet, rotation, recent-client audit and Wi-Fi-only operation. |
| **Quality** | 264 JVM + 39 instrumented tests, root lint 0 errors, 16 current screenshots, signed `0.3.0` release and a 1.43 / 1.02 s release cold start on the API 34 emulator. |

---

## 🧊 Under the shell

The 55 × 32 × 18 mm envelope is a three-layer stack: the 502535 cell on the
floor; INMP441 and MAX98357A on the cell; the XIAO on printed 45° wall ledges
with a measured **5.05 mm antenna-to-cell clearance**; the ⌀21 speaker in a
lid-hung ring and printed seat. The lid also carries the four M2 bosses, the UI
plate, the light pipe and the button cap. The back is a 26 × 14 × 0.7 mm floor
recess for the metal clip — adhesive only, no through-holes near the cell.

- [Internals cutaway](renders/v2/v2_internals.png) — modules at their final positions
- [Interference report](enclosure/v2/INTERFERENCE.md) — 445 pairs, **0 FAIL**, worst designed contact 0.0 mm
- [Slicing notes](enclosure/v2/print/SLICING.md) — Bambu Lab A1 mini, 0.4 mm nozzle, 0.2 mm layers
- [Build guide](handbook/build-guide.md) · [Assembly](handbook/assembly.md) · [Wiring](handbook/wiring-diagram.png) · [BOM](handbook/bill-of-materials.md)

---

## 🔐 Privacy by design

- Recording starts **only** on a button press.
- A hardware LED is **solid for the entire capture**; a failed readback aborts
  the capture. The phone cannot turn the microphone on. The app has no
  microphone permission and no capture path of its own.
- The archive and its WAV files stay in app-private storage on the phone;
  `allowBackup=false`, and cloud backup/device transfer exclude the app root.
- API keys and app tokens are encrypted with Android Keystore; the UI only ever
  shows a mask. Endpoint secrets are write-only.
- The gateway defaults every new endpoint to **voice confirmation**, makes zero
  network calls in dry-run, masks auth in the audit log, and never retries
  automatically.
- The MCP server binds to local Wi-Fi, requires a bearer token, is read-only,
  audits recent clients without arguments or transcripts, and stops when Wi-Fi
  is lost. Rotating the token invalidates old clients.
- The pin never sees a cloud key, a webhook token or an archive.

Read the full [privacy and threat model](handbook/privacy-and-threat-model.md).

---

## 📚 Documentation

<p>
  <a href="handbook/build-guide.md"><img src="https://img.shields.io/badge/READ-BUILD%20GUIDE-0F766E?style=flat-square" alt="Build guide" /></a>
  <a href="handbook/assembly.md"><img src="https://img.shields.io/badge/READ-ASSEMBLY-115E59?style=flat-square" alt="Assembly" /></a>
  <a href="handbook/ble-protocol.md"><img src="https://img.shields.io/badge/READ-BLE%20PROTOCOL-1D4ED8?style=flat-square" alt="BLE protocol" /></a>
  <a href="handbook/app-setup.md"><img src="https://img.shields.io/badge/READ-APP%20SETUP-7F52FF?style=flat-square" alt="App setup" /></a>
  <a href="handbook/mcp.md"><img src="https://img.shields.io/badge/READ-MCP%20GUIDE-4F46E5?style=flat-square" alt="MCP guide" /></a>
  <a href="handbook/privacy-and-threat-model.md"><img src="https://img.shields.io/badge/READ-THREAT%20MODEL-B45309?style=flat-square" alt="Threat model" /></a>
</p>

- [App v3 verification](docs/verification-v3.md) — gates, test counts, release numbers, known follow-ups
- [Releases and CI/CD](handbook/releases.md) — shared version, tag flow, release assets, signing secrets
- [App v3 decomposition](docs/app-v3-decomposition.md) — the implementation contract and milestone log
- [Design system](DESIGN.md) — the shipped Compose “On air” language, tokens and components
- [Blender renders](renders/blender/README.md) — scene, materials, commands and honesty notes
- [Handbook](handbook/README.md) — build, wiring, assembly, bench, BOM, protocol, MCP, privacy

---

## 🤝 Contributing

Issues and pull requests are welcome. Keep changes focused and tested:

- firmware logic has host-side unit tests;
- the app has JVM and instrumented tests;
- the case model has manifold, dimension and interference checks;
- every export must regenerate from the parametric scripts;
- the Blender renders are generated from the exported STLs, not hand-modelled
  marketing geometry.

See [CONTRIBUTING.md](CONTRIBUTING.md) for style and workflow.

---

<div align="center">
  <sub>Built in the open. No account. No vendor lock-in. No cloud of ours.</sub>
  <br/><br/>
  <a href="LICENSE"><img src="https://img.shields.io/badge/LICENSE-MIT-1D4ED8?style=flat-square" alt="MIT" /></a>
</div>
