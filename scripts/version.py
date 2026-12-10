#!/usr/bin/env python3
"""Read and validate the one product version shared by the app and firmware.

The repository root `VERSION` file is the source of truth.  The Android build
reads it for `versionName`, the firmware CMake project reads it for the ESP-IDF
app descriptor (which the DIS service then publishes over BLE), and this script
derives the Android `versionCode` and validates release tags against it.

Usage:
  python scripts/version.py
  python scripts/version.py --check
  python scripts/version.py --check-tag v0.3.0
  python scripts/version.py --github-output
  python scripts/version.py --github-env
"""
from __future__ import annotations

import argparse
import json
import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
VERSION_FILE = ROOT / "VERSION"
SEMVER = re.compile(r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$")
TAG_PREFIX = "v"


def fail(message: str) -> "NoReturn":
    print(f"version: {message}", file=sys.stderr)
    raise SystemExit(1)


def read_version() -> str:
    if not VERSION_FILE.is_file():
        fail(f"{VERSION_FILE} is missing")
    raw = VERSION_FILE.read_text(encoding="utf-8").strip()
    if not SEMVER.fullmatch(raw):
        fail(
            f"{VERSION_FILE} must contain one X.Y.Z version without a prefix "
            f"or suffix, found {raw!r}"
        )
    major, minor, patch = (int(part) for part in raw.split("."))
    if major > 255:
        fail("major must be 0..255 so the firmware status struct can carry it")
    if minor > 99 or patch > 99:
        fail("minor and patch must be 0..99 so the Android versionCode stays unique")
    code = version_code(raw)
    if not 1 <= code <= 2_100_000_000:
        fail(f"derived Android versionCode {code} is outside the allowed range")
    return raw


def version_code(version: str) -> int:
    major, minor, patch = (int(part) for part in version.split("."))
    return major * 10_000 + minor * 100 + patch


def tag_for(version: str) -> str:
    return f"{TAG_PREFIX}{version}"


def check_tree(version: str) -> None:
    """Keep the app and firmware wired to VERSION instead of copied strings."""
    checks = {
        ROOT / "app-v2" / "app" / "build.gradle.kts": [
            'rootProject.file("../VERSION")',
            "versionName = openPinVersion",
            "versionCode = openPinVersionCode",
        ],
        ROOT / "app-v2" / "mcp" / "build.gradle.kts": [
            'rootProject.file("../VERSION")',
            "OPEN_PIN_VERSION",
        ],
        ROOT / "firmware-v2" / "CMakeLists.txt": [
            "../VERSION",
            "PROJECT_VER",
        ],
        ROOT / "firmware-v2" / "main" / "ble" / "ble_nimble.c": [
            "esp_app_get_description()->version",
        ],
        ROOT / "firmware-v2" / "main" / "main.c": [
            "esp_app_get_description()->version",
        ],
    }
    for path, needles in checks.items():
        if not path.is_file():
            fail(f"expected build file {path.relative_to(ROOT)} is missing")
        text = path.read_text(encoding="utf-8")
        for needle in needles:
            if needle not in text:
                fail(
                    f"{path.relative_to(ROOT)} no longer uses the shared version: "
                    f"missing {needle!r}"
                )


def write_github_output(version: str) -> None:
    path = os.environ.get("GITHUB_OUTPUT")
    if not path:
        fail("--github-output requires GITHUB_OUTPUT")
    with open(path, "a", encoding="utf-8") as handle:
        handle.write(f"version={version}\n")
        handle.write(f"version_code={version_code(version)}\n")
        handle.write(f"tag={tag_for(version)}\n")


def write_github_env(version: str) -> None:
    path = os.environ.get("GITHUB_ENV")
    if not path:
        fail("--github-env requires GITHUB_ENV")
    with open(path, "a", encoding="utf-8") as handle:
        handle.write(f"OPENPIN_VERSION={version}\n")
        handle.write(f"OPENPIN_VERSION_CODE={version_code(version)}\n")
        handle.write(f"OPENPIN_TAG={tag_for(version)}\n")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="validate VERSION and the build wiring")
    parser.add_argument("--check-tag", metavar="TAG", help="fail unless TAG is v<VERSION>")
    parser.add_argument("--github-output", action="store_true", help="write version/version_code/tag to GITHUB_OUTPUT")
    parser.add_argument("--github-env", action="store_true", help="write OPENPIN_* values to GITHUB_ENV")
    parser.add_argument("--json", action="store_true", help="print a JSON summary instead of the bare version")
    args = parser.parse_args()

    version = read_version()
    if args.check:
        check_tree(version)
    if args.check_tag is not None and args.check_tag != tag_for(version):
        fail(
            f"tag {args.check_tag!r} does not match {VERSION_FILE.name} "
            f"({version!r}); expected {tag_for(version)!r}"
        )
    if args.check or args.check_tag is not None:
        print(
            f"version {version} ok: tag {tag_for(version)}, "
            f"Android versionCode {version_code(version)}"
        )
    elif args.json:
        print(
            json.dumps(
                {
                    "version": version,
                    "tag": tag_for(version),
                    "versionCode": version_code(version),
                }
            )
        )
    else:
        print(version)

    if args.github_output:
        write_github_output(version)
    if args.github_env:
        write_github_env(version)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
