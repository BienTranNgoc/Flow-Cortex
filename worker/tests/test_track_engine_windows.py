"""The tracker child's window propagation and mask assembly against a scripted predictor.

Needs numpy, not torch: the predictor and the logits-to-mask conversion are injected, so these
cases run in the overlay test environment.
"""

from __future__ import annotations

import json
import os
import subprocess
import sys
from collections.abc import Iterator
from pathlib import Path
from typing import Any

import numpy as np
import pytest
from numpy.typing import NDArray

from flowcortex_worker.engines import track_roles as engine
from flowcortex_worker.trend_studio import masks
from flowcortex_worker.trend_studio.tracking import (
    FRAME_PATTERN,
    WINDOW_FRAMES,
    PlanMark,
    PlanObject,
    TrackPlan,
    parse_report,
)

SHAPE = (32, 48)
HEIGHT, WIDTH = SHAPE
BOX = (1.0, 2.0, 30.0, 20.0)
Stack = NDArray[np.uint8]


def to_mask(logits: Any) -> Any:
    return logits[0, 0] > 0


def blob() -> NDArray[np.bool_]:
    shape = np.zeros(SHAPE, dtype=bool)
    shape[4:20, 6:30] = True
    return shape


class FakePredictor:
    """A still object: a mark seeds the blob, a mask seeds that very mask, and every frame of a
    pass shows what the state holds, so a broken chain of windows shows as empty frames."""

    def __init__(self) -> None:
        self.folders: list[str] = []
        self.listings: list[list[tuple[str, str]]] = []
        self.init_kwargs: list[dict[str, Any]] = []
        self.seeds: list[tuple[str, int, int]] = []
        self.prompts: list[dict[str, Any]] = []
        self.resets = 0

    def init_state(self, video_path: str, **kwargs: Any) -> dict[str, Any]:
        names = sorted(os.listdir(video_path))
        self.folders.append(video_path)
        self.listings.append([(n, os.readlink(os.path.join(video_path, n))) for n in names])
        self.init_kwargs.append(kwargs)
        return {"n": len(names), "mask": np.zeros(SHAPE, dtype=bool)}

    def add_new_points_or_box(
        self,
        state: dict[str, Any],
        frame_idx: int,
        obj_id: int,
        points: Any = None,
        labels: Any = None,
        box: Any = None,
    ) -> None:
        state["mask"] = blob()
        self.seeds.append(("prompt", frame_idx, state["n"]))
        self.prompts.append(
            {
                "frame": frame_idx,
                "points": None if points is None else np.asarray(points).tolist(),
                "labels": None if labels is None else np.asarray(labels).tolist(),
                "box": None if box is None else np.asarray(box).tolist(),
            }
        )

    def add_new_mask(self, state: dict[str, Any], frame_idx: int, obj_id: int, mask: Any) -> None:
        state["mask"] = np.asarray(mask).copy()
        self.seeds.append(("mask", frame_idx, state["n"]))

    def propagate_in_video(
        self, state: dict[str, Any], start_frame_idx: int, reverse: bool = False
    ) -> Iterator[tuple[int, list[int], Any]]:
        order = range(start_frame_idx, -1, -1) if reverse else range(start_frame_idx, state["n"])
        for i in order:
            yield i, [1], np.where(state["mask"], 1.0, -1.0)[None, None]

    def reset_state(self, state: dict[str, Any]) -> None:
        self.resets += 1


def make_frames(root: Path, count: int) -> list[Path]:
    folder = root / "decoded"
    folder.mkdir(exist_ok=True)
    paths = []
    for n in range(count):
        path = folder / (FRAME_PATTERN % n)
        path.touch()
        paths.append(path)
    return paths


def track(predictor: Any, frames: list[Path], marks: list[PlanMark], work_dir: Path) -> Stack:
    return engine.track_object(predictor, frames, marks, HEIGHT, WIDTH, work_dir, to_mask=to_mask)


def box_mark(frame: int, negative: tuple[tuple[float, float], ...] = ()) -> PlanMark:
    return PlanMark(frame, None, BOX, negative)


def point_mark(frame: int, *points: tuple[float, float]) -> PlanMark:
    return PlanMark(frame, points or ((10.0, 10.0),), None, ())


def present(stack: Stack) -> list[bool]:
    return [bool(flag) for flag in masks.present_flags(stack)]


def columns(stack: Stack, frame: int) -> int:
    return int(masks.unpack_frame(stack[frame], WIDTH)[0].sum())


def test_a_long_scene_runs_in_windows_of_symlinked_frames_with_continuous_masks(
    tmp_path: Path,
) -> None:
    frames = make_frames(tmp_path, 500)
    predictor = FakePredictor()

    out = track(predictor, frames, [point_mark(300)], tmp_path)

    assert out.shape == (500, HEIGHT, masks.packed_width(WIDTH)) and out.dtype == np.uint8
    spans = [(288, 433), (432, 500), (144, 289), (0, 145)]
    assert [len(listing) for listing in predictor.listings] == [e - s for s, e in spans]
    for listing, (start, end) in zip(predictor.listings, spans, strict=True):
        assert [name for name, _ in listing] == [f"{i:05d}.jpg" for i in range(end - start)]
        assert [target for _, target in listing] == [str(frames[i]) for i in range(start, end)]
    assert max(len(listing) for listing in predictor.listings) <= WINDOW_FRAMES + 1
    assert [seed[0] for seed in predictor.seeds] == ["prompt", "mask", "mask", "mask"]
    assert all(np.array_equal(masks.unpack_frame(out[i], WIDTH), blob()) for i in range(500)), (
        "a mask is missing or wrong somewhere in the 500 frames"
    )
    assert predictor.resets == 4
    assert all(not Path(folder).exists() for folder in predictor.folders)
    assert [p for p in tmp_path.iterdir() if p.name.startswith("sam2-window-")] == []
    assert all(kwargs == {"offload_video_to_cpu": True, "offload_state_to_cpu": True}
               for kwargs in predictor.init_kwargs)  # fmt: skip


def test_an_empty_boundary_mask_leaves_the_next_unmarked_window_unseeded(tmp_path: Path) -> None:
    class LoseAtBoundary(FakePredictor):
        def propagate_in_video(
            self, state: dict[str, Any], start_frame_idx: int, reverse: bool = False
        ) -> Iterator[tuple[int, list[int], Any]]:
            for i, ids, logits in super().propagate_in_video(state, start_frame_idx, reverse):
                lost = not reverse and i == state["n"] - 1
                yield i, ids, -np.ones((1, 1, *SHAPE)) if lost else logits

    frames = make_frames(tmp_path, 500)
    predictor = LoseAtBoundary()

    out = track(predictor, frames, [point_mark(300)], tmp_path)

    flags = present(out)
    assert not any(flags[432:]) and all(flags[:432]), sum(flags)
    # The forward window [432, 500) never opens: only the key window and the two before it do.
    assert [len(listing) for listing in predictor.listings] == [145, 145, 145]
    assert [seed[0] for seed in predictor.seeds] == ["prompt", "mask", "mask"]


def test_a_window_with_its_own_mark_after_a_lost_boundary_is_seeded_from_that_mark(
    tmp_path: Path,
) -> None:
    class LoseAtBoundary(FakePredictor):
        def propagate_in_video(
            self, state: dict[str, Any], start_frame_idx: int, reverse: bool = False
        ) -> Iterator[tuple[int, list[int], Any]]:
            for i, ids, logits in super().propagate_in_video(state, start_frame_idx, reverse):
                lost = not reverse and i == state["n"] - 1 and state["n"] == WINDOW_FRAMES + 1
                yield i, ids, -np.ones((1, 1, *SHAPE)) if lost else logits

    frames = make_frames(tmp_path, 255)
    predictor = LoseAtBoundary()

    out = track(predictor, frames, [box_mark(20), box_mark(200)], tmp_path)

    assert all(present(out))
    assert [seed[0] for seed in predictor.seeds] == ["prompt", "prompt"]


def test_the_shared_frame_of_two_key_windows_keeps_the_nearer_marks_mask(tmp_path: Path) -> None:
    class Tagged(FakePredictor):
        """The mask is as many columns wide as the x of the seeding point."""

        def add_new_points_or_box(
            self,
            state: dict[str, Any],
            frame_idx: int,
            obj_id: int,
            points: Any = None,
            labels: Any = None,
            box: Any = None,
        ) -> None:
            super().add_new_points_or_box(state, frame_idx, obj_id, points, labels, box)
            state["mask"] = np.zeros(SHAPE, dtype=bool)
            state["mask"][0:2, 0 : int(points[0][0])] = True

    frames = make_frames(tmp_path, 300)
    # Frame 144 is shared by windows [0, 145) and [144, 289); marks 141 and 284 lie 3 and 140
    # frames from it.
    out = track(
        Tagged(), frames, [point_mark(141, (2.0, 1.0)), point_mark(284, (4.0, 1.0))], tmp_path
    )

    assert (columns(out, 143), columns(out, 144), columns(out, 145)) == (2, 2, 4)


def test_a_key_window_with_two_marks_propagates_both_ways_from_each(tmp_path: Path) -> None:
    class PerSeed(FakePredictor):
        """A pass from mark 20 shows 2 columns, a pass from mark 110 shows 4."""

        calls: list[tuple[int, bool]]

        def propagate_in_video(
            self, state: dict[str, Any], start_frame_idx: int, reverse: bool = False
        ) -> Iterator[tuple[int, list[int], Any]]:
            state["mask"] = np.zeros(SHAPE, dtype=bool)
            state["mask"][0:2, 0 : 2 if start_frame_idx == 20 else 4] = True
            self.calls = [*getattr(self, "calls", []), (start_frame_idx, reverse)]
            yield from super().propagate_in_video(state, start_frame_idx, reverse)

    frames = make_frames(tmp_path, 255)
    predictor = PerSeed()

    out = track(predictor, frames, [point_mark(20), point_mark(110)], tmp_path)

    assert set(predictor.calls) >= {(20, False), (20, True), (110, False), (110, True)}
    # Each frame belongs to the pass from the nearest mark.
    assert (columns(out, 30), columns(out, 100), columns(out, 130)) == (2, 4, 4)


def test_points_are_seeded_positive_and_exclusion_points_negative(tmp_path: Path) -> None:
    frames = make_frames(tmp_path, 255)
    predictor = FakePredictor()
    mark = PlanMark(110, ((10.0, 10.0), (12.0, 12.0)), None, ((40.0, 5.0),))

    track(predictor, frames, [mark], tmp_path)

    [prompt] = predictor.prompts
    assert prompt["points"] == [[10.0, 10.0], [12.0, 12.0], [40.0, 5.0]]
    assert prompt["labels"] == [1, 1, 0] and prompt["box"] is None


def test_a_box_with_an_exclusion_point_is_seeded_as_a_box_plus_a_negative_point(
    tmp_path: Path,
) -> None:
    frames = make_frames(tmp_path, 255)
    predictor = FakePredictor()

    track(predictor, frames, [box_mark(110, ((40.0, 5.0),))], tmp_path)

    [prompt] = predictor.prompts
    assert prompt["box"] == list(BOX)
    assert prompt["points"] == [[40.0, 5.0]] and prompt["labels"] == [0]


def test_a_box_without_exclusions_is_seeded_as_the_box_only(tmp_path: Path) -> None:
    frames = make_frames(tmp_path, 255)
    predictor = FakePredictor()

    track(predictor, frames, [box_mark(110)], tmp_path)

    [prompt] = predictor.prompts
    assert prompt["box"] == list(BOX)
    assert prompt["points"] is None and prompt["labels"] is None


def test_a_tracker_failure_still_removes_the_window_folder_and_resets_the_state(
    tmp_path: Path,
) -> None:
    class Boom(FakePredictor):
        def propagate_in_video(
            self, state: dict[str, Any], start_frame_idx: int, reverse: bool = False
        ) -> Iterator[tuple[int, list[int], Any]]:
            raise RuntimeError("boom")
            yield  # pragma: no cover

    frames = make_frames(tmp_path, 30)
    predictor = Boom()

    with pytest.raises(RuntimeError, match="boom"):
        track(predictor, frames, [box_mark(5)], tmp_path)

    assert predictor.resets == 1
    assert [p for p in tmp_path.iterdir() if p.name.startswith("sam2-window-")] == []


def plan_of(
    objects: list[PlanObject],
    *,
    roles: tuple[str, ...] = ("a", "b"),
    seeds: tuple[tuple[int, ...], ...] = ((12,), (5,)),
    frame_count: int = 48,
    decoded: int = 48,
    width: int = WIDTH,
    height: int = HEIGHT,
) -> TrackPlan:
    return TrackPlan(width, height, frame_count, decoded, roles, seeds, tuple(objects))


def obj(role: str, scene: int, instance: int, start: int, end: int) -> PlanObject:
    return PlanObject(role, scene, instance, start, end, (PlanMark(0, ((1.0, 1.0),), None, ()),))


def scene_stack(frame_flags: list[bool], columns_set: slice) -> Stack:
    shape = np.zeros((len(frame_flags), HEIGHT, WIDTH), dtype=bool)
    for i, on in enumerate(frame_flags):
        if on:
            shape[i, 10:14, columns_set] = True
    return masks.pack(shape)


def test_instances_of_one_product_role_are_united_and_each_gets_a_presence_list() -> None:
    plan = plan_of(
        [obj("a", 0, 0, 0, 24), obj("a", 0, 1, 0, 24), obj("b", 1, 0, 24, 48)],
        seeds=((5,), (30,)),
    )
    first = scene_stack([True] * 24, slice(0, 8))
    second = scene_stack([True] * 12 + [False] * 12, slice(20, 28))
    third = scene_stack([True] * 24, slice(0, 8))

    stacks, report = engine.assemble(plan, [first, second, third])

    assert [s.shape for s in stacks] == [(48, HEIGHT, masks.packed_width(WIDTH))] * 2
    union = masks.unpack_frame(stacks[0][3], WIDTH)
    assert union[10, 0:8].all() and union[10, 20:28].all()
    # Frames 12-23 of the second instance are 12 absent frames: too long to be filled.
    assert not masks.unpack_frame(stacks[0][20], WIDTH)[10, 20:28].any()
    assert masks.unpack_frame(stacks[0][20], WIDTH)[10, 0:8].all()
    assert not stacks[0][24:].any(), "a role marked only in scene 0 stays empty elsewhere"
    assert not stacks[1][:24].any()
    assert [(o["role"], o["scene"], o["instance"]) for o in report["objects"]] == [
        ("a", 0, 0),
        ("a", 0, 1),
        ("b", 1, 0),
    ]
    assert [o["present"] for o in report["objects"]][1] == [1] * 12 + [0] * 12
    assert parse_report(json.dumps(report), plan)[0] == [True] * 24


def test_short_gaps_are_filled_in_the_masks_but_reported_as_absent() -> None:
    plan = plan_of([obj("a", 0, 0, 0, 24)], roles=("a",), seeds=((5,),), frame_count=24)
    flags = [True] * 5 + [False] * 6 + [True] * 6 + [False] * 7
    result = scene_stack(flags, slice(0, 8))

    stacks, report = engine.assemble(plan, [result])

    assert present(stacks[0]) == [True] * 17 + [False] * 7
    assert report["objects"][0]["present"] == [int(f) for f in flags]


def test_frames_the_decode_did_not_write_are_absent_in_the_report() -> None:
    plan = plan_of([obj("a", 0, 0, 0, 24)], roles=("a",), seeds=((5,),), frame_count=24, decoded=20)
    result = scene_stack([True] * 20, slice(0, 8))

    stacks, report = engine.assemble(plan, [result])

    assert stacks[0].shape[0] == 24
    assert report["objects"][0]["present"] == [1] * 20 + [0] * 4
    assert parse_report(json.dumps(report), plan) == [[True] * 20 + [False] * 4]


def test_the_masks_archive_holds_size_masks_and_seeds_per_role_position(tmp_path: Path) -> None:
    plan = plan_of(
        [obj("a", 0, 0, 0, 96), obj("b", 0, 0, 0, 96)],
        seeds=((12, 60), (30,)),
        frame_count=96,
        width=854,
        height=480,
    )
    stacks = [np.zeros((96, 480, 107), dtype=np.uint8) for _ in plan.roles]
    stacks[1][3, 5, 6] = 255
    target = tmp_path / "masks.npz"

    engine.write_masks(target, plan, stacks)

    with np.load(target) as archive:
        assert sorted(archive.files) == ["role_0", "role_1", "seeds_0", "seeds_1", "size"]
        assert archive["size"].tolist() == [96, 480, 854]
        assert archive["role_0"].shape == archive["role_1"].shape == (96, 480, 107)
        assert archive["role_0"].dtype == np.uint8
        assert archive["role_1"][3, 5, 6] == 255
        assert archive["seeds_0"].tolist() == [12, 60] and archive["seeds_0"].dtype == np.int32
        assert archive["seeds_1"].tolist() == [30] and archive["seeds_1"].dtype == np.int32


def valid_plan() -> TrackPlan:
    return plan_of([obj("a", 0, 0, 0, 24)], roles=("a",), seeds=((5,),), frame_count=24, decoded=24)


def run_child(work: Path, code: str, *args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        [sys.executable, "-c", code, *args],
        capture_output=True,
        text=True,
        timeout=120,
        cwd=work,
    )


def test_the_tracker_module_imports_without_numpy() -> None:
    done = subprocess.run(
        [
            sys.executable,
            "-c",
            "import sys; sys.modules['numpy'] = None; import flowcortex_worker.engines.track_roles",
        ],
        capture_output=True,
        text=True,
        timeout=120,
    )

    assert done.returncode == 0, done.stderr


def test_a_worker_without_numpy_exits_3_with_the_reason(tmp_path: Path) -> None:
    (tmp_path / "plan.json").write_text(valid_plan().to_json(), encoding="utf-8")
    code = (
        "import sys; sys.modules['numpy'] = None; "
        "from flowcortex_worker.engines.track_roles import main; "
        "sys.exit(main(sys.argv[1:]))"
    )

    done = run_child(
        tmp_path,
        code,
        *("--work-dir", str(tmp_path)),
        *("--plan", str(tmp_path / "plan.json")),
        *("--output", str(tmp_path / "report.json")),
        *("--masks", str(tmp_path / "masks.npz")),
    )

    assert done.returncode == 3, done.stderr
    assert "numpy" in done.stderr
    assert not (tmp_path / "report.json").exists() and not (tmp_path / "masks.npz").exists()


def test_a_plan_that_does_not_parse_exits_1_before_anything_loads(
    tmp_path: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    (tmp_path / "plan.json").write_text('{"version": 1}', encoding="utf-8")

    code = engine.main(
        [
            *("--work-dir", str(tmp_path)),
            *("--plan", str(tmp_path / "plan.json")),
            *("--output", str(tmp_path / "report.json")),
            *("--masks", str(tmp_path / "masks.npz")),
        ]
    )

    assert code == 1
    assert "plan" in capsys.readouterr().err


def test_a_missing_plan_file_exits_1(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    code = engine.main(
        [
            *("--work-dir", str(tmp_path)),
            *("--plan", str(tmp_path / "absent.json")),
            *("--output", str(tmp_path / "report.json")),
            *("--masks", str(tmp_path / "masks.npz")),
        ]
    )

    assert code == 1
    assert "plan" in capsys.readouterr().err


@pytest.mark.parametrize("escaping", ["plan", "output", "masks"])
def test_a_path_outside_the_work_directory_is_refused(tmp_path: Path, escaping: str) -> None:
    work = tmp_path / "work"
    work.mkdir()
    paths = {
        "plan": work / "plan.json",
        "output": work / "report.json",
        "masks": work / "masks.npz",
    }
    paths[escaping] = tmp_path / "elsewhere"
    paths["plan"].write_text(valid_plan().to_json(), encoding="utf-8")

    with pytest.raises(SystemExit) as refused:
        engine.main(
            [
                *("--work-dir", str(work)),
                *("--plan", str(paths["plan"])),
                *("--output", str(paths["output"])),
                *("--masks", str(paths["masks"])),
            ]
        )

    assert refused.value.code == 2


def test_a_model_directory_outside_the_work_directory_and_the_model_root_is_refused(
    tmp_path: Path,
) -> None:
    work = tmp_path / "work"
    work.mkdir()
    (work / "plan.json").write_text(valid_plan().to_json(), encoding="utf-8")

    with pytest.raises(SystemExit) as refused:
        engine.main(
            [
                *("--work-dir", str(work)),
                *("--plan", str(work / "plan.json")),
                *("--output", str(work / "report.json")),
                *("--masks", str(work / "masks.npz")),
                *("--model-dir", str(tmp_path / "elsewhere")),
            ]
        )

    assert refused.value.code == 2
