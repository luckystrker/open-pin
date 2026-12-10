# Contributing to open-pin

Thanks for considering a contribution! This project aims to be a genuinely usable open product, so please keep changes focused, tested and documented.

## Ground rules

- **English in code, comments and public documentation.** The app UI is
  Russian-first by contract (`docs/spec-v2.md`); keep user-facing copy Russian
  and put new strings in the resource files, not in Kotlin.
- **No secrets in the repo.** API keys, tokens and credentials belong in local config / keystore, never in commits, issues or logs.
- **No vendor or region lock-in.** Providers, endpoints and prices are user-configurable; documentation uses USD.
- Respect the privacy model: recording only on explicit button press, capture indicator always on while recording, archive stays on the user's device.

## Workflow

1. Open an issue describing the bug or feature (steps to reproduce / motivation).
2. Branch from `main`, keep the change scoped.
3. Add or update tests: firmware logic has host-side unit tests; the app has unit/instrumented tests; the case model has manifold/dimension checks (`scripts/check_enclosure.py`).
4. Run the checks locally and make sure CI is green.
5. Open a pull request with a clear description and, for hardware/UI changes, images or renders of the *actual* geometry/screens.

## Style

- C (firmware): ESP-IDF conventions, no dynamic allocation in audio paths, bounded buffers.
- Kotlin (app): official style, coroutines/Flow for BLE and network, no blocking on main.
- Python (tooling): type hints where practical, standard library first.
- CadQuery (case): parametric over board variant, wall thickness and fit tolerance; every export must regenerate from the script.

## Commit messages

Imperative mood, scoped prefix: `firmware: …`, `android: …`, `enclosure: …`, `docs: …`, `ci: …`.

## Releases

`VERSION` at the repository root is the single version for the app, the
firmware and the release tag. Bump it in a normal pull request; do not edit
version strings in individual modules. Maintainers tag `vX.Y.Z` only after
`main` is green — the release workflow validates the tag and publishes the
APK, firmware, checksums and the all-in-one hardware bundle. See
[handbook/releases.md](handbook/releases.md).

## Licensing

By contributing you agree your contributions are licensed under the MIT license of this repository.