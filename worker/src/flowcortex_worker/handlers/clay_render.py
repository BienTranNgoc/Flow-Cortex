"""Renders clay or keep-source-background passes via the clay_render engine child; stdlib only."""

from __future__ import annotations

import os
import shutil
import sys
from collections.abc import Mapping
from dataclasses import replace
from pathlib import Path
from typing import Any

from ..contracts.media_job import MediaJob
from ..engines import EXIT_UNLOADABLE
from ..engines.clay_render import EXIT_CLIP_SHORT, EXIT_LEAK_REJECTED
from ..errors import PermanentError, TransientError
from ..runtime import ProcessRunner
from ..trend_studio.clay_plan import (
    SOURCE,
    ClayPlan,
    ClayReport,
    FaceWaiver,
    check_source_work,
    parse_clean,
    parse_cuts,
    parse_extras,
    parse_face_gate,
    parse_keep_extras,
    parse_mode,
    parse_report,
    parse_roles,
    parse_waivers,
    plan_passes,
    read_npz_size,
    source_colours,
)
from ..video_analysis.scenes import FPS, MAX_SEC, STANDARD_SIZES
from ..video_analysis.streams import probe_video, tool_failure
from . import HandlerOutcome, OutputFile
from ._audio_input import last_line

ENGINE_MODULE = "flowcortex_worker.engines.clay_render"
_PLAN_NAME = "clay_plan.json"
_REPORT_NAME = "clay_report.json"
_STAGED_MASKS_NAME = "clay_masks.npz"


def _invalid(detail: str) -> PermanentError:
    return PermanentError("provider_response_invalid", f"the clay renderer's output {detail}")


def _stage_masks(masks_path: Path, work: Path) -> str:
    if masks_path.parent.resolve() == work.resolve():
        return masks_path.name
    staged = work / _STAGED_MASKS_NAME
    staged.unlink(missing_ok=True)
    try:
        os.link(masks_path, staged)
    except OSError:
        shutil.copyfile(masks_path, staged)
    return staged.name


def _read_report(report_path: Path, plan: ClayPlan) -> ClayReport:
    try:
        return parse_report(report_path.read_text(encoding="utf-8"), plan)
    except (OSError, ValueError) as failed:
        raise _invalid(f"report is unusable: {failed}") from failed


def _leak_message(report_path: Path, plan: ClayPlan, fallback: str) -> str:
    try:
        report = parse_report(report_path.read_text(encoding="utf-8"), plan)
    except (OSError, ValueError):
        return fallback
    return report.message or fallback


def _run_engine(
    plan_path: Path, report_path: Path, plan: ClayPlan, processes: ProcessRunner
) -> None:
    work = plan_path.parent
    completed = processes.run(
        [
            sys.executable,
            "-m",
            ENGINE_MODULE,
            "--work-dir",
            str(work),
            "--plan",
            str(plan_path),
            "--output",
            str(report_path),
        ]
    )
    code = completed.returncode
    if code == 0:
        return
    if code < 0:
        raise TransientError(f"the clay renderer was ended by signal {-code}")
    reason = last_line(completed, work)
    if code == EXIT_UNLOADABLE:
        raise PermanentError(
            "provider_capability_unavailable", f"the clay renderer could not be loaded: {reason}"
        )
    if code == EXIT_CLIP_SHORT:
        raise PermanentError("input_rejected", f"the clip is shorter than planned: {reason}")
    if code == EXIT_LEAK_REJECTED:
        raise PermanentError("input_rejected", _leak_message(report_path, plan, reason))
    raise PermanentError("provider_request_failed", f"the clay renderer failed: {reason}")


def _require_file(work: Path, name: str) -> Path:
    path = work / name
    if not path.is_file() or path.stat().st_size == 0:
        raise _invalid(f"is missing {name!r}")
    return path


def handle(
    job: MediaJob,
    inputs: Mapping[str, Path],
    processes: ProcessRunner,
) -> HandlerOutcome:
    if set(inputs) != {"video", "masks"}:
        raise PermanentError(
            "contract_violation",
            f"clay_render needs inputs 'video' and 'masks' (got {sorted(inputs)})",
        )

    roles = parse_roles(job.params.get("roles"))
    cuts = parse_cuts(job.params.get("cuts"))
    mode = parse_mode(job.params.get("mode"))
    keep_extras = parse_keep_extras(job.params.get("keepExtras"))

    extra_keys: tuple[str, ...] = ()
    clean_overlay = False
    face_gate = False
    waivers: tuple[FaceWaiver, ...] = ()
    if mode == SOURCE:
        extra_keys = parse_extras(job.params.get("extras"), [r.key for r in roles])
        clean_overlay = parse_clean(job.params.get("cleanOverlay"))
        face_gate = parse_face_gate(job.params.get("faceGate"))
        waivers = parse_waivers(job.params.get("faceWaivers"))
        colours = source_colours(roles)
        roles = tuple(
            replace(role, colour=colour) for role, colour in zip(roles, colours, strict=True)
        )

    video_path = inputs["video"]
    masks_path = inputs["masks"]
    duration_ms, stream = probe_video(video_path, processes, require_rate=True)
    if stream is None:
        raise tool_failure("ffprobe", "the input has no moving picture")
    if duration_ms > MAX_SEC * 1000:
        raise PermanentError(
            "duration_exceeded", f"the clip lasts {duration_ms} ms, over {MAX_SEC:g} s"
        )
    if stream.rate != (FPS, 1):
        shown = f"{stream.rate[0]}/{stream.rate[1]}" if stream.rate else "unknown"
        raise PermanentError(
            "contract_violation", f"the clip runs at {shown} fps, not the normalised {FPS}/1"
        )
    if (stream.width, stream.height) not in STANDARD_SIZES.values():
        allowed = ", ".join(f"{w}x{h}" for w, h in STANDARD_SIZES.values())
        raise PermanentError(
            "contract_violation",
            f"the clip is {stream.width}x{stream.height}, not one of {allowed}",
        )

    total_frames, mask_h, mask_w = read_npz_size(masks_path, len(roles) + len(extra_keys))
    if (mask_h, mask_w) != (stream.height, stream.width):
        raise PermanentError(
            "contract_violation",
            f"masks size {mask_w}x{mask_h} does not match clip {stream.width}x{stream.height}",
        )

    passes = plan_passes(job.params.get("passes"), total_frames)
    if mode == SOURCE:
        check_source_work(passes, clean_overlay)

    work = video_path.parent
    masks_file = _stage_masks(masks_path, work)
    plan = ClayPlan(
        width=stream.width,
        height=stream.height,
        total_frames=total_frames,
        mode=mode,
        roles=roles,
        extra_keys=extra_keys,
        cuts=cuts,
        passes=passes,
        keep_extras=keep_extras,
        clean_overlay=clean_overlay,
        face_gate=face_gate,
        waivers=waivers,
        video_file=video_path.name,
        masks_file=masks_file,
    )

    plan_path = work / _PLAN_NAME
    report_path = work / _REPORT_NAME
    report_path.unlink(missing_ok=True)
    plan_path.write_text(plan.to_json(), encoding="utf-8")
    _run_engine(plan_path, report_path, plan, processes)
    report = _read_report(report_path, plan)

    if report.status == "body_leak":
        raise PermanentError(
            "input_rejected",
            report.message or "a real person's body is visible in the kept source background",
        )

    if report.status == "face_leak":
        face_files = [
            OutputFile(
                name,
                "application/json" if name.endswith(".json") else "image/jpeg",
                _require_file(work, name),
            )
            for name in report.face_files
        ]
        return HandlerOutcome(
            data={
                "rejected": True,
                "reason": "face_leak",
                "message": report.message,
                "firstFrame": report.first_frame,
                "faceLeakFrames": report.face_leak_frames,
                "faceTracks": report.face_tracks,
                "waivedFaceFrames": report.waived_face_frames,
                "keptRoleName": report.kept_role_name,
                "personLeakFrames": report.person_leak_frames,
                "faceReportFile": report.face_files[0],
            },
            files=face_files,
        )

    pass_files = [
        OutputFile(fname, "video/mp4", _require_file(work, fname)) for fname in report.passes
    ]
    data: dict[str, Any] = {
        "passes": [
            {
                "startFrame": spec.start_frame,
                "endFrame": spec.end_frame,
                "padFrames": spec.pad_frames,
                "file": fname,
            }
            for spec, fname in zip(plan.passes, report.passes, strict=True)
        ]
    }
    if plan.face_gate:
        data["personLeakFrames"] = report.person_leak_frames or 0
    return HandlerOutcome(data=data, files=pass_files)
