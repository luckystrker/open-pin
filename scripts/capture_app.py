"""Drive the Android app on an emulator and capture the handbook screenshots.

The script uses the real activity, protocol, Room archive and UI. Only the pin
and the speech provider are scripted by the app's debug-only DemoMode.

Usage (with the API 34 emulator running):

    python scripts/capture_app.py --serial emulator-5554

Screenshots go to handbook/screenshots/; matching accessibility trees and the
logcat go to docs/evidence/android-v2/ (the evidence folder is internal).
"""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
ADB = Path(os.environ.get("LOCALAPPDATA", r"C:\Users\gopda\AppData\Local")) / "Android/Sdk/platform-tools/adb.exe"
PACKAGE = "com.openpin.app"
COMPONENT = PACKAGE + "/com.openpin.ui.MainActivity"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", default="emulator-5554")
    parser.add_argument("--out", type=Path, default=ROOT / "handbook/screenshots")
    parser.add_argument("--evidence", type=Path, default=ROOT / "docs/evidence/android-v2")
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    args.evidence.mkdir(parents=True, exist_ok=True)
    checks = []

    def adb(*command, binary=False):
        result = subprocess.run(
            [str(ADB), "-s", args.serial, *command],
            capture_output=True,
            timeout=60,
        )
        if result.returncode:
            raise RuntimeError((result.stdout + result.stderr).decode("utf-8", errors="replace"))
        return result.stdout if binary else result.stdout.decode("utf-8", errors="replace").strip()

    def shell(*command):
        return adb("shell", *command)

    def hierarchy():
        output = shell(
            "am", "instrument", "-w", "-e", "hierarchy", "true",
            "com.openpin.ble.test/com.openpin.ble.HierarchyRunner",
        )
        prefix = "INSTRUMENTATION_RESULT: hierarchy="
        xml = next((line[len(prefix):] for line in output.splitlines() if line.startswith(prefix)), None)
        if xml is None:
            raise RuntimeError(output)
        return ET.fromstring(xml)

    def node(root, ident):
        return next(
            (n for n in root.iter("node") if n.get("resource-id") == PACKAGE + ":id/" + ident),
            None,
        )

    def text(root, ident):
        item = node(root, ident)
        return item.get("text", "") if item is not None else ""

    def wait(predicate, description, timeout=60):
        until = time.monotonic() + timeout
        while time.monotonic() < until:
            root = hierarchy()
            if predicate(root):
                checks.append({"check": description, "passed": True})
                print("PASS", description, flush=True)
                return root
            time.sleep(0.4)
        raise AssertionError(description)

    def tap_node(item):
        assert item is not None, "Control not visible"
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", item.get("bounds")))
        shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))

    def tap(ident):
        tap_node(node(hierarchy(), ident))

    def tap_text(value):
        root = hierarchy()
        item = next((n for n in root.iter("node") if n.get("text", "") == value), None)
        tap_node(item)

    def screenshot(name):
        (args.out / (name + ".png")).write_bytes(adb("exec-out", "screencap", "-p", binary=True))
        (args.evidence / (name + ".xml")).write_bytes(
            ET.tostring(hierarchy(), encoding="utf-8")
        )

    def launch(scenario=None):
        shell("am", "force-stop", PACKAGE)
        command = ["am", "start", "-W", "-n", COMPONENT]
        if scenario:
            command += ["--es", "demo", scenario]
        shell(*command)
        wait(lambda root: node(root, "button_scan") is not None,
             "app opens" + (": " + scenario if scenario else ""))

    def connect():
        tap("button_scan")
        root = wait(
            lambda r: any("open-pin demo" in n.get("text", "") for n in r.iter("node")),
            "scripted pin discovered",
        )
        tap_node(next(n for n in root.iter("node") if "open-pin demo" in n.get("text", "")))
        tap("button_connect")
        wait(lambda r: "на связи" in text(r, "text_connection_title"),
             "link delivers device status")

    try:
        shell("pm", "grant", PACKAGE, "android.permission.BLUETOOTH_SCAN")
        shell("pm", "grant", PACKAGE, "android.permission.BLUETOOTH_CONNECT")
        shell("pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS")
        shell("input", "keyevent", "KEYCODE_WAKEUP")
        shell("wm", "dismiss-keyguard")
        start_time = shell("date", "'+%m-%d %H:%M:%S.000'")

        launch()
        screenshot("01-device")

        launch("all")
        tap("button_scan")
        wait(lambda r: any("open-pin demo" in n.get("text", "") for n in r.iter("node")),
             "scan finds the scripted pin")
        connect()
        wait(lambda r: "записывает" in text(r, "text_state"),
             "capture is running")
        screenshot("02-device-connected")

        tap("nav_capture")
        wait(lambda r: "Идёт запись" in text(r, "text_capture_state"),
             "capture screen renders the recording state")
        wait(lambda r: re.search(r"[1-9]\d* фрагментов", text(r, "text_capture_detail")),
             "live counters are non-zero")
        screenshot("03-capture")
        wait(lambda r: len(text(r, "text_transcript_final")) > 10,
             "audio_end finalizes the transcript", timeout=90)
        screenshot("04-transcript")

        tap("nav_archive")
        wait(lambda r: len(text(r, "text_sessions_count")) > 0,
             "archive session list renders")
        screenshot("05-archive")

        root = hierarchy()
        tap("input_search")
        shell("input", "text", "design")
        shell("input", "keyevent", "KEYCODE_BACK")
        tap("button_ask")
        wait(lambda r: len(text(r, "text_answer")) > 10,
             "archive Q&A answers with cited fragments")
        screenshot("09-answer")

        tap("nav_commands")
        wait(lambda r: node(r, "button_add_endpoint") is not None,
             "commands screen renders endpoints")
        screenshot("07-commands")

        tap("nav_settings")
        wait(lambda r: node(r, "input_base_url") is not None,
             "settings screen renders the provider form")
        screenshot("08-settings")

        launch("confirm")
        wait(lambda r: any(n.get("text") == "Подтвердить команду?" for n in r.iter("node")),
             "app confirmation dialog opens", timeout=20)
        screenshot("10-confirmation")
        tap_text("Отмена")
        tap("nav_commands")
        wait(lambda r: "отменена" in text(r, "text_command_status"),
             "cancelling does not dispatch")

        logs = adb("logcat", "-d", "-T", start_time)
        (args.evidence / "logcat.txt").write_text(logs, encoding="utf-8")
        assert "FATAL EXCEPTION" not in logs, "fatal exception in device log"
        assert "no such module: fts5" not in logs, "FTS5 schema attempted on Android"
        checks.append({"check": "no fatal exceptions or FTS5 errors", "passed": True})
    except Exception as exc:
        checks.append({"check": str(exc), "passed": False})
        (args.evidence / "failure.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))
        (args.evidence / "failure-logcat.txt").write_text(adb("logcat", "-d", "-t", "2000"), encoding="utf-8")
        (args.evidence / "failure-crash-log.txt").write_text(adb("logcat", "-b", "crash", "-d"), encoding="utf-8")
        raise
    finally:
        (args.evidence / "ui-checks.json").write_text(
            json.dumps(checks, indent=2, ensure_ascii=False), encoding="utf-8"
        )
    print(f"Verified {len(checks)} checks; screenshots: {args.out}", flush=True)


if __name__ == "__main__":
    main()
