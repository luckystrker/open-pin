#!/usr/bin/env python3
"""Build the all-in-one open-pin hardware bundle for a release.

The bundle is the "start here" package for someone who wants to build the
device: print projects and CAD, the public build/assembly/soldering docs, the
wiring diagram and BOM, the flashable firmware images and the Android APK.
`--dist` points at the release staging directory; when firmware archives and
APKs are present they are folded into the bundle as well.

Usage:
  python scripts/package_hardware.py --out dist
  python scripts/package_hardware.py --out dist --dist dist --require-artifacts
"""
from __future__ import annotations

import argparse
import hashlib
import re
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
VERSION_FILE = ROOT / "VERSION"
SEMVER = re.compile(r"^\d+\.\d+\.\d+$")

DOCS = [
    "handbook/README.md",
    "handbook/build-guide.md",
    "handbook/assembly.md",
    "handbook/bill-of-materials.md",
    "handbook/wiring-diagram.png",
    "handbook/bench-test.md",
    "handbook/ble-protocol.md",
    "handbook/app-setup.md",
    "handbook/mcp.md",
    "handbook/privacy-and-threat-model.md",
    "handbook/releases.md",
]

ROOT_FILES = [
    "LICENSE",
    "VERSION",
]

ENCLOSURE_SOURCE_FILES = [
    "enclosure/v2/openpin_case_v2.py",
    "enclosure/v2/openpin_assembly_v2.py",
    "enclosure/v2/openpin_modules_v2.py",
    "enclosure/v2/print/make_print_stl.py",
    "enclosure/v2/print/slice_all.py",
    "enclosure/v2/print/gcode_stats.py",
    "enclosure/v2/print/flatten_preset.py",
    "handbook/wiring_diagram.py",
]

ENCLOSURE_FILES = [
    "enclosure/v2/print/shell.3mf",
    "enclosure/v2/print/lid.3mf",
    "enclosure/v2/print/cap.3mf",
    "enclosure/v2/print/clip.3mf",
    "enclosure/v2/print/lightpipe.3mf",
    "enclosure/v2/print/plate_two_tone.3mf",
    "enclosure/v2/print/stl/shell_print.stl",
    "enclosure/v2/print/stl/lid_print.stl",
    "enclosure/v2/print/stl/cap_print.stl",
    "enclosure/v2/print/stl/clip_print.stl",
    "enclosure/v2/print/stl/lightpipe_print.stl",
    "enclosure/v2/print/SLICING.md",
    "enclosure/v2/print/slice_results.json",
    "enclosure/v2/openpin_shell_v2.step",
    "enclosure/v2/openpin_lid_v2.step",
    "enclosure/v2/openpin_cap_v2.step",
    "enclosure/v2/openpin_clip_v2.step",
    "enclosure/v2/openpin_lightpipe_v2.step",
    "enclosure/v2/openpin_assembly_v2.step",
    "enclosure/v2/openpin_shell_v2.stl",
    "enclosure/v2/openpin_lid_v2.stl",
    "enclosure/v2/openpin_cap_v2.stl",
    "enclosure/v2/openpin_clip_v2.stl",
    "enclosure/v2/openpin_lightpipe_v2.stl",
    "enclosure/v2/INTERFERENCE.md",
    "enclosure/v2/DESIGN_NOTES.md",
    "enclosure/v2/verification.json",
]

START_HERE = """# open-pin {version} — build it

This is the complete open-pin hardware bundle for version **{version}**. It
contains the print projects and CAD, the public build, wiring, assembly and
test documentation, the flashable firmware and the Android app.

> The software is complete and host/instrumented-tested. A physical pin
> (radio, microphone, battery, print fit) still needs the bench pass described
> in `handbook/bench-test.md`; this bundle does not claim a finished physical
> device.

## Build order

1. **Read the build guide** — `handbook/build-guide.md`.
2. **Buy the parts** — `handbook/bill-of-materials.md`.
3. **Print the case** — the six projects in `enclosure/v2/print/` (shell, lid,
   cap, clip, light pipe, two-tone plate), using
   `enclosure/v2/print/SLICING.md`. The STLs in `enclosure/v2/print/stl/` are
   the same parts if you slice yourself.
4. **Wire and solder** — `handbook/build-guide.md` (pin map and wiring) with
   `handbook/wiring-diagram.png`, then `handbook/assembly.md` step by step.
5. **Flash the firmware** — use the merged image in `firmware/` (see below).
6. **Install the app** — the APK in `app/` (if its name ends in
   `-unsigned.apk`, the release was built without the signing key and must be
   signed before a normal install), then follow `handbook/app-setup.md` to pair
   and provision the pin.
7. **Bench-test** — `handbook/bench-test.md`, then the acceptance targets.

## Flash the firmware

The merged image contains the bootloader, partition table and application; it
is written at offset `0x0`.

```bash
python -m pip install "esptool>=4.7,<5"
esptool.py --chip esp32s3 -p /dev/ttyACM0 -b 460800 \\
  write_flash 0x0 firmware/xiao_i2s/open-pin-firmware-{version}-xiao_i2s-merged.bin
```

On Windows use the COM port (for example `COM5`). If the port does not appear,
hold **BOOT**, tap **RESET**, release **BOOT**, then retry.

`xiao_i2s` is the normal build with the INMP441 microphone and MAX98357A
amplifier. `xiao_mock` is the same firmware with synthetic audio, useful when
the microphone is not fitted yet.

## What is where

| Path | Contents |
|---|---|
| `handbook/` | Build guide, wiring diagram, assembly, BOM, bench test, protocol, app setup, MCP, privacy, release process |
| `enclosure/v2/print/` | Sliced 3MF projects for Bambu-style slicers plus ready STLs and slicing notes |
| `enclosure/v2/*.step`, `enclosure/v2/*.stl` | Parametric CAD sources and part meshes for the 55 × 32 × 18 mm case |
| `enclosure/v2/INTERFERENCE.md` | 445-pair interference report and fit evidence |
| `enclosure/v2/openpin_*.py`, `enclosure/v2/print/*.py` | Parametric CadQuery and slicing scripts |
| `firmware/` | Merged flash images, individual images, manifest and per-variant `FLASH.md` |
| `app/` | Android release APK (signed when the release was built with the signing secrets) |
| `SHA256SUMS` | SHA-256 of every file in this bundle |

The handbook keeps its repository-relative links. Material outside this bundle
(product renders, screenshots, the source repository) is linked from the
project on GitHub.

The firmware reports version **{version}** over the Device Information Service,
so the app's Pin screen shows the same version as this release.

## Honest scope

- The app has JVM and instrumented tests; the firmware has host tests and the
  loopback harness. The hardware bench items remain open.
- The STL/3MF geometry is regenerated from the parametric scripts and checked
  for manifoldness, dimensions and interference. It has not been printed at
  scale.
- Keys and cloud providers are yours; the pin never receives a cloud key. Read
  `handbook/privacy-and-threat-model.md`.
"""


def fail(message: str) -> "NoReturn":
    print(f"package_hardware: {message}", file=sys.stderr)
    raise SystemExit(1)


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def read_version() -> str:
    raw = VERSION_FILE.read_text(encoding="utf-8").strip()
    if not SEMVER.fullmatch(raw):
        fail(f"VERSION must contain one X.Y.Z value, found {raw!r}")
    return raw


class Bundle:
    def __init__(self, path: Path, prefix: str) -> None:
        self.path = path
        self.prefix = prefix
        self.archive = zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED, compresslevel=9)
        self.checksums: dict[str, str] = {}

    def _record(self, arcname: str, digest: str) -> None:
        self.checksums[arcname] = digest

    def add_file(self, source: Path, arcname: str) -> None:
        if not source.is_file():
            fail(f"missing bundle input {source.relative_to(ROOT)}")
        self.archive.write(source, f"{self.prefix}/{arcname}")
        self._record(arcname, sha256_file(source))

    def add_bytes(self, data: bytes, arcname: str) -> None:
        self.archive.writestr(f"{self.prefix}/{arcname}", data)
        self._record(arcname, sha256_bytes(data))

    def finish(self) -> None:
        lines = [f"{digest}  {name}" for name, digest in sorted(self.checksums.items())]
        self.archive.writestr(f"{self.prefix}/SHA256SUMS", "\n".join(lines) + "\n")
        self.archive.close()


def add_docs(bundle: Bundle) -> None:
    for relative in ROOT_FILES:
        bundle.add_file(ROOT / relative, Path(relative).name)
    for relative in DOCS:
        bundle.add_file(ROOT / relative, relative)


def add_hardware(bundle: Bundle) -> None:
    for relative in ENCLOSURE_FILES:
        bundle.add_file(ROOT / relative, relative)
    for relative in ENCLOSURE_SOURCE_FILES:
        bundle.add_file(ROOT / relative, relative)


def add_dist(bundle: Bundle, dist: Path, version: str, require: bool) -> None:
    app_files = sorted(dist.glob("open-pin-app-*.apk"))
    if not app_files and require:
        fail(f"no app APK in {dist}")
    for path in app_files:
        bundle.add_file(path, f"app/{path.name}")

    firmware_zip = dist / f"open-pin-firmware-{version}.zip"
    if firmware_zip.is_file():
        with zipfile.ZipFile(firmware_zip) as archive:
            for info in archive.infolist():
                if info.is_dir() or info.filename == "SHA256SUMS":
                    continue
                relative = info.filename.split("/", 1)[1]
                bundle.add_bytes(archive.read(info), f"firmware/{relative}")
    else:
        merged = sorted(dist.glob(f"open-pin-firmware-{version}-*-merged.bin"))
        manifest = dist / f"open-pin-firmware-{version}-manifest.json"
        if not merged and require:
            fail(f"no firmware archive or merged image in {dist}")
        for path in merged:
            bundle.add_file(path, f"firmware/{path.name}")
        if manifest.is_file():
            bundle.add_file(manifest, "firmware/manifest.json")
        else:
            for path in merged:
                variant = path.name.removeprefix(
                    f"open-pin-firmware-{version}-"
                ).removesuffix("-merged.bin")
                flash = (
                    f"# Flashing open-pin firmware {version} ({variant})\n\n"
                    f"```bash\n"
                    f"esptool.py --chip esp32s3 -p /dev/ttyACM0 -b 460800 "
                    f"write_flash 0x0 {path.name}\n"
                    f"```\n"
                )
                bundle.add_bytes(
                    flash.encode("utf-8"), f"firmware/{variant}/FLASH.md"
                )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dist", default="dist", help="release staging directory with APK/firmware (default: dist)")
    parser.add_argument("--out", default="dist", help="output directory (default: dist)")
    parser.add_argument(
        "--require-artifacts",
        action="store_true",
        help="fail unless at least one APK and one firmware image were found",
    )
    args = parser.parse_args()

    version = read_version()
    dist = Path(args.dist)
    if not dist.is_absolute():
        dist = (ROOT / dist).resolve()
    out_dir = Path(args.out)
    if not out_dir.is_absolute():
        out_dir = (ROOT / out_dir).resolve()
    out_dir.mkdir(parents=True, exist_ok=True)

    name = f"open-pin-hardware-{version}.zip"
    bundle = Bundle(out_dir / name, f"open-pin-hardware-{version}")
    bundle.add_bytes(START_HERE.format(version=version).encode("utf-8"), "START-HERE.md")
    add_docs(bundle)
    add_hardware(bundle)
    if dist.is_dir():
        add_dist(bundle, dist, version, args.require_artifacts)
    elif args.require_artifacts:
        fail(f"{dist} does not exist")
    bundle.finish()

    print(f"wrote {bundle.path}  {bundle.path.stat().st_size} bytes  sha256 {sha256_file(bundle.path)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
