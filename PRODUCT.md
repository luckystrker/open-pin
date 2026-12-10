# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Stack

Native Android, Kotlin. The user approved a full Jetpack Compose redesign of the app UI. The chosen visual direction is **B · On air**: red broadcast field, black lower-thirds, off-white paper, Commissioner typography. Browser-delivered HTML mockups are the review surface, not the shipping stack.

## Users

Privacy-conscious professionals who spend much of the day in meetings, calls and conversations: managers, founders, consultants and independent makers. Their job is to stay present in the conversation while still catching every decision, promise, name and date. The pin is worn on the body and used in the flow of the day, not at a desk.

Repository evidence: the README targets people who want a wearable AI secretary without an account, vendor lock-in or a vendor cloud.

## Product Purpose

open-pin is an open-source clip-on AI secretary. A physical button starts the recording; the phone transcribes it, keeps the archive, answers questions with citations, and lets the user route voice commands to their own agents. The product exists so that a conversation can become trustworthy memory without handing the archive to a vendor.

Success means the user trusts the device enough to wear it daily, can recall any conversation in seconds, and always knows which recording an answer came from.

## Positioning

Local-first memory with bring-your-own-keys AI. The pin is a BLE peripheral with no IP address and no cloud credentials; the phone owns the archive, the models and the agent gateway. An MCP server exposes the same archive to the user's own AI clients (Claude Code, Codex, Cursor) while the data stays on the phone. A neighbouring product could copy the hardware, but not truthfully copy the ownership model.

## Operating Context

- Android 10+ phone, Bluetooth 5, a pin paired over LE Secure Connections.
- Meetings, calls, walks and ad-hoc conversations, often several per day.
- OpenAI-compatible cloud providers are configured by the user; keys live in Android Keystore.
- The archive is read on the phone and through MCP from a laptop on the same network.
- The app is **English-first** with a complete Russian locale; docs are English. Language can be switched in the app without restarting.
- Recording is button-only on the pin, with a hardware LED that cannot be disabled independently.

## Capabilities and Constraints

Current: BLE pairing, live/batch transcription, local archive with FTS search and archive chat with citations, structured recording cards, extracted tasks, Memory (facts, promises, decisions) with local reminders, day recap, voice-command gateway with confirmation/dry-run/audit, offline sync, WAV playback, manual transcription, and an on-phone read-only MCP server with bearer-token auth.

Shipped in app v3: the Compose B · On air UI, English default with a complete Russian locale, light/dark themes, Welcome, Home, Recordings, Memory, Assistant, Pin, Settings, Agents and pairing/sync surfaces, plus the archive/reminder/MCP backends above.

UX contract: the first run explains the product in three steps. Home has one primary action, one live recording state, today's recordings, one memory summary, and one "Ask your archive" row. Secondary actions live in overflow. Long content (transcript, tool list, activity) is collapsed by default. Four tabs: Home, Recordings, Memory, Pin. Assistant opens from Home; the recording detail opens from a row. No fake metrics, participants or activity.

MCP is read-only in v1: list records, read a record, search the archive, list tasks/memories, read a day recap. Write tools and cloud analysis through MCP are phase 2 behind an explicit setting.

Constraints: no remote microphone activation; recording is initiated by the pin button only. No vendor cloud of ours. MCP binds to the local network and requires a bearer token. The archive must remain useful offline. Every AI action must be attributable to a recording or a user edit.

## Brand Commitments

The product name is open-pin. The interface is English-first with a Russian locale. The existing teal Material 3 look is not a brand commitment and is being replaced. The user explicitly rejected a warm cream "AI slop" palette and asked for a deliberate, non-default visual world. The approved world is **On air**: broadcast red used as the live signal, black lower-thirds, cool off-white paper, Commissioner type, square controls, one authored live moment.

## Evidence on Hand

- `README.md` — product description, principles, current screenshots.
- `docs/spec-v2.md` — architecture, privacy invariants, acceptance criteria.
- `handbook/` — protocol, MCP, threat model, build and bench docs.
- Current app screenshots under `docs/screenshots-v3/`; the design system is in `DESIGN.md`.
- Real archive/session fixtures are not available in the repo; mockup content must be labelled as synthetic where it could be mistaken for a real recording.

## Product Principles

1. **The user owns the memory.** Keys, archive and agent access stay under the user's control.
2. **Capture is physical.** The pin button and the LED are the contract; the app never pretends to be the microphone.
3. **Recall beats storage.** A saved conversation is only useful if the decision, promise or name can be found again in seconds.
4. **Agents act in the open.** Confirmation, audit and citations are product features, not settings.
5. **Calm during capture, expressive after.** The recording moment is quiet and legible; the review moment can carry personality.
6. **One primary action.** Every screen has one obvious next step; secondary actions are hidden until needed.
7. **Explain before asking.** The product explains what it is and how the pin works before requesting permissions or keys.

## Accessibility & Inclusion

Touch targets at least 44 dp, TalkBack labels on controls and state, AA contrast in light and dark themes, no state conveyed by colour alone. Russian-first copy with room for longer translations.
