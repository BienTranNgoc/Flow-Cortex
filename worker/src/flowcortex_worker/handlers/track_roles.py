"""Follows each marked object through its scene of a normalised clip; standard library only.

SAM 2 runs as a `python -m` child of the job's process runner, so torch and numpy are never
imported here and a watchdog kill reaches it. The handler checks everything before the child
starts and checks the child's report and mask archive against the plan it wrote.
"""

from __future__ import annotations

import sys
import zipfile
from collections.abc import Mapping
from pathlib import Path
from typing import Any

from ..contracts.media_job import MediaJob
from ..engines import EXIT_UNLOADABLE
from ..errors import PermanentError, TransientError
from ..runtime import ProcessRunner
from ..trend_studio.marks import (
    Role,
    mark_frames,
    object_count,
    to_pixels,
    validate_marks,
    validate_roles,
)
from ..trend_studio.scenes import Scene, validate_scenes
from ..trend_studio.tracking import (
    FRAME_PATTERN,
    PlanMark,
    PlanObject,
    TrackPlan,
    check_work,
    find_gaps,
    frame_name,
    parse_report,
    pass_frames,
)
from ..video_analysis.scenes import FPS, MAX_SEC, STANDARD_SIZES
from ..video_analysis.streams import probe_video, tool_failure
from . import HandlerOutcome, OutputFile
from ._audio_input import last_line

ENGINE_MODULE = "flowcortex_worker.engines.track_roles"
_PLAN_NAME = "track_plan.json"
_REPORT_NAME = "track_report.json"
_MASKS_NAME = "masks.npz"


def _invalid(detail: str) -> PermanentError:
    return PermanentError("provider_response_invalid", f"the tracker's output {detail}")


def _decode_frames(
    video_path: Path, stream_index: int, frame_total: int, processes: ProcessRunner
) -> int:
    """One ffmpeg decode of frames `0 .. frame_total - 1` beside the clip; returns how many of
    them were written (a clip shorter than its last scene writes fewer)."""
    work = video_path.parent
    completed = processes.run(
        [
            "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
            "-protocol_whitelist", "file", "-i", str(video_path),
            "-map", f"0:{stream_index}", "-frames:v", str(frame_total),
            "-fps_mode", "passthrough", "-q:v", "2", "-start_number", "0",
            str(work / FRAME_PATTERN),
        ]
    )  # fmt: skip
    if completed.returncode != 0:
        raise tool_failure(
            "ffmpeg",
            f"decoding the frames failed (exit {completed.returncode}): "
            f"{last_line(completed, work)}",
        )
    written = 0
    while written < frame_total and (work / frame_name(written)).is_file():
        written += 1
    if written == 0:
        raise tool_failure("ffmpeg", "no frame was written")
    return written


def _build_plan(
    roles: list[Role],
    scenes: list[Scene],
    marks: dict[tuple[str, int, int], list[Any]],
    stream_size: tuple[int, int],
    decoded: int,
) -> TrackPlan:
    """The plan the child reads: objects in scene, role position and instance order, marks in
    pixels with frames local to their scene."""
    width, height = stream_size
    position = {role.key: i for i, role in enumerate(roles)}
    objects: list[PlanObject] = []
    for (key, scene_index, instance), object_marks in sorted(
        marks.items(), key=lambda item: (item[0][1], position[item[0][0]], item[0][2])
    ):
        scene = scenes[scene_index]
        for mark in object_marks:
            if mark.frame >= decoded:
                raise PermanentError(
                    "contract_violation",
                    f"role {key!r} scene {scene_index}: the mark on frame {mark.frame} lies past "
                    f"the decoded clip ({decoded} frames)",
                )
        pixel_marks = to_pixels(object_marks, width, height, scene.start_frame)
        objects.append(
            PlanObject(
                key,
                scene_index,
                instance,
                scene.start_frame,
                scene.end_frame,
                tuple(PlanMark(m.frame, m.points, m.box, m.negative) for m in pixel_marks),
            )
        )
    return TrackPlan(
        width,
        height,
        scenes[-1].end_frame,
        decoded,
        tuple(role.key for role in roles),
        tuple(tuple(mark_frames(marks, role.key)) for role in roles),
        tuple(objects),
    )


def _run_tracker(
    plan_path: Path, report_path: Path, masks_path: Path, processes: ProcessRunner
) -> None:
    """Runs the tracker child once for every object of the job."""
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
            "--masks",
            str(masks_path),
        ]
    )
    code = completed.returncode
    if code == 0:
        return
    if code < 0:
        # A kill the job sent raises ProcessKilled from `run`; any other signal is the system's,
        # typically the out-of-memory killer, and a redelivery can succeed.
        raise TransientError(f"the tracker was ended by signal {-code}")
    reason = last_line(completed, work)
    if code == EXIT_UNLOADABLE:
        raise PermanentError(
            "provider_capability_unavailable", f"the tracker could not be loaded: {reason}"
        )
    raise PermanentError("provider_request_failed", f"the tracker failed: {reason}")


def _read_report(report_path: Path, masks_path: Path, plan: TrackPlan) -> list[list[bool]]:
    """The presence list of every planned object; the report or the mask archive that does not
    match the plan is refused."""
    try:
        presence = parse_report(report_path.read_text(encoding="utf-8"), plan)
    except (OSError, ValueError) as failed:
        raise _invalid(f"report is unusable: {failed}") from failed
    expected = {"size.npy"}
    for i in range(len(plan.roles)):
        expected |= {f"role_{i}.npy", f"seeds_{i}.npy"}
    try:
        with zipfile.ZipFile(masks_path) as archive:
            members = archive.namelist()
    except (OSError, zipfile.BadZipFile) as failed:
        raise _invalid(f"{_MASKS_NAME} could not be read as an archive") from failed
    if len(members) != len(expected) or set(members) != expected:
        raise _invalid(f"{_MASKS_NAME} must hold exactly size and one mask and seeds per role")
    return presence


def _track_gaps(
    plan: TrackPlan, presence: list[list[bool]], objects_of: dict[str, int]
) -> list[dict[str, Any]]:
    gaps: list[dict[str, Any]] = []
    for obj, flags in zip(plan.objects, presence, strict=True):
        for first, last in find_gaps(flags, obj.start):
            gap: dict[str, Any] = {
                "roleKey": obj.role,
                "scene": obj.scene,
                "fromFrame": first,
                "toFrame": last,
            }
            if objects_of[obj.role] > 1:
                gap["instance"] = obj.instance
            gaps.append(gap)
    return gaps


def handle(
    job: MediaJob,
    inputs: Mapping[str, Path],
    processes: ProcessRunner,
) -> HandlerOutcome:
    if set(inputs) != {"video"}:
        raise PermanentError(
            "contract_violation",
            f"track_roles needs exactly one input with key 'video' (got {sorted(inputs)})",
        )
    scenes = validate_scenes(job.params.get("scenes"))
    roles = validate_roles(job.params.get("roles"))
    marks = validate_marks(roles, job.params.get("marks"), scenes)
    check_work(pass_frames(scenes, marks))

    video_path = inputs["video"]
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

    last_scene_end = max(scenes[scene].end_frame for _, scene, _ in marks)
    decoded = _decode_frames(video_path, stream.index, last_scene_end, processes)
    plan = _build_plan(roles, scenes, marks, (stream.width, stream.height), decoded)

    work = video_path.parent
    plan_path, report_path, masks_path = (work / n for n in (_PLAN_NAME, _REPORT_NAME, _MASKS_NAME))
    plan_path.write_text(plan.to_json(), encoding="utf-8")
    _run_tracker(plan_path, report_path, masks_path, processes)
    presence = _read_report(report_path, masks_path, plan)

    return HandlerOutcome(
        data={"trackGaps": _track_gaps(plan, presence, object_count(marks))},
        files=[OutputFile(_MASKS_NAME, "application/octet-stream", masks_path)],
    )
