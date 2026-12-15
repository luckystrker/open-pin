# Android interface review · 0.5

The most important interaction is opening a recording after the pin stops. You should be able to tell whether audio was saved, whether recognition is working, and where the words will go before tapping anything.

This review covers the [existing screenshot gallery](../docs/screenshots-v3/README.md), Compose screens, state transitions and SQLite queries. The gallery predates these changes. The device checks below remain open.

## Keep

- Four destinations. Home answers “what is happening now?”, Recordings is the history, Memory holds commitments, and Pin owns device controls.
- Warm paper, large dark headings and a red recording surface. Keep a readable status alongside colour. Use blue for secondary information.
- Recording starts and stops on the hardware. Keep that instruction next to the timer.

## Changes in this version

| Scenario | Problem | Change |
|---|---|---|
| First use | A paired but disconnected device could show initial pairing instructions. Local users kept seeing cloud setup. | Respect the stored pairing key. Show the missing step for the selected speech mode. |
| Recording | The timer invited users to open captions when only batch processing or audio capture was available. | Offer the live sheet only when a live recognizer is configured. Otherwise show the actual capture mode. |
| Reading | An empty analysis prompt occupied the space above a hidden transcript. Retry could finish while the screen stayed empty. | Observe saved text, show progress, expand a transcript without a summary, and allow selection. Use one retry action naming the destination. |
| Searching | Only the latest 100 sessions could appear. Multiple hits could belong to one recording. | Filter before paging, count unique sessions, clear search in one tap, and load older rows in groups of 50. |
| Browsing | Identical fallback titles gave little information. Metadata was hard to read. | Use the first line of speech when there is no title. Show time, duration and state. Increase shared body, caption and badge sizes to 15, 12 and 11 sp. |
| Settings | Provider fields dominated local setup. Device settings followed the server log. | Collapse unused provider fields. Place settings below device status. Keep recent client activity visible when there is history. |
| Empty screens | Memory and endpoints offered the same action twice. Chat could accept another send during a reply. | Offer a single create action and keep drafts while sending is unavailable. |

## Follow-up · 0.6

| User task | Where to try it |
|---|---|
| Replay a phrase | Tap the text of a new GigaAM transcript. Check the highlighted phrase against the audio. |
| Recover an interrupted transfer | Under **Pin → Offline sync**, inspect the counts, resume the download or restart a corrupt transfer. |
| Keep text after exporting audio | Use the recording menu to save WAV and TXT. Remove the audio only and reopen the text. |
| Find a match | Search beyond the beginning of a long recording and open a highlighted result. |
| Manage the server | Open **Pin → Advanced**. Collapse the panel while MCP is running and verify that Stop remains available. |

See the [app guide](app-setup.md#find-listen-and-export) for the limits of each action.

## Device acceptance checklist

- [ ] On vivo X300, try first launch with no account, then reconnect a paired pin after restarting Bluetooth. Check that the selected mode survives a restart.
- [ ] Download the model, disconnect the network and try a short WAV, live speech and an offline sync. Keep the recording open until text appears. Check for duplicate transcripts.
- [ ] In cloud batch mode verify there is no live invitation. Without credentials check that retry opens Settings and explains why.
- [ ] Search beyond 100 sessions, load a second page, open a result and return. Check query, scroll position, result count and keyboard behaviour.
- [ ] Review Russian and English at 360 dp, normal and 150% font scale, in both themes. Check timer, badges, long field labels, player and bottom bar with TalkBack.
- [ ] Measure first caption latency, processing time for a ten-minute clip, battery impact and behaviour with the screen locked.
