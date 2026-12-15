#!/usr/bin/env python3
"""Download the pinned GigaAM streaming test inputs into a local fixture directory."""
import argparse
import hashlib
from pathlib import Path
import re
import subprocess
import tempfile
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
MODEL = ROOT / "app-v2/speech/src/main/kotlin/com/openpin/speech/ModelFiles.kt"
AUDIO = "https://cdn.chatwm.opensmodel.sberdevices.ru/GigaAM/example.wav"
AUDIO_SHA = "d8aaaa18a5098d7c6de0595ae7ac1e64cacd0d4022af3595213bdaf23be77e69"


def fetch(url, target, digest):
    checksum = hashlib.sha256()
    if target.exists():
        with target.open("rb") as source:
            while chunk := source.read(1024 * 256):
                checksum.update(chunk)
        if checksum.hexdigest() != digest:
            raise ValueError(f"{target} already exists with different contents")
        return
    print(f"Downloading {target.name}", flush=True)
    with tempfile.TemporaryDirectory(dir=target.parent) as work:
        temp = Path(work) / "download"
        with urllib.request.urlopen(url, timeout=60) as source, temp.open("xb") as out:
            while chunk := source.read(1024 * 256):
                checksum.update(chunk)
                out.write(chunk)
        if checksum.hexdigest() != digest:
            raise ValueError(f"Bad checksum for {target.name}")
        temp.rename(target)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    folder = parser.parse_args().directory
    folder.mkdir(exist_ok=True, parents=True)
    spec = MODEL.read_text(encoding="utf-8")
    assets = re.findall(r'Asset\("([^"]+)", \d+, "([a-f0-9]{64})"\)', spec)
    rev = re.search(r'"([a-f0-9]{40})/rnnt-streaming-640ms/"', spec)
    if not rev or len(assets) != 5:
        raise ValueError("Check model manifest format")
    base = f"https://huggingface.co/ai-babai/gigaam-v4-onnx/resolve/{rev[1]}/rnnt-streaming-640ms/"
    for name, digest in assets:
        fetch(base + name, folder / name, digest)
    fetch(AUDIO, folder / "example.wav", AUDIO_SHA)
    if not (folder / "sample.pcm").exists():
        subprocess.run(["ffmpeg", "-loglevel", "error", "-n", "-i", folder / "example.wav",
                        "-ac", "1", "-ar", "16000", "-f", "s16le", folder / "sample.pcm"], check=True)


if __name__ == "__main__":
    main()
