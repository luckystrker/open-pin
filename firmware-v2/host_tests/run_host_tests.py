#!/usr/bin/env python3
"""Build + run the open-pin v2 host unit tests.

Compiles the transport-abstracted core (firmware-v2/core) plus test_main.c with
a host C compiler and runs the resulting binary. No radio, no ESP-IDF: this is
the V2-SIM-01 path.

Environment:
  OPENPIN_CC   full compiler command, e.g. `python -m ziglang cc`. When set it
               is used verbatim, so a runner can pin the exact compiler.
  CJSON_DIR    directory holding cJSON.c and cJSON.h. Defaults to the copy
               vendored in third_party/cJSON.
  IDF_PATH     used only when CJSON_DIR is unset and the vendored copy is
               missing; the script then looks in $IDF_PATH/components/json/cJSON.

Without OPENPIN_CC the compiler is resolved as cc, then gcc, then clang, then
`python -m ziglang cc` when the ziglang package is importable.

Usage: python firmware-v2/host_tests/run_host_tests.py
"""
import os
import hashlib
from pathlib import Path
import shlex
import shutil
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, ".."))
CORE = os.path.join(ROOT, "core")
VENDORED_CJSON = os.path.join(HERE, "third_party", "cJSON")
OUT = os.path.join(HERE, "build_host")
EXE_SUFFIX = ".exe" if os.name == "nt" else ""


def cjson_dir() -> str:
    """Where cJSON.c / cJSON.h live; the vendored copy wins."""
    explicit = os.environ.get("CJSON_DIR")
    if explicit:
        return explicit
    if os.path.isfile(os.path.join(VENDORED_CJSON, "cJSON.c")):
        return VENDORED_CJSON
    idf = os.environ.get("IDF_PATH")
    if idf:
        return os.path.join(idf, "components", "json", "cJSON")
    return VENDORED_CJSON


def compiler() -> list[str]:
    pinned = os.environ.get("OPENPIN_CC")
    if pinned:
        return shlex.split(pinned)
    for name in ("cc", "gcc", "clang"):
        found = shutil.which(name)
        if found:
            return [found]
    try:
        import ziglang  # noqa: F401
        return [sys.executable, "-m", "ziglang", "cc"]
    except ImportError:
        sys.exit(
            "No host C compiler found: install one, `pip install ziglang`, "
            "or set OPENPIN_CC"
        )


def main() -> int:
    cjson = cjson_dir()
    if not os.path.isfile(os.path.join(cjson, "cJSON.c")):
        sys.exit(f"cJSON not found at {cjson} (set CJSON_DIR)")
    os.makedirs(OUT, exist_ok=True)
    exe = os.path.join(OUT, "openpin_v2_host_tests" + EXE_SUFFIX)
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
        os.path.join(cjson, "cJSON.c"),
    ]
    # Invalidate cached driver objects as well as core objects on ABI changes.
    headers = sorted(Path(CORE).glob("*.h"))
    abi = hashlib.sha256(b"".join(p.read_bytes() for p in headers)).hexdigest()[:16]
    cmd = compiler() + [
        f"-DOPENPIN_CORE_ABI=0x{abi}ULL",
        "-O1", "-std=c11", "-Wall", "-Wextra", "-Wno-unused-parameter",
        "-I", CORE, "-I", cjson, "-o", exe,
    ] + srcs
    print("CJSON:", cjson)
    print("BUILD:", " ".join(cmd))
    built = subprocess.run(cmd)
    if built.returncode != 0:
        return built.returncode
    print("RUN:", exe)
    return subprocess.run([exe]).returncode


if __name__ == "__main__":
    raise SystemExit(main())
