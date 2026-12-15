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
    "handbook/wiring-v4.png",
    "handbook/local-stt.md",
    "handbook/ui-review-0.5.md",
    "enclosure/v4/README.md",
    "handbook/README.md",
    "handbook/build-guide.md",
    "handbook/assembly.md",
    "handbook/bill-of-materials.md",
    "handbook/wiring-diagram.png",
    "handbook/bench-test.md",
    "handbook/review-0.4.md",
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
    "enclosure/v4/build.py",
    "enclosure/v4/render.py",
    "scripts/card_to_wav.py",
    "firmware-v2/main/pinmap_plus.h",
    "enclosure/v3/build.py",
    "enclosure/v3/check_fit.py",
    "enclosure/v3/fit.md",
    "enclosure/v3/render.py",
    "enclosure/v3/layout.py",
    "handbook/wiring_diagram.py",
    "firmware-v2/main/pinmap.h",
]

ENCLOSURE_FILES = [
    "enclosure/v4/assembly.step",
    "enclosure/v4/checks.json",
    "enclosure/v4/studio.png",
    *(f"enclosure/v4/{part}.{fmt}" for part in ("shell", "tray", "lid", "key")
      for fmt in ("step", "stl", "3mf")),
    "enclosure/v3/assembly.step",
    "enclosure/v3/checks.json",
    "enclosure/v3/layout.png",
    "app-v2/ui/src/main/res/drawable-nodpi/pin_v3.png",
    *(f"enclosure/v3/{part}.{fmt}" for part in ("shell", "tray", "lid", "key")
      for fmt in ("step", "stl", "3mf")),
]

START_HERE = """# open-pin {version}

Choose the matching board, wiring, printed parts and firmware before ordering.

| Prototype | Controller | Audio and storage | Image |
|---|---|---|---|
| [v4 · новый корпус](enclosure/v4/README.md) | XIAO ESP32S3 Plus | Two INMP441s, microSD + flash | `xiao_dual_sd` |
| [v3 · базовая версия](handbook/build-guide.md) | XIAO ESP32S3 | One INMP441, flash | `xiao_i2s` |

Both are bench prototypes. Verify dimensions, power and the D7/Q1 recording
indicator before assembly. Slice only the four parts from your chosen version.
Back up recordings before flashing. Verify SHA256SUMS after extraction.
If firmware/ or app/ is absent, that binary is not included in this bundle.
See handbook/app-setup.md for app build instructions.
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
    app_files = sorted(dist.glob(f"open-pin-app-{version}-*.apk"))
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
            variant = path.name.removeprefix(f"open-pin-firmware-{version}-").removesuffix("-merged.bin")
            bundle.add_file(path, f"firmware/{variant}/{path.name}")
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
