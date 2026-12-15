# open-pin app design

The shipping app is Jetpack Compose. The visual world is **B · On air**: the
language of a broadcast control room reduced to a quiet phone app.

The reference is [`design-lab/refined-b.html`](design-lab/refined-b.html).
See the [Android gallery](docs/screenshots-v3/README.md) for light and dark screenshots in English and Russian.

## Principles

1. **Red is a signal, not a theme.** Broadcast red is used for the live state,
   the primary action and the current tab. Everything else is paper, ink and
   line.
2. **Square controls.** Two-pixel corners; no pills, no large radii, no floating
   cards. Rows are separated by a one-pixel rule.
3. **One authored live moment.** The on-air hero is the only screen with a red
   field and a large timer. It appears only while the pin is recording.
4. **Rows are tappable.** Actions live in a detail screen, an overflow menu or a
   single primary button, never in a row of per-item buttons.
5. **No fake data.** Empty states teach the real next step. No invented
   participants, metrics or activity.
6. **The pin owns the microphone.** The app never pretends to start capture.

## Colour tokens

Defined in `ui/.../compose/design/BTheme.kt`.

| Token | Light | Dark | Use |
|---|---|---|---|
| `paper` | `#F5F5F1` | `#0F1112` | app background |
| `surface` | `#FFFFFF` | `#171B1D` | sheets, cards, dialog |
| `ink` | `#101417` | `#F5F5F1` | primary text, lower-third band |
| `muted` | `#636B70` | `#A7AEB0` | secondary text |
| `line` | `#D4D6D2` | `#2A2F31` | one-pixel rules, borders |
| `red` | `#D32A22` | `#FF5A4E` | live, primary, active tab |
| `blue` | `#2451D6` | `#7C9AFF` | links, secondary action |
| `softRed` | `#FFF1EF` | `#2A1715` | selected chips, error banner |
| `onInk` | `#FFFFFF` | `#101417` | inverted text and playback icons |
| `onRed` | `#FFFFFF` | `#101417` | text on red |

Contrast, measured with the WCAG 2.1 formula:

| Pair | Ratio |
|---|---|
| ink / paper (light) | 16.94 |
| muted / paper (light) | 4.97 |
| red / paper (light) | 4.66 |
| blue / paper (light) | 5.96 |
| white / red (light) | 5.09 |
| ink / paper (dark) | 17.32 |
| muted / paper (dark) | 8.41 |
| red / paper (dark) | 6.15 |
| ink / red (dark) | 6.02 |

All text pairs used by the app are at or above AA for normal text. Red is never
used as body text on paper below 14 sp; the red-on-paper pair is reserved for
small labels at 15 sp semibold or larger, where the ratio passes AA.

## Typography

Commissioner (SIL OFL) is the product face. IBM Plex Mono (SIL OFL) is used only
for timers, token masks, audit latency and other machine values.

| Style | Size / line | Use |
|---|---|---|
| `display` | 42–70 / tight | live timer, Welcome title |
| `h1` | 34 | screen title, recording band |
| `h2` | 22 | section lead, memory detail |
| `title` | 15 | row title, button label |
| `body` | 13 / 20 | reading text |
| `small` | 11 | secondary copy |
| `caption` | 9–10 | metadata, row summary |
| `micro` | 8 | uppercase labels, badges |
| `mono` | 10 | time, token, latency |
| `time` | 10 tabular | clock columns |

Cyrillic is verified for both families. A missing glyph falls back to the system
sans rather than showing tofu.

## Spacing and shape

A 4 dp base grid: 4, 8, 12, 16, 20, 24. The screen gutter is 18 dp.
Corners are 2 dp for controls and 4 dp for sheets; the bottom sheet uses a 4 dp
top radius. Dividers are exactly 1 dp. Touch targets are at least 44 dp.

## Components

- **Top bar** — 56 dp minimum, title + optional subtitle, one back action,
  actions on the right, one-pixel bottom rule.
- **Bottom bar** — four tabs: Home, Recordings, Memory, Pin. 72 dp, the active
  tab is red.
- **On-air hero** — red field, “ON AIR”, large tabular timer, a 12-bar waveform,
  the line “Stop on the pin. The app can't start the mic.”
- **Row** — title, optional summary, optional meta and badge; the whole row is
  tappable, and a chevron or trailing switch carries the affordance.
- **Section header** — 15 sp semibold title with an optional text action.
- **Primary button** — red with an 8 dp radius. The secondary button uses an ink outline. Both have a 48 dp minimum touch target.
- **Chip** — 48 dp minimum height, selected state uses soft red and red text.
- **Badge** — uppercase micro label in a thin coloured rule.
- **Code row** — mono value plus a 44 dp copy action.
- **Empty state** — 18 sp title, one teaching sentence, optional single action.
- **Skeleton** — three short lines at 25–60% alpha; static when animations are
  disabled.
- **Dialog** — blocking confirmation with a countdown; destructive actions use
  red text. **Sheet** — 4 dp top radius, drag handle, bottom inset.

## Motion

Motion only explains state:

- the waveform moves while capture is live; it is static otherwise;
- the skeleton breathes while data loads;
- screen transitions use the platform default;
- `ValueAnimator.areAnimatorsEnabled()` and the system animation scale are
  respected: when animations are off, the waveform and skeleton are static.

There is no decorative bounce, parallax or looping background motion.

## Accessibility

- Every icon-only control has a content description: Back, Close, Copy, More
  actions, Send, Clear.
- Switches carry the row or endpoint name as their content description.
- Task rows use the checkbox role and expose the done state.
- Text scales with the system font setting; rows wrap rather than clip.
- The app supports 320–420 dp widths; long Russian labels use horizontal
  scrolling for chip groups.
- Dark and light themes are both checked for contrast; no text sits below AA.
- TalkBack order follows the reading order of the column.

## Screen notes

- **Welcome** — three numbered steps, a privacy line, language switch, connect
  and returning-user skip.
- **Home** — one live moment, today's rows, day recap, memory summary, ask row.
  Offline and provider-missing are teaching banners, not error walls.
- **Recordings** — search and day groups; a ready row shows the card title and
  summary, an audio-only row says so honestly.
- **Recording detail** — black lower-third band with the title; card sections,
  tasks, memory, transcript, player and overflow actions.
- **Memory** — suggestions first, saved memory by kind, archived at the bottom;
  reminders are a sheet with presets and a date/time picker.
- **Assistant** — user messages in ink, answers in a bordered surface, citation
  chips open the recording; empty state offers three real questions.
- **Pin** — device card, AI access card, recent clients, Settings and Agents.
- **Agents** — endpoints, dry-run, command history; the detail shows audit rows
  with localized actions and outcomes.
- **Settings** — provider, consent, language, theme, privacy, about.

## Locales

English is `values/`; Russian is `values-ru/`. The default locale on a fresh
install is English regardless of the system language. The in-app switch uses
`AppCompatDelegate.setApplicationLocales` and recreates the activity without a
process restart. Dates are locale-aware (`10 дек., 03:40` in Russian), plurals
use Android quantity strings, and all user-facing copy is a resource. MCP tool
descriptions stay English because they are developer-facing.
