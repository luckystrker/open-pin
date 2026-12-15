#!/usr/bin/env python3
"""Build the open-pin v2 firmware variants with ESP-IDF v5.3.

  xiao_dual_sd  XIAO ESP32-S3 Plus, dual INMP441, SDMMC, NimBLE
  xiao_i2s   XIAO ESP32-S3, real I2S audio, NimBLE peripheral  (primary)
  xiao_mock  XIAO ESP32-S3, synthetic audio, NimBLE peripheral
  qemu_mock  radio-less console variant for QEMU (no BT, no PSRAM)

Every variant gets its own -DSDKCONFIG so the generated configuration cannot
leak between them, and the stale generated file is deleted before each run
because SDKCONFIG_DEFAULTS does not override an existing sdkconfig.

The script works on Windows (call export.bat) and on POSIX (source export.sh,
or use the `espressif/idf` image where idf.py is already on PATH).

Usage: python firmware-v2/build_all.py [variant ...]   (default: all)
"""
import os
import shutil
import subprocess
import sys

IDF = os.environ.get(
    "IDF_PATH",
    r"C:\Espressif\esp-idf" if os.name == "nt" else "/opt/esp/idf",
)
FW = os.path.dirname(os.path.abspath(__file__))

VARIANTS = {
    "xiao_dual_sd": "sdkconfig.defaults;sdkconfig.xiao;sdkconfig.i2s;sdkconfig.nimble;sdkconfig.dual_sd",
    "xiao_i2s": "sdkconfig.defaults;sdkconfig.xiao;sdkconfig.i2s;sdkconfig.nimble",
    "xiao_mock": "sdkconfig.defaults;sdkconfig.xiao;sdkconfig.mock;sdkconfig.nimble",
    "qemu_mock": "sdkconfig.defaults;sdkconfig.qemu",
}


def idf_args(name: str, defaults: str) -> list[str]:
    build_dir = os.path.join(FW, f"build_{name}")
    return [
        "idf.py",
        "-B",
        f"build_{name}",
        f'-DSDKCONFIG={build_dir}{os.sep}sdkconfig',
        f'-DSDKCONFIG_DEFAULTS={defaults}',
        "build",
    ]


def build(name: str) -> int:
    defaults = VARIANTS[name]
    build_dir = os.path.join(FW, f"build_{name}")
    # Generated defaults never override an existing file, so start clean.
    for stale in ("sdkconfig", "sdkconfig.old"):
        path = os.path.join(build_dir, stale)
        if os.path.exists(path):
            os.remove(path)

    print(f"=== {name} ===", flush=True)
    if os.name == "nt":
        # export.bat needs a shell; quote every argument that may contain spaces.
        quoted = " ".join(f'"{arg}"' if " " in arg or ";" in arg else arg for arg in idf_args(name, defaults))
        inner = f'call "{IDF}\\export.bat" >nul && cd /d "{FW}" && {quoted}'
        r = subprocess.call(inner, shell=True)
    elif shutil.which("idf.py"):
        r = subprocess.call(idf_args(name, defaults), cwd=FW)
    else:
        export = os.path.join(IDF, "export.sh")
        if not os.path.isfile(export):
            sys.exit(
                f"idf.py is not on PATH and {export} does not exist; "
                "source the ESP-IDF export script or set IDF_PATH"
            )
        quoted = " ".join(shlex_quote(arg) for arg in idf_args(name, defaults))
        r = subprocess.call(
            ["bash", "-lc", f'. "{export}" >/dev/null && cd "{FW}" && {quoted}']
        )
    print(f"=== {name}: {'PASS' if r == 0 else 'FAIL'} (exit {r}) ===", flush=True)
    return r


def shlex_quote(value: str) -> str:
    if all(ch.isalnum() or ch in "._-/:=@" for ch in value):
        return value
    return "'" + value.replace("'", "'\\''") + "'"


def clean(name: str) -> None:
    build_dir = os.path.join(FW, f"build_{name}")
    if os.path.isdir(build_dir):
        shutil.rmtree(build_dir, ignore_errors=True)


def main() -> int:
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
