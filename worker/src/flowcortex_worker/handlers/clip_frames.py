"""`clip_frames`: the frames of one clip at the given times, as one picture for a model to look at.

Only runs the server makes use it. Nothing is drawn on the picture: no letter, number or time.
Fewer than two frames is a success without a file: it says that the clip has no picture there.
That is answered only when a tool ended by itself and called the data invalid, or the clip is
shorter than the times; every other trouble fails the job, because then nobody looked.
"""

from __future__ import annotations

import io
import json
import math
import subprocess
from collections.abc import Mapping, Sequence
from itertools import pairwise
from pathlib import Path
from typing import Any

from PIL import Image

from ..contracts.media_job import MediaJob
from ..errors import PermanentError, TransientError
from ..runtime import ProcessRunner
from ..video_analysis.sheet import JPEG_QUALITY
from ..video_analysis.streams import VideoStream, last_line, read_streams, tool_failure
from . import HandlerOutcome, OutputFile

FRAMES_NAME = "frames.jpg"
FRAMES_MIME = "image/jpeg"
MIN_FRAMES = 2
MAX_FRAMES = 6
MAX_SECONDS = 60
# 4096 x 4096 at most: six frames at half that size are 75 MB before encoding.
MAX_SIDE = 4096
BAR_PX = 24
# Grey, so that a bar is told from a black scene and from the black edges of a film.
BAR_COLOUR = (128, 128, 128)

# The input has no file extension, so without a list of formats a playlist would be followed.
_LOCAL_VIDEO = ["-protocol_whitelist", "file", "-format_whitelist", "mov,matroska"]
# AVERROR_INVALIDDATA, as ffprobe reports it, and its text.
_INVALID_DATA = -1094995529
_INVALID_DATA_TEXT = b"Invalid data found when processing input"
_MACHINE_TROUBLE = (
    b"Cannot allocate memory",
    b"No space left on device",
    b"Input/output error",
    b"Resource temporarily unavailable",
)
# ffmpeg catches a stop signal and leaves with this code.
_STOPPED_EXIT = 255
# How it ends by itself on damaged data, depending on its release and on how much is damaged. It
# leaves with the same codes when it lacks a feature: only its text tells the two apart.
_DAMAGED_EXITS = (1, 69, 183)


def handle(job: MediaJob, inputs: Mapping[str, Path], processes: ProcessRunner) -> HandlerOutcome:
    if set(inputs) != {"video"}:
        raise PermanentError(
            "contract_violation",
            f"clip_frames needs exactly one input with key 'video' (got {sorted(inputs)})",
        )
    at_ms = _times(job.params.get("atMs"))
    video = inputs["video"]
    stream = _picture_stream(video, processes)
    frames = _frames(video, stream, at_ms, processes) if stream is not None else []
    files: list[OutputFile] = []
    if len(frames) >= MIN_FRAMES:
        encoded = io.BytesIO()
        lay_out(frames).save(encoded, format="JPEG", quality=JPEG_QUALITY)
        files.append(OutputFile(FRAMES_NAME, FRAMES_MIME, encoded.getvalue()))
    return HandlerOutcome(data={"frames": len(frames)}, files=files)


def lay_out(frames: Sequence[Image.Image]) -> Image.Image:
    """Same-sized frames in time order, left to right and then down, with flat bars between them.

    Two columns for a wide clip, one row for an upright one. With an odd number of wide frames
    the last place is filled with the colour of the bars, so it does not look like a frame.
    """
    width, height = frames[0].size
    cols = 2 if width >= height else len(frames)
    rows = math.ceil(len(frames) / cols)
    sheet = Image.new(
        "RGB",
        (cols * (width + BAR_PX) - BAR_PX, rows * (height + BAR_PX) - BAR_PX),
        BAR_COLOUR,
    )
    for k, frame in enumerate(frames):
        row, col = divmod(k, cols)
        sheet.paste(frame, (col * (width + BAR_PX), row * (height + BAR_PX)))
    return sheet


def _times(value: Any) -> list[int]:
    if (
        not isinstance(value, list)
        or not MIN_FRAMES <= len(value) <= MAX_FRAMES
        or any(type(at) is not int or not 0 <= at <= MAX_SECONDS * 1000 for at in value)
        or any(later <= earlier for earlier, later in pairwise(value))
    ):
        raise PermanentError(
            "contract_violation",
            f"param 'atMs' must be {MIN_FRAMES} to {MAX_FRAMES} rising whole numbers "
            f"from 0 to {MAX_SECONDS * 1000}",
        )
    return value


def _picture_stream(video: Path, processes: ProcessRunner) -> VideoStream | None:
    """The moving picture of the clip; None when the file is damaged or holds none."""
    completed = _run(
        [
            "ffprobe", "-v", "error", *_LOCAL_VIDEO,
            "-show_error", "-show_format", "-show_streams", "-of", "json", str(video),
        ],
        processes,
    )  # fmt: skip
    try:
        report = json.loads(completed.stdout)
    except ValueError:
        report = None
    if not isinstance(report, dict):
        raise tool_failure("ffprobe", f"its report could not be read (exit {completed.returncode})")
    if completed.returncode != 0:
        if (report.get("error") or {}).get("code") == _INVALID_DATA:
            return None
        raise tool_failure(
            "ffprobe",
            f"could not read the input (exit {completed.returncode}): "
            f"{last_line(completed.stderr)}",
        )
    duration_ms, stream = read_streams(report)
    if stream is None:
        return None
    if duration_ms > MAX_SECONDS * 1000:
        raise PermanentError(
            "duration_exceeded", f"the clip lasts {duration_ms} ms, over {MAX_SECONDS} s"
        )
    if max(stream.width, stream.height) > MAX_SIDE:
        raise PermanentError(
            "input_rejected",
            f"the clip is {stream.width}x{stream.height}, over {MAX_SIDE} pixels on a side",
        )
    return stream


def _frames(
    video: Path, stream: VideoStream, at_ms: Sequence[int], processes: ProcessRunner
) -> list[Image.Image]:
    """The frame on screen at each time, at half the clip's size; none after the clip's end."""
    width, height = max(1, stream.width // 2), max(1, stream.height // 2)
    # At 1000 frames a second the number of a frame is its time in ms. `trim` ends the decoding
    # after the last wanted one, and `-frames:v` bounds the answer whatever the file does.
    wanted = "+".join(f"eq(n,{at})" for at in at_ms)
    completed = _run(
        [
            "ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "error",
            # One filter chain for the whole clip: a new one, made where the size of the picture
            # changes, would count its frames from 0 again.
            *_LOCAL_VIDEO, "-reinit_filter", "0", "-i", str(video),
            "-map", f"0:{stream.index}",
            "-vf",
            f"fps=1000:start_time=0:round=up,trim=end_frame={at_ms[-1] + 1},"
            f"select='{wanted}',scale={width}:{height}:flags=area",
            "-fps_mode", "passthrough", "-frames:v", str(len(at_ms)),
            "-pix_fmt", "rgb24", "-f", "rawvideo", "-",
        ],
        processes,
    )  # fmt: skip
    damaged = completed.returncode in _DAMAGED_EXITS and _INVALID_DATA_TEXT in completed.stderr
    if completed.returncode != 0 and not damaged:
        raise tool_failure(
            "ffmpeg",
            f"could not decode the input (exit {completed.returncode}): "
            f"{last_line(completed.stderr)}",
        )
    size = width * height * 3
    return [
        Image.frombytes("RGB", (width, height), completed.stdout[k * size : (k + 1) * size])
        for k in range(len(completed.stdout) // size)
    ]


def _run(argv: list[str], processes: ProcessRunner) -> subprocess.CompletedProcess[bytes]:
    """Runs a tool; one the machine stopped or starved is retried, whatever it printed so far."""
    completed = processes.run(argv)
    if completed.returncode < 0 or completed.returncode == _STOPPED_EXIT:
        raise TransientError(f"{argv[0]} was stopped (exit {completed.returncode})")
    if any(trouble in completed.stderr for trouble in _MACHINE_TROUBLE):
        raise TransientError(f"{argv[0]} failed: {last_line(completed.stderr)}")
    return completed
