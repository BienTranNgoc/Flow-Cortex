"""clay_render engine: PassWriter, load_masks, clay/source pass rendering, face gate, CLI."""

from __future__ import annotations

import json
import shutil
import subprocess
from collections.abc import Callable
from pathlib import Path

import cv2
import numpy as np
import pytest
from numpy.typing import NDArray

from flowcortex_worker.engines import EXIT_UNLOADABLE
from flowcortex_worker.engines import clay_render as engine
from flowcortex_worker.trend_studio import masks as mask_packing
from flowcortex_worker.trend_studio.clay_plan import (
    SINGLE_ROLE_GREY,
    ClayPlan,
    ClayRole,
    FaceWaiver,
    PassSpec,
)
from flowcortex_worker.trend_studio.palette import PALETTE
from flowcortex_worker.video_analysis.scenes import FPS

pytestmark = pytest.mark.skipif(
    shutil.which("ffmpeg") is None, reason="ffmpeg is installed in the worker image"
)


def _write_video(path: Path, frames: list[NDArray[np.uint8]]) -> Path:
    height, width = frames[0].shape[:2]
    writer = engine.PassWriter(path, width, height)
    try:
        for rgb in frames:
            writer.write(rgb)
        writer.close()
    except BaseException:
        writer.close(abort=True)
        raise
    return path


def _count_video_frames(path: Path) -> int:
    completed = subprocess.run(
        [
            "ffprobe",
            "-v",
            "error",
            "-count_frames",
            "-select_streams",
            "v:0",
            "-show_entries",
            "stream=nb_read_frames",
            "-of",
            "csv=p=0",
            str(path),
        ],
        capture_output=True,
        text=True,
        check=True,
    )
    return int(completed.stdout.strip().split(",")[0])


def _read_video_frame(path: Path, index: int) -> NDArray[np.uint8]:
    cap = cv2.VideoCapture(str(path))
    try:
        frame: NDArray[np.uint8] | None = None
        for _ in range(index + 1):
            ok, bgr = cap.read()
            assert ok
            frame = np.asarray(cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB), dtype=np.uint8)
        assert frame is not None
        return frame
    finally:
        cap.release()


def _packed_stack(
    total: int, height: int, width: int, rect: tuple[int, int, int, int]
) -> NDArray[np.uint8]:
    x0, y0, x1, y1 = rect
    raw = np.zeros((total, height, width), dtype=bool)
    raw[:, y0:y1, x0:x1] = True
    return mask_packing.pack(raw)


class FakeEngines:
    def __init__(
        self,
        *,
        near_value: float = 0.5,
        people_fn: Callable[[int, NDArray[np.uint8]], list[NDArray[np.bool_]]] | None = None,
        text_boxes_list: list[tuple[int, int, int, int]] | None = None,
        faces_list: list[tuple[float, float, float, float, float]] | None = None,
    ) -> None:
        self.near_value = near_value
        self.people_fn = people_fn
        self.text_boxes_list = text_boxes_list or []
        self.faces_list = faces_list or []
        self.near_calls = 0
        self.people_calls = 0
        self.inpaint_calls = 0

    def nearness(self, frame_bgr: NDArray[np.uint8]) -> NDArray[np.float32]:
        self.near_calls += 1
        h, w = frame_bgr.shape[:2]
        return np.full((h, w), self.near_value, dtype=np.float32)

    def people(self, frame_bgr: NDArray[np.uint8]) -> list[NDArray[np.bool_]]:
        idx = self.people_calls
        self.people_calls += 1
        if self.people_fn is not None:
            return self.people_fn(idx, frame_bgr)
        return []

    def text_boxes(self, frame_bgr: NDArray[np.uint8]) -> list[tuple[int, int, int, int]]:
        return list(self.text_boxes_list)

    def inpaint(
        self, frame_bgr: NDArray[np.uint8], mask: NDArray[np.uint8]
    ) -> NDArray[np.uint8]:
        self.inpaint_calls += 1
        out = frame_bgr.copy()
        out[mask > 0] = (40, 40, 40)
        return out

    def faces(
        self, frame_bgr: NDArray[np.uint8]
    ) -> list[tuple[float, float, float, float, float]]:
        return list(self.faces_list)


def test_pass_writer_writes_playable_mp4_cleans_stderr_and_handles_abort(tmp_path: Path) -> None:
    out_mp4 = tmp_path / "out.mp4"
    stderr_log = Path(f"{out_mp4}.stderr.log")
    writer = engine.PassWriter(out_mp4, 160, 120)
    frame = np.full((120, 160, 3), 120, dtype=np.uint8)
    for _ in range(FPS):
        writer.write(frame)
    writer.close()

    assert out_mp4.is_file() and out_mp4.stat().st_size > 0
    assert not stderr_log.exists()
    assert _count_video_frames(out_mp4) == FPS

    with pytest.raises(RuntimeError):
        writer.write(frame)

    empty_mp4 = tmp_path / "empty.mp4"
    empty_writer = engine.PassWriter(empty_mp4, 160, 120)
    with pytest.raises(RuntimeError):
        empty_writer.close()
    assert not Path(f"{empty_mp4}.stderr.log").exists()

    abort_mp4 = tmp_path / "abort.mp4"
    abort_writer = engine.PassWriter(abort_mp4, 160, 120)
    abort_writer.close(abort=True)
    abort_writer.close(abort=True)
    assert not Path(f"{abort_mp4}.stderr.log").exists()


def test_load_masks_valid_and_error_cases(tmp_path: Path) -> None:
    h, w, n = 32, 48, 10
    stack = _packed_stack(n, h, w, (4, 4, 20, 20))

    no_seeds = tmp_path / "no_seeds.npz"
    np.savez_compressed(no_seeds, size=np.array([n, h, w], dtype=np.int32), role_0=stack)
    roles, seeds = engine.load_masks(no_seeds, 1, w, h)
    assert len(roles) == 1 and roles[0].shape == (n, h, mask_packing.packed_width(w))
    assert seeds == [None]

    with_seeds = tmp_path / "with_seeds.npz"
    np.savez_compressed(
        with_seeds,
        size=np.array([n, h, w], dtype=np.int32),
        role_0=stack,
        seeds_0=np.array([0, 5], dtype=np.int32),
    )
    roles2, seeds2 = engine.load_masks(with_seeds, 1, w, h)
    assert len(roles2) == 1
    assert seeds2 == [frozenset({0, 5})]

    with pytest.raises(ValueError, match="role arrays"):
        engine.load_masks(no_seeds, 2, w, h)

    with pytest.raises(ValueError, match="dimensions"):
        engine.load_masks(no_seeds, 1, w + 8, h)

    bad_dtype = tmp_path / "bad_dtype.npz"
    np.savez_compressed(
        bad_dtype,
        size=np.array([n, h, w], dtype=np.int32),
        role_0=stack.astype(np.int32),
    )
    with pytest.raises(ValueError, match="uint8"):
        engine.load_masks(bad_dtype, 1, w, h)

    bad_seed = tmp_path / "bad_seed.npz"
    np.savez_compressed(
        bad_seed,
        size=np.array([n, h, w], dtype=np.int32),
        role_0=stack,
        seeds_0=np.array([n], dtype=np.int32),
    )
    with pytest.raises(ValueError, match="seed"):
        engine.load_masks(bad_seed, 1, w, h)


def test_render_clay_passes_two_passes_padding_cuts_and_extras(tmp_path: Path) -> None:
    w, h, total = 160, 120, 40
    frames = [np.full((h, w, 3), 50 + (i % 20), dtype=np.uint8) for i in range(total)]
    video = _write_video(tmp_path / "clip.mp4", frames)
    role_mask = _packed_stack(total, h, w, (10, 10, 60, 90))

    extra_mask = np.zeros((h, w), dtype=bool)
    extra_mask[20:80, 100:140] = True
    engines = FakeEngines(people_fn=lambda _idx, _bgr: [extra_mask])

    plan = ClayPlan(
        width=w,
        height=h,
        total_frames=total,
        mode="clay",
        roles=(ClayRole(key="host", name="Host", kind="subject", colour=PALETTE[0]),),
        extra_keys=(),
        cuts=(10, 20),
        passes=(
            PassSpec(start_frame=0, end_frame=23, pad_frames=4, real_end=20),
            PassSpec(start_frame=20, end_frame=43, pad_frames=4, real_end=40),
        ),
        keep_extras=True,
        clean_overlay=False,
        face_gate=False,
        waivers=(),
        video_file=video.name,
        masks_file="masks.npz",
    )

    report = engine.render_clay_passes(video, plan, [role_mask], tmp_path, engines)
    assert report.status == "ok"
    assert report.passes == ("clay_00.mp4", "clay_01.mp4")
    assert engines.near_calls == total
    assert engines.people_calls == total
    for spec, name in zip(plan.passes, report.passes, strict=True):
        expected_frames = spec.end_frame - spec.start_frame + 1
        assert _count_video_frames(tmp_path / name) == expected_frames


def test_render_source_passes_clean_overlay_and_shot_bounded_kept_product(tmp_path: Path) -> None:
    w, h, total = 200, 160, 48
    base = np.full((h, w, 3), 40, dtype=np.uint8)
    base[60:140, 110:180] = (30, 200, 30)
    # Bright text inside kept product and bright overlay text outside kept product.
    base[80:100, 120:170] = (255, 255, 255)
    base[10:30, 10:80] = (255, 255, 255)
    video = _write_video(tmp_path / "src.mp4", [base.copy() for _ in range(total)])

    subject_stack = _packed_stack(total, h, w, (15, 50, 65, 130))
    kept_stack = _packed_stack(total, h, w, (110, 60, 180, 140))

    subject_bool = np.zeros((h, w), dtype=bool)
    subject_bool[50:130, 15:65] = True

    engines = FakeEngines(
        people_fn=lambda _idx, _bgr: [subject_bool],
        text_boxes_list=[(10, 80, 10, 30), (120, 170, 80, 100)],
    )
    scene_calls: list[Path] = []

    def fake_scores(path: Path) -> list[float]:
        scene_calls.append(path)
        return [0.0] * 24 + [0.5] + [0.0] * 23

    plan = ClayPlan(
        width=w,
        height=h,
        total_frames=total,
        mode="source",
        roles=(
            ClayRole(key="host", name="Host", kind="subject", colour=SINGLE_ROLE_GREY),
            ClayRole(
                key="serum",
                name="Serum",
                kind="product",
                colour=PALETTE[1],
                keep_as_filmed=True,
            ),
        ),
        extra_keys=(),
        cuts=(),
        passes=(PassSpec(start_frame=0, end_frame=47, pad_frames=0, real_end=48),),
        keep_extras=False,
        clean_overlay=True,
        face_gate=False,
        waivers=(),
        video_file=video.name,
        masks_file="masks.npz",
    )

    report = engine.render_source_passes(
        video,
        plan,
        [subject_stack, kept_stack],
        [frozenset({2}), frozenset({2})],
        tmp_path,
        engines,
        scene_scores_fn=fake_scores,
    )
    assert report.status == "ok"
    assert report.passes == ("clay_00.mp4",)
    assert len(scene_calls) == 1
    assert engines.inpaint_calls > 0

    shot0 = _read_video_frame(tmp_path / "clay_00.mp4", 5)
    # Outside overlay text was cleaned back to dark background.
    assert float(shot0[15:25, 30:60].mean()) < 100.0
    # Text printed on kept product in shot 0 was preserved.
    assert float(shot0[85:95, 130:160].mean()) > 200.0

    # Shot 1 has no seed for the kept product, so kept region is dropped and text there is cleaned.
    shot1 = _read_video_frame(tmp_path / "clay_00.mp4", 30)
    assert float(shot1[85:95, 130:160].mean()) < 100.0


def test_render_source_passes_body_leak_returns_body_leak_and_cleans_mp4(tmp_path: Path) -> None:
    w, h, total = 160, 120, 24
    frame = np.full((h, w, 3), 60, dtype=np.uint8)
    video = _write_video(tmp_path / "leak.mp4", [frame.copy() for _ in range(total)])
    subject_stack = _packed_stack(total, h, w, (10, 20, 50, 100))

    leaked_person = np.zeros((h, w), dtype=bool)
    leaked_person[20:70, 100:145] = True

    def people_with_leak(call_idx: int, _bgr: NDArray[np.uint8]) -> list[NDArray[np.bool_]]:
        # Pass 1 runs calls 0..23; Pass 2 leak scan runs calls 24..47.
        if call_idx >= total + 5:
            return [leaked_person]
        return []

    plan = ClayPlan(
        width=w,
        height=h,
        total_frames=total,
        mode="source",
        roles=(ClayRole(key="host", name="Host", kind="subject", colour=SINGLE_ROLE_GREY),),
        extra_keys=(),
        cuts=(),
        passes=(PassSpec(start_frame=0, end_frame=23, pad_frames=0, real_end=24),),
        keep_extras=False,
        clean_overlay=False,
        face_gate=False,
        waivers=(),
        video_file=video.name,
        masks_file="masks.npz",
    )

    report = engine.render_source_passes(
        video,
        plan,
        [subject_stack],
        [None],
        tmp_path,
        FakeEngines(people_fn=people_with_leak),
    )
    assert report.status == "body_leak"
    assert report.passes == ()
    assert report.first_frame == 5
    assert report.person_leak_frames == total - 5
    assert report.message is not None and "0.2 s" in report.message
    assert not (tmp_path / "clay_00.mp4").exists()


def test_render_source_passes_face_gate_unwaived_and_waived(tmp_path: Path) -> None:
    w, h, total = 160, 120, 24
    frame = np.full((h, w, 3), 90, dtype=np.uint8)
    video = _write_video(tmp_path / "face.mp4", [frame.copy() for _ in range(total)])
    subject_stack = _packed_stack(total, h, w, (10, 20, 55, 100))
    kept_stack = _packed_stack(total, h, w, (90, 20, 150, 100))

    face_box = (100.0, 30.0, 30.0, 30.0, 0.92)
    base_roles = (
        ClayRole(key="host", name="Host", kind="subject", colour=SINGLE_ROLE_GREY),
        ClayRole(
            key="serum",
            name="Serum",
            kind="product",
            colour=PALETTE[1],
            keep_as_filmed=True,
        ),
    )

    unwaived_dir = tmp_path / "unwaived"
    unwaived_dir.mkdir()
    unwaived_plan = ClayPlan(
        width=w,
        height=h,
        total_frames=total,
        mode="source",
        roles=base_roles,
        extra_keys=(),
        cuts=(),
        passes=(PassSpec(start_frame=0, end_frame=23, pad_frames=0, real_end=24),),
        keep_extras=False,
        clean_overlay=False,
        face_gate=True,
        waivers=(),
        video_file=video.name,
        masks_file="masks.npz",
    )
    unwaived = engine.render_source_passes(
        video,
        unwaived_plan,
        [subject_stack, kept_stack],
        [None, None],
        unwaived_dir,
        FakeEngines(faces_list=[face_box]),
    )
    assert unwaived.status == "face_leak"
    assert unwaived.passes == ()
    assert unwaived.first_frame == 0
    assert unwaived.face_tracks == 1
    assert unwaived.face_leak_frames == total
    assert unwaived.waived_face_frames == 0
    assert unwaived.kept_role_name == "Serum"
    assert unwaived.face_files == ("face_report.json", "face_1.jpg")
    assert not (unwaived_dir / "clay_00.mp4").exists()

    report_json = json.loads((unwaived_dir / "face_report.json").read_text(encoding="utf-8"))
    assert report_json["version"] == 1
    assert report_json["fps"] == FPS
    assert report_json["width"] == w and report_json["height"] == h
    assert report_json["truncated"] is False
    assert len(report_json["tracks"]) == 1
    assert report_json["tracks"][0]["cropFile"] == "face_1.jpg"
    crop_img = cv2.imread(str(unwaived_dir / "face_1.jpg"))
    assert crop_img is not None and crop_img.size > 0

    waived_dir = tmp_path / "waived"
    waived_dir.mkdir()
    waived_plan = ClayPlan(
        width=w,
        height=h,
        total_frames=total,
        mode="source",
        roles=base_roles,
        extra_keys=(),
        cuts=(),
        passes=(PassSpec(start_frame=0, end_frame=23, pad_frames=0, real_end=24),),
        keep_extras=False,
        clean_overlay=False,
        face_gate=True,
        waivers=(FaceWaiver(from_frame=0, to_frame=23, box=(0.6, 0.2, 0.9, 0.6)),),
        video_file=video.name,
        masks_file="masks.npz",
    )
    waived = engine.render_source_passes(
        video,
        waived_plan,
        [subject_stack, kept_stack],
        [None, None],
        waived_dir,
        FakeEngines(faces_list=[face_box]),
    )
    assert waived.status == "ok"
    assert waived.passes == ("clay_00.mp4",)
    assert waived.person_leak_frames == 0
    assert (waived_dir / "clay_00.mp4").is_file()


def test_main_exits_unloadable_when_model_weights_are_missing(tmp_path: Path) -> None:
    empty_models = tmp_path / "models"
    empty_models.mkdir()
    plan_path = tmp_path / "clay_plan.json"
    output_path = tmp_path / "clay_report.json"
    (tmp_path / "clip.mp4").write_bytes(b"placeholder")
    (tmp_path / "masks.npz").write_bytes(b"placeholder")

    plan = ClayPlan(
        width=160,
        height=120,
        total_frames=24,
        mode="clay",
        roles=(ClayRole(key="host", name="Host", kind="subject", colour=PALETTE[0]),),
        extra_keys=(),
        cuts=(),
        passes=(PassSpec(start_frame=0, end_frame=23, pad_frames=0, real_end=24),),
        keep_extras=False,
        clean_overlay=False,
        face_gate=False,
        waivers=(),
        video_file="clip.mp4",
        masks_file="masks.npz",
    )
    plan_path.write_text(plan.to_json(), encoding="utf-8")

    code = engine.main(
        [
            "--work-dir",
            str(tmp_path),
            "--plan",
            str(plan_path),
            "--output",
            str(output_path),
            "--model-dir",
            str(empty_models),
        ]
    )
    assert code == EXIT_UNLOADABLE
