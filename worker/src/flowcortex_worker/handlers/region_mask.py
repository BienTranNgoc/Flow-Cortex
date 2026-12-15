"""Decodes per-frame RLE masks into lossless H.264 mask videos on the engine grid."""

from __future__ import annotations

import json
import math
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from fractions import Fraction
from pathlib import Path
from typing import Any

from ..contracts.media_job import MediaJob
from ..errors import PermanentError
from ..runtime import ProcessRunner
from ..video_ops.rle_mask import (
    RleFrame,
    decode_rle_to_mask_video,
    dilate_mask,
    encode_mask_mp4,
    encode_quad_mask_mp4,
    finalize_mask,
    parse_rle_frame,
)
from . import HandlerOutcome, OutputFile

MASK_OUTPUT_NAME = "mask.mp4"
QUAD_MASK_OUTPUT_NAME = "quad_mask.mp4"
OUTPUT_MIME = "video/mp4"


@dataclass(frozen=True)
class _MaskParams:
    width: int
    height: int
    fps: float
    frames: int
    dilation_px: int
    rle_width: int
    rle_height: int
    rle_fps: float
    quad_mask: bool


def _positive_int(mapping: Mapping[str, Any], key: str) -> int:
    value = mapping.get(key)
    if isinstance(value, bool) or not isinstance(value, int) or value <= 0:
        raise PermanentError(
            "contract_violation", f"param {key!r} must be an integer > 0 (got {value!r})"
        )
    return value


def _even_dim(mapping: Mapping[str, Any], key: str) -> int:
    value = mapping.get(key)
    if isinstance(value, bool) or not isinstance(value, int) or value < 2 or value % 2 != 0:
        raise PermanentError(
            "contract_violation",
            f"engineInput.{key} must be an even integer >= 2 (got {value!r})",
        )
    return value


def _positive_float(mapping: Mapping[str, Any], key: str, *, label: str) -> float:
    value = mapping.get(key)
    refused = PermanentError(
        "contract_violation", f"{label} must be a finite number > 0 (got {value!r})"
    )
    if isinstance(value, bool) or not isinstance(value, int | float):
        raise refused
    try:
        number = float(value)
    except OverflowError:
        raise refused from None
    if not math.isfinite(number) or number <= 0:
        raise refused
    return number


def _parse_params(params: Mapping[str, Any]) -> _MaskParams:
    if params.get("widenVideoUrl") is not None:
        raise PermanentError(
            "provider_capability_unavailable",
            "param 'widenVideoUrl' requires vision widening not available on this worker",
        )
    engine_input = params.get("engineInput")
    if not isinstance(engine_input, Mapping):
        raise PermanentError(
            "contract_violation", f"param 'engineInput' must be an object (got {engine_input!r})"
        )
    width = _even_dim(engine_input, "width")
    height = _even_dim(engine_input, "height")
    fps = _positive_float(engine_input, "fps", label="engineInput.fps")
    frames = _positive_int(params, "frames")

    dilation_px = 0
    if "dilationPx" in params:
        raw_dilation = params["dilationPx"]
        if isinstance(raw_dilation, bool) or not isinstance(raw_dilation, int) or raw_dilation < 0:
            raise PermanentError(
                "contract_violation",
                f"param 'dilationPx' must be an integer >= 0 (got {raw_dilation!r})",
            )
        dilation_px = raw_dilation

    rle_width = _positive_int(params, "rleWidth") if params.get("rleWidth") is not None else width
    rle_height = (
        _positive_int(params, "rleHeight") if params.get("rleHeight") is not None else height
    )
    rle_fps = (
        _positive_float(params, "rleFps", label="param 'rleFps'")
        if params.get("rleFps") is not None
        else fps
    )

    quad_mask = False
    if "quadMask" in params:
        raw_quad = params["quadMask"]
        if not isinstance(raw_quad, bool):
            raise PermanentError(
                "contract_violation", f"param 'quadMask' must be a boolean (got {raw_quad!r})"
            )
        quad_mask = raw_quad

    return _MaskParams(
        width=width,
        height=height,
        fps=fps,
        frames=frames,
        dilation_px=dilation_px,
        rle_width=rle_width,
        rle_height=rle_height,
        rle_fps=rle_fps,
        quad_mask=quad_mask,
    )


def _load_rle_frames(path: Path) -> list[RleFrame]:
    try:
        text = path.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError) as exc:
        raise PermanentError("input_rejected", f"masks input is not readable UTF-8: {exc}") from exc
    try:
        doc: Any = json.loads(text)
    except ValueError:
        raise PermanentError("input_rejected", "masks input is not valid JSON") from None

    if isinstance(doc, dict):
        if "rle" not in doc or not isinstance(doc["rle"], list):
            raise PermanentError("input_rejected", "masks JSON object must contain a list at 'rle'")
        raw_rle: list[Any] = doc["rle"]
    elif isinstance(doc, list):
        raw_rle = doc
    else:
        raise PermanentError(
            "input_rejected",
            f"masks JSON must be a list or object with 'rle' (got {type(doc).__name__})",
        )

    validated: list[RleFrame] = [parse_rle_frame(item) for item in raw_rle]
    return validated


def rle_frame_count(frames: int, rle_fps: float, engine_fps: float) -> int:
    """Number of source RLE frames required to cover `frames` at `engine_fps`."""
    ratio = Fraction(str(rle_fps)) / Fraction(str(engine_fps))
    return max(1, math.ceil(frames * ratio))


def fit_rle_frames(rle: Sequence[RleFrame], target_count: int) -> list[RleFrame]:
    """Pads short RLE lists with empty frames or trims excess frames to `target_count`."""
    if len(rle) >= target_count:
        return list(rle[:target_count])
    fitted: list[RleFrame] = list(rle)
    fitted.extend([""] * (target_count - len(fitted)))
    return fitted


def handle(
    job: MediaJob,
    inputs: Mapping[str, Path],
    processes: ProcessRunner,
    /,
) -> HandlerOutcome:
    if set(inputs) != {"masks"}:
        raise PermanentError(
            "contract_violation",
            f"region_mask needs exactly one input with key 'masks' (got {sorted(inputs)})",
        )
    cfg = _parse_params(job.params)
    rle = _load_rle_frames(inputs["masks"])
    needed = rle_frame_count(cfg.frames, cfg.rle_fps, cfg.fps)
    fitted = fit_rle_frames(rle, needed)

    scratch = processes.scratch_dir()
    raw_path = scratch / "track_mask.rle.mov"
    decode_rle_to_mask_video(
        fitted, cfg.rle_width, cfg.rle_height, cfg.rle_fps, raw_path, processes
    )

    scaled_path = scratch / "track_mask_scaled.mov"
    finalize_mask(raw_path, cfg.width, cfg.height, cfg.fps, cfg.frames, scaled_path, processes)

    dilated_path = (
        dilate_mask(scaled_path, cfg.dilation_px, scratch / "mask_dilated.mov", processes)
        if cfg.dilation_px > 0
        else scaled_path
    )

    mask_path = scratch / MASK_OUTPUT_NAME
    encode_mask_mp4(dilated_path, cfg.frames, mask_path, processes)
    files = [OutputFile(name=MASK_OUTPUT_NAME, mime=OUTPUT_MIME, body=mask_path)]

    if cfg.quad_mask:
        quad_path = scratch / QUAD_MASK_OUTPUT_NAME
        encode_quad_mask_mp4(dilated_path, cfg.frames, quad_path, processes)
        files.append(OutputFile(name=QUAD_MASK_OUTPUT_NAME, mime=OUTPUT_MIME, body=quad_path))

    return HandlerOutcome(
        data={
            "width": cfg.width,
            "height": cfg.height,
            "frames": cfg.frames,
            "dilationPx": cfg.dilation_px,
            "quadMask": cfg.quad_mask,
        },
        files=files,
    )
