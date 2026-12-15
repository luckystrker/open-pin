#!/usr/bin/env python3
"""Package flashable open-pin firmware images from the ESP-IDF build trees.

The release workflow builds the variants first, then runs this script. It reads
`build_<variant>/flasher_args.json` so the offsets and flash settings always
match the build, merges the bootloader, partition table and application into a
single image at 0x0, checks that the ESP-IDF app descriptor carries the version
from the repository `VERSION` file, and writes a zip plus a manifest.

Usage (inside the espressif/idf image):
  python firmware-v2/make_release.py --out dist
  python firmware-v2/make_release.py --out dist xiao_i2s
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import struct
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
REPO = ROOT.parent
VERSION_FILE = REPO / "VERSION"
DEFAULT_VARIANTS = ("xiao_i2s", "xiao_mock", "xiao_dual_sd")
APP_DESC_OFFSET = 0x20
APP_DESC_MAGIC = 0xABCD5432
APP_DESC_VERSION_OFFSET = 0x30
APP_DESC_VERSION_SIZE = 32

FLASH_MD = """# Flashing open-pin firmware {version} ({variant})

The merged image contains the bootloader, the partition table and the
application. It is flashed at offset 0. This overwrites NVS, including bonding
and settings. Back up recordings first. Use the same app version and follow
the D7/Q1 indicator wiring in the build guide.

Use `xiao_i2s` for v3. The `xiao_dual_sd` prototype requires the ESP32S3
Plus and v4 wiring. It uses the first 8 MB of flash. The `xiao_mock` image
produces synthetic audio.

## One command

```bash
esptool.py --chip esp32s3 -p /dev/ttyACM0 -b 460800 \\
  write_flash 0x0 open-pin-firmware-{version}-{variant}-merged.bin
```

On Windows the port is usually `COM5` or similar; replace it in the command.
The XIAO must be in download mode if the port does not appear: hold **BOOT**,
tap **RESET**, release **BOOT**.

Install esptool if needed:

```bash
python -m pip install "esptool>=4.7,<5"
```

## Individual files

| File | Offset | Purpose |
|---|---|---|
| `openpin_v2.bin` | `0x10000` | application only |
| `bootloader.bin` | `0x0` | second-stage bootloader |
| `partition-table.bin` | `0x8000` | partition layout (8 MB flash) |

The application image reports firmware version **{version}** through the
Device Information Service, so the app's Pin screen shows the same version as
this release.
"""


def fail(message: str) -> "NoReturn":
    print(f"make_release: {message}", file=sys.stderr)
    raise SystemExit(1)


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def read_version() -> str:
    raw = VERSION_FILE.read_text(encoding="utf-8").strip()
    if not raw or "." not in raw:
        fail(f"{VERSION_FILE} does not contain a version")
    return raw


def app_version(image: Path) -> str:
    """Read `esp_app_desc_t.version` from the start of an ESP-IDF app image."""
    with image.open("rb") as handle:
        header = handle.read(APP_DESC_VERSION_OFFSET + APP_DESC_VERSION_SIZE)
    if len(header) < APP_DESC_VERSION_OFFSET + APP_DESC_VERSION_SIZE:
        fail(f"{image} is too short to contain an ESP-IDF app descriptor")
    magic = struct.unpack_from("<I", header, APP_DESC_OFFSET)[0]
    if magic != APP_DESC_MAGIC:
        fail(
            f"{image} does not start with an ESP-IDF app descriptor "
            f"(magic 0x{magic:08x}, expected 0x{APP_DESC_MAGIC:08x})"
        )
    raw = header[
        APP_DESC_VERSION_OFFSET : APP_DESC_VERSION_OFFSET + APP_DESC_VERSION_SIZE
    ]
    return raw.split(b"\x00", 1)[0].decode("utf-8", errors="replace")


def esptool_command() -> list[str]:
    for name in ("esptool.py", "esptool"):
        found = shutil.which(name)
        if found:
            return [found]
    return [sys.executable, "-m", "esptool"]


def merge_image(build: Path, variant: str, output: Path) -> dict:
    flasher_path = build / "flasher_args.json"
    if not flasher_path.is_file():
        fail(f"{flasher_path} is missing; build the {variant} variant first")
    flasher = json.loads(flasher_path.read_text(encoding="utf-8"))
    settings = flasher.get("flash_settings", {})
    files = sorted(flasher.get("flash_files", {}).items(), key=lambda item: int(item[0], 16))
    if not files:
        fail(f"{flasher_path} has no flash_files entries")

    cmd = esptool_command() + [
        "--chip",
        "esp32s3",
        "merge_bin",
        "-o",
        str(output),
        "--flash_mode",
        settings.get("flash_mode", "dio"),
        "--flash_freq",
        settings.get("flash_freq", "80m"),
        "--flash_size",
        settings.get("flash_size", "8MB"),
    ]
    for offset, relative in files:
        source = build / relative
        if not source.is_file():
            fail(f"missing build output {source}")
        cmd += [offset, str(source)]

    print("  " + " ".join(cmd), flush=True)
    result = subprocess.run(cmd)
    if result.returncode != 0:
        fail(f"esptool merge_bin failed for {variant} (exit {result.returncode})")
    return flasher


def idf_version() -> str:
    idf_path = os.environ.get("IDF_PATH")
    if idf_path:
        version_file = Path(idf_path) / "version.txt"
        if version_file.is_file():
            return version_file.read_text(encoding="utf-8").strip()
        try:
            return subprocess.check_output(
                ["git", "-C", idf_path, "describe", "--tags"],
                text=True,
                stderr=subprocess.DEVNULL,
            ).strip()
        except (OSError, subprocess.CalledProcessError):
            pass
    return "unknown"


def local_changes() -> bool | None:
    """Distinguish a local build from an image of the unmodified commit."""
    try:
        changes = subprocess.check_output(
            ["git", "-C", REPO, "status", "--porcelain", "--", "VERSION", "firmware-v2"],
            stderr=subprocess.DEVNULL,
        )
        return bool(changes.strip())
    except (OSError, subprocess.CalledProcessError):
        return None


def git_commit() -> str:
    try:
        return subprocess.check_output(
            ["git", "-C", REPO, "rev-parse", "HEAD"],
            text=True,
            stderr=subprocess.DEVNULL,
        ).strip()
    except (OSError, subprocess.CalledProcessError):
        return os.environ.get("GITHUB_SHA", "unknown")


def write_zip(zip_path: Path, version: str, manifest: dict, staging: Path) -> None:
    variants = manifest["variants"]
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for variant, info in variants.items():
            folder = f"open-pin-firmware-{version}/{variant}"
            for name in ("open-pin-firmware-{}-{}-merged.bin".format(version, variant),
                         "openpin_v2.bin", "bootloader.bin", "partition-table.bin"):
                path = staging / variant / name
                archive.write(path, f"{folder}/{name}")
            archive.writestr(
                f"{folder}/FLASH.md",
                FLASH_MD.format(version=version, variant=variant),
            )
        archive.writestr(
            f"open-pin-firmware-{version}/manifest.json",
            json.dumps(manifest, indent=2, sort_keys=True) + "\n",
        )


def package_variant(variant: str, version: str, out_dir: Path, staging: Path) -> dict:
    build = ROOT / f"build_{variant}"
    app_image = build / "openpin_v2.bin"
    if not app_image.is_file():
        fail(f"{app_image} is missing; build the {variant} variant first")
    embedded = app_version(app_image)
    if embedded != version:
        fail(
            f"{variant} app image reports version {embedded!r}, expected "
            f"{version!r} from VERSION; rebuild after changing VERSION"
        )

    variant_dir = staging / variant
    variant_dir.mkdir(parents=True, exist_ok=True)
    merged = variant_dir / f"open-pin-firmware-{version}-{variant}-merged.bin"
    flasher = merge_image(build, variant, merged)

    for relative, name in (
        ("openpin_v2.bin", "openpin_v2.bin"),
        ("bootloader/bootloader.bin", "bootloader.bin"),
        ("partition_table/partition-table.bin", "partition-table.bin"),
    ):
        source = build / relative
        if not source.is_file():
            fail(f"missing build output {source}")
        shutil.copy2(source, variant_dir / name)

    # A top-level merged image is convenient for a one-line flash command.
    top_level = out_dir / f"open-pin-firmware-{version}-{variant}-merged.bin"
    shutil.copy2(merged, top_level)

    return {
        "variant": variant,
        "embedded_version": embedded,
        "flash_offset": "0x0",
        "flash_settings": flasher.get("flash_settings", {}),
        "size_bytes": merged.stat().st_size,
        "sha256": sha256_file(merged),
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "variants",
        nargs="*",
        default=list(DEFAULT_VARIANTS),
        help=f"variants to package (default: {' '.join(DEFAULT_VARIANTS)})",
    )
    parser.add_argument("--out", default="dist", help="output directory (default: dist)")
    args = parser.parse_args()

    version = read_version()
    out_dir = Path(args.out)
    if not out_dir.is_absolute():
        out_dir = (REPO / out_dir).resolve()
    out_dir.mkdir(parents=True, exist_ok=True)
    staging = out_dir / f".firmware-{version}"
    if staging.exists():
        shutil.rmtree(staging)

    variants = {}
    for variant in args.variants:
        print(f"=== {variant} ===", flush=True)
        variants[variant] = package_variant(variant, version, out_dir, staging)

    manifest = {
        "product": "open-pin",
        "version": version,
        "commit": git_commit(),
        "local_changes": local_changes(),
        "idf": idf_version(),
        "chip": "esp32s3",
        "flash_mb": 8,
        "variants": variants,
    }
    manifest_path = out_dir / f"open-pin-firmware-{version}-manifest.json"
    manifest_path.write_text(json.dumps(manifest, indent=2, sort_keys=True) + "\n", encoding="utf-8")

    zip_path = out_dir / f"open-pin-firmware-{version}.zip"
    write_zip(zip_path, version, manifest, staging)
    shutil.rmtree(staging)

    print("\nPACKAGED")
    for path in sorted(out_dir.glob(f"open-pin-firmware-{version}*")):
        print(f"  {path.name}  {path.stat().st_size} bytes  sha256 {sha256_file(path)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
