#!/usr/bin/env python3
"""Extract an open-pin OPC1 card recording to a new mono WAV file."""
import argparse
import struct
import wave
import zlib
from pathlib import Path

STEP = (
    7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37,
    41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173,
    190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658,
    724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
    2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894,
    6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289,
    16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
)
DELTA = (-1, -1, -1, -1, 2, 4, 6, 8)


def decode(payload):
    """Match op2_adpcm_decode, low nibble first and continuous state."""
    predictor = index = 0
    pcm = bytearray()
    for b in payload:
        for code in (b & 15, b >> 4):
            step = STEP[index]
            delta = step >> 3
            if code & 4:
                delta += step
            if code & 2:
                delta += step >> 1
            if code & 1:
                delta += step >> 2
            predictor = max(-32768, min(32767, predictor + (-delta if code & 8 else delta)))
            index = max(0, min(88, index + DELTA[code & 7]))
            pcm.extend(struct.pack("<h", predictor))
        if len(pcm) >= 32768:
            yield pcm
            pcm = bytearray()
    if pcm:
        yield pcm


def extract(source, target):
    with source.open("rb") as f:
        header = f.read(32)
        if len(header) != 32 or header[:4] != b"OPC1":
            raise ValueError("Missing or incomplete OPC1 header")
        size, crc, check = struct.unpack_from("<III", header, 20)
        if zlib.crc32(header[:28]) != check or not 0 < size <= 4800000 or size % 60:
            raise ValueError("Invalid OPC1 header")
        payload = f.read(size + 1)
        if len(payload) != size or zlib.crc32(payload) != crc:
            raise ValueError("Wrong length or payload CRC")
    with target.open("xb") as file, wave.open(file, "wb") as wav:
        wav.setparams((1, 2, 16000, size * 2, "NONE", "not compressed"))
        for block in decode(payload):
            wav.writeframesraw(block)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    try:
        extract(args.source, args.output)
    except (OSError, ValueError) as error:
        parser.error(str(error))
