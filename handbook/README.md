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
| [Releases and CI/CD](releases.md) | The shared version, tag flow, release assets, signing secrets |
| [AI access over MCP](mcp.md) | Local server, token, client setup, tools, limits and security |
| [Privacy and threat model](privacy-and-threat-model.md) | What is protected, what is not, and the honest limits |
| [Product renders](../renders/blender/README.md) | Blender scene, materials, commands and the final pin images |

The visual system is documented in [DESIGN.md](../DESIGN.md); current captures
are in [docs/screenshots-v3](../docs/screenshots-v3/), and the Blender product
renders are in [renders/blender](../renders/blender/).

The older stage specifications, review notes and test reports are internal; the
current v3 [verification](../docs/verification-v3.md) and
[decomposition](../docs/app-v3-decomposition.md) notes are published.
