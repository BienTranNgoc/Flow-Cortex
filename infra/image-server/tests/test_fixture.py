"""The fixture engine: deterministic PNGs of the exact size, no image library."""

from __future__ import annotations

import struct
import sys
import zlib
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import server


def chunks(data: bytes) -> dict[bytes, bytes]:
    out: dict[bytes, bytes] = {}
    pos = 8
    while pos < len(data):
        (length,) = struct.unpack(">I", data[pos : pos + 4])
        kind = data[pos + 4 : pos + 8]
        payload = data[pos + 8 : pos + 8 + length]
        (crc,) = struct.unpack(">I", data[pos + 8 + length : pos + 12 + length])
        assert crc == zlib.crc32(kind + payload)
        out[kind] = out.get(kind, b"") + payload
        pos += 12 + length
    return out


def test_png_has_the_exact_size_and_a_complete_pixel_stream() -> None:
    (image,) = server.FixtureEngine().generate("a cat", 1, 1344, 768, 1)
    assert image.startswith(b"\x89PNG\r\n\x1a\n")
    parts = chunks(image)
    width, height, depth, color = struct.unpack(">IIBB", parts[b"IHDR"][:10])
    assert (width, height, depth, color) == (1344, 768, 8, 2)
    assert len(zlib.decompress(parts[b"IDAT"])) == height * (1 + width * 3)
    assert b"IEND" in parts


def test_count_and_distinct_images_per_index() -> None:
    images = server.FixtureEngine().generate("a cat", 3, 64, 64, 1)
    assert len(images) == 3
    assert len(set(images)) == 3


def test_same_seed_same_bytes_different_seed_different_bytes() -> None:
    engine = server.FixtureEngine()
    first = engine.generate("a cat", 1, 64, 64, 5)
    again = engine.generate("a cat", 1, 64, 64, 5)
    assert first == again
    assert first != engine.generate("a cat", 1, 64, 64, 6)


def test_every_listed_size_renders() -> None:
    for size in server.ALLOWED_SIZES:
        width, height = (int(v) for v in size.split("x"))
        (image,) = server.FixtureEngine().generate("x", 1, width, height, 0)
        assert struct.unpack(">II", image[16:24]) == (width, height)
