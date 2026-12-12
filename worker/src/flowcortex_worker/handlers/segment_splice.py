"""Splices edited windows back into a source video preserving size, fps and frame count."""

from __future__ import annotations

import math
from collections.abc import Mapping
from itertools import pairwise
from pathlib import Path
from typing import Any, Literal

from ..contracts.media_job import MediaJob
from ..errors import PermanentError
from ..runtime import ProcessRunner
from ..video_ops.media import probe_clip
from ..video_ops.splice import (
    fit_piece_to_source,
    frame_boundaries,
    frame_count,
    mux_audio_and_mark,
    mux_edited_audio,
    splice_frames,
)
from . import HandlerOutcome, OutputFile

OUTPUT_NAME = "composite.mp4"
OUTPUT_MIME = "video/mp4"
DEFAULT_ENGINE = "flowcortex"
_AUDIO_FROM = ("source", "edited")


def _nonneg_int(value: Any, what: str) -> int:
    if isinstance(value, bool) or not isinstance(value, int) or value < 0:
        raise PermanentError(
            "contract_violation", f"{what} must be a whole number >= 0 (got {value!r})"
        )
    return value


def _ms_number(value: Any, what: str) -> int | float:
    if isinstance(value, bool) or not isinstance(value, int | float) or not math.isfinite(value):
        raise PermanentError(
            "contract_violation", f"{what} must be a finite number (got {value!r})"
        )
    if value < 0:
        raise PermanentError("contract_violation", f"{what} must be >= 0 (got {value!r})")
    return value


def _parse_params(
    params: Mapping[str, Any],
) -> tuple[list[dict[str, Any]], str, Literal["source", "edited"]]:
    engine_raw = params.get("engine", DEFAULT_ENGINE)
    if not isinstance(engine_raw, str) or not engine_raw.strip():
        raise PermanentError(
            "contract_violation", f"param 'engine' must be a non-empty string (got {engine_raw!r})"
        )
    audio_from_raw = params.get("audioFrom", "source")
    if audio_from_raw not in _AUDIO_FROM:
        raise PermanentError(
            "contract_violation",
            f"param 'audioFrom' must be 'source' or 'edited' (got {audio_from_raw!r})",
        )
    audio_from: Literal["source", "edited"] = (
        "edited" if audio_from_raw == "edited" else "source"
    )

    raw_pieces = params.get("pieces")
    if not isinstance(raw_pieces, list) or not raw_pieces:
        raise PermanentError(
            "contract_violation", f"param 'pieces' must be a non-empty list (got {raw_pieces!r})"
        )
    pieces: list[dict[str, Any]] = []
    for entry in raw_pieces:
        if not isinstance(entry, dict):
            raise PermanentError(
                "contract_violation", f"each pieces[] entry must be an object (got {entry!r})"
            )
        index = _nonneg_int(entry.get("index"), "pieces[].index")
        start_ms = _ms_number(entry.get("startMs"), "pieces[].startMs")
        end_ms = _ms_number(entry.get("endMs"), "pieces[].endMs")
        if end_ms <= start_ms:
            raise PermanentError(
                "contract_violation",
                f"pieces[].endMs ({end_ms}) must be greater than startMs ({start_ms})",
            )
        pieces.append({"index": index, "startMs": start_ms, "endMs": end_ms})

    pieces.sort(key=lambda piece: float(piece["startMs"]))

    seen: set[int] = set()
    for piece in pieces:
        idx = int(piece["index"])
        if idx in seen:
            raise PermanentError("contract_violation", f"duplicate pieces[].index {idx}")
        seen.add(idx)

    if pieces[0]["startMs"] != 0:
        raise PermanentError(
            "contract_violation",
            f"the first window must start at 0 ms (starts at {pieces[0]['startMs']} ms)",
        )
    for before, after in pairwise(pieces):
        if after["startMs"] < before["endMs"]:
            raise PermanentError(
                "contract_violation",
                f"windows {before['index']} and {after['index']} overlap "
                f"({after['startMs']} ms < {before['endMs']} ms)",
            )
        if after["startMs"] > before["endMs"]:
            raise PermanentError(
                "contract_violation",
                f"gap between windows {before['index']} and {after['index']} "
                f"({before['endMs']}-{after['startMs']} ms is not covered)",
            )
    return pieces, engine_raw.strip(), audio_from


def _validate_inputs(
    inputs: Mapping[str, Path], pieces: list[dict[str, Any]]
) -> tuple[Path, dict[int, Path]]:
    if "source" not in inputs:
        raise PermanentError("contract_violation", "segment_splice requires input 'source'")
    allowed_keys = {"source"} | {f"piece_{piece['index']}" for piece in pieces}
    unexpected = sorted(set(inputs) - allowed_keys)
    if unexpected:
        raise PermanentError(
            "contract_violation",
            f"segment_splice received unexpected input key(s): {', '.join(unexpected)}",
        )
    piece_inputs = {
        int(piece["index"]): inputs[f"piece_{piece['index']}"]
        for piece in pieces
        if f"piece_{piece['index']}" in inputs
    }
    return inputs["source"], piece_inputs


def handle(
    job: MediaJob,
    inputs: Mapping[str, Path],
    processes: ProcessRunner,
) -> HandlerOutcome:
    pieces, engine, audio_from = _parse_params(job.params)
    source_path, piece_inputs = _validate_inputs(inputs, pieces)

    clip = probe_clip(source_path, processes)
    width = clip.video.width
    height = clip.video.height
    fps = clip.video.fps
    duration_ms = clip.duration_ms

    last_end = float(pieces[-1]["endMs"])
    if abs(last_end - duration_ms) > 1000.0 / fps + 1.0:
        raise PermanentError(
            "input_rejected",
            f"windows end at {last_end:g} ms but source lasts {duration_ms} ms",
        )

    n_frames = frame_count(source_path, processes)
    if n_frames <= 0:
        raise PermanentError("input_rejected", "source video decoded no frames")

    raw_bounds = (
        frame_boundaries(source_path, [p["startMs"] for p in pieces[1:]], processes)
        if len(pieces) > 1
        else []
    )
    boundaries = [0, *(min(b, n_frames) for b in raw_bounds), n_frames]

    windows: list[dict[str, Any]] = []
    for piece, start, end in zip(pieces, boundaries[:-1], boundaries[1:], strict=True):
        idx = int(piece["index"])
        edited = piece_inputs.get(idx) if end > start else None
        windows.append({**piece, "start": start, "end": end, "edited": edited})

    scratch = processes.scratch_dir()
    fitted: dict[int, Path] = {}
    edited_paths: dict[int, Path] = {}
    statuses: list[dict[str, Any]] = []
    for window in windows:
        idx = int(window["index"])
        edited_path: Path | None = window["edited"]
        status = "edited" if edited_path is not None else "skipped"
        statuses.append({"index": idx, "status": status})
        if edited_path is not None:
            edited_paths[idx] = edited_path
            window_frames = int(window["end"]) - int(window["start"])
            window_sec = (float(window["endMs"]) - float(window["startMs"])) / 1000.0
            window_fps = window_frames / window_sec
            fitted[idx] = fit_piece_to_source(
                edited_path, width, height, window_fps, window_frames,
                scratch, f"piece{idx}_fit", processes,
            )

    video_only = splice_frames(source_path, windows, fitted, width, height, fps, scratch, processes)
    spliced_frames = frame_count(video_only, processes)
    if spliced_frames != n_frames:
        raise PermanentError(
            "compose_failed",
            f"spliced video has {spliced_frames} frames, source has {n_frames}",
        )

    composite_path = scratch / OUTPUT_NAME
    duration_sec = duration_ms / 1000.0
    if audio_from == "edited" and edited_paths:
        mux_edited_audio(
            video_only, source_path, pieces, edited_paths,
            clip.has_audio, duration_sec, engine, composite_path, processes,
        )
    else:
        mux_audio_and_mark(
            video_only, source_path, False, duration_sec, engine, composite_path, processes
        )

    return HandlerOutcome(
        data={
            "width": width,
            "height": height,
            "durationMs": duration_ms,
            "engine": engine,
            "shots": statuses,
        },
        files=[OutputFile(OUTPUT_NAME, OUTPUT_MIME, composite_path)],
    )
