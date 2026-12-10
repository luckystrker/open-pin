# open-pin app v3 — implementation decomposition

Status: **software complete** · Date: 2026-12-10 · Owner: app team
Product: [`PRODUCT.md`](../PRODUCT.md) · UI direction: **B · On air (refined)** · Review mockup: `design-lab/refined-b.html`

## Progress

| Slice | State | Evidence |
|---|---|---|
| M0 — Compose shell, B tokens, Commissioner, preview Home | ✅ done | Debug preview runs on emulator; screenshot compared with `refined-b.html` |
| M1 — data v3, smart parser, analysis service, MCP data source | ✅ backend done | DB v3 migration, `SmartAnalysisService`, parser tests; Compose screens next |
| M3 — MCP core, HTTP server, Android foreground service, token, audit | ✅ backend done | JVM tests; device `initialize`, `tools/list`, `tools/call`, health, 401 auth verified over adb |
| M2 — Memory UI, Assistant UI, reminders, archive chat | ✅ done | Compose Memory/Assistant/Pin/Settings/Pairing/Sync; chat + reminder tests; 3-round gate below |
| M4 — Welcome, Agents & commands, Pin/Settings links, feature parity | ✅ done | Welcome, Agents/endpoint/command screens; 3-round gate below |
| M5 — Compose cutover, accessibility, motion, screenshots, docs | ✅ done | Compose MainActivity, 16 fresh captures, DESIGN/MCP/setup/verification; 3-round gate below |
| M6 — release APK, legacy cleanup, final acceptance, docs | ✅ done | Signed 0.3.0 APK, legacy UI removed, 264 JVM + 39 instrumented; review log below |

### M6 review log (3-round gate)

| Round | Verdict | Result |
|---|---|---|
| 1 | CHANGES REQUESTED | MCP/real-provider claims qualified; provider and endpoint secret writes moved off the main thread; countdown claim corrected; legacy Material/teal theme and launcher removed; docs counts/links fixed |
| 2 | CHANGES REQUESTED | Keystore masks were still decrypted on the main thread; the review log pre-approved this round; debug APK size was stale — all fixed |
| 3 | **APPROVED FOR STAGE** | Async Keystore masks verified; no sync decrypt in composition; 264 JVM + 39 instrumented; root lint 0 errors; signed 0.3.0 release 12.8 MB, cold 1.43/1.02 s; 16 final screenshots (13:22–13:25) |

### M5 review log (3-round gate)

| Round | Verdict | Result |
|---|---|---|
| 1 | CHANGES REQUESTED | P1 BLE permissions, connected-device FGS permission, navigation insets, inactive-tab contrast fixed; deep-link theme, checkbox naming, full lint and MCP docs fixed |
| 2 | CHANGES REQUESTED | Code fixes verified; screenshot matrix was still pre-fix and the instrumented count said 38; recaptured after source fixes and corrected to 39 |
| 3·verify | **APPROVED FOR STAGE** | Insets visible in Assistant/Settings captures; inactive tabs opaque; README/verification counts consistent; root lint 0 errors; 292 JVM, 39 instrumented; release 15.1 MB, cold 2.27/1.58 s |

### M4 review log (3-round gate)

| Round | Verdict | Result |
|---|---|---|
| 1 | CHANGES REQUESTED | P1 tab back stack, Welcome language persistence, old-command retry countdown fixed; token state, secret warning, audit labels, onboarding order, loading states, endpoint names, date order fixed |
| 2 | APPROVED WITH FOLLOW-UPS | Tab state preservation, policy/cancel audit outcomes, dialog endpoint name, auth-type-aware secret mask; all fixed with tests |
| 3 | CHANGES REQUESTED | Tab-state fix was missing from the tree; restored with `saveState`/`restoreState` and a 40-memory scroll-restoration test |
| 3·verify | **APPROVED FOR STAGE** | Scroll position reproduced on emulator; 8 UI, 3 app, 9 BLE, 18 archive instrumented tests; 327 JVM tests; lint 0 errors |

### M2 review log (3-round gate)

| Round | Verdict | Result |
|---|---|---|
| 1 | CHANGES REQUESTED | P0 plural crash fixed; reminder reconciliation, notification cancel, chat retrieval/clear, consent gate, SAVED counts, localization moved to resources, tests added |
| 2 | APPROVED WITH FOLLOW-UPS | SQL-side chat exclusion for chat + voice Q&A, atomic memory updates + mutex, past-reminder normalization, localized voice answers; all fixed and tested |
| 3 | **APPROVED FOR STAGE** | No P0/P1; 290 JVM tests; 18 archive, 9 BLE, 3 app, 1 Compose instrumented; emulator smoke; EN/RU parity (UI 511, BLE 39, service 17) |

Remaining P2/P3 follow-ups for the next hardening pass: per-IP limiter for 404/405/slow-header paths, Wi-Fi handoff generation/race, per-session audit client identity, controller/service/token-rotation instrumentation tests, Android 15 `dataSync` timeout and notification-permission flow, and FTS ranking beyond the documented 1,000-match cap.

This document turns the approved direction into work packages. It is the contract for the build: scope, dependencies, data model, MCP contract, screens, localization, tests and order of execution.

---

## 1. Locked decisions

| Area | Decision |
|---|---|
| UI | Jetpack Compose. Replace the XML/fragment UI. Keep the legacy UI available until Compose reaches feature parity, then remove it from the launch path. |
| Visual world | **B · On air**: broadcast red used for the live signal, black lower-thirds, cool off-white paper, Commissioner type, square controls, one authored live moment. |
| Language | **English is the default.** Full Russian locale. Switchable in-app without restart. All user-facing strings in resources. |
| Navigation | Four tabs: **Home, Recordings, Memory, Pin**. Assistant opens from Home. Recording detail opens from a row. Settings and Agents live under Pin. |
| MCP | On-phone MCP server, local network only, bearer token. **Read-only in v1.** No cloud calls from MCP tools. |
| Smart features | Recording cards, decisions, tasks, Memory (facts / promises / decisions), reminders, day recap, archive chat with citations. |
| Privacy | Button-only capture. No vendor cloud. Keys and MCP token in Android Keystore. No fake metrics, participants or activity. |
| Build | Kotlin 1.9.24, Compose compiler 1.5.14, Compose BOM 2024.06.00, compileSdk 34, minSdk 26, JDK 17 for Gradle. |

### UX contract

1. The first run explains the product in three steps: press the pin, the phone transcribes, ask anytime.
2. Every screen has one obvious primary action; secondary actions live in overflow or a sheet.
3. Rows are tappable. Per-row button clutter is forbidden.
4. Long content collapses: transcript, tool descriptions, agent activity.
5. The app never pretends to start the microphone. The pin button is the only capture trigger.
6. The app never shows fake data. Empty states teach the real next step.

---

## 2. Target architecture

```
┌──────────────────────────────────────────────────────────────────────┐
│ app (Android application)                                            │
│  OpenPinApp · MainActivity (Compose)                                 │
└───────────────┬──────────────────────────────────────────────────────┘
                │
┌───────────────▼───────────────┐   ┌──────────────────────────────────┐
│ ui (Android library)          │   │ service (Android library)        │
│ Compose design system         │   │ PinLinkService · McpService      │
│ screens · navigation          │   │ ReminderReceiver                 │
└───────────────┬───────────────┘   └───────────────┬──────────────────┘
                │                                   │
┌───────────────▼───────────────┐   ┌───────────────▼──────────────────┐
│ ble (Android library)         │   │ mcp (pure JVM library)           │
│ HubServices · PinLinkManager  │──▶│ JSON-RPC · tools · HTTP server   │
│ smart orchestration · MCP     │   │ auth · protocol tests            │
│ data source · reminders       │   └───────────────┬──────────────────┘
└───────────────┬───────────────┘                   │
                │                                   │
┌───────────────▼───────────────┐   ┌───────────────▼──────────────────┐
│ archive (Android library)     │   │ protocol (pure JVM library)      │
│ Room v3 · DAOs · repository   │   │ BLE frames · cloud · gateway     │
│ FTS · migrations              │   │ smart schemas / parsers          │
└───────────────────────────────┘   └──────────────────────────────────┘
```

Dependency rules:

- `mcp` depends only on `protocol` (and kotlinx-coroutines for tests). No Android imports.
- `ble` may depend on `mcp`, `archive`, `protocol`.
- `service` depends on `ble`; owns Android foreground services and receivers.
- `ui` depends on `ble`, `archive`, `service`; never talks to `mcp` directly. MCP status is projected through `ble`.
- `app` depends on `ui`, `service`, `ble`, `protocol`; hosts `MainActivity`.

New module: `app-v2/mcp/` with `build.gradle.kts` and JVM tests. Add `include(":mcp")` to `settings.gradle.kts`.

### Runtime data flow

**Capture → card:** pin button → BLE audio → STT final transcript → `SessionEntity` + FTS → `SmartAnalysisService` (if consent + provider) → LLM JSON → `MeetingCardEntity` + `TaskEntity` + suggested `MemoryEntity` → FTS → UI flows.

**MCP:** local client → POST `/mcp` with bearer token → `McpServerCore` → `McpDataSource` implemented by `HubServices` → Room/FTS → JSON text → client.

**Reminder:** memory saved with `remindAtMs` → `ReminderScheduler` (AlarmManager) → `ReminderReceiver` → notification → tap opens Memory detail.

**Chat:** question → FTS retrieval → `CloudClient.chatCompletion` with bounded history + cited context → answer + citations → `ChatMessageEntity` → UI.

---

## 3. Work breakdown structure

Sizes: **S** ≈ half a day, **M** ≈ 1–2 days, **L** ≈ 3–4 days, **XL** ≈ 5+ days. Sizes assume one focused engineer/AI session and include tests.

### 3.1 Foundation (FND)

| ID | Task | Depends | Size | Done when |
|---|---|---|---|---|
| FND-01 | Gradle/JDK 17 baseline; document `JAVA_HOME`; CI uses 17; existing tests green | — | S | `./gradlew test` and `assembleDebug` pass with JDK 17 |
| FND-02 | Add Compose to `ui`/`app`: BOM, compiler 1.5.14, activity-compose, navigation, lifecycle-compose, tooling | FND-01 | M | A minimal Compose screen launches in a debug activity |
| FND-03 | Create pure-JVM `mcp` module; add to settings; dependency rules | FND-01 | S | Empty module compiles; unit test runs |
| FND-04 | Add Commissioner + IBM Plex Mono fonts (OFL), Cyrillic verification, font resources | — | S | Both render Cyrillic; license files committed |
| FND-05 | Test infrastructure: fakes for smart analysis, MCP data source, reminder scheduler; coroutine test rules | FND-01 | M | Fakes usable from JVM tests |
| FND-06 | Localization infrastructure: English `values`, `values-ru`, `localeConfig`, AppCompatDelegate, default English, persistence | FND-02 | M | Switching EN/RU re-creates UI without restart; tests |
| FND-07 | Debug entry for Compose UI while legacy remains default | FND-02 | S | Debug intent/flag opens Compose shell; release still legacy until cutover |
| FND-08 | Design tokens skeleton: colors, typography, spacing, shapes, light/dark | FND-02 | M | Token preview screen matches the mockup palette/type |

### 3.2 Data layer (DATA)

| ID | Task | Depends | Size | Done when |
|---|---|---|---|---|
| DATA-01 | New entities: `MeetingCardEntity`, `TaskEntity`, `MemoryEntity`, `DailyDigestEntity`, `ChatMessageEntity`, `McpCallEntity` | FND-03 | M | Entities compile; fields documented |
| DATA-02 | DB v3 migration + indices + FTS kinds (`card`, `task`, `memory`, `chat`) | DATA-01 | M | Migration test from v2 with rows preserved |
| DATA-03 | DAOs + repository methods: cards, tasks, memories, digests, chat, MCP calls, day ranges, deletion | DATA-02 | L | Repository unit/instrumented tests pass |
| DATA-04 | Extend `SessionDetail` with card, tasks, memories; delete cascade removes audio/transcript/card/tasks/memories/FTS | DATA-03 | M | Delete test leaves no orphan rows or FTS hits |
| DATA-05 | DTOs for UI and MCP: `RecordingSummary`, `RecordingDetail`, `TaskDto`, `MemoryDto`, `DigestDto` | DATA-03 | S | Mapping tests pass |
| DATA-06 | Settings stores: auto-analyze consent, language, theme, MCP enabled/port; MCP token in Keystore | FND-06 | M | Values survive process death; token never logged |
| DATA-07 | Search query/ranking across transcripts, cards, tasks, memories; citations distinct | DATA-03 | M | Search tests cover Russian/English, quotes, empty queries |

### 3.3 Smart analysis (SMART)

| ID | Task | Depends | Size | Done when |
|---|---|---|---|---|
| SMART-01 | `MeetingAnalysis` schema + tolerant parser + prompt; strip fences, cap lengths, reject invalid | DATA-05 | M | Unit tests: valid, fenced, missing fields, bad JSON |
| SMART-02 | `DailyDigest` schema + parser | SMART-01 | S | Unit tests |
| SMART-03 | `analyzeSession(id, force)`: load transcript → LLM → persist card/tasks/suggested memories → FTS; analyzing/error state | SMART-01, DATA-03 | L | Manual analyze works; duplicate runs are idempotent |
| SMART-04 | Auto-analysis after final transcript when provider configured + consent; no duplicate; survive process death by retry CTA | SMART-03 | M | Capture → card without manual action when enabled |
| SMART-05 | Day recap: generate from the day’s cards/transcripts, persist, show on Home | SMART-02, DATA-03 | M | Recap has source day; empty day has teaching state |
| SMART-06 | Task actions: toggle done, source link; Memory actions: save/dismiss/archive, source link | DATA-03 | M | UI actions persist; source opens the recording |
| SMART-07 | Memory dedupe: same text + source is updated, not duplicated; suggested vs saved | SMART-03 | S | Re-analysis does not duplicate memories |
| SMART-08 | Archive chat: bounded history + FTS context + citations; persist messages; clear chat; provider errors | DATA-03, DATA-07 | L | Multi-turn chat with citations; history survives restart |
| SMART-09 | Provider consent: one-time “Use my provider to summarize recordings?” after provider setup; auto-analysis toggle | DATA-06 | M | Consent stored; manual CTA when off; privacy copy shown |
| SMART-10 | Analysis output language follows the current app language; existing cards keep their language | SMART-01 | S | EN app → English card; RU app → Russian card |
| SMART-11 | Failure handling: provider error, timeout, invalid JSON, empty transcript; manual retry only | SMART-03 | S | No crash; error copy has a next step |

### 3.4 MCP server (MCP)

| ID | Task | Depends | Size | Done when |
|---|---|---|---|---|
| MCP-01 | JSON-RPC core: `initialize`, `notifications/initialized`, `ping`, `tools/list`, `tools/call`; protocol negotiation | FND-03 | M | Protocol tests for each method and malformed input |
| MCP-02 | Tool schemas + argument validation + result envelope; read-only tools | MCP-01 | M | Schema tests; invalid args return `-32602` |
| MCP-03 | HTTP server: POST `/mcp`, GET `/health`, bearer auth, body limit, rate limit, error mapping, close semantics | MCP-01 | L | JVM socket tests: 200/202/400/401/404/405 |
| MCP-04 | `McpDataSource` implementation from `HubServices`/`ArchiveRepository`; DTO mapping; no cloud calls | MCP-02, DATA-05 | M | Tools return real local data from a fake DB |
| MCP-05 | `McpService` foreground service + notification; start/stop; Wi-Fi-only policy; START_NOT_STICKY | MCP-03 | M | Service survives background; stops cleanly; no server on cellular |
| MCP-06 | Token store: generate, mask, copy setup, rotate; constant-time compare; invalidate clients | DATA-06, MCP-03 | M | Rotate rejects old token; token never in logs |
| MCP-07 | Audit log: timestamp, client name, tool, status, latency; no arguments/transcripts | MCP-03, DATA-03 | S | Recent activity UI reads the log |
| MCP-08 | Pin → AI access UI wiring: status, local IP, port, token, recent clients, copy setup, reset token | MCP-05, DS-02 | M | UI reflects running/stopped/error states |
| MCP-09 | Manual interoperability test with MCP Inspector and one real client (Claude Code or Codex) | MCP-05 | M | Client lists tools and reads a recording |
| MCP-10 | Security review: local bind, auth, limits, no writes, no secrets, threat model update | MCP-03..07 | M | Findings closed; docs updated |
| MCP-11 | Phase 2 (not v1): write tools (`save_memory`, `create_task`, `analyze_recording`) behind explicit `allow_writes` | — | — | Documented only |

### 3.5 Reminders (REM)

| ID | Task | Depends | Size | Done when |
|---|---|---|---|---|
| REM-01 | Reminder scheduler: `AlarmManager.setAndAllowWhileIdle`, stable PendingIntent, cancel/replace | DATA-03 | M | Unit test with fake clock/scheduler |
| REM-02 | `ReminderReceiver` + notification channel + POST_NOTIFICATIONS flow + deep link to Memory | REM-01 | M | Notification opens the right memory |
| REM-03 | Memory reminder UI: date/time sheet, set/clear, validation, bell state | REM-01, DS-02 | M | Set/clear persists and reschedules |
| REM-04 | Reschedule on boot and timezone change from Room | REM-02 | S | Boot receiver restores future reminders |
| REM-05 | No exact-alarm permission; document possible delay | REM-01 | S | Reminder works without `SCHEDULE_EXACT_ALARM` |

### 3.6 Design system (DS)

| ID | Task | Depends | Size | Done when |
|---|---|---|---|---|
| DS-01 | Light/dark tokens: ink, paper, red, blue, line, muted, soft red; contrast checked | FND-08 | M | Contrast tests pass; tokens documented |
| DS-02 | Components: app bar, bottom nav, on-air hero, waveform, section header, row, primary/secondary buttons, chip, collapsible, code row, toggle, empty state, skeleton, confirm dialog, sheet, text field | FND-08 | XL | Component previews render in light/dark; interactions work |
| DS-03 | Icon set: home, recordings, memory, pin, search, play, back, more, plus, bell, send, chevron, copy, share, device, access | FND-08 | M | Consistent 1.8px stroke; no emoji |
| DS-04 | Motion: live waveform/tally; status transitions; reduced-motion helper | DS-02 | M | Motion only conveys state; reduced motion respected |
| DS-05 | Accessibility: semantics, content descriptions, 44dp targets, font scaling, focus order | DS-02 | M | TalkBack pass and contrast audit |
| DS-06 | Dark theme mapping and screenshots | DS-01, DS-02 | M | No contrast failures; black bands remain legible |

### 3.7 Screens (UI)

| ID | Task | Depends | Size | Done when |
|---|---|---|---|---|
| UI-01 | Navigation shell: 4 tabs, overlays, back behavior, state preservation, deep links | FND-02, DS-02 | M | Tabs and back stack behave correctly |
| UI-02 | Welcome / first run: 3 steps, connect CTA, language switch, privacy line, returning-user skip | DS-02, FND-06 | M | First run explains product; language switch works |
| UI-03 | Pairing/scan sheet: permissions, scan list, connect, provision token, error states | UI-01, FND-06 | L | Pair a demo pin; denied permissions explained |
| UI-04 | Home: status, on-air hero, live transcript sheet, today rows, memory summary, ask row; loading/empty/offline/error | UI-01, SMART-03 | L | Live and idle states; no fake data |
| UI-05 | Recordings: search, day groups, rows, offline/processing badges, empty state | UI-01, DATA-03 | M | Search and grouping work |
| UI-06 | Recording detail: band, summary, decisions, tasks, collapsed transcript, player, overflow, analyzing/error, audio-only/manual transcribe | UI-05, SMART-03 | L | All states; delete/share/re-analyze work |
| UI-07 | Memory: sections, suggestion, add/edit sheet, source tap, reminder UI, empty state | UI-01, SMART-06, REM-03 | L | Save/dismiss/remind/source flows work |
| UI-08 | Assistant: chat, suggestions, citations, composer, typing/loading, error, empty, clear | UI-01, SMART-08 | L | Multi-turn chat with citations |
| UI-09 | Pin: device status, battery, sync, pairing/forget, AI access section, settings entry | UI-01, MCP-08 | L | Device and MCP states reflect reality |
| UI-10 | Settings: provider, key mask, models, STT mode, consent, language, theme, data/privacy, about | UI-09, FND-06 | L | Provider save/validate; language/theme switch |
| UI-11 | Agents & commands: endpoints list/editor, dry-run, command history/detail/audit, retry | UI-10, existing gateway | XL | Existing gateway behavior preserved in Compose |
| UI-12 | Command confirmation dialog: blocking, countdown, confirm/cancel | UI-11 | M | App-policy command cannot dispatch without decision |
| UI-13 | Sync screen/sheet: offline list, progress, resume, errors | UI-09, existing sync | M | Sync list/progress works |
| UI-14 | Share/delete/re-analyze/transcribe actions; MediaPlayer lifecycle; audio focus | UI-06 | M | Actions work; playback stops on leave |
| UI-15 | English/Russian copy pass; all strings resources; no hardcoded text | UI-02..13 | L | `lint` finds no hardcoded UI strings |
| UI-16 | Screenshot matrix: light/dark, EN/RU, live/empty/error | UI-02..13 | M | Captures match the approved world |

### 3.8 Integration & cutover (INT)

| ID | Task | Depends | Size | Done when |
|---|---|---|---|---|
| INT-01 | Wire BLE/PinLinkManager flows: capture, partial/final transcript, link quality, battery, status | UI-04 | M | Real/demo pin drives Home/detail |
| INT-02 | Wire archive/STT/sync/gateway; command confirmation | UI-06, UI-11, UI-13 | L | End-to-end flows work |
| INT-03 | Switch `MainActivity` to Compose; legacy behind debug flag; remove dead UI after QA | UI-01..16 | M | Release launches Compose; no legacy route |
| INT-04 | Version bump 0.3.0; DB migration; release build | INT-03 | S | APK builds; upgrade from v2 works |
| INT-05 | Performance: startup, list scroll, analysis, MCP, memory | INT-03 | M | No main-thread DB/network; baseline recorded |
| INT-06 | Security pass: Keystore, MCP auth, logs, permissions, no secrets on pin | MCP-10 | M | Threat model updated; no findings open |
| INT-07 | Accessibility pass: TalkBack, contrast, targets, font scale | DS-05 | M | Checklist signed off |
| INT-08 | Localization QA: EN/RU, dates, plurals, truncation, AI output language | UI-15 | M | Both locales complete; no truncation |
| INT-09 | Docs: README, app setup, MCP guide, screenshots, DESIGN.md | INT-03 | M | Docs match the shipped app |
| INT-10 | Final acceptance on emulator + hardware bench checklist | all | M | Acceptance criteria below met |

---

## 4. Data model (v3)

New tables (all timestamps in epoch milliseconds, UTC):

### `meeting_cards`
| Column | Type | Notes |
|---|---|---|
| `sessionId` | TEXT PK | FK by convention; repository deletes with session |
| `title` | TEXT | Short, ≤120 chars |
| `tldr` | TEXT | 1–2 sentences |
| `keyPointsJson` | TEXT | JSON array |
| `decisionsJson` | TEXT | JSON array |
| `questionsJson` | TEXT | JSON array |
| `topicsJson` | TEXT | JSON array |
| `model` | TEXT | Provider model |
| `createdAtMs` | INTEGER | |

### `tasks`
| Column | Type | Notes |
|---|---|---|
| `id` | TEXT PK | UUID |
| `sessionId` | TEXT? | Source recording |
| `text` | TEXT | ≤500 chars |
| `owner` | TEXT? | Extracted or null |
| `dueAtMs` | INTEGER? | Parsed date |
| `dueText` | TEXT? | Human wording |
| `status` | TEXT | `OPEN`, `DONE`, `DISMISSED` |
| `source` | TEXT | `analysis`, `manual` |
| `createdAtMs` | INTEGER | |

Indices: `sessionId`, `status`.

### `memories`
| Column | Type | Notes |
|---|---|---|
| `id` | TEXT PK | UUID |
| `text` | TEXT | ≤500 chars |
| `kind` | TEXT | `fact`, `promise`, `decision`, `idea`, `contact`, `date` |
| `sourceSessionId` | TEXT? | Source recording |
| `sourceQuote` | TEXT? | Optional short quote |
| `status` | TEXT | `SUGGESTED`, `SAVED`, `ARCHIVED` |
| `remindAtMs` | INTEGER? | Local reminder |
| `createdAtMs` | INTEGER | |

Indices: `sourceSessionId`, `status`.

### `daily_digests`
| Column | Type | Notes |
|---|---|---|
| `dayKey` | TEXT PK | `yyyy-MM-dd` local |
| `headline` | TEXT | |
| `summary` | TEXT | |
| `highlightsJson` | TEXT | JSON array |
| `openTasksJson` | TEXT | JSON array |
| `model` | TEXT | |
| `createdAtMs` | INTEGER | |

### `chat_messages`
| Column | Type | Notes |
|---|---|---|
| `id` | TEXT PK | UUID |
| `role` | TEXT | `user`, `assistant` |
| `text` | TEXT | |
| `citationsJson` | TEXT | JSON array of session IDs/titles |
| `createdAtMs` | INTEGER | |

### `mcp_calls`
| Column | Type | Notes |
|---|---|---|
| `id` | TEXT PK | UUID |
| `clientName` | TEXT? | From `initialize.clientInfo` |
| `tool` | TEXT? | Tool name or null for initialize/ping |
| `status` | TEXT | `ok`, `error`, `unauthorized` |
| `latencyMs` | INTEGER | |
| `detail` | TEXT? | Safe error code only; never args/transcripts |
| `createdAtMs` | INTEGER | |

Migration rules:

- DB version `2 → 3`, additive tables and indices only. No column renames.
- FTS kinds added: `card`, `task`, `memory`, `chat`.
- `deleteSession(id)` removes the session, segments, summaries, card, tasks, memories, chat citations? Chat messages keep citations but source links may 404; acceptable, or filter citations. Delete FTS rows by session.
- Tests: migrate a v2 DB with a session/transcript/command, assert rows survive and new tables exist.

---

## 5. MCP contract v1

### 5.1 Transport & auth

- URL displayed to the user: `http://<phone-ipv4>:8765/mcp`.
- HTTP `POST /mcp`, `Content-Type: application/json`, `Authorization: Bearer <token>`.
- `GET /health` returns `{ "ok": true, "name": "open-pin", "version": "0.3.0" }` without auth (no data).
- JSON-RPC 2.0. No SSE in v1; responses are `application/json`.
- Supported protocol versions: `2024-11-05`, `2025-03-26` (echo the client’s requested version if supported; otherwise return the server default).
- Token: 32 random bytes, base64url; stored with Keystore-backed encryption; compare with `MessageDigest.isEqual`; rotate invalidates all clients.
- Local network only: bind `0.0.0.0` but stop/refuse when the active network is cellular. No internet exposure.
- Limits: body ≤ 1 MB, request timeout 5 s, 120 requests/min per token, one concurrent request per client (or a small thread pool).
- Audit every call: client name, tool, status, latency. Never log arguments, transcripts, tokens or keys.

### 5.2 Methods

| Method | Behaviour |
|---|---|
| `initialize` | Return capabilities `{ tools: { listChanged: false } }`, server info, instructions. Accept `clientInfo` and store it for the audit/UI. |
| `notifications/initialized` | HTTP 202, no body. |
| `ping` | `{}` result. |
| `tools/list` | Return the tool schemas below. |
| `tools/call` | Validate `name` + `arguments`, execute, return `{ content: [{ type: "text", text: "<json>" }], isError: false }`. Tool errors return `isError: true` with a safe message. |
| unknown | JSON-RPC `-32601`. Invalid params `-32602`. Internal `-32603`. |

### 5.3 Read-only tools

| Tool | Arguments | Returns |
|---|---|---|
| `list_recordings` | `limit?` (1–100), `from?`, `to?` ISO dates | `{ recordings: [{ id, title, startedAt, durationMs, status, summary, taskCount }] }` |
| `get_recording` | `id`, `includeTranscript?` (default true) | `{ id, title, startedAt, durationMs, source, summary, decisions, tasks, memories, transcript, truncated }` |
| `search_archive` | `query`, `limit?` (1–50) | `{ hits: [{ kind, sessionId, text, rank }], citations }` |
| `list_tasks` | `status?` (`open`, `done`, `all`) | `{ tasks: [...] }` |
| `list_memories` | `status?`, `query?` | `{ memories: [...] }` |
| `get_day_digest` | `date` `YYYY-MM-DD` | `{ dayKey, headline, summary, highlights, openTasks }` |
| `get_archive_stats` | — | `{ recordings, tasksOpen, memoriesSaved, lastRecordingAt }` |

No write tools. No cloud calls. No audio bytes. Transcripts are truncated to a safe cap and flagged `truncated: true`.

Search ranking scans at most the first 1,000 FTS matches before ranking. This is a local-archive memory safety cap; if an archive grows past it, a rare-term match outside the first 1,000 rows can be omitted. Moving ranking into SQL or returning a `truncated` flag is a phase-2 improvement. The MCP tool description states the cap.

### 5.4 Client setup snippet

```json
{
  "mcpServers": {
    "open-pin": {
      "url": "http://192.168.1.42:8765/mcp",
      "headers": { "Authorization": "Bearer op_live_..." }
    }
  }
}
```

The UI copies this snippet with the real token behind a “Copy setup” action. The token itself stays masked on screen.

### 5.5 Accuracy note

The UI calls the list **“Recent clients”**, not “Connected agents”. MCP over HTTP is stateless; we can show clients that called `initialize` recently, not live connections. The mockup label is corrected in the build.

---

## 6. Screen inventory & states

| Screen | Route | Primary action | States |
|---|---|---|---|
| Welcome | `welcome` | Connect your pin | default, permissions denied, already paired |
| Home | `home` tab | Ask your archive | live recording, idle, empty day, offline/sync, analyzing, provider missing |
| Live transcript | sheet from Home hero | Close | partial, final, link degraded, error |
| Recordings | `recordings` tab | Open a row | default, search, empty, offline, processing |
| Recording detail | `recording/{id}` | Listen | ready, analyzing, analysis failed, no transcript, audio only, deleted |
| Memory | `memory` tab | Add memory / save suggestion | default, empty, suggested, reminders, permission denied |
| Memory detail | `memory/{id}` | Remind / open source | saved, archived, reminder set, source missing |
| Assistant | `assistant` | Send | empty, typing, answered, no provider, error |
| Pin | `pin` tab | Copy setup (AI access) / Sync | connected, disconnected, syncing, MCP on/off/error, cellular |
| Settings | `settings` | Save provider | default, saved, validation error, key masked |
| Agents & commands | `settings/agents` | Add endpoint | default, empty, dry-run, command history |
| Endpoint editor | `settings/agents/{id}` | Save | add/edit, validation, secret set/missing |
| Command detail | `settings/commands/{id}` | Retry (if allowed) | pending, success, failed, cancelled, dry-run |
| Pairing | `pairing` | Connect | scanning, no devices, connecting, failed, bonded |
| Sync | `sync` | Start sync | list, progress, resume, corrupt, complete |
| Confirmation | dialog | Confirm / Cancel | countdown, expired, cancel |

Navigation rules:

- Four bottom tabs; the tab bar is hidden on Welcome, Recording detail, Assistant, Pairing, Settings and Agents.
- Back from a tab returns to Home first, then exits (existing behavior).
- Deep link: notification opens `memory/{id}`; a recording citation opens `recording/{id}`.
- No route to legacy XML screens in release.

---

## 7. Localization

- Default locale: **English**. `values/strings.xml` is English; `values-ru/strings.xml` is Russian.
- `android:localeConfig="@xml/locales_config"` with `en` and `ru`; system per-app language support on API 33+; AppCompatDelegate backport for API 26–32.
- First launch with no saved choice sets `en` explicitly, regardless of system locale. The Welcome screen offers a visible `EN / RU` switch.
- All strings from resources. No hardcoded UI text. `lint` hardcoded-text check is part of CI.
- Plurals: recordings, tasks, promises, minutes, days. Dates via `DateTimeFormatter` with the active locale; relative labels (“Today”, “Yesterday”) from resources.
- AI output language: prompts include `Respond in English` / `Respond in Russian` based on the current app language. Existing summaries keep the language they were created in; re-analysis uses the current language.
- MCP tool descriptions stay English (developer-facing); returned data keeps its stored language.
- Test both locales at 320–420 dp widths; Russian strings are longer, so no fixed-width text in rows.

---

## 8. Test matrix

### Unit / JVM
- Smart schema parsers: valid, fenced, missing fields, bad JSON, length caps.
- Daily digest parser.
- Archive repository/migration (Robolectric or existing Android test): v2 → v3, delete cascade, FTS.
- MCP protocol: initialize, tools/list, tools/call, errors, auth, rate limit, body limit.
- Reminder scheduler with fake clock.
- Chat context builder and citation dedupe.
- Localization date/plural helpers.

### Android instrumented
- Compose navigation, bottom tabs, back stack.
- Home live/idle/empty/error; recording detail transitions; memory save/remind; assistant send; Pin MCP states.
- Pairing with fake GATT (existing `FakeGattTransport`), sync resume, command confirmation.
- MCP service start/stop and notification; local HTTP server on device if feasible.
- Locale switch re-creates UI with the right strings.

### Manual acceptance
1. Pair a pin, capture 30 s, get live partials, final transcript, card, tasks and suggested memory.
2. Toggle a task done; save a memory; set a reminder; receive the notification; open the memory.
3. Ask “What did we decide about the launch?”; answer cites the correct recording.
4. Enable AI access; add `open-pin` to Claude Code or Codex; list recordings, read one, search, list tasks; rotate token and confirm the old token fails.
5. Switch to Russian; verify Home, detail, memory, assistant, pin and settings; switch back.
6. Turn on airplane mode / disconnect the pin; verify offline capture, sync resume, empty/error states.
7. Trigger an app-policy command; confirm/cancel the blocking dialog; verify audit and no auto-retry.
8. Run TalkBack through Home → detail → memory → assistant; all controls labeled.
9. Dark theme pass; no below-AA text.
10. Upgrade from v2 DB; no data loss.

### Performance budgets
- Cold start to Home ≤ 2.0 s on a mid-range phone.
- Recording list scroll ≥ 55 fps.
- Analyze a 5-minute transcript ≤ 8 s p50 (provider dependent); UI remains responsive.
- MCP `list_recordings` ≤ 300 ms for 100 rows; `search_archive` ≤ 500 ms.
- No Room/network on the main thread.

---

## 9. Risks & mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| Compose rewrite breaks BLE/service behavior | High | Keep legacy UI until parity; reuse `PinLinkManager`/`HubServices`; fake GATT tests; cutover behind debug flag. |
| Smart analysis JSON is malformed | Medium | Tolerant parser, strict schema, error + manual retry; never save half-parsed cards. |
| Provider not configured | Medium | Teaching empty state; manual analyze CTA; no dead buttons. |
| MCP exposed on a public network | High | Local-only policy, bearer token, Wi-Fi-only guard, body/rate limits, audit, read-only v1. |
| Token leaks via logs/UI | High | Keystore storage, masked UI, no token logging, constant-time compare, rotate action. |
| Background service killed | Medium | Foreground service + notification; START_NOT_STICKY; UI explains server is off. |
| Reminders delayed by Doze | Low | Inexact alarms documented; no exact-alarm permission; reschedule on boot. |
| Russian copy overflows | Medium | Resource-only strings, plural tests, screenshots at 320/390 dp, flexible rows. |
| DB migration loses data | High | Additive migration test from v2; no destructive fallback. |
| Analysis sends private text to provider | High | One-time consent, auto-analyze toggle, provider copy, no vendor cloud, local archive remains source of truth. |
| Too many settings return | Medium | Grouped settings rows; one primary per screen; advanced sections collapsed. |
| Commissioner lacks a glyph | Low | Verify Cyrillic/Latin; fallback to system sans if a glyph is missing. |

---

## 10. Execution order & milestones

### M0 — Foundation and visual shell (2–3 days)
FND-01..08, DS-01..03 skeleton, a Compose “Hello” screen with B tokens, EN/RU switch, `mcp` module skeleton.
**Demo:** debug build opens the B-styled shell; switch EN/RU; tests green.

### M1 — Data + smart vertical slice (4–5 days)
DATA-01..05, SMART-01..04, UI-01, UI-04 (Home), UI-05, UI-06 with real sessions and fake analysis where needed.
**Demo:** capture → transcript → card/tasks on Home and detail.

### M2 — Memory, reminders, assistant (3–4 days)
SMART-05..11, REM-01..05, UI-07, UI-08.
**Demo:** save/dismiss memory, set reminder, ask the archive with citations.

### M3 — MCP (3–4 days, can run parallel with M2 after DATA-05)
MCP-01..10, UI-09 partial (AI access).
**Demo:** MCP Inspector/Claude Code reads recordings and tasks; token rotation works.

### M4 — Pairing, Pin, Settings, Agents (4–5 days)
UI-02, UI-03, UI-09, UI-10, UI-11, UI-12, UI-13, INT-01..02.
**Demo:** full feature parity with the legacy app in Compose.

### M5 — Cutover and polish (2–3 days)
UI-14..16, INT-03..08, DS-04..06, screenshots, docs.
**Demo:** release launches Compose; legacy not reachable; EN/RU; light/dark; accessibility.

### M6 — Hardening & release (1–2 days)
INT-09..10, performance, security, docs, APK, bench checklist.
**Demo:** release candidate.

Parallel tracks:

- MCP can start after DATA-05 and run beside M2/M4.
- Design-system components can be built while DATA/SMART are in progress.
- Localization strings can be added screen by screen; the final lint pass is in M5.

---

## 11. Definition of done

- [x] Compose app launches from `MainActivity`; no legacy XML route in release.
- [x] Welcome explains the product; Home, Recordings, Recording detail, Memory, Assistant, Pin, Settings, Agents and pairing are implemented.
- [x] Smart analysis, tasks, memory, reminders, day recap and chat work with a configured provider and degrade gracefully without one (provider path stub-tested; a real provider run remains an external pass).
- [x] MCP server runs in a foreground service, is local-only, authenticated, read-only, audited, and interoperates with a real MCP SDK client against the shipped server core.
- [x] English is the default; Russian is complete and switchable without restart.
- [x] Light and dark themes pass contrast; TalkBack labels and 44dp targets pass.
- [x] Existing 230 JVM + 12 Android tests remain green; the suite is now 264 JVM + 39 instrumented covering data, smart, MCP, reminders, localization and UI.
- [x] DB v2 → v3 migration preserves data; delete removes audio, text, cards, tasks, memories and FTS.
- [x] `assembleDebug`, `test`, `lintDebug` pass with JDK 17.
- [x] README, app setup, MCP guide and screenshots updated; `DESIGN.md` written from the shipped UI.
- [x] Final acceptance on emulator and hardware bench checklist (physical pin pass remains pending, as documented).

---

## 12. Open decisions (defaults, changeable)

| Decision | Default |
|---|---|
| Auto-analysis | Off until provider setup; then a one-time consent offers to enable it. Manual “Analyze” always available. |
| AI output language | Follows the current app language at analysis time; existing cards keep their language. |
| MCP writes | Not in v1. Phase 2 behind `allow_writes`. |
| Assistant placement | Opened from Home, not a fifth tab. |
| Pin + AI access | One Pin screen with a device section and an AI access section. Settings is a separate drill-in. |
| Dark theme | Supported from v3, not deferred. |
| “Connected agents” label | “Recent clients” in the build; MCP is stateless. |

---

## 13. First execution slice

When implementation starts, do this first:

1. FND-01 + FND-02 + FND-03: build environment, Compose shell, `mcp` module.
2. FND-04 + FND-08 + DS-01/02 subset: fonts, B tokens, app bar, bottom nav, primary button, empty state.
3. UI-01 + UI-04 static: Home with fake data, live/idle states, EN/RU switch.
4. Capture a screenshot of Home and compare it with the approved `refined-b.html` before building the next screen.

This proves the visual world on the real platform before the data layer expands.
