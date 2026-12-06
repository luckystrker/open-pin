#!/usr/bin/env python3
"""Build the open-pin v2 firmware variants with ESP-IDF v5.3.

  xiao_i2s   XIAO ESP32-S3, real I2S audio, NimBLE peripheral  (primary)
  xiao_mock  XIAO ESP32-S3, synthetic audio, NimBLE peripheral
  qemu_mock  radio-less console variant for QEMU (no BT, no PSRAM)

Every variant gets its own -DSDKCONFIG so the generated configuration cannot
leak between them, and the stale generated file is deleted before each run
because SDKCONFIG_DEFAULTS does not override an existing sdkconfig.

Usage: python firmware-v2/build_all.py [variant ...]   (default: all)
"""
import os
import shutil
import subprocess
import sys

os.environ.pop("MSYSTEM", None)
os.environ.pop("MSYS", None)
IDF = os.environ.get("IDF_PATH", r"C:\Espressif\esp-idf")
FW = os.path.dirname(os.path.abspath(__file__))

VARIANTS = {
    "xiao_i2s": "sdkconfig.defaults;sdkconfig.xiao;sdkconfig.i2s;sdkconfig.nimble",
    "xiao_mock": "sdkconfig.defaults;sdkconfig.xiao;sdkconfig.mock;sdkconfig.nimble",
    "qemu_mock": "sdkconfig.defaults;sdkconfig.qemu",
}


def build(name):
    defaults = VARIANTS[name]
    build_dir = os.path.join(FW, f"build_{name}")
    # Generated defaults never override an existing file, so start clean.
    for stale in ("sdkconfig", "sdkconfig.old"):
        path = os.path.join(build_dir, stale)
        if os.path.exists(path):
            os.remove(path)

    inner = (f'call "{IDF}\\export.bat" >nul && cd /d "{FW}" && '
             f'idf.py -B build_{name} -DSDKCONFIG="{build_dir}\\sdkconfig" '
             f'-DSDKCONFIG_DEFAULTS="{defaults}" build')
    print(f"=== {name} ===", flush=True)
    r = subprocess.call(inner, shell=True)
    print(f"=== {name}: {'PASS' if r == 0 else 'FAIL'} (exit {r}) ===", flush=True)
    return r


def clean(name):
    build_dir = os.path.join(FW, f"build_{name}")
    if os.path.isdir(build_dir):
        shutil.rmtree(build_dir, ignore_errors=True)


def main():
    args = sys.argv[1:]
    if args and args[0] == "--clean":
        for n in (args[1:] or list(VARIANTS)):
            clean(n)
        return 0
    names = args or list(VARIANTS)
    results = {}
    for n in names:
        if n not in VARIANTS:
            sys.exit(f"unknown variant {n}; choose from {list(VARIANTS)}")
        results[n] = build(n)
    print("\nBUILD SUMMARY")
    for n, r in results.items():
        print(f"  {n}: {'PASS' if r == 0 else 'FAIL'}")
    sys.exit(0 if all(r == 0 for r in results.values()) else 1)


if __name__ == "__main__":
    main()
