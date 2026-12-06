#!/usr/bin/env python3
"""Local OpenAI-compatible stub for the loopback harness.

No GPU, no internet: every response is generated here. It serves the three
shapes the app uses - chat completions, speech (raw PCM) and audio
transcriptions - plus a webhook endpoint for the agent gateway.

Usage: python sim-v2/stub_cloud.py [port]
"""
from __future__ import annotations

import json
import math
import struct
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

CALLS: list[dict] = []
PCM_RATE = 16000


def sine_pcm(seconds: float) -> bytes:
    """Deterministic 16 kHz s16le mono so the harness can hash the result."""
    n = int(PCM_RATE * seconds)
    out = bytearray()
    for i in range(n):
        v = int(12000 * math.sin(2 * math.pi * 440 * i / PCM_RATE))
        out += struct.pack("<h", v)
    return bytes(out)


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):  # keep the harness output clean
        pass

    def _read(self) -> bytes:
        n = int(self.headers.get("Content-Length", "0") or 0)
        return self.rfile.read(n) if n else b""

    def _send(self, code: int, body: bytes, ctype: str = "application/json") -> None:
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self) -> None:  # noqa: N802
        body = self._read()
        CALLS.append({"path": self.path, "len": len(body)})
        if self.path.endswith("/chat/completions"):
            payload = json.loads(body or b"{}")
            user = ""
            for m in payload.get("messages", []):
                if m.get("role") == "user":
                    user = m.get("content", "")
            text = "stub-answer:" + user[:40]
            self._send(200, json.dumps(
                {"choices": [{"message": {"role": "assistant", "content": text}}]}
            ).encode())
        elif self.path.endswith("/audio/speech"):
            payload = json.loads(body or b"{}")
            seconds = max(0.05, min(2.0, len(payload.get("input", "")) / 40.0))
            self._send(200, sine_pcm(seconds), "audio/pcm")
        elif self.path.endswith("/audio/transcriptions"):
            self._send(200, json.dumps({"text": "stub transcript"}).encode())
        elif self.path.startswith("/hook") or self.path.startswith("/app"):
            payload = json.loads(body or b"{}")
            self._send(200, json.dumps(
                {"result": {"text": "hook-done:" + str(payload.get("text", ""))[:40]}}
            ).encode())
        else:
            self._send(404, b'{"error":"not found"}')

    def do_GET(self) -> None:  # noqa: N802
        if self.path == "/calls":
            self._send(200, json.dumps(CALLS).encode())
        else:
            self._send(404, b'{"error":"not found"}')


def main() -> int:
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8765
    server = ThreadingHTTPServer(("127.0.0.1", port), Handler)
    print(f"stub listening on http://127.0.0.1:{port}", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
