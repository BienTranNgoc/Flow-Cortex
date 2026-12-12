"""Pure-Python RLE decoding and FFmpeg mask pipeline primitives."""

from __future__ import annotations

import contextlib
import os
import subprocess
import time
from collections.abc import Sequence
from pathlib import Path

from ..errors import PermanentError
from ..runtime import ProcessRunner
from ..video_analysis.streams import last_line, tool_failure

MASK_BINARIZE_THRESHOLD = 127
_DEFAULT_WAIT_TIMEOUT_S = 120.0
_STDERR_TAIL_BYTES = 4096

RleFrame = str | Sequence[int]


def parse_rle_frame(raw: object) -> list[int]:
    """Parses one 1-based row-major RLE frame (string or int list) into start/length ints."""
    nums: list[int] = []
    if isinstance(raw, str):
        for token in raw.split():
            try:
                nums.append(int(token))
            except ValueError:
                raise PermanentError(
                    "input_rejected", f"invalid RLE integer token: {token!r}"
                ) from None
    elif isinstance(raw, Sequence) and not isinstance(raw, bytes | bytearray):
        for item in raw:
            if isinstance(item, bool) or not isinstance(item, int):
                raise PermanentError(
                    "input_rejected",
                    f"RLE integer list must contain whole numbers (got {item!r})",
                )
            nums.append(item)
    else:
        raise PermanentError(
            "input_rejected",
            f"RLE frame must be a string or integer list (got {type(raw).__name__})",
        )
    if len(nums) % 2 != 0:
        raise PermanentError(
            "input_rejected",
            f"RLE frame must contain start/length pairs (got {len(nums)} values)",
        )
    return nums


def _render_runs(runs: Sequence[int], frame_size: int) -> bytes:
    frame = bytearray(frame_size)
    for start, length in zip(runs[0::2], runs[1::2], strict=True):
        begin = start - 1
        end = min(begin + length, frame_size)
        if 0 <= begin < frame_size and end > begin:
            frame[begin:end] = b"\xff" * (end - begin)
    return bytes(frame)


def decode_rle_frame(rle: RleFrame, width: int, height: int) -> bytes:
    """Decodes one 1-based row-major RLE frame into gray8 bytes, clamped to width * height."""
    if width <= 0 or height <= 0:
        raise ValueError(f"mask dimensions must be positive (got {width}x{height})")
    return _render_runs(parse_rle_frame(rle), width * height)


def _require_mov(out_path: Path) -> None:
    # MKV's 1 ms integer timebase drifts on fractional frame rates against MP4 streams.
    if out_path.suffix.lower() != ".mov":
        raise ValueError(f"FFV1 mask container must be .mov (got {out_path.name})")


def _wait_timeout(processes: ProcessRunner) -> float:
    deadline = processes.deadline_monotonic
    if deadline is None:
        return _DEFAULT_WAIT_TIMEOUT_S
    return max(0.0, deadline - time.monotonic())


def _read_stderr_tail(path: Path) -> bytes:
    try:
        with path.open("rb") as stream:
            stream.seek(0, os.SEEK_END)
            size = stream.tell()
            stream.seek(max(0, size - _STDERR_TAIL_BYTES))
            return stream.read(_STDERR_TAIL_BYTES)
    except OSError:
        return b""


def _unlink_quietly(path: Path) -> None:
    # On Windows, TerminateProcess may release redirected file handles asynchronously.
    for attempt in range(10):
        try:
            path.unlink(missing_ok=True)
            return
        except PermissionError:
            if attempt == 9:
                return
            time.sleep(0.02)
        except OSError:
            return


def _run_ffmpeg(argv: list[str], action: str, processes: ProcessRunner) -> None:
    completed = processes.run(argv)
    if completed.returncode != 0:
        raise tool_failure(
            "ffmpeg",
            f"could not {action} (exit {completed.returncode}): {last_line(completed.stderr)}",
        )


def decode_rle_to_mask_video(
    rle_frames: Sequence[RleFrame],
    width: int,
    height: int,
    fps: float,
    out_path: Path,
    processes: ProcessRunner,
) -> Path:
    """Streams clamped gray8 RLE frames into a lossless FFV1 .mov file."""
    if width <= 0 or height <= 0:
        raise ValueError(f"mask dimensions must be positive (got {width}x{height})")
    if not rle_frames:
        raise ValueError("rle_frames must not be empty")
    _require_mov(out_path)
    parsed_frames = [parse_rle_frame(frame) for frame in rle_frames]
    frame_size = width * height

    err_path = out_path.with_suffix(".decode.stderr.log")
    processes.check()
    argv = [
        "ffmpeg", "-hide_banner", "-nostats", "-loglevel", "error", "-y",
        "-f", "rawvideo", "-pix_fmt", "gray", "-s", f"{width}x{height}",
        "-r", str(fps), "-i", "-",
        "-c:v", "ffv1", "-pix_fmt", "gray",
        str(out_path),
    ]  # fmt: skip
    try:
        with err_path.open("wb") as err_handle:
            proc: subprocess.Popen[bytes] = subprocess.Popen(
                argv, stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=err_handle
            )
    except OSError:
        _unlink_quietly(err_path)
        raise

    finished = False

    def _kill() -> None:
        if not finished and proc.poll() is None:
            proc.kill()

    processes.on_kill(_kill)
    stdin = proc.stdin
    assert stdin is not None
    aborting = False
    returncode: int | None = None
    timed_out = False
    stderr = b""
    try:
        for runs in parsed_frames:
            processes.check()
            try:
                stdin.write(_render_runs(runs, frame_size))
            except OSError:
                break
    except BaseException:
        aborting = True
        raise
    finally:
        with contextlib.suppress(OSError):
            stdin.close()
        if aborting or processes.killed is not None:
            if proc.poll() is None:
                proc.kill()
            with contextlib.suppress(subprocess.TimeoutExpired):
                proc.wait(timeout=5.0)
        else:
            try:
                returncode = proc.wait(timeout=_wait_timeout(processes))
            except subprocess.TimeoutExpired:
                timed_out = True
                proc.kill()
                with contextlib.suppress(subprocess.TimeoutExpired):
                    proc.wait(timeout=5.0)
        finished = True
        stderr = _read_stderr_tail(err_path)
        _unlink_quietly(err_path)

    processes.check()
    if timed_out:
        raise PermanentError("run_timeout", "ffmpeg timed out while encoding RLE mask")
    if returncode != 0:
        raise tool_failure(
            "ffmpeg",
            f"could not encode RLE mask (exit {returncode}): {last_line(stderr)}",
        )
    return out_path


def finalize_mask(
    source_path: Path,
    width: int,
    height: int,
    fps: float,
    n_frames: int,
    out_path: Path,
    processes: ProcessRunner,
) -> Path:
    """Binarizes and nearest-neighbor scales/resamples a gray mask into an FFV1 .mov."""
    _require_mov(out_path)
    video_filter = (
        f"format=gray,lut=y='if(gt(val,{MASK_BINARIZE_THRESHOLD}),255,0)',"
        f"scale={width}:{height}:flags=neighbor,fps={fps}"
    )
    _run_ffmpeg(
        [
            "ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "error", "-y",
            "-protocol_whitelist", "file",
            "-i", str(source_path),
            "-vf", video_filter,
            "-frames:v", str(n_frames),
            "-c:v", "ffv1", "-pix_fmt", "gray",
            str(out_path),
        ],
        "finalize mask",
        processes,
    )
    return out_path


def dilate_mask(
    mask_path: Path,
    dilation_px: int,
    out_path: Path,
    processes: ProcessRunner,
) -> Path:
    """Expands a binary gray mask by `dilation_px` pixels into an FFV1 .mov."""
    if dilation_px < 0:
        raise ValueError(f"dilation_px must be >= 0 (got {dilation_px})")
    _require_mov(out_path)
    chain = ",".join(["dilation"] * dilation_px) if dilation_px > 0 else "null"
    _run_ffmpeg(
        [
            "ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "error", "-y",
            "-protocol_whitelist", "file",
            "-i", str(mask_path),
            "-vf", f"format=gray,{chain},format=gray",
            "-c:v", "ffv1", "-pix_fmt", "gray",
            str(out_path),
        ],
        "dilate mask",
        processes,
    )
    return out_path


def encode_mask_mp4(
    mask_path: Path,
    n_frames: int,
    out_path: Path,
    processes: ProcessRunner,
) -> Path:
    """Encodes a lossless H.264 MP4 mask (`libx264 -qp 0`)."""
    _run_ffmpeg(
        [
            "ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "error", "-y",
            "-protocol_whitelist", "file",
            "-i", str(mask_path),
            "-frames:v", str(n_frames),
            "-c:v", "libx264", "-qp", "0", "-pix_fmt", "yuv420p",
            "-movflags", "+faststart",
            str(out_path),
        ],
        "encode mask mp4",
        processes,
    )
    return out_path


def encode_quad_mask_mp4(
    mask_path: Path,
    n_frames: int,
    out_path: Path,
    processes: ProcessRunner,
) -> Path:
    """Encodes an inverted full-range lossless H.264 mask (0 inside mask, 255 outside)."""
    _run_ffmpeg(
        [
            "ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "error", "-y",
            "-protocol_whitelist", "file",
            "-i", str(mask_path),
            "-vf", "format=gray,negate,format=gray",
            "-frames:v", str(n_frames),
            "-c:v", "libx264", "-qp", "0", "-pix_fmt", "yuvj420p", "-color_range", "pc",
            "-movflags", "+faststart",
            str(out_path),
        ],
        "encode quad mask mp4",
        processes,
    )
    return out_path
