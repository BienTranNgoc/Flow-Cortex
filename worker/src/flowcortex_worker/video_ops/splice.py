"""Pure FFmpeg frame-exact video splicing helpers."""

from __future__ import annotations

import bisect
import contextlib
import subprocess
import threading
import time
from collections.abc import Iterator, Mapping, Sequence
from fractions import Fraction
from pathlib import Path
from typing import IO, Any

from ..errors import ErrorCode, PermanentError, TransientError
from ..runtime import ProcessRunner
from ..video_analysis.streams import last_line
from .media import probe_clip

_AUDIO_RATE = 44100
_AUDIO_FORMAT = f"aformat=sample_rates={_AUDIO_RATE}:channel_layouts=stereo"
_PIPE_WAIT_SECONDS = 120.0
_ENCODE_WAIT_SECONDS = 600.0


def _timeout_for(processes: ProcessRunner, default: float) -> float:
    deadline = processes.deadline_monotonic
    if deadline is None:
        return default
    return max(1.0, min(default, deadline - time.monotonic()))


def _run_checked(
    argv: list[str], processes: ProcessRunner, code: ErrorCode, what: str
) -> subprocess.CompletedProcess[bytes]:
    completed = processes.run(argv)
    if completed.returncode < 0:
        raise TransientError(f"{what} was ended by signal {-completed.returncode}")
    if completed.returncode != 0:
        raise PermanentError(
            code,
            f"{what} failed (exit {completed.returncode}): {last_line(completed.stderr)}",
        )
    return completed


def _tail_file(path: Path, limit: int = 800) -> str:
    try:
        return path.read_bytes()[-limit:].decode("utf-8", "replace").strip()
    except OSError:
        return ""


def _read_exact(stream: IO[bytes], size: int) -> bytes:
    data = stream.read(size)
    if not data or len(data) == size:
        return data
    buf = bytearray(data)
    while len(buf) < size:
        chunk = stream.read(size - len(buf))
        if not chunk:
            break
        buf.extend(chunk)
    return bytes(buf)


def _close_proc(
    proc: subprocess.Popen[bytes],
    *,
    kill: bool,
    timeout: float,
) -> int:
    if kill and proc.poll() is None:
        proc.kill()
    try:
        return proc.wait(timeout=timeout)
    except subprocess.TimeoutExpired as exc:
        proc.kill()
        with contextlib.suppress(subprocess.TimeoutExpired):
            proc.wait(timeout=10.0)
        raise PermanentError("run_timeout", "ffmpeg subprocess timed out") from exc


def frame_count(path: Path, processes: ProcessRunner) -> int:
    completed = _run_checked(
        [
            "ffprobe", "-v", "error", "-protocol_whitelist", "file",
            "-select_streams", "v:0", "-count_frames",
            "-show_entries", "stream=nb_read_frames",
            "-of", "default=nw=1:nk=1", str(path),
        ],
        processes,
        "probe_failed",
        "ffprobe frame count",
    )  # fmt: skip
    raw = completed.stdout.decode("utf-8", "replace").strip()
    if not raw:
        return 0
    try:
        return int(raw)
    except ValueError as exc:
        raise PermanentError(
            "probe_failed", f"ffprobe returned unreadable frame count ({raw!r})"
        ) from exc


def stream_time_base(path: Path, processes: ProcessRunner) -> Fraction:
    completed = _run_checked(
        [
            "ffprobe", "-v", "error", "-protocol_whitelist", "file",
            "-select_streams", "v:0", "-show_entries", "stream=time_base",
            "-of", "default=nw=1:nk=1", str(path),
        ],
        processes,
        "probe_failed",
        "ffprobe time_base",
    )  # fmt: skip
    raw = completed.stdout.decode("utf-8", "replace").strip()
    num, _, den = raw.partition("/")
    if not (num.lstrip("-").isdigit() and den.isdigit() and int(den) > 0):
        raise PermanentError("probe_failed", f"could not read video stream time_base ({raw!r})")
    return Fraction(int(num), int(den))


def packet_pts_values(path: Path, processes: ProcessRunner) -> list[int]:
    completed = _run_checked(
        [
            "ffprobe", "-v", "error", "-protocol_whitelist", "file",
            "-select_streams", "v:0", "-show_entries", "packet=pts,dts",
            "-of", "csv=p=0", str(path),
        ],
        processes,
        "probe_failed",
        "ffprobe packet pts",
    )  # fmt: skip
    values: list[int] = []
    for line in completed.stdout.decode("utf-8", "replace").splitlines():
        stripped = line.strip()
        if not stripped:
            continue
        pts_raw, _, dts_raw = stripped.partition(",")
        raw = pts_raw if pts_raw and pts_raw != "N/A" else dts_raw
        if not raw or raw == "N/A":
            raise PermanentError(
                "probe_failed", f"source video packet has no pts or dts ({stripped!r})"
            )
        try:
            values.append(int(raw))
        except ValueError as exc:
            raise PermanentError(
                "probe_failed", f"unreadable packet timestamp ({stripped!r})"
            ) from exc
    return values


def frame_boundaries(
    path: Path, edges_ms: Sequence[int | float], processes: ProcessRunner
) -> list[int]:
    time_base = stream_time_base(path, processes)
    pts_ms = sorted(pts * time_base * 1000 for pts in packet_pts_values(path, processes))
    result: list[int] = []
    for edge in edges_ms:
        target = Fraction(edge) if isinstance(edge, int) else Fraction(str(edge))
        result.append(bisect.bisect_left(pts_ms, target))
    return result


def has_audio_stream(path: Path, processes: ProcessRunner) -> bool:
    completed = _run_checked(
        [
            "ffprobe", "-v", "error", "-protocol_whitelist", "file",
            "-select_streams", "a", "-show_entries", "stream=index",
            "-of", "csv=p=0", str(path),
        ],
        processes,
        "probe_failed",
        "ffprobe audio check",
    )  # fmt: skip
    return bool(completed.stdout.decode("utf-8", "replace").strip())


def fit_piece_to_source(
    edited_path: Path,
    width: int,
    height: int,
    src_fps: float,
    src_frames: int,
    work_dir: Path,
    name: str,
    processes: ProcessRunner,
) -> Path:
    edit_clip = probe_clip(edited_path, processes)
    edit_fps = edit_clip.video.fps
    edit_frame_count = frame_count(edited_path, processes)
    if edit_frame_count <= 0:
        raise PermanentError("input_rejected", f"{name}: edited video decoded no frames")
    indices = [
        min(edit_frame_count - 1, max(0, round(i / src_fps * edit_fps)))
        for i in range(src_frames)
    ]

    processes.check()
    out_path = work_dir / f"{name}.mp4"
    frame_size = width * height * 3
    reader_err_path = work_dir / f"{name}_reader.stderr.log"
    writer_err_path = work_dir / f"{name}_writer.stderr.log"

    with reader_err_path.open("wb") as reader_err_handle:
        reader = subprocess.Popen(
            [
                "ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "error",
                "-protocol_whitelist", "file", "-i", str(edited_path),
                "-vf", f"scale={width}:{height}:flags=lanczos,setsar=1",
                "-f", "rawvideo", "-pix_fmt", "yuv444p", "-",
            ],
            stdout=subprocess.PIPE,
            stderr=reader_err_handle,
        )  # fmt: skip
    try:
        with writer_err_path.open("wb") as writer_err_handle:
            writer = subprocess.Popen(
                [
                    "ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "error", "-y",
                    "-f", "rawvideo", "-pix_fmt", "yuv444p",
                    "-s", f"{width}x{height}", "-r", str(src_fps), "-i", "-",
                    "-an", "-c:v", "libx264", "-preset", "medium", "-crf", "16",
                    "-pix_fmt", "yuv420p", str(out_path),
                ],
                stdin=subprocess.PIPE,
                stdout=subprocess.DEVNULL,
                stderr=writer_err_handle,
            )  # fmt: skip
    except Exception:
        if reader.stdout is not None:
            with contextlib.suppress(OSError):
                reader.stdout.close()
        _close_proc(reader, kill=True, timeout=_timeout_for(processes, _PIPE_WAIT_SECONDS))
        reader_err_path.unlink(missing_ok=True)
        writer_err_path.unlink(missing_ok=True)
        raise

    def _kill_pipes() -> None:
        for proc in (reader, writer):
            if proc.poll() is None:
                proc.kill()

    processes.on_kill(_kill_pipes)
    if reader.stdout is None or writer.stdin is None:
        _kill_pipes()
        _close_proc(reader, kill=True, timeout=_timeout_for(processes, _PIPE_WAIT_SECONDS))
        _close_proc(writer, kill=True, timeout=_timeout_for(processes, _PIPE_WAIT_SECONDS))
        reader_err_path.unlink(missing_ok=True)
        writer_err_path.unlink(missing_ok=True)
        raise PermanentError("compose_failed", f"{name}: could not open ffmpeg pipes")
    reader_stdout = reader.stdout
    writer_stdin = writer.stdin

    buffer: dict[int, bytes] = {}
    next_read = 0
    last_frame: bytes | None = None
    decode_short = False
    lookahead = max((need - f for f, need in enumerate(indices)), default=0)
    buffer_cap = max(lookahead, 0) + 8
    write_failed: str | None = None
    aborted = False

    def _ensure(idx: int) -> None:
        nonlocal next_read, last_frame, decode_short
        while next_read <= idx:
            chunk = _read_exact(reader_stdout, frame_size)
            if len(chunk) < frame_size:
                decode_short = True
                return
            buffer[next_read] = chunk
            last_frame = chunk
            next_read += 1
            for stale in [k for k in buffer if k < idx - buffer_cap]:
                del buffer[stale]

    timeout_err: PermanentError | None = None
    reader_code = 0
    writer_code = 0
    reader_tail = ""
    writer_tail = ""
    try:
        for idx in indices:
            processes.check()
            _ensure(idx)
            frame = buffer.get(idx, last_frame)
            if frame is None:
                write_failed = f"{name}: could not read any frame from edited video"
                aborted = True
                break
            try:
                writer_stdin.write(frame)
            except OSError:
                write_failed = f"{name}: piece-fit encoder exited while receiving frames"
                aborted = True
                break
    except BaseException:
        aborted = True
        raise
    finally:
        stopped_early = not decode_short
        with contextlib.suppress(OSError):
            reader_stdout.close()
        with contextlib.suppress(OSError):
            writer_stdin.close()
        kill_reader = stopped_early or aborted or processes.killed is not None
        kill_writer = aborted or processes.killed is not None
        try:
            reader_code = _close_proc(
                reader,
                kill=kill_reader,
                timeout=_timeout_for(processes, _PIPE_WAIT_SECONDS),
            )
        except PermanentError as exc:
            timeout_err = exc
            kill_writer = True
        try:
            writer_code = _close_proc(
                writer,
                kill=kill_writer,
                timeout=_timeout_for(processes, _PIPE_WAIT_SECONDS),
            )
        except PermanentError as exc:
            if timeout_err is None:
                timeout_err = exc
        reader_tail = _tail_file(reader_err_path)
        writer_tail = _tail_file(writer_err_path)
        reader_err_path.unlink(missing_ok=True)
        writer_err_path.unlink(missing_ok=True)

    processes.check()
    if timeout_err is not None:
        raise timeout_err
    if write_failed is not None:
        raise PermanentError(
            "compose_failed", f"{write_failed} (writer stderr: {writer_tail})"
        )
    if reader_code != 0 and not stopped_early:
        raise PermanentError(
            "compose_failed",
            f"{name}: edited video failed to decode (exit {reader_code}): {reader_tail}",
        )
    if writer_code != 0:
        raise PermanentError(
            "compose_failed",
            f"{name}: could not write fitted piece (exit {writer_code}): {writer_tail}",
        )
    return out_path


def splice_frames(
    source_path: Path,
    windows: Sequence[Mapping[str, Any]],
    fitted: Mapping[int, Path],
    width: int,
    height: int,
    fps: float,
    work_dir: Path,
    processes: ProcessRunner,
) -> Path:
    processes.check()
    frame_size = width * height * 3
    out_path = work_dir / "spliced.mp4"
    writer_err_path = work_dir / "splice_writer.stderr.log"
    readers_lock = threading.Lock()
    active_readers: list[tuple[subprocess.Popen[bytes], IO[bytes], Path]] = []

    with writer_err_path.open("wb") as writer_err_handle:
        writer = subprocess.Popen(
            [
                "ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "error", "-y",
                "-f", "rawvideo", "-pix_fmt", "yuv444p",
                "-s", f"{width}x{height}", "-r", str(fps), "-i", "-",
                "-an", "-c:v", "libx264", "-preset", "medium", "-crf", "16",
                "-pix_fmt", "yuv420p", str(out_path),
            ],
            stdin=subprocess.PIPE,
            stdout=subprocess.DEVNULL,
            stderr=writer_err_handle,
        )  # fmt: skip

    def _kill_all() -> None:
        if writer.poll() is None:
            writer.kill()
        with readers_lock:
            snapshot = list(active_readers)
        for proc, _, _ in snapshot:
            if proc.poll() is None:
                proc.kill()

    processes.on_kill(_kill_all)
    if writer.stdin is None:
        _kill_all()
        _close_proc(writer, kill=True, timeout=_timeout_for(processes, _PIPE_WAIT_SECONDS))
        writer_err_path.unlink(missing_ok=True)
        raise PermanentError("compose_failed", "could not open splice encoder pipes")
    writer_stdin = writer.stdin

    def _finish_reader(entry: tuple[subprocess.Popen[bytes], IO[bytes], Path]) -> None:
        proc, stdout, err_path = entry
        with readers_lock:
            if entry in active_readers:
                active_readers.remove(entry)
        with contextlib.suppress(OSError):
            stdout.close()
        try:
            _close_proc(proc, kill=True, timeout=_timeout_for(processes, _PIPE_WAIT_SECONDS))
        finally:
            err_path.unlink(missing_ok=True)

    def _open_reader(path: Path, name: str) -> tuple[subprocess.Popen[bytes], IO[bytes], Path]:
        processes.check()
        err_path = work_dir / f"{name}.stderr.log"
        with err_path.open("wb") as err_handle:
            proc = subprocess.Popen(
                [
                    "ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "error",
                    "-protocol_whitelist", "file", "-i", str(path),
                    "-fps_mode", "passthrough", "-f", "rawvideo", "-pix_fmt", "yuv444p", "-",
                ],
                stdout=subprocess.PIPE,
                stderr=err_handle,
            )  # fmt: skip
        if proc.stdout is None:
            _close_proc(proc, kill=True, timeout=10.0)
            err_path.unlink(missing_ok=True)
            raise PermanentError("compose_failed", f"could not open decoder pipe for {name}")
        entry = (proc, proc.stdout, err_path)
        with readers_lock:
            active_readers.append(entry)
        if processes.killed is not None:
            _finish_reader(entry)
            processes.check()
        return entry

    def _take(stream: IO[bytes], count: int, name: str) -> Iterator[bytes]:
        for _ in range(count):
            processes.check()
            frame = _read_exact(stream, frame_size)
            if len(frame) < frame_size:
                processes.check()
                raise PermanentError(
                    "compose_failed", f"{name} ran out of frames while splicing"
                )
            yield frame

    pipe_broken = False
    aborted = False
    timeout_err: PermanentError | None = None
    writer_code = 0
    writer_tail = ""
    try:
        source_entry = _open_reader(source_path, "source")
        _, source_stdout, _ = source_entry
        for window in windows:
            count = int(window["end"]) - int(window["start"])
            if count <= 0:
                continue
            piece_index = int(window["index"])
            if piece_index in fitted:
                for _ in _take(source_stdout, count, "the source"):
                    pass
                piece_entry = _open_reader(fitted[piece_index], f"piece{piece_index}_fit")
                try:
                    for frame in _take(piece_entry[1], count, f"piece {piece_index}"):
                        writer_stdin.write(frame)
                finally:
                    _finish_reader(piece_entry)
            else:
                for frame in _take(source_stdout, count, "the source"):
                    writer_stdin.write(frame)
    except OSError:
        pipe_broken = True
        aborted = True
    except BaseException:
        aborted = True
        raise
    finally:
        with readers_lock:
            remaining = list(active_readers)
        for entry in remaining:
            try:
                _finish_reader(entry)
            except PermanentError as exc:
                if timeout_err is None:
                    timeout_err = exc
        with contextlib.suppress(OSError):
            writer_stdin.close()
        kill_writer = aborted or timeout_err is not None or processes.killed is not None
        try:
            writer_code = _close_proc(
                writer,
                kill=kill_writer,
                timeout=_timeout_for(processes, _ENCODE_WAIT_SECONDS),
            )
        except PermanentError as exc:
            if timeout_err is None:
                timeout_err = exc
        writer_tail = _tail_file(writer_err_path)
        writer_err_path.unlink(missing_ok=True)

    processes.check()
    if timeout_err is not None:
        raise timeout_err
    if pipe_broken:
        raise PermanentError(
            "compose_failed",
            f"the splice encoder exited while receiving frames: {writer_tail}",
        )
    if writer_code != 0:
        raise PermanentError(
            "compose_failed",
            f"could not encode the splice (exit {writer_code}): {writer_tail}",
        )
    return out_path


def mux_audio_and_mark(
    video_only_path: Path,
    source_path: Path,
    mute_audio: bool,
    duration_sec: float,
    engine: str,
    out_path: Path,
    processes: ProcessRunner,
) -> None:
    tag = f"AI-edited · Flow-Cortex · {engine}"
    if mute_audio:
        _run_checked(
            [
                "ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "error", "-y",
                "-protocol_whitelist", "file", "-i", str(video_only_path),
                "-f", "lavfi", "-i", f"anullsrc=r={_AUDIO_RATE}:cl=stereo",
                "-map", "0:v", "-map", "1:a",
                "-c:v", "copy", "-c:a", "aac", "-t", f"{duration_sec:.6f}",
                "-movflags", "+faststart", "-metadata", f"comment={tag}",
                str(out_path),
            ],
            processes,
            "compose_failed",
            "mux muted audio",
        )  # fmt: skip
        return
    if not has_audio_stream(source_path, processes):
        _run_checked(
            [
                "ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "error", "-y",
                "-protocol_whitelist", "file", "-i", str(video_only_path),
                "-map", "0:v", "-c:v", "copy",
                "-movflags", "+faststart", "-metadata", f"comment={tag}",
                str(out_path),
            ],
            processes,
            "compose_failed",
            "mark video-only composite",
        )  # fmt: skip
        return
    # Pad/trim audio to video duration rather than using -shortest, which can drop trailing frames.
    _run_checked(
        [
            "ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "error", "-y",
            "-protocol_whitelist", "file", "-i", str(video_only_path),
            "-protocol_whitelist", "file", "-i", str(source_path),
            "-filter_complex", f"[1:a]apad,atrim=0:{duration_sec:.6f}[a]",
            "-map", "0:v", "-map", "[a]",
            "-c:v", "copy", "-c:a", "aac", "-t", f"{duration_sec:.6f}",
            "-movflags", "+faststart", "-metadata", f"comment={tag}",
            str(out_path),
        ],
        processes,
        "compose_failed",
        "mux source audio",
    )  # fmt: skip


def _window_audio_filter(
    label: str,
    piece: Mapping[str, Any],
    source_input: int | None,
    edited_input: int | None,
    is_edited: bool,
) -> str:
    start_s = float(piece["startMs"]) / 1000.0
    end_s = float(piece["endMs"]) / 1000.0
    seconds = end_s - start_s
    if edited_input is not None:
        return (
            f"[{edited_input}:a]{_AUDIO_FORMAT},asetpts=PTS-STARTPTS,"
            f"apad,atrim=duration={seconds:.6f}[{label}]"
        )
    if source_input is not None and not is_edited:
        return (
            f"[{source_input}:a]atrim=start={start_s:.6f}:end={end_s:.6f},"
            f"{_AUDIO_FORMAT},asetpts=PTS-STARTPTS,apad,atrim=duration={seconds:.6f}[{label}]"
        )
    return f"anullsrc=r={_AUDIO_RATE}:cl=stereo,atrim=duration={seconds:.6f}[{label}]"


def mux_edited_audio(
    video_only_path: Path,
    source_path: Path,
    pieces: Sequence[Mapping[str, Any]],
    edited_paths: Mapping[int, Path],
    source_has_audio: bool,
    duration_sec: float,
    engine: str,
    out_path: Path,
    processes: ProcessRunner,
) -> None:
    tag = f"AI-edited · Flow-Cortex · {engine}"
    input_args = ["-protocol_whitelist", "file", "-i", str(video_only_path)]
    next_input = 1
    source_input: int | None = None
    needs_source_audio = source_has_audio and any(
        int(piece["index"]) not in edited_paths for piece in pieces
    )
    if needs_source_audio:
        source_input = next_input
        next_input += 1
        input_args += ["-protocol_whitelist", "file", "-i", str(source_path)]

    filters: list[str] = []
    labels: list[str] = []
    for position, piece in enumerate(pieces):
        piece_index = int(piece["index"])
        edited_path = edited_paths.get(piece_index)
        edited_input: int | None = None
        if edited_path is not None and has_audio_stream(edited_path, processes):
            edited_input = next_input
            next_input += 1
            input_args += ["-protocol_whitelist", "file", "-i", str(edited_path)]
        label = f"a{position}"
        filters.append(
            _window_audio_filter(label, piece, source_input, edited_input, edited_path is not None)
        )
        labels.append(f"[{label}]")

    if len(labels) == 1:
        filters.append(f"{labels[0]}anull[aout]")
    else:
        filters.append(f"{''.join(labels)}concat=n={len(labels)}:v=0:a=1[aout]")

    _run_checked(
        [
            "ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-loglevel", "error", "-y",
            *input_args,
            "-filter_complex", ";".join(filters),
            "-map", "0:v", "-map", "[aout]",
            "-c:v", "copy", "-c:a", "aac", "-t", f"{duration_sec:.6f}",
            "-movflags", "+faststart", "-metadata", f"comment={tag}",
            str(out_path),
        ],
        processes,
        "compose_failed",
        "mux edited audio",
    )  # fmt: skip
