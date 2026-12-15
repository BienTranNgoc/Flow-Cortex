"""SAM 2.1 tracker child: `python -m flowcortex_worker.engines.track_roles`.

Reads the plan the handler wrote, tracks every marked (role, scene, instance) alone through its
scene (on the device `FLOWCORTEX_TORCH_DEVICE` picks, CPU by default), and writes `masks.npz`
(all roles, short gaps filled) and a report of where each object was found. The model loads once
for all objects, from a local directory, never from the network.

The module level imports the standard library and worker standard-library modules only: a worker
image without numpy or torch must still reach `main` and answer with `EXIT_UNLOADABLE`, so the
heavy libraries load inside `main`'s guarded block and inside the functions that need them.

Every path argument is confined on its fully resolved form: plan, output, masks and frames must
lie inside `--work-dir`, the model directory inside `--work-dir` or `MODEL_ROOT`.
"""

from __future__ import annotations

import argparse
import contextlib
import json
import os
import shutil
import sys
import tempfile
import time
from collections.abc import Callable, Sequence
from contextlib import AbstractContextManager
from pathlib import Path
from typing import TYPE_CHECKING, Any

from ..trend_studio.tracking import PlanMark, TrackPlan, Window, frame_name, plan_windows
from . import EXIT_UNLOADABLE
from .device import DeviceUnavailable, torch_device
from .role_suggest import MODEL_ROOT, confine

if TYPE_CHECKING:
    import numpy as np
    from numpy.typing import NDArray

MODEL_DIR = MODEL_ROOT / "trend" / "sam2"
CHECKPOINT = "sam2.1_hiera_tiny.pt"
CONFIG = "configs/sam2.1/sam2.1_hiera_t.yaml"


def _add_mark(predictor: Any, state: Any, frame: int, mark: PlanMark) -> None:
    import numpy as np

    negative = np.asarray(mark.negative, np.float32).reshape(-1, 2)
    if mark.box is not None:
        extra: dict[str, Any] = {}
        if len(negative):
            extra = {"points": negative, "labels": np.zeros(len(negative), np.int32)}
        predictor.add_new_points_or_box(
            state, frame_idx=frame, obj_id=1, box=np.asarray(mark.box, np.float32), **extra
        )
        return
    positive = mark.points or ()
    points = np.asarray([*positive, *negative.tolist()], np.float32)
    labels = np.asarray([1] * len(positive) + [0] * len(negative), np.int32)
    predictor.add_new_points_or_box(state, frame_idx=frame, obj_id=1, points=points, labels=labels)


def _propagate_window(
    predictor: Any,
    folder: Path,
    window: Window,
    marks: Sequence[PlanMark],
    out: NDArray[np.uint8],
    nearest: NDArray[np.float64],
    width: int,
    to_mask: Callable[[Any], NDArray[np.bool_]],
) -> None:
    import numpy as np

    from ..trend_studio import masks as packing

    start, end, kind = window.start, window.end, window.kind
    boundary = start if kind == "fwd" else end - 1
    if kind != "key":
        # A window without marks continues from its neighbour's boundary frame; an object lost
        # there stays lost, and no state is opened for it.
        boundary_mask = packing.unpack_frame(out[boundary], width)
        if not boundary_mask.any():
            return
    state = predictor.init_state(
        video_path=str(folder), offload_video_to_cpu=True, offload_state_to_cpu=True
    )
    try:
        if kind == "key":
            for mark in marks:
                if mark.frame in window.seeds:
                    _add_mark(predictor, state, mark.frame - start, mark)
            passes = [(f - start, reverse) for f in window.seeds for reverse in (False, True)]
        else:
            local = boundary - start
            predictor.add_new_mask(state, frame_idx=local, obj_id=1, mask=boundary_mask)
            passes = [(local, kind == "back")]
        for local, reverse in passes:
            for i, _, logits in predictor.propagate_in_video(
                state, start_frame_idx=local, reverse=reverse
            ):
                if kind != "key" and i == local:
                    continue  # the boundary frame already holds the neighbouring window's mask
                frame = start + i
                # The mark a mask came from is `local` frames in; the nearer mark's mask wins,
                # between the passes of one window and on a frame two key windows share.
                distance = abs(i - local) if kind == "key" else np.inf
                if distance <= nearest[frame]:
                    nearest[frame] = distance
                    out[frame] = packing.pack(to_mask(logits))
    finally:
        predictor.reset_state(state)
        del state


def track_object(
    predictor: Any,
    frame_paths: Sequence[Path],
    marks: Sequence[PlanMark],
    height: int,
    width: int,
    work_dir: Path,
    to_mask: Callable[[Any], NDArray[np.bool_]],
    window_context: Callable[[], AbstractContextManager[Any]] = contextlib.nullcontext,
) -> NDArray[np.uint8]:
    """Packed masks `[len(frame_paths), height, ceil(width / 8)]` of one object over its scene.

    `marks` hold scene-local frames. Each window of `plan_windows` is a folder of symlinks named
    `00000.jpg ...` under `work_dir`, the layout the SAM 2 JPEG loader reads, removed afterwards.
    `to_mask` turns the predictor's logits for a frame into a bool `[height, width]` mask.
    """
    import numpy as np

    from ..trend_studio import masks as packing

    total = len(frame_paths)
    out = np.zeros((total, height, packing.packed_width(width)), np.uint8)
    nearest = np.full(total, np.inf)
    for window in plan_windows(total, [mark.frame for mark in marks]):
        folder = Path(tempfile.mkdtemp(prefix="sam2-window-", dir=work_dir))
        try:
            for i in range(window.start, window.end):
                (folder / f"{i - window.start:05d}.jpg").symlink_to(frame_paths[i])
            with window_context():
                _propagate_window(predictor, folder, window, marks, out, nearest, width, to_mask)
        finally:
            shutil.rmtree(folder, ignore_errors=True)
    return out


def assemble(
    plan: TrackPlan, results: Sequence[NDArray[np.uint8]]
) -> tuple[list[NDArray[np.uint8]], dict[str, Any]]:
    """One packed stack per role, in `plan.roles` order, and the report.

    `results[i]` holds object `i`'s masks over the decoded frames of its scene. Presence is
    recorded before short gaps are filled, so the handler reports what the tracker lost.
    """
    import numpy as np

    from ..trend_studio import masks as packing

    row = packing.packed_width(plan.width)
    stacks = [np.zeros((plan.frame_count, plan.height, row), np.uint8) for _ in plan.roles]
    objects: list[dict[str, Any]] = []
    for planned, result in zip(plan.objects, results, strict=True):
        length = planned.end - planned.start
        flags = np.zeros(length, dtype=bool)
        flags[: len(result)] = packing.present_flags(result)
        scene = np.zeros((length, plan.height, row), np.uint8)
        scene[: len(result)] = result
        packing.fill_short_gaps(scene, flags)
        stacks[plan.roles.index(planned.role)][planned.start : planned.end] |= scene
        objects.append(
            {
                "role": planned.role,
                "scene": planned.scene,
                "instance": planned.instance,
                "present": [int(flag) for flag in flags],
            }
        )
    return stacks, {"objects": objects}


def write_masks(path: Path, plan: TrackPlan, stacks: Sequence[NDArray[np.uint8]]) -> None:
    import numpy as np

    arrays: dict[str, Any] = {"size": np.array([plan.frame_count, plan.height, plan.width])}
    for i, stack in enumerate(stacks):
        arrays[f"role_{i}"] = stack
        arrays[f"seeds_{i}"] = np.array(plan.seeds[i], dtype=np.int32)
    np.savez_compressed(path, **arrays)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="track_roles")
    parser.add_argument("--model-dir", type=Path, default=MODEL_DIR)
    parser.add_argument("--work-dir", required=True, type=Path)
    parser.add_argument("--plan", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--masks", required=True, type=Path)
    args = parser.parse_args(argv)

    try:
        work_dir = args.work_dir.resolve()
        model_dir = confine(args.model_dir, work_dir, MODEL_ROOT)
        plan_path = confine(args.plan, work_dir)
        output = confine(args.output, work_dir)
        masks_path = confine(args.masks, work_dir)
    except ValueError as refused:
        parser.error(str(refused))

    try:
        plan = TrackPlan.from_json(plan_path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as refused:
        print(f"the track plan is unusable: {refused}", file=sys.stderr)
        return 1

    started = time.perf_counter()
    try:
        import numpy as np
        import torch
        from hydra.errors import HydraException
        from sam2.build_sam import build_sam2_video_predictor
    except ImportError as failed:
        print(f"the tracker libraries cannot be loaded: {failed!r}", file=sys.stderr)
        return EXIT_UNLOADABLE
    torch.set_num_threads(len(os.sched_getaffinity(0)))
    checkpoint = model_dir / CHECKPOINT
    try:
        if not checkpoint.is_file():
            raise FileNotFoundError(f"no checkpoint {CHECKPOINT} in {model_dir}")
        predictor = build_sam2_video_predictor(
            CONFIG, str(checkpoint), device=torch_device(torch)
        )
    except (ImportError, OSError, HydraException, DeviceUnavailable) as failed:
        print(f"SAM 2 cannot be loaded: {failed!r}", file=sys.stderr)
        return EXIT_UNLOADABLE
    print(
        f"trend-engine: load={time.perf_counter() - started:.2f} threads={torch.get_num_threads()}",
        file=sys.stderr,
    )

    try:
        frame_paths = [
            confine(work_dir / frame_name(n), work_dir) for n in range(plan.decoded_frames)
        ]
    except ValueError as refused:
        print(f"a decoded frame is unusable: {refused}", file=sys.stderr)
        return 1
    absent = next((path for path in frame_paths if not path.is_file()), None)
    if absent is not None:
        print(f"the decoded frame {absent.name} is missing", file=sys.stderr)
        return 1

    def to_mask(logits: Any) -> NDArray[np.bool_]:
        return np.asarray((logits[0, 0] > 0).cpu().numpy(), dtype=bool)

    results = [
        track_object(
            predictor,
            frame_paths[planned.start : min(planned.end, plan.decoded_frames)],
            planned.marks,
            plan.height,
            plan.width,
            work_dir,
            to_mask,
            torch.inference_mode,
        )
        for planned in plan.objects
    ]
    stacks, report = assemble(plan, results)
    write_masks(masks_path, plan, stacks)
    output.write_text(json.dumps(report), encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
