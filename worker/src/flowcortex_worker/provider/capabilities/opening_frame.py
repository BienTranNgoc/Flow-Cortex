"""Fits the opening picture of a clip to the output size and checks that the clip opens on it."""

from __future__ import annotations

import io
import tempfile
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Literal

from PIL import Image, ImageOps

from .types import _CLIP_FILENAME

# Coarse on purpose: a slight crop, scale or colour grade must not count as a difference.
GRID_WIDTH = 48
GRID_HEIGHT = 27
CELL_BREAK_DELTA = 96
BROKEN_SHARE = 0.20
_GRID_SIZE = GRID_WIDTH * GRID_HEIGHT
_FFMPEG_CPU_SECONDS = 30
# A larger mismatch would crop the product out of a square or landscape photo.
_FIT_RATIO_TOLERANCE = 0.06


@dataclass(frozen=True, slots=True)
class OpeningFrameCheck:
    verdict: Literal["ok", "broken", "unread"]
    share: float | None = None


def check_opening_frame(picture: bytes, clip: bytes, abort: Any) -> OpeningFrameCheck:
    """Compares frame 0 of the clip with the sent picture; "unread" when either cannot be read."""
    sent = _picture_grid(picture)
    return compare_grids(sent, _opening_grid(clip, abort) if sent is not None else None)


def compare_grids(sent: bytes | None, opened: bytes | None) -> OpeningFrameCheck:
    if sent is None or opened is None or len(sent) != _GRID_SIZE or len(opened) != _GRID_SIZE:
        return OpeningFrameCheck("unread")
    moved = sum(abs(a - b) > CELL_BREAK_DELTA for a, b in zip(sent, opened, strict=True))
    share = moved / _GRID_SIZE
    return OpeningFrameCheck("broken" if share >= BROKEN_SHARE else "ok", share)


def fit_opening_picture(picture: bytes, size: tuple[int, int]) -> bytes | None:
    """The picture as a JPEG of exactly this size; None when unreadable or of another shape."""
    image = _upright_picture(picture)
    if image is None:
        return None
    target_ratio = size[0] / size[1]
    if abs(image.width / image.height / target_ratio - 1) > _FIT_RATIO_TOLERANCE:
        return None
    output = io.BytesIO()
    ImageOps.fit(image, size, Image.Resampling.LANCZOS).save(output, "JPEG", quality=95)
    return output.getvalue()


def _upright_picture(picture: bytes) -> Image.Image | None:
    try:
        with Image.open(io.BytesIO(picture)) as source:
            image = ImageOps.exif_transpose(source)
            # What the vendor paints behind transparent pixels is unknown.
            if image.has_transparency_data:
                image = image.convert("RGBA")
                if image.getchannel("A").getextrema() != (255, 255):
                    return None
            return image.convert("RGB")
    except Exception:  # Pillow decoders raise many types; an unreadable picture never blocks.
        return None


def _picture_grid(picture: bytes) -> bytes | None:
    image = _upright_picture(picture)
    if image is None:
        return None
    return image.convert("L").resize((GRID_WIDTH, GRID_HEIGHT)).tobytes()


def _opening_grid(clip: bytes, abort: Any) -> bytes | None:
    try:
        with tempfile.TemporaryDirectory(prefix="flowcortex-frame-") as directory:
            source = Path(directory) / _CLIP_FILENAME
            source.write_bytes(clip)
            completed = abort.run(
                [
                    "ffmpeg",
                    "-nostdin",
                    "-hide_banner",
                    "-loglevel",
                    "error",
                    "-timelimit",
                    str(_FFMPEG_CPU_SECONDS),
                    "-protocol_whitelist",
                    "file",
                    "-i",
                    str(source),
                    "-frames:v",
                    "1",
                    "-vf",
                    f"scale={GRID_WIDTH}:{GRID_HEIGHT},format=gray",
                    "-f",
                    "rawvideo",
                    "-",
                ]
            )
    except OSError:
        return None
    return bytes(completed.stdout) if completed.returncode == 0 else None
