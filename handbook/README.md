# open-pin handbook

Public product documentation. Everything here is written for someone who wants
to build, flash, pair and use the device.

| Page | Contents |
|---|---|
| [Build guide](build-guide.md) | Parts, wiring, pin map, printing notes |
| [Wiring diagram](wiring-diagram.png) | Generated from `firmware-v2/main/pinmap.h`; regenerate with `python handbook/wiring_diagram.py` |
| [Assembly instruction](assembly.md) | Tools, 17 steps with a check after each one |
| [Bring-up and bench-test checklist](bench-test.md) | Flashing, pairing, audio, offline buffer, battery, acceptance targets |
| [Bill of materials](bill-of-materials.md) | The parts list with estimated prices in USD |
| [BLE protocol reference](ble-protocol.md) | The wire format the firmware and the app actually speak |
| [App setup](app-setup.md) | Building the app, pairing, screens, provider, language, troubleshooting |
| [AI access over MCP](mcp.md) | Local server, token, client setup, tools, limits and security |
| [Privacy and threat model](privacy-and-threat-model.md) | What is protected, what is not, and the honest limits |

The visual system is documented in [DESIGN.md](../DESIGN.md); current captures
are in [docs/screenshots-v3](../docs/screenshots-v3/).

The engineering documents that drive the stages (specification, review notes,
verification report) are internal and are not published.
