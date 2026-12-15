# Releases and CI/CD

Every release is cut from a tag `vX.Y.Z`. The same version is used by the
Android app, the firmware, the GitHub release and the hardware bundle; there is
no second version string to keep in sync.

## One version

The repository root [`VERSION`](../VERSION) file is the source of truth.

| Consumer | How it gets the version |
|---|---|
| Android app | `app-v2/app/build.gradle.kts` reads `VERSION` for `versionName` and derives `versionCode` |
| MCP server | `app-v2/mcp/build.gradle.kts` generates `OPEN_PIN_VERSION` from `VERSION` |
| Firmware | `firmware-v2/CMakeLists.txt` sets ESP-IDF `PROJECT_VER` from `VERSION`; the app descriptor carries it |
| BLE DIS | `ble_nimble.c` publishes `esp_app_get_description()->version` as the firmware revision |
| Release tag | `v<VERSION>`, validated by `scripts/version.py` |
| Release assets | names include `<VERSION>` |
| Hardware bundle | includes `VERSION` and generated `START-HERE.md` |

`versionCode` is derived from SemVer so it only ever increases:

```text
versionCode = major * 10000 + minor * 100 + patch
0.3.0       = 300
1.2.3       = 10203
```

Minor and patch must stay in `0..99`. The Pin screen reads the DIS firmware
revision, so a released app and a released pin show exactly the same version.

## Cut a release

1. Bump [`VERSION`](../VERSION) in a normal pull request. Do not edit version
   strings anywhere else.
2. Make sure CI is green on `main`.
3. Tag the commit and push the tag:

   ```bash
   git checkout main
   git pull --ff-only
   git tag -a v0.3.0 -m "open-pin 0.3.0"
   git push origin v0.3.0
   ```

4. The [`release`](https://github.com/luckystrker/open-pin/blob/main/.github/workflows/release.yml)
   workflow validates the tag, builds and tests the app and firmware, packages
   the artifacts and publishes the GitHub release. A tag that does not equal
   `v<VERSION>` fails before anything is built.

Tags are release boundaries: use an annotated tag, never move or reuse one. If
a release is wrong, cut the next patch version.

## What the release workflow does

| Job | Gate / output |
|---|---|
| `version` | `VERSION` is valid, the wiring checks pass, the tag is exactly `v<VERSION>` |
| `app` | JVM tests, signed release APK if secrets exist, otherwise an explicitly named unsigned APK; signature is verified with `apksigner` |
| `firmware` | host tests, ESP-IDF v5.3.2 build of `xiao_i2s` and `xiao_mock`, app-descriptor version check, merged images and manifest |
| `publish` | enclosure geometry check, all-in-one hardware bundle, `SHA256SUMS`, generated release notes and the GitHub release |

CI ([`ci.yml`](https://github.com/luckystrker/open-pin/blob/main/.github/workflows/ci.yml))
additionally runs the target firmware build on every `main` push and pull
request, so a firmware compile break is caught before a tag, not at release
time.

## Assets

| Asset | Contents |
|---|---|
| `open-pin-hardware-X.Y.Z.zip` | Prototype bundle with v3 geometry-only 3MF files and CAD, build guide, wiring diagram, assembly, BOM, bench checklist, protocol/app/MCP/privacy docs, flashable firmware and the APK |
| `open-pin-app-X.Y.Z-release.apk` | Signed Android app (when the signing secrets are configured) |
| `open-pin-app-X.Y.Z-preview.apk` | Installable test build with a separate app ID and temporary CI signing key |
| `open-pin-app-X.Y.Z-unsigned.apk` | Fallback when no keystore is configured; not installable as a normal release |
| `open-pin-firmware-X.Y.Z.zip` | Per-variant merged image, app/bootloader/partition images, `FLASH.md` and `manifest.json` |
| `open-pin-firmware-X.Y.Z-xiao_i2s-merged.bin` | Primary hardware flash image at offset `0x0` |
| `open-pin-firmware-X.Y.Z-xiao_mock-merged.bin` | Synthetic-audio build for a board without a microphone |
| `open-pin-firmware-X.Y.Z-manifest.json` | Commit, IDF version, sizes and SHA-256 per variant |
| `SHA256SUMS` | SHA-256 of every release asset |

Inside the hardware bundle, `START-HERE.md` is the itinerary from printing to
pairing, and `SHA256SUMS` covers every file in the bundle.

## Android signing secrets

The app job looks for four repository secrets. All four are needed for a signed
APK:

| Secret | Value |
|---|---|
| `OPENPIN_KEYSTORE_BASE64` | base64 of the release keystore |
| `OPENPIN_KEYSTORE_PASSWORD` | keystore password |
| `OPENPIN_KEY_ALIAS` | key alias (for example `openpin`) |
| `OPENPIN_KEY_PASSWORD` | key password |

Create the base64 value:

```bash
# Linux
base64 -w0 release.jks > keystore.b64
```

```powershell
# Windows PowerShell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("release.jks")) |
  Set-Content -NoNewline keystore.b64
```

```bash
# macOS
base64 -i release.jks | tr -d '\n' > keystore.b64
```

Store the contents of `keystore.b64` as `OPENPIN_KEYSTORE_BASE64` in
**Settings → Secrets and variables → Actions**. Never commit the keystore or
the base64 copy.

Without the secrets the release still succeeds, but the asset is named
`-unsigned.apk` and the release notes call it out. The keystore is decoded to
the runner's temporary directory only for the duration of the build.

## Verify a download

```bash
sha256sum -c SHA256SUMS
```

Flash the merged image (see the `FLASH.md` in the firmware archive):

```bash
esptool.py --chip esp32s3 -p /dev/ttyACM0 -b 460800 \
  write_flash 0x0 open-pin-firmware-X.Y.Z-xiao_i2s-merged.bin
```

The app and the pin do not share a signing key: the APK is signed for Android,
while the firmware version is only a product version string.

## Local equivalents

The release jobs are reproducible by hand:

```bash
python scripts/version.py --check
python firmware-v2/build_all.py xiao_i2s xiao_mock
python firmware-v2/make_release.py --out dist
cd app-v2 && ./gradlew test assembleRelease
python scripts/check_enclosure.py
python scripts/package_hardware.py --dist dist --out dist --require-artifacts
```

See [build-guide](build-guide.md), [assembly](assembly.md) and
[bench-test](bench-test.md) for the physical build itself.
