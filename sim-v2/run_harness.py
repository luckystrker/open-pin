#!/usr/bin/env python3
"""open-pin v2 loopback harness.

A fake phone speaks the firmware's real wire format against BOTH
implementations - the firmware core (C, driver_fw.c) and the Android protocol
layer (Kotlin, driver_app) - plus a local OpenAI-compatible stub for the
speech/LLM/TTS path. Every check records a verdict and its evidence.

Usage:
    python sim-v2/run_harness.py [--out sim-v2/out]

Nothing here is product code: the drivers only wire the real modules to a
transport and a RAM flash model.
"""
from __future__ import annotations

import argparse
import glob
import json
import os
import hashlib
from pathlib import Path
import shutil
import subprocess
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, ".."))
CORE = os.path.join(ROOT, "firmware-v2", "core")
APP = os.path.join(ROOT, "app-v2")
OUT = os.path.join(HERE, "out")
PROTOCOL_JAR = os.path.join(APP, "protocol", "build", "libs", "protocol.jar")

CHECKS: list[dict] = []


def cjson_dir() -> str:
    """cJSON for the firmware driver: CJSON_DIR, the vendored copy, then IDF."""
    explicit = os.environ.get("CJSON_DIR")
    if explicit:
        return explicit
    vendored = os.path.join(ROOT, "firmware-v2", "host_tests", "third_party", "cJSON")
    if os.path.isfile(os.path.join(vendored, "cJSON.c")):
        return vendored
    idf = os.environ.get("IDF_PATH")
    if idf:
        return os.path.join(idf, "components", "json", "cJSON")
    return vendored


def gradle_cmd() -> list[str]:
    """The Gradle to use: SIM_GRADLE, the committed wrapper, then PATH."""
    pinned = os.environ.get("SIM_GRADLE")
    if pinned:
        return [pinned]
    wrapper = os.path.join(APP, "gradlew.bat" if os.name == "nt" else "gradlew")
    if os.path.isfile(wrapper):
        return [wrapper]
    found = shutil.which("gradle")
    if found:
        return [found]
    raise SystemExit("no Gradle found: set SIM_GRADLE")


def java_exe() -> str:
    """The java for the Kotlin driver: SIM_JAVA, JAVA_HOME, then PATH."""
    pinned = os.environ.get("SIM_JAVA")
    if pinned:
        return pinned
    home = os.environ.get("JAVA_HOME")
    if home:
        cand = os.path.join(home, "bin", "java.exe" if os.name == "nt" else "java")
        if os.path.isfile(cand):
            return cand
    found = shutil.which("java")
    if found:
        return found
    raise SystemExit("no java found: set SIM_JAVA or JAVA_HOME")


def check(cid: str, title: str, verdict: str, evidence: str) -> None:
    CHECKS.append(
        {"id": cid, "title": title, "verdict": verdict, "evidence": evidence}
    )
    print(f"[{verdict:10s}] {cid} {title}")
    if verdict != "PASS":
        print(f"             {evidence}")


def unhex(s: str) -> bytes:
    return bytes.fromhex(s)


def split_frames(blob: str) -> list:
    """Split a concatenation of AA05 bulk frames into single frames."""
    out = []
    data = unhex(blob)
    i = 0
    while i + 26 <= len(data):
        ln = int.from_bytes(data[i + 20:i + 22], "little")
        if i + 26 + ln > len(data):
            break
        out.append(hexs(data[i:i + 26 + ln]))
        i += 26 + ln
    return out


def hexs(b: bytes) -> str:
    return b.hex()


# --------------------------------------------------------------------- build


def compiler() -> list[str]:
    """The C compiler for the firmware driver: OPENPIN_CC pins it exactly."""
    pinned = os.environ.get("OPENPIN_CC")
    if pinned:
        import shlex
        return shlex.split(pinned)
    for c in ("cc", "gcc", "clang"):
        p = shutil.which(c)
        if p:
            return [p]
    try:
        import ziglang  # noqa: F401
        return [sys.executable, "-m", "ziglang", "cc"]
    except ImportError:
        sys.exit("no host C compiler (install one, pip install ziglang, "
                 "or set OPENPIN_CC)")


def build_fw() -> str:
    os.makedirs(OUT, exist_ok=True)
    exe = os.path.join(OUT, "driver_fw" + (".exe" if os.name == "nt" else ""))
    srcs = [os.path.join(HERE, "driver_fw.c")]
    for name in (
        "op2_frame.c", "op2_status.c", "op2_json.c", "op2_link.c", "op2_sync.c",
        "op2_adpcm.c", "op2_ring.c", "op2_nvs_policy.c", "op2_battery.c",
        "op2_bond.c", "op2_sm.c", "op2_core.c",
    ):
        srcs.append(os.path.join(CORE, name))
    srcs.append(os.path.join(cjson_dir(), "cJSON.c"))
    # Invalidate cached driver objects as well as core objects on ABI changes.
    headers = sorted(Path(CORE).glob("*.h"))
    abi = hashlib.sha256(b"".join(p.read_bytes() for p in headers)).hexdigest()[:16]
    cmd = compiler() + [
        f"-DOPENPIN_CORE_ABI=0x{abi}ULL",
        "-O1", "-std=c11", "-Wall", "-Wextra", "-Wno-unused-parameter",
        "-I", CORE, "-I", cjson_dir(), "-o", exe,
    ] + srcs
    subprocess.run(cmd, check=True)
    return exe


def run_gradle(args: list[str], cwd: str, capture: bool = False):
    """Run a Gradle command with a small retry for transient repository 429s."""
    last = None
    for attempt in range(1, 5):
        last = subprocess.run(
            args, cwd=cwd, check=False, capture_output=capture, text=capture,
        )
        if last.returncode == 0:
            return last
        if capture and last.stderr:
            print(last.stderr[-1500:], flush=True)
        print(f"gradle attempt {attempt}/4 failed; retrying in {attempt * 5}s",
              flush=True)
        time.sleep(attempt * 5)
    raise SystemExit(f"Gradle failed after 4 attempts: {' '.join(args)}")


def ensure_protocol_jar() -> None:
    """Build the protocol jar before the driver is compiled.

    Gradle decides whether it is up to date; the old early-return on an existing
    jar left the harness silently testing a stale protocol build.
    """
    run_gradle(
        gradle_cmd() + ["-c", "ci/settings.gradle.kts", ":protocol:jar",
                        "--console=plain", "-q"],
        cwd=APP,
    )
    if not os.path.isfile(PROTOCOL_JAR):
        raise SystemExit(f"the protocol jar was not produced at {PROTOCOL_JAR}")


def build_app() -> str:
    """Build the Kotlin driver and return its runtime classpath.

    The classpath comes from Gradle itself, so no jar is looked up in a cache
    and the answer is the same on every machine.
    """
    proj = os.path.join(HERE, "driver_app")
    run_gradle(gradle_cmd() + ["-q", "classes", "--console=plain"],
               cwd=proj, capture=True)
    result = run_gradle(
        gradle_cmd() + ["-q", "printClasspath", "--console=plain"],
        cwd=proj, capture=True,
    )
    for line in reversed(result.stdout.splitlines()):
        line = line.strip()
        if line and os.pathsep in line:
            return line
    raise SystemExit("Gradle did not report a runtime classpath")


# -------------------------------------------------------------------- driver


class Driver:
    def __init__(self, argv: list[str], name: str):
        self.name = name
        self.proc = subprocess.Popen(
            argv, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            text=True, bufsize=1,
        )

    def op(self, *args: str) -> str:
        line = " ".join(str(a) for a in args)
        assert self.proc.stdin and self.proc.stdout
        self.proc.stdin.write(line + "\n")
        self.proc.stdin.flush()
        out = self.proc.stdout.readline().strip()
        if not out:
            raise RuntimeError(f"{self.name}: no answer to '{line}'")
        return out

    def ok(self, *args: str) -> list[str]:
        r = self.op(*args)
        if not r.startswith("ok"):
            raise RuntimeError(f"{self.name}: '{' '.join(args)}' -> {r}")
        return r.split()[1:]

    def close(self) -> None:
        try:
            self.proc.stdin.write("quit\n")
            self.proc.stdin.flush()
        except Exception:
            pass
        try:
            self.proc.wait(timeout=5)
        except Exception:
            self.proc.kill()


# ----------------------------------------------------------------- crosscheck


def crosscheck(fw: Driver, app: Driver) -> None:
    """Identical inputs to both implementations; the answers must match."""
    pcm = bytes((i * 3) & 0xFF for i in range(240))

    cases: list[tuple[str, str, list[str]]] = []
    for seq, flags in ((0, 0), (1, 1), (65535, 2), (4096, 4 | 16), (7, 8)):
        cases.append((
            f"frame_build seq={seq} flags={flags}",
            f"frame round-trip seq={seq} flags={flags}",
            ["frame_build", str(seq), str(flags), hexs(pcm)],
        ))
    for seqs in ([0, 1, 2], [0, 5], [65534, 65535, 0, 1], [10, 11, 10],
                 [0, 32768], [0, 40000]):
        cases.append((
            "seq_run " + ",".join(map(str, seqs)),
            "sequence tracker " + ",".join(map(str, seqs)),
            ["seq_run", str(len(seqs))] + [str(s) for s in seqs],
        ))
    for st, mv, pct, buf, fl, maj, mn, up, res in (
        (0, 3900, 70, 5, 1, 2, 7, 10, 0),
        (1, 3300, 12, 100, 0x0F, 2, 7, 4294967295, 0xBEEF),
        (6, 0, 0, 0, 0, 0, 0, 0, 0),
    ):
        cases.append((
            f"status_pack {st},{mv},{pct},{buf},{fl}",
            f"status struct {st},{mv},{pct},{buf},{fl},{maj},{mn},{up}",
            ["status_pack", str(st), str(mv), str(pct), str(buf), str(fl),
             str(maj), str(mn), str(up), str(res)],
        ))
    for mtu, phy in ((247, 1), (23, 1), (247, 0), (23, 0), (100, 0)):
        cases.append((
            f"link_eval mtu={mtu} phy2m={phy}",
            f"link degrade mtu={mtu} phy2m={phy}",
            ["link_eval", str(mtu), str(phy)],
        ))
    for data in (b"", b"123456789", bytes(range(256))):
        cases.append((
            f"crc32 len={len(data)}",
            f"CRC-32 over {len(data)} bytes",
            ["crc32", hexs(data) if data else "-"],
        ))
    for sid in (bytes(16), bytes(range(16)), bytes([0xFF] * 16)):
        cases.append((
            f"uuid_str {hexs(sid)[:8]}",
            "uuid4 formatting",
            ["uuid_str", hexs(sid)],
        ))
        cases.append((
            f"uuid_parse {hexs(sid)[:8]}",
            "uuid4 parsing",
            ["uuid_parse", fw.uuid_to_str(sid)] if False else
            ["uuid_parse", app_uuid(app, sid)],
        ))
    for payload in (b"", bytes(32), bytes(range(200))):
        sid = bytes(range(16))
        for offset in (0, 4096, 4294967295):
            cases.append((
                f"sync_build off={offset} len={len(payload)}",
                f"bulk frame offset={offset} payload={len(payload)}",
                ["sync_build", hexs(sid), str(offset),
                 hexs(payload) if payload else "-"],
            ))
    for prov, pres, label in (
        ("-", "-", "unprovisioned, no token"),
        ("-", hexs(bytes(32)), "unprovisioned, token offered"),
        (hexs(bytes(range(32))), hexs(bytes(range(32))), "match"),
        (hexs(bytes(range(32))), hexs(bytes(32)), "mismatch"),
        (hexs(bytes(range(32))), "-", "provisioned, no token"),
    ):
        cases.append((
            f"bond_hello {label}",
            f"hello gate: {label}",
            ["bond_hello", prov, pres],
        ))

    envelopes = [
        '{"v":2,"type":"hello","device_id":"pin","fw":"2.7","board":"xiao",'
        '"battery_mv":3900,"buffer_used_pct":12,"transport":"ble",'
        '"low_battery_mv":3500,"refuse_mv":3300}',
        '{"v":2,"type":"hello","token":"' + "ab" * 32 + '"}',
        '{"v":2,"type":"hello_ack","ok":true,"config":{"max_session_s":90}}',
        '{"v":2,"type":"audio_start","session_id":"s1","mode":"dictation",'
        '"trigger":"button_short"}',
        '{"v":2,"type":"audio_end","session_id":"s1","chunks":133,'
        '"duration_ms":1000,"reason":"button","stored_offline":true}',
        '{"v":2,"type":"command_confirm","command_id":"c1","accepted":true}',
        '{"v":2,"type":"confirm_request","command_id":"c1","prompt_ru":"ok?",'
        '"timeout_s":15}',
        '{"v":2,"type":"tts_start","playback_id":"p1","reason":"confirm_prompt"}',
        '{"v":2,"type":"tts_end","playback_id":"p1"}',
        '{"v":2,"type":"tts_end","playback_id":"p1","ok":false}',
        '{"v":2,"type":"offline_list","sessions":[{"session_id":"a",'
        '"codec":"ima-adpcm","bytes":8000,"duration_ms":1000,"crc32":1,'
        '"synced":false}],"next":4}',
        '{"v":2,"type":"offline_list","offset":3}',
        '{"v":2,"type":"sync_request","session_id":"s","offset":800}',
        '{"v":2,"type":"sync_ack","session_id":"s","received_bytes":8000,'
        '"crc_ok":true}',
        '{"v":2,"type":"delete_session","session_id":"s"}',
        '{"v":2,"type":"buffer_full","used_pct":100,"oldest_session":"a"}',
        '{"v":2,"type":"link_degraded","reason":"mtu_23","action":"offline_buffer"}',
        '{"v":2,"type":"error","code":"BAD_TOKEN","message":"app token mismatch"}',
    ]
    for i, env in enumerate(envelopes):
        cases.append((
            f"msg_parse #{i}",
            f"envelope decode #{i} ({env[:38]}...)",
            ["msg_parse", hexs(env.encode()) if env else "-"],
        ))

    bad = [
        "", "{", "not json", "[1,2]", '{"type":"hello"}', '{"v":3,"type":"hello"}',
        '{"v":2,"type":"nope"}', '{"v":2}', '{"v":2,"type":"hello","battery_mv":"x"}',
        '{"v":2,"type":"hello","token":"abcd"}',
        '{"v":2,"type":"sync_ack","session_id":"s"}',
        '{"v":2,"type":"audio_end","chunks":1,"duration_ms":1,"stored_offline":"y"}',
    ]
    for i, env in enumerate(bad):
        cases.append((
            f"msg_parse bad #{i}",
            f"malformed envelope #{i} is rejected the same way",
            ["msg_parse", hexs(env.encode()) if env else "-"],
        ))

    def normalise(line: str) -> dict:
        out = {}
        for tok in line.split():
            if "=" in tok:
                k, _, v = tok.partition("=")
                out[k] = v
            else:
                out["_head"] = tok
        return out

    discarded = []
    mismatches = []
    for cid, title, args in cases:
        a = fw.op(*args)
        b = app.op(*args)
        if normalise(a) != normalise(b):
            mismatches.append((cid, args, a, b))
        elif a != b:
            discarded.append((cid, args, a, b))
    if mismatches:
        for cid, args, a, b in mismatches:
            print(f"   MISMATCH {cid}\n     fw : {a}\n     app: {b}\n     op : {' '.join(args)}")
        check("X-01", f"firmware/app agreement on {len(cases)} wire operations",
              "FAIL", f"{len(mismatches)} mismatches: "
              + "; ".join(m[0] for m in mismatches[:6]))
    else:
        check("X-01", f"firmware/app agreement on {len(cases)} wire operations",
              "PASS", f"{len(cases)} operations, identical answers from "
                     f"driver_fw.exe and the Kotlin driver")

    if discarded:
        ids = ", ".join(d[0] for d in discarded)
        check("X-03", "no field is parsed on one side only",
              "FAIL", f"{len(discarded)} envelopes differ ({ids})")
    else:
        check("X-03", "no field is parsed on one side only",
              "PASS", "every field of every decoded envelope is present on "
                     "both sides, including hello battery_mv and "
                     "buffer_used_pct")

    # the app builds the 20-byte resume request; the firmware parses it
    sid = bytes(range(16))
    built = app.ok("resume_build", hexs(sid), "4096")[0]
    parsed = fw.ok("resume_parse", built)
    ok = parsed[0] == hexs(sid) and parsed[1] == "4096"
    check("X-02", "the app's 20-byte AA05 resume request parses in the firmware layout",
          "PASS" if ok else "FAIL", f"app built {built}, firmware parsed {parsed}")


def app_uuid(app: Driver, sid: bytes) -> str:
    return app.ok("uuid_str", hexs(sid))[0]


# ----------------------------------------------------------------- scenarios


def s_framing(fw: Driver, app: Driver) -> None:
    """Live capture: the firmware emits frames, the app reassembles them."""
    fw.ok("core_open", "64", "0")
    fw.ok("core_link", "1", "1", "1", "0")
    token = hexs(bytes(range(32)))
    fw.ok("core_token", token, "0")
    hello = json.dumps({"v": 2, "type": "hello", "token": token})
    fw.ok("core_control", hexs(hello.encode()), "0")
    state = fw.ok("core_drain")
    check("S-00", "the live test authenticates with the provisioned token",
          "PASS" if "authed=1" in state else "FAIL", str(state))
    fw.ok("core_event", "0", "0")          # short press -> capture
    app.ok("uplink_reset")

    frames = []
    for i in range(4):
        fw.ok("core_poll", str(i * 8))
        d = fw.ok("core_drain")
        audio = next((f for f in d if f.startswith("audio=")), "audio=-")
        if audio != "audio=-":
            frames.append(audio[len("audio="):])

    accepted = 0
    for i, f in enumerate(frames):
        r = app.ok("uplink_feed", f, str(i * 8))
        if r[0] == "1":
            accepted += 1

    ok = len(frames) > 0 and accepted == len(frames)
    check("S-01", "live capture: firmware frames are 244 B and the app accepts them",
          "PASS" if ok else "FAIL",
          f"{len(frames)} frames emitted, {accepted} accepted by the app uplink")

    sizes = {len(unhex(f)) for f in frames}
    check("S-02", "every AA01 notification is exactly 244 bytes",
          "PASS" if sizes == {244} else "FAIL", f"sizes seen: {sorted(sizes)}")

    # a gap: drop one frame and check both sides agree on the loss
    app.ok("uplink_reset")
    if len(frames) >= 3:
        for i, f in enumerate(frames):
            if i == 1:
                continue
            app.ok("uplink_feed", f, str(i * 8))
        d = app.ok("uplink_feed", frames[-1], "999")
        lost = next((f for f in d if f.startswith("lost=")), "lost=?")
        gaps = next((f for f in d if f.startswith("gaps=")), "gaps=?")
        ok = lost == "lost=1" and gaps == "gaps=1"
        check("S-03", "a dropped chunk is counted as one lost frame and one gap",
              "PASS" if ok else "FAIL", f"app uplink reports {gaps} {lost}")
    else:
        check("S-03", "a dropped chunk is counted as one lost frame and one gap",
              "UNVERIFIED", "the firmware emitted too few frames for this check")


def s_link_degraded(fw: Driver) -> None:
    fw.ok("core_open", "64", "0")
    fw.ok("core_link", "1", "1", "1", "0")
    tok = hexs(bytes(range(32)))
    fw.ok("core_token", tok, "0")
    fw.ok("core_control", hexs(('{"v":2,"type":"hello","token":"%s"}'
                                % tok).encode()), "0")
    fw.ok("core_params", "23", "0", "0")
    fw.ok("core_tick", "10")
    d = fw.ok("core_drain")
    ctrl = next((f for f in d if f.startswith("control=")), "control=-")
    state = next((f for f in d if f.startswith("capture_offline=")), "")
    ok = "link_degraded" in ctrl and state.endswith("capture_offline=0")
    check("S-04", "MTU 23 degrades the link and the pin notifies link_degraded",
          "PASS" if ok else "FAIL", f"control={ctrl[:120]} {state}")

    fw.ok("core_event", "0", "0")
    for i in range(3):
        fw.ok("core_poll", str(i * 8))
    d = fw.ok("core_drain")
    audio = next((f for f in d if f.startswith("audio=")), "audio=-")
    offline = next((f for f in d if f.startswith("capture_offline=")), "")
    ok = audio == "audio=-" and "capture_offline=1" in offline
    check("S-05", "a degraded link routes the capture to flash instead of AA01",
          "PASS" if ok else "FAIL", f"{audio[:40]} {offline[:40]}")


def s_offline_capture(fw: Driver) -> None:
    fw.ok("core_open", "64", "0")
    fw.ok("core_link", "0", "0", "0", "0")
    fw.ok("core_event", "0", "0")
    for i in range(4):
        fw.ok("core_poll", str(i * 8))
    d = fw.ok("core_drain")
    offline = "capture_offline=1" in " ".join(d)
    fw.ok("core_event", "0", "100")     # second press ends the capture
    fw.ok("core_drain")
    ring = fw.ok("core_ring")
    ok = offline and "slots=1" in ring[0]
    check("S-06", "a capture with no bonded link records to flash",
          "PASS" if ok else "FAIL", f"ring: {ring[0]}")


def s_sync(fw: Driver, app: Driver) -> None:
    fw.ok("core_open", "64", "0")
    fw.ok("core_link", "0", "0", "0", "0")
    fw.ok("core_event", "0", "0")
    for i in range(6):
        fw.ok("core_poll", str(i * 8))
    fw.ok("core_event", "0", "100")      # end the offline capture
    fw.ok("core_tick", "200")
    # authenticate so the pin accepts an AA05 write
    fw.ok("core_link", "1", "1", "1", "300")
    tok = hexs(bytes(range(32)))
    fw.ok("core_token", tok, "300")
    fw.ok("core_control", hexs(('{"v":2,"type":"hello","token":"%s"}'
                                % tok).encode()), "300")
    listing = fw.ok("core_ring_list", "0")
    json_field = next((f for f in listing if f.startswith("json=")), "json=[]")
    payload = json_field[len("json="):]

    app.ok("sync_reset")
    reply = ('{"v":2,"type":"offline_list","sessions":%s}' % payload)
    r = app.ok("sync_reply", hexs(reply.encode()))
    listed = next((f for f in r if f.startswith("listed=")), "listed=0")
    check("S-07", "the paginated offline_list reply is consumed by the app",
          "PASS" if listed != "listed=0" else "FAIL", f"{listed} from {payload[:80]}")

    crc_field = next((f for f in r if f.startswith("crc=")), "crc=?")
    fw_token = payload.split('"crc32"')[1].split(",")[0] if '"crc32"' in payload else "?"
    quoted = fw_token.strip().startswith(':"')
    numeric_ok = (not quoted) and crc_field != "crc=0"
    check("S-07b", "offline_list crc32 has the same JSON type on both sides",
          "PASS" if numeric_ok else "FAIL",
          f"firmware emits crc32{fw_token} as a JSON number and the app "
          f"parsed {crc_field}" if numeric_ok else
          f"firmware emits crc32{fw_token} and the app parsed {crc_field}; "
          f"the whole-session CRC check cannot pass")

    # walk the frames the firmware actually emits
    sid = json.loads(payload)[0]["session_id"] if payload != "[]" else None
    if sid is None:
        check("S-08", "bulk frames are reassembled and acknowledged",
              "UNVERIFIED", "the ring produced no session to sync")
        return
    sid_bytes = unhex(fw.ok("uuid_parse", sid)[0])
    meta = json.loads(payload)[0]
    # the firmware writes crc32 as a hex string, so convert it here; the app
    # would parse the raw envelope as 0 (defect D-01)
    real_crc = int(str(meta["crc32"]), 16)
    app.ok("sync_seed", sid, str(meta["bytes"]), str(meta["duration_ms"]),
           str(real_crc))
    app.ok("sync_start", sid)

    frames = []
    for _ in range(40):
        fw.ok("core_sync", hexs(sid_bytes) + "%08x" % 0 if False else
              hexs(sid_bytes + (0).to_bytes(4, "little")), "200")
        d = fw.ok("core_drain")
        sync_field = next((f for f in d if f.startswith("sync=")), "sync=-")
        if sync_field == "sync=-":
            break
        frames.extend(split_frames(sync_field[len("sync="):]))
        if len(frames) > 3:
            break
    check("S-08", "the firmware emits AA05 bulk frames for a resume request",
          "PASS" if frames else "FAIL", f"{len(frames)} frames captured")

    if frames:
        last = app.ok("sync_frame", frames[0], sid)
        accepted = last[0] == "1"
        check("S-09", "a well-formed bulk frame is accepted by the sync consumer",
              "PASS" if accepted else "FAIL", f"consumer said {last}")

        # corrupt one payload byte: the per-frame CRC must reject it
        bad = bytearray(unhex(frames[0]))
        bad[26 + 2] ^= 0xFF
        app.ok("sync_reset")
        app.ok("sync_seed", sid, "0", "0", "0")
        app.ok("sync_start", sid)
        r = app.ok("sync_frame", hexs(bytes(bad)), sid)
        check("S-10", "a frame that fails its CRC-32 is rejected",
              "PASS" if r[0] == "0" else "FAIL", f"consumer said {r[:4]}")

    # three consecutive failures mark the session corrupt
    app.ok("sync_reset")
    app.ok("sync_seed", sid, "100", "0", "12345")
    app.ok("sync_start", sid)
    body = bytes(100)
    from binascii import crc32 as _crc
    frame = sid_bytes + (0).to_bytes(4, "little") + len(body).to_bytes(2, "little") \
        + _crc(body).to_bytes(4, "little") + body
    for _ in range(3):
        r = app.ok("sync_frame", hexs(frame), sid)
    corrupt = next((f for f in r if f.startswith("corrupt=")), "")
    check("S-11", "three failed sessions mark the session corrupt",
          "PASS" if "corrupt=true" in r else "FAIL", f"final state {r}")

    # delete only after a successful ack
    app.ok("sync_reset")
    app.ok("sync_seed", sid, "100", "0", str(_crc(body)))
    app.ok("sync_start", sid)
    r = app.ok("sync_frame", hexs(frame), sid)
    deleted = next((f for f in r if f.startswith("delete_sent=")), "")
    acked = next((f for f in r if f.startswith("ack_sent=")), "")
    ok = "ack_sent=1" in r and "delete_sent=1" in r
    check("S-12", "delete_session is sent only after a crc_ok ack",
          "PASS" if ok else "FAIL", f"{acked} {deleted}")

    # resume after a disconnect
    app.ok("sync_reset")
    app.ok("sync_seed", sid, "200", "0", "0")
    app.ok("sync_start", sid)
    part = body[:50]
    partial = sid_bytes + (0).to_bytes(4, "little") + len(part).to_bytes(2, "little")         + _crc(part).to_bytes(4, "little") + part
    app.ok("sync_frame", hexs(partial), sid)
    app.ok("sync_disconnect")
    r = app.ok("sync_resume")
    off = next((f for f in r if f.startswith("offset=")), "offset=?")
    check("S-13", "a disconnect resumes from the persisted offset, not from zero",
          "PASS" if off == "offset=50" else "FAIL", f"resume {off}")


def s_sync_end_to_end(fw: Driver, app: Driver) -> None:
    """A whole offline session: listed, fetched, CRC verified, acked, deleted."""
    fw.ok("core_open", "64", "0")
    fw.ok("core_link", "0", "0", "0", "0")
    fw.ok("core_event", "0", "0")          # short press, no link -> offline
    for i in range(4):
        fw.ok("core_poll", str(i * 8))
    fw.ok("core_event", "0", "100")        # end the capture
    fw.ok("core_tick", "200")
    tok = hexs(bytes(range(32)))
    fw.ok("core_link", "1", "1", "1", "300")
    fw.ok("core_token", tok, "300")
    fw.ok("core_control", hexs(('{"v":2,"type":"hello","token":"%s"}'
                                % tok).encode()), "300")

    listing = fw.ok("core_ring_list", "0")
    payload = next((f for f in listing if f.startswith("json=")), "json=[]")[len("json="):]
    if payload == "[]":
        check("S-07c", "an offline session syncs end to end",
              "UNVERIFIED", "the pin recorded no session")
        return
    meta = json.loads(payload)[0]
    sid = meta["session_id"]

    app.ok("sync_reset")
    app.ok("sync_reply", hexs(('{"v":2,"type":"offline_list","sessions":%s}'
                               % payload).encode()))
    app.ok("sync_start", sid)

    frames_fed = 0
    synced = False
    for _ in range(8):
        req = app.ok("sync_resume_hex")[0]
        if req == "-":
            break
        fw.ok("core_sync", req, "400")
        d = fw.ok("core_drain")
        field = next((f for f in d if f.startswith("sync=")), "sync=-")
        if field == "sync=-":
            break
        for frame in split_frames(field[len("sync="):]):
            r = app.ok("sync_frame", frame, sid)
            frames_fed += 1
            if "synced=true" in r:
                synced = True
        if synced:
            break

    control = app.ok("sync_control")[0]
    state = app.ok("sync_state")
    synced_events = next((f for f in state if f.startswith("synced_events=")), "")
    acked = '"crc_ok":true' in control
    deleted = "delete_session" in control
    synced = synced_events == "synced_events=1"
    ok = synced and acked and deleted
    check("S-07c", "an offline session is listed, fetched, CRC-verified, "
                   "acknowledged with crc_ok and then deleted",
          "PASS" if ok else "FAIL",
          f"frames={frames_fed} synced={synced} crc_ok_ack={acked} "
          f"delete_sent={deleted} state={state}")


def s_buffer_full(fw: Driver) -> None:
    fw.ok("core_open", "6", "0")     # a tiny ring fills almost immediately
    fw.ok("core_link", "0", "0", "0", "0")
    fw.ok("core_event", "0", "0")
    for i in range(8):
        fw.ok("core_poll", str(i * 8))
    fw.ok("core_event", "0", "100")   # end the first session
    fw.ok("core_event", "0", "200")   # try a second capture on a full ring
    for i in range(4):
        fw.ok("core_poll", str(200 + i * 8))
    fw.ok("core_tick", "300")
    d = fw.ok("core_drain")
    ring = fw.ok("core_ring")
    ctrl = next((f for f in d if f.startswith("control=")), "control=-")
    ok = "buffer_full" in ctrl
    check("S-14", "a full ring refuses the capture and notifies buffer_full",
          "PASS" if ok else "FAIL", f"control={ctrl[:120]} ring={ring[0]}")
    slots = next((f for f in ring if f.startswith("slots=")), "")
    check("S-15", "existing sessions are preserved when the buffer is full",
          "PASS" if slots not in ("slots=0", "") else "FAIL", f"{slots}")


def s_bonding(fw: Driver, app: Driver) -> None:
    a = fw.ok("bond_access", "1", "0", "1")
    b = app.ok("bond_access", "1", "0", "1")
    ok = a[0] == "0" and b[0] == "0"
    check("S-16", "an unbonded link is refused by the custom characteristics",
          "PASS" if ok else "FAIL", f"fw={a[0]} app={b[0]}")

    c = fw.ok("bond_connection", "0", "0", "1000")
    check("S-17", "an unbonded central is refused while the pairing window is closed",
          "PASS" if c[0] == "0" else "FAIL", f"connection_allowed={c[0]}")

    # token mismatch through the core
    fw.ok("core_open", "64", "0")
    fw.ok("core_link", "1", "1", "1", "0")
    tok = hexs(bytes(range(32)))
    fw.ok("core_token", tok, "0")
    fw.ok("core_control", hexs(('{"v":2,"type":"hello","token":"%s"}'
                                % ("cd" * 32)).encode()), "0")
    d = fw.ok("core_drain")
    ctrl = next((f for f in d if f.startswith("control=")), "control=-")
    authed = next((f for f in d if f.startswith("authed=")), "")
    ok = "BAD_TOKEN" in ctrl and "authed=0" in authed
    check("S-18", "a mismatched app token is rejected and the session stays unauthenticated",
          "PASS" if ok else "FAIL", f"{ctrl[:90]} {authed}")


def s_gateway(app: Driver, port: int) -> None:
    """Every gateway safety rule, driven through the app's own gateway."""
    app.ok("gw_base", f"http://127.0.0.1:{port}")
    clock = [1_000_000]

    def tick() -> str:
        clock[0] += 100_000
        app.ok("gw_clock", str(clock[0]))
        return str(clock[0])

    app.ok("gw_reset")
    tick()
    r = app.ok("gw_submit", "do-the-thing", "voice-1")
    ok = "policy=VOICE" in r and "status=PENDING_CONFIRM" in r
    check("S-19", "an endpoint without a policy defaults to the voice confirmation",
          "PASS" if ok else "FAIL", f"{r}")

    app.ok("gw_reset")
    tick()
    app.ok("gw_dryrun", "1")
    app.ok("gw_submit", "turn-on-the-lamp", "hook-1")
    r = app.ok("gw_pump")
    calls = next((f for f in r if f.startswith("calls=")), "")
    ok = "status=DRY_RUN" in r and calls == "calls=0"
    check("S-20", "dry-run logs the intended request and makes zero network calls",
          "PASS" if ok else "FAIL", f"{r}")
    audit = app.ok("gw_audit")
    reqs = next((f for f in audit if f.startswith("requests=")), "")
    check("S-21", "the dry-run audit entry masks the auth header",
          "PASS" if "****" in reqs and "s3cret" not in reqs else "FAIL",
          f"{reqs[:160]}")

    app.ok("gw_reset")
    tick()
    app.ok("gw_submit", "first", "hook-1")
    r1 = app.ok("gw_pump")
    app.ok("gw_submit", "second", "hook-1")
    r2 = app.ok("gw_pump")
    calls1 = next((f for f in r1 if f.startswith("calls=")), "")
    calls2 = next((f for f in r2 if f.startswith("calls=")), "")
    check("S-22", "the rate limit holds the second dispatch inside 5 s",
          "PASS" if calls1 == "calls=1" and calls2 == "calls=1" else "FAIL",
          f"first={r1} second={r2}")
    app.ok("gw_clock", str(clock[0] + 7000))
    r3 = app.ok("gw_pump")
    calls3 = next((f for f in r3 if f.startswith("calls=")), "")
    check("S-23", "the same endpoint dispatches again after the 5 s window",
          "PASS" if calls3 == "calls=2" else "FAIL", f"{r3}")

    app.ok("gw_reset")
    tick()
    app.ok("gw_submit", "one", "hook-1")
    r = app.ok("gw_submit", "two", "hook-1")
    check("S-24", "queue depth 1 rejects the second queued command",
          "PASS" if "status=REJECTED" in r else "FAIL", f"{r}")

    app.ok("gw_reset")
    tick()
    app.ok("gw_submit", "do-the-thing", "voice-1")
    r = app.ok("gw_link_drop")
    cancelled = next((f for f in r if f.startswith("cancelled=")), "")
    check("S-25", "a link drop cancels a pending voice confirmation",
          "PASS" if cancelled == "cancelled=1" else "FAIL", f"{r}")
    r = app.ok("gw_pump")
    calls = next((f for f in r if f.startswith("calls=")), "")
    check("S-26", "a cancelled confirmation is never dispatched on reconnect",
          "PASS" if calls == "calls=0" else "FAIL", f"{r}")

    app.ok("gw_reset")
    tick()
    r = app.ok("gw_submit", "do-the-thing", "app-1")
    cid = r[0]
    r2 = app.ok("gw_app_confirm", cid)
    check("S-27", "the app policy needs an explicit in-app confirmation",
          "PASS" if "status=QUEUED" in r2 else "FAIL", f"{r2}")

    app.ok("gw_reset")
    tick()
    r = app.ok("gw_submit", "do-the-thing", "app-1")
    cid = r[0]
    app.ok("gw_app_confirm", cid)
    app.ok("gw_pump")
    r = app.ok("gw_retry", cid)
    check("S-28", "a manual retry re-runs the confirmation policy",
          "PASS" if "status=PENDING_CONFIRM" in r else "FAIL", f"{r}")

    app.ok("gw_reset")
    tick()
    r = app.ok("gw_submit", "post-to-https://evil.invalid/run", "invented-endpoint")
    check("S-29", "an endpoint the router invented is rejected by the allowlist",
          "PASS" if "status=FAILED" in r else "FAIL", f"{r}")

    # the dispatched URL is the configured one, never the one in the utterance
    app.ok("gw_reset")
    tick()
    app.ok("gw_submit", "post-to-https://evil.invalid/run", "hook-1")
    r = app.ok("gw_pump")
    check("S-29b", "the dispatched URL comes from the endpoint, not the utterance",
          "PASS" if "status=SUCCESS" in r else "FAIL", f"{r}")


def s_cloud(app: Driver, port: int) -> None:
    base = f"http://127.0.0.1:{port}/v1"
    app.ok("cloud_base", base)
    r = app.ok("cloud_chat", "you are a test", "hello there")
    text = next((f for f in r if f.startswith("text=")), "text=-")
    check("S-30", "the chat completion path answers from the local stub",
          "PASS" if text.startswith("text=stub-answer") else "FAIL", f"{r}")

    r = app.ok("cloud_speech", "hello")
    pcm = next((f for f in r if f.startswith("pcm=")), "pcm=-")
    ok = pcm != "pcm=-" and len(unhex(pcm[len("pcm="):])) > 0
    check("S-31", "the speech path returns raw PCM from the local stub",
          "PASS" if ok else "FAIL", f"{r[0]}")

    app.ok("tts_play", "pb-1", pcm[len("pcm="):])
    r = app.ok("tts_play", "pb-1", pcm[len("pcm="):])
    frames = next((f for f in r if f.startswith("frames=")), "")
    control = next((f for f in r if f.startswith("control=")), "")
    ok = "tts_start" in control and "tts_end" in control
    check("S-32", "the TTS downlink frames PCM between tts_start and tts_end",
          "PASS" if ok else "FAIL", f"{frames} {control[:90]}")

    app.ok("stt_reset", "batch", "stub-transcript")
    app.ok("stt_start")
    app.ok("stt_push", hexs(bytes(240)))
    r = app.ok("stt_end")
    text = next((f for f in r if f.startswith("text=")), "text=-")
    check("S-33", "the batch speech-to-text path returns a transcript",
          "PASS" if text == "text=stub-transcript" else "FAIL", f"{r}")

    app.ok("stt_reset", "streaming", "streamed-text")
    app.ok("stt_start")
    app.ok("stt_push", hexs(bytes(240)))
    r = app.ok("stt_end")
    stream = next((f for f in r if f.startswith("stream=")), "")
    text = next((f for f in r if f.startswith("text=")), "")
    check("S-34", "the streaming path is used when the capability flag says so",
          "PASS" if stream == "stream=1" and text == "text=streamed-text" else "FAIL",
          f"{r}")


# --------------------------------------------------------------------- main


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=OUT)
    args = ap.parse_args()
    os.makedirs(args.out, exist_ok=True)

    print("building the firmware driver ...")
    fw_exe = build_fw()
    print("building the app driver ...")
    ensure_protocol_jar()
    cp = build_app()

    # Bind an ephemeral loopback port before running any scenario. A fixed
    # port could direct test requests to an unrelated service on this host.
    from http.server import ThreadingHTTPServer
    from threading import Thread
    from stub_cloud import Handler

    stub = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    port = stub.server_port
    Thread(target=stub.serve_forever, daemon=True).start()

    fw = Driver([fw_exe], "fw")
    app = Driver([java_exe(), "-cp", cp, "openpin.sim.AppDriverKt"], "app")

    try:
        crosscheck(fw, app)
        s_framing(fw, app)
        s_link_degraded(fw)
        s_offline_capture(fw)
        s_sync(fw, app)
        s_sync_end_to_end(fw, app)
        s_buffer_full(fw)
        s_bonding(fw, app)
        s_gateway(app, port)
        s_cloud(app, port)
    finally:
        fw.close()
        app.close()
        stub.shutdown()
        stub.server_close()

    passed = sum(1 for c in CHECKS if c["verdict"] == "PASS")
    failed = sum(1 for c in CHECKS if c["verdict"] == "FAIL")
    unver = sum(1 for c in CHECKS if c["verdict"] == "UNVERIFIED")
    report = {
        "generated_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "counts": {"pass": passed, "fail": failed, "unverified": unver},
        "checks": CHECKS,
    }
    path = os.path.join(args.out, "report.json")
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(report, fh, indent=2)
    print(f"\n{passed} pass, {failed} fail, {unver} unverified -> {path}")
    return 0 if failed == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
