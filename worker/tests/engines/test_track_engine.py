"""The SAM 2.1 tracker child against the real model; runs inside the trend image only."""

from __future__ import annotations

import os
import subprocess
import sys
from pathlib import Path

import pytest

pytest.importorskip("sam2")

import numpy as np

from flowcortex_worker.engines.track_roles import CHECKPOINT, CONFIG, MODEL_DIR
from flowcortex_worker.trend_studio import masks
from flowcortex_worker.trend_studio.tracking import (
    FRAME_PATTERN,
    PlanMark,
    PlanObject,
    TrackPlan,
    parse_report,
)

pytestmark = pytest.mark.engines

WIDTH, HEIGHT, FRAMES = 480, 854, 24
SQUARE = 120
STEP = 10
TOP = 300
MARKED_FRAME = 12
OFFLINE_ENV = {**os.environ, "HF_HUB_OFFLINE": "1", "TRANSFORMERS_OFFLINE": "1"}


def square_x(frame: int) -> int:
    return STEP * frame


def make_work_dir(root: Path) -> Path:
    """A work dir holding the decoded frames of a white square moving right on black."""
    clip = root / "square.mp4"
    graph = (
        f"color=black:s={WIDTH}x{HEIGHT}:r=24:d=1[bg];"
        f"color=white:s={SQUARE}x{SQUARE}:r=24[sq];"
        f"[bg][sq]overlay=x='{STEP}*n':y={TOP}:eval=frame:shortest=1"
    )
    subprocess.run(
        [
            *("ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y"),
            *("-f", "lavfi", "-i", graph),
            *("-c:v", "libx264", "-pix_fmt", "yuv420p", "-frames:v", str(FRAMES), str(clip)),
        ],
        check=True,
        capture_output=True,
    )
    work = root / "work"
    work.mkdir()
    subprocess.run(
        [
            *("ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y", "-i", str(clip)),
            *("-fps_mode", "passthrough", "-q:v", "2", "-start_number", "0"),
            str(work / FRAME_PATTERN),
        ],
        check=True,
        capture_output=True,
    )
    return work


def write_plan(work: Path) -> Path:
    x = square_x(MARKED_FRAME)
    box = (float(x), float(TOP), float(x + SQUARE), float(TOP + SQUARE))
    plan = TrackPlan(
        WIDTH,
        HEIGHT,
        FRAMES,
        FRAMES,
        ("a",),
        ((MARKED_FRAME,),),
        (PlanObject("a", 0, 0, 0, FRAMES, (PlanMark(MARKED_FRAME, None, box, ()),)),),
    )
    path = work / "track_plan.json"
    path.write_text(plan.to_json(), encoding="utf-8")
    return path


def run_tracker(work: Path, *extra: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        [
            sys.executable,
            *("-m", "flowcortex_worker.engines.track_roles"),
            *("--work-dir", str(work)),
            *("--plan", str(work / "track_plan.json")),
            *("--output", str(work / "track_report.json")),
            *("--masks", str(work / "masks.npz")),
            *extra,
        ],
        capture_output=True,
        text=True,
        timeout=1800,
        env=OFFLINE_ENV,
    )


@pytest.fixture(scope="module")
def tracked(
    tmp_path_factory: pytest.TempPathFactory,
) -> tuple[Path, subprocess.CompletedProcess[str]]:
    work = make_work_dir(tmp_path_factory.mktemp("square"))
    write_plan(work)
    return work, run_tracker(work)


def test_the_tracker_exits_0_and_writes_the_report_and_the_masks(
    tracked: tuple[Path, subprocess.CompletedProcess[str]],
) -> None:
    work, done = tracked

    assert done.returncode == 0, done.stderr
    assert (work / "masks.npz").is_file() and (work / "track_report.json").is_file()
    assert "trend-engine: load=" in done.stderr


def test_every_frame_has_a_mask_whose_centroid_is_inside_the_moving_square(
    tracked: tuple[Path, subprocess.CompletedProcess[str]],
) -> None:
    work, done = tracked
    assert done.returncode == 0, done.stderr
    plan = TrackPlan.from_json((work / "track_plan.json").read_text(encoding="utf-8"))

    presence = parse_report((work / "track_report.json").read_text(encoding="utf-8"), plan)

    assert presence == [[True] * FRAMES]
    with np.load(work / "masks.npz") as archive:
        stack = archive["role_0"]
        assert archive["size"].tolist() == [FRAMES, HEIGHT, WIDTH]
        assert archive["seeds_0"].tolist() == [MARKED_FRAME]
    for frame in range(FRAMES):
        ys, xs = np.nonzero(masks.unpack_frame(stack[frame], WIDTH))
        x0 = square_x(frame)
        assert x0 <= xs.mean() <= x0 + SQUARE, (frame, xs.mean())
        assert TOP <= ys.mean() <= TOP + SQUARE, (frame, ys.mean())


def test_a_model_directory_without_the_checkpoint_exits_3(tmp_path: Path) -> None:
    work = tmp_path / "work"
    work.mkdir()
    write_plan(work)
    empty = work / "empty-model"
    empty.mkdir()

    done = run_tracker(work, "--model-dir", str(empty))

    assert done.returncode == 3, done.stderr
    assert CHECKPOINT in done.stderr
    assert not (work / "masks.npz").exists()


def test_the_packaged_config_and_the_local_checkpoint_load_with_no_network() -> None:
    code = (
        "from sam2.build_sam import build_sam2_video_predictor; "
        f"build_sam2_video_predictor({CONFIG!r}, {str(MODEL_DIR / CHECKPOINT)!r}, device='cpu')"
    )

    done = subprocess.run(
        [sys.executable, "-c", code],
        capture_output=True,
        text=True,
        timeout=600,
        env=OFFLINE_ENV,
    )

    assert done.returncode == 0, done.stderr
