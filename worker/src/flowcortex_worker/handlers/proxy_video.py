"""Single-pass low-resolution H.264 proxy for browser scrubbing."""

from __future__ import annotations

import math
from collections.abc import Mapping
from pathlib import Path

from ..contracts.media_job import MediaJob
from ..errors import PermanentError
from ..runtime import ProcessRunner
from ..video_analysis.streams import last_line, tool_failure
from ..video_ops.media import Clip, describe_output, probe_clip
from . import HandlerOutcome, OutputFile

OUTPUT_NAME = "proxy.mp4"
OUTPUT_MIME = "video/mp4"
PROXY_SHORT_SIDE = 540
PRESET = "ultrafast"
CRF = 28
AUDIO_BITRATE = "128k"
DEFAULT_FPS = 30
MAX_GOP = 240
_HLS_MAGIC = b"#EXTM3U"
_HLS_FORMATS = ("hls", "applehttp")


def proxy_size(width: int, height: int) -> tuple[int, int]:
    """Target (width, height): short side <= 540, proportional, even >= 2, never upscaled."""
    short, long_ = min(width, height), max(width, height)
    if short <= PROXY_SHORT_SIDE:
        return max(2, width - width % 2), max(2, height - height % 2)
    long_out = max(2, 2 * ((long_ * PROXY_SHORT_SIDE) // (2 * short)))
    return (PROXY_SHORT_SIDE, long_out) if width <= height else (long_out, PROXY_SHORT_SIDE)


def target_gop(fps: float) -> int:
    """One-second keyframe interval clamped to [1, MAX_GOP]."""
    if not math.isfinite(fps) or fps <= 0:
        return DEFAULT_FPS
    return min(max(1, round(fps)), MAX_GOP)


def _reject_if_hls_header(path: Path) -> None:
    if not path.is_file():
        return
    with path.open("rb") as stream:
        head = stream.read(64)
    if head.startswith(b"\xef\xbb\xbf"):
        head = head[3:]
    if head.lstrip().startswith(_HLS_MAGIC):
        raise PermanentError("input_rejected", "proxy_video does not accept HLS playlists")


def _encode_argv(
    video: Path,
    clip: Clip,
    width: int,
    height: int,
    gop: int,
    output: Path,
) -> list[str]:
    argv = [
        "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
        "-protocol_whitelist", "file",
        "-i", str(video),
        "-map", f"0:{clip.video.index}",
    ]  # fmt: skip
    if clip.has_audio:
        argv += ["-map", "0:a:0?"]
    argv += [
        "-vf", f"scale={width}:{height}:flags=lanczos,setsar=1",
        "-c:v", "libx264", "-preset", PRESET, "-crf", str(CRF),
        "-g", str(gop), "-keyint_min", str(gop), "-sc_threshold", "0",
        "-pix_fmt", "yuv420p", "-metadata:s:v:0", "rotate=0",
    ]  # fmt: skip
    argv += ["-c:a", "aac", "-b:a", AUDIO_BITRATE] if clip.has_audio else ["-an"]
    argv += ["-movflags", "+faststart", str(output)]
    return argv


def handle(
    job: MediaJob,
    inputs: Mapping[str, Path],
    processes: ProcessRunner,
    /,
) -> HandlerOutcome:
    if set(inputs) != {"video"}:
        raise PermanentError(
            "contract_violation",
            f"proxy_video needs exactly one input with key 'video' (got {sorted(inputs)})",
        )
    _ = job.params
    video = inputs["video"]
    _reject_if_hls_header(video)
    try:
        clip = probe_clip(video, processes)
    except PermanentError as exc:
        if exc.code == "probe_failed" and any(tag in exc.message.lower() for tag in _HLS_FORMATS):
            raise PermanentError(
                "input_rejected", "proxy_video does not accept HLS playlists"
            ) from exc
        raise

    out_w, out_h = proxy_size(clip.video.width, clip.video.height)
    gop = target_gop(clip.video.fps)
    output = processes.scratch_dir() / OUTPUT_NAME
    completed = processes.run(_encode_argv(video, clip, out_w, out_h, gop, output))
    if completed.returncode != 0:
        raise tool_failure(
            "ffmpeg",
            f"could not encode proxy video (exit {completed.returncode}): "
            f"{last_line(completed.stderr)}",
        )

    described = describe_output(output, processes)
    return HandlerOutcome(
        data=described,
        files=[OutputFile(name=OUTPUT_NAME, mime=OUTPUT_MIME, body=output)],
    )
