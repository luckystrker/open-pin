#!/usr/bin/env python3
"""Build + run the open-pin v2 host unit tests.

Compiles the transport-abstracted core (firmware-v2/core) plus test_main.c with
a host C compiler and runs the resulting binary. No radio, no ESP-IDF: this is
the V2-SIM-01 path.

Compiler resolution order: cc/gcc/clang on PATH, else `python -m ziglang cc`
(pip install ziglang). cJSON comes from the ESP-IDF checkout (IDF_PATH env or
C:\\Espressif\\esp-idf).

Usage: python firmware-v2/host_tests/run_host_tests.py
"""
import os
import shutil
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, ".."))
CORE = os.path.join(ROOT, "core")
IDF = os.environ.get("IDF_PATH", r"C:\Espressif\esp-idf")
CJSON_DIR = os.path.join(IDF, "components", "json", "cJSON")
OUT = os.path.join(HERE, "build_host")


def compiler():
    for c in ("cc", "gcc", "clang"):
        p = shutil.which(c)
        if p:
            return [p]
    try:
        import ziglang  # noqa: F401
        return [sys.executable, "-m", "ziglang", "cc"]
    except ImportError:
        sys.exit("No host C compiler found; install one or `pip install --user ziglang`")


def main():
    if not os.path.isfile(os.path.join(CJSON_DIR, "cJSON.c")):
        sys.exit(f"cJSON not found at {CJSON_DIR} (set IDF_PATH)")
    os.makedirs(OUT, exist_ok=True)
    exe = os.path.join(OUT, "openpin_v2_host_tests.exe")
    srcs = [
        os.path.join(HERE, "test_main.c"),
        os.path.join(CORE, "op2_frame.c"),
        os.path.join(CORE, "op2_status.c"),
        os.path.join(CORE, "op2_json.c"),
        os.path.join(CORE, "op2_link.c"),
        os.path.join(CORE, "op2_sync.c"),
        os.path.join(CORE, "op2_adpcm.c"),
        os.path.join(CORE, "op2_ring.c"),
        os.path.join(CORE, "op2_nvs_policy.c"),
        os.path.join(CORE, "op2_battery.c"),
        os.path.join(CORE, "op2_bond.c"),
        os.path.join(CORE, "op2_sm.c"),
        os.path.join(CORE, "op2_core.c"),
        os.path.join(CJSON_DIR, "cJSON.c"),
    ]
    cmd = compiler() + [
        "-O1", "-std=c11", "-Wall", "-Wextra", "-Wno-unused-parameter",
        "-I", CORE, "-I", CJSON_DIR, "-o", exe,
    ] + srcs
    print("BUILD:", " ".join(cmd))
    r = subprocess.run(cmd)
    if r.returncode != 0:
        sys.exit(r.returncode)
    print("RUN:", exe)
    r = subprocess.run([exe])
    sys.exit(r.returncode)


if __name__ == "__main__":
    main()
