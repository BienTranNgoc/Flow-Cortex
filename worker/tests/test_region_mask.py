"""The region_mask capability: RLE decoding, parameter guards and FFmpeg mask encoding."""

from __future__ import annotations

import json
import shutil
import subprocess
import sys
import time
from collections.abc import Callable
from contextlib import closing
from pathlib import Path
from typing import Any

import pytest
from conftest import job_body

from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError
from flowcortex_worker.handlers import region_mask
from flowcortex_worker.runtime import ProcessKilled, ProcessRunner
from flowcortex_worker.video_ops import rle_mask

needs_ffmpeg = pytest.mark.skipif(
    shutil.which("ffmpeg") is None, reason="ffmpeg is installed in the worker image"
)


class RecordingRunner(ProcessRunner):
    """Runs commands for real while recording every argv passed to `run`."""

    def __init__(self, fail_when: Callable[[list[str]], bool] = lambda argv: False) -> None:
        super().__init__()
        self.argvs: list[list[str]] = []
        self._fail_when = fail_when

    def run(self, argv: list[str], cwd: Path | None = None) -> subprocess.CompletedProcess[bytes]:
        self.argvs.append(argv)
        if argv[0] == "ffmpeg" and self._fail_when(argv):
            return subprocess.CompletedProcess(argv, 1, b"", b"Error: simulated mask failure\n")
        return super().run(argv, cwd)


def job(**params: Any) -> MediaJob:
    return MediaJob.model_validate(job_body(params=params))


def refused(call: Callable[[], object]) -> PermanentError:
    with pytest.raises(PermanentError) as caught:
        call()
    return caught.value


def valid_params(**overrides: Any) -> dict[str, Any]:
    base: dict[str, Any] = {
        "engineInput": {"width": 64, "height": 64, "fps": 20},
        "frames": 4,
    }
    return base | overrides


def write_masks(tmp_path: Path, payload: object, name: str = "masks") -> Path:
    path = tmp_path / name
    path.write_text(json.dumps(payload), encoding="utf-8")
    return path


def box_rle(width: int, x0: int, y0: int, box_w: int, box_h: int) -> str:
    """1-based row-major RLE string for an axis-aligned rectangle."""
    runs: list[str] = []
    for y in range(y0, y0 + box_h):
        start = y * width + x0 + 1
        runs.append(f"{start} {box_w}")
    return " ".join(runs)


def _materialize(body: bytes | Path, work: Path, name: str) -> Path:
    if isinstance(body, Path):
        return body
    target = work / name
    target.write_bytes(body)
    return target


def probe_video_stream(body: bytes | Path, work: Path, name: str) -> dict[str, Any]:
    target = _materialize(body, work, name)
    out = subprocess.run(
        [
            "ffprobe", "-v", "error", "-count_frames",
            "-show_entries", "stream=codec_name,width,height,pix_fmt,color_range,nb_read_frames",
            "-of", "json", str(target),
        ],
        check=True, capture_output=True,
    )  # fmt: skip
    stream: dict[str, Any] = json.loads(out.stdout)["streams"][0]
    return stream


def read_gray_frames(
    body: bytes | Path, work: Path, name: str, width: int, height: int
) -> list[bytes]:
    target = _materialize(body, work, name)
    raw = subprocess.run(
        [
            "ffmpeg", "-v", "error", "-i", str(target),
            "-vf", "format=gray", "-f", "rawvideo", "-",
        ],
        check=True, capture_output=True,
    ).stdout  # fmt: skip
    size = width * height
    return [raw[i : i + size] for i in range(0, len(raw), size)]


def read_yuvj420p_y_planes(
    body: bytes | Path, work: Path, name: str, width: int, height: int
) -> list[bytes]:
    """Reads the raw Y plane without range conversion so exact 0/255 values can be asserted."""
    target = _materialize(body, work, name)
    raw = subprocess.run(
        [
            "ffmpeg", "-v", "error", "-i", str(target),
            "-pix_fmt", "yuvj420p", "-f", "rawvideo", "-",
        ],
        check=True, capture_output=True,
    ).stdout  # fmt: skip
    y_size = width * height
    frame_size = y_size * 3 // 2
    return [raw[i : i + y_size] for i in range(0, len(raw), frame_size)]


def test_decode_rle_frame_handles_strings_and_int_lists() -> None:
    from_str = rle_mask.decode_rle_frame("1 3 6 2", 4, 2)
    from_list = rle_mask.decode_rle_frame([1, 3, 6, 2], 4, 2)

    expected = bytes([255, 255, 255, 0, 0, 255, 255, 0])
    assert from_str == expected
    assert from_list == expected
    assert rle_mask.decode_rle_frame("", 4, 2) == bytes(8)
    assert rle_mask.decode_rle_frame([], 4, 2) == bytes(8)


def test_decode_rle_frame_clamps_overflow_without_growing_frame() -> None:
    frame = rle_mask.decode_rle_frame("7 10", 4, 2)

    assert len(frame) == 8
    assert frame == bytes([0, 0, 0, 0, 0, 0, 255, 255])


def test_decode_rle_frame_ignores_out_of_bounds_and_non_positive_runs() -> None:
    frame = rle_mask.decode_rle_frame("0 3 -2 4 9 5 2 0 3 -1 4 2", 4, 2)

    assert len(frame) == 8
    assert frame == bytes([0, 0, 0, 255, 255, 0, 0, 0])


@pytest.mark.parametrize(
    "bad_frame",
    [
        "1 2 3",
        "1 abc",
        [1, 2, 3],
        [True, 2],
        [1, 2.5],
        {"start": 1},
        123,
        None,
    ],
)
def test_malformed_rle_frame_is_input_rejected(bad_frame: Any) -> None:
    error = refused(lambda: rle_mask.parse_rle_frame(bad_frame))

    assert error.code == "input_rejected"


@pytest.mark.parametrize(
    ("frames", "rle_fps", "engine_fps", "expected"),
    [
        (10, 30, 30, 10),
        (10, 15, 30, 5),
        (10, 30, 24, 13),
        (5, 10, 20, 3),
        (30, 29.97, 29.97, 30),
    ],
)
def test_rle_frame_count_uses_ceiling_ratio(
    frames: int, rle_fps: float, engine_fps: float, expected: int
) -> None:
    assert region_mask.rle_frame_count(frames, rle_fps, engine_fps) == expected


def test_fit_rle_frames_pads_short_and_trims_long() -> None:
    assert region_mask.fit_rle_frames(["1 2"], 3) == ["1 2", "", ""]
    assert region_mask.fit_rle_frames(["1 2", "3 4", "5 6"], 2) == ["1 2", "3 4"]
    assert region_mask.fit_rle_frames(["1 2"], 1) == ["1 2"]


@pytest.mark.parametrize("bad_name", ["out.mkv", "out.mp4", "out"])
def test_ffv1_helpers_require_mov_suffix(tmp_path: Path, bad_name: str) -> None:
    runner = ProcessRunner()
    with closing(runner), pytest.raises(ValueError, match=r"\.mov"):
        rle_mask.decode_rle_to_mask_video(["1 4"], 16, 16, 10, tmp_path / bad_name, runner)


def test_decode_rle_mid_pipe_failure_raises_without_hanging(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    real_popen = subprocess.Popen
    script = "import sys; sys.stderr.write('boom mid-pipe\\n'); sys.stderr.flush(); sys.exit(1)"

    def _fake_popen(argv: Any, *args: Any, **kwargs: Any) -> Any:
        if isinstance(argv, list) and argv and argv[0] == "ffmpeg":
            return real_popen([sys.executable, "-c", script], *args, **kwargs)
        return real_popen(argv, *args, **kwargs)

    monkeypatch.setattr(subprocess, "Popen", _fake_popen)
    out_path = tmp_path / "fail.mov"
    runner = ProcessRunner()

    with closing(runner):
        error = refused(
            lambda: rle_mask.decode_rle_to_mask_video(
                ["1 4"] * 80, 128, 128, 20, out_path, runner
            )
        )

    assert error.code == "probe_failed"
    assert "boom mid-pipe" in error.message
    assert not out_path.with_suffix(".decode.stderr.log").exists()


def test_decode_rle_mid_stream_kill_stops_child_and_propagates(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    real_popen = subprocess.Popen
    spawned: list[subprocess.Popen[Any]] = []
    script = "import time; time.sleep(30)"

    def _fake_popen(argv: Any, *args: Any, **kwargs: Any) -> Any:
        if isinstance(argv, list) and argv and argv[0] == "ffmpeg":
            proc = real_popen([sys.executable, "-c", script], *args, **kwargs)
            spawned.append(proc)
            return proc
        return real_popen(argv, *args, **kwargs)

    monkeypatch.setattr(subprocess, "Popen", _fake_popen)

    class KillAfterFirstFrame(ProcessRunner):
        def __init__(self) -> None:
            super().__init__()
            self._checks = 0

        def check(self) -> None:
            self._checks += 1
            if self._checks >= 3:
                self.kill("run_timeout")
            super().check()

    out_path = tmp_path / "killed.mov"
    runner = KillAfterFirstFrame()
    with closing(runner), pytest.raises(ProcessKilled):
        rle_mask.decode_rle_to_mask_video(["1 4", "1 4", "1 4"], 16, 16, 10, out_path, runner)

    assert len(spawned) == 1
    assert spawned[0].poll() is not None
    assert not out_path.with_suffix(".decode.stderr.log").exists()


def test_decode_rle_timeout_kills_child_and_raises_run_timeout(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    real_popen = subprocess.Popen
    spawned: list[subprocess.Popen[Any]] = []
    script = "import sys, time; sys.stdin.read(); time.sleep(30)"

    def _fake_popen(argv: Any, *args: Any, **kwargs: Any) -> Any:
        if isinstance(argv, list) and argv and argv[0] == "ffmpeg":
            proc = real_popen([sys.executable, "-c", script], *args, **kwargs)
            spawned.append(proc)
            return proc
        return real_popen(argv, *args, **kwargs)

    monkeypatch.setattr(subprocess, "Popen", _fake_popen)
    out_path = tmp_path / "slow.mov"
    runner = ProcessRunner(deadline_monotonic=time.monotonic() + 0.15)

    with closing(runner):
        error = refused(
            lambda: rle_mask.decode_rle_to_mask_video(["1 4"], 16, 16, 10, out_path, runner)
        )

    assert error.code == "run_timeout"
    assert len(spawned) == 1
    assert spawned[0].poll() is not None
    assert not out_path.with_suffix(".decode.stderr.log").exists()


def test_wrong_or_extra_input_keys_are_contract_violation() -> None:
    runner = RecordingRunner()
    err_missing = refused(
        lambda: region_mask.handle(job(**valid_params()), {"video": Path("/nope")}, runner)
    )
    err_extra = refused(
        lambda: region_mask.handle(
            job(**valid_params()),
            {"masks": Path("/nope"), "extra": Path("/x")},
            runner,
        )
    )

    assert err_missing.code == "contract_violation"
    assert "masks" in err_missing.message
    assert err_extra.code == "contract_violation"
    assert runner.argvs == []


def test_widen_video_url_is_provider_capability_unavailable(tmp_path: Path) -> None:
    masks = write_masks(tmp_path, {"rle": ["1 4"]})
    runner = RecordingRunner()

    error = refused(
        lambda: region_mask.handle(
            job(**valid_params(widenVideoUrl="https://example.test/seg.mp4")),
            {"masks": masks},
            runner,
        )
    )

    assert error.code == "provider_capability_unavailable"
    assert "widenVideoUrl" in error.message
    assert runner.argvs == []


@pytest.mark.parametrize(
    "bad_params",
    [
        {"frames": 4},
        {"engineInput": "bad", "frames": 4},
        {"engineInput": {"width": 63, "height": 64, "fps": 20}, "frames": 4},
        {"engineInput": {"width": 64, "height": 65, "fps": 20}, "frames": 4},
        {"engineInput": {"width": 0, "height": 64, "fps": 20}, "frames": 4},
        {"engineInput": {"width": True, "height": 64, "fps": 20}, "frames": 4},
        {"engineInput": {"width": 64, "height": 64, "fps": 0}, "frames": 4},
        {"engineInput": {"width": 64, "height": 64, "fps": -24}, "frames": 4},
        {"engineInput": {"width": 64, "height": 64, "fps": float("nan")}, "frames": 4},
        {"engineInput": {"width": 64, "height": 64, "fps": True}, "frames": 4},
        {"engineInput": {"width": 64, "height": 64, "fps": 20}},
        {"engineInput": {"width": 64, "height": 64, "fps": 20}, "frames": 0},
        {"engineInput": {"width": 64, "height": 64, "fps": 20}, "frames": -1},
        {"engineInput": {"width": 64, "height": 64, "fps": 20}, "frames": True},
        {"engineInput": {"width": 64, "height": 64, "fps": 20}, "frames": 4, "dilationPx": -1},
        {"engineInput": {"width": 64, "height": 64, "fps": 20}, "frames": 4, "dilationPx": 1.5},
        {"engineInput": {"width": 64, "height": 64, "fps": 20}, "frames": 4, "dilationPx": False},
        {"engineInput": {"width": 64, "height": 64, "fps": 20}, "frames": 4, "rleWidth": 0},
        {"engineInput": {"width": 64, "height": 64, "fps": 20}, "frames": 4, "rleHeight": -2},
        {"engineInput": {"width": 64, "height": 64, "fps": 20}, "frames": 4, "rleFps": 0},
        {"engineInput": {"width": 64, "height": 64, "fps": 20}, "frames": 4, "quadMask": "yes"},
    ],
)
def test_invalid_params_are_contract_violation(tmp_path: Path, bad_params: dict[str, Any]) -> None:
    masks = write_masks(tmp_path, {"rle": ["1 4"]})
    runner = RecordingRunner()

    error = refused(lambda: region_mask.handle(job(**bad_params), {"masks": masks}, runner))

    assert error.code == "contract_violation"
    assert runner.argvs == []


@pytest.mark.parametrize(
    "raw_bytes",
    [
        b"{not json",
        b"\xff\xfe",
        b'{"other": []}',
        b'{"rle": "not-a-list"}',
        b'"scalar"',
        b'{"rle": ["1 bad"]}',
    ],
)
def test_malformed_masks_input_is_input_rejected(tmp_path: Path, raw_bytes: bytes) -> None:
    masks = tmp_path / "masks"
    masks.write_bytes(raw_bytes)
    runner = RecordingRunner()

    error = refused(lambda: region_mask.handle(job(**valid_params()), {"masks": masks}, runner))

    assert error.code == "input_rejected"
    assert runner.argvs == []


@needs_ffmpeg
def test_mask_mp4_encodes_lossless_h264_and_never_uses_mkv(tmp_path: Path) -> None:
    rect = box_rle(64, 16, 16, 16, 16)
    masks = write_masks(tmp_path, {"rle": [rect, rect, rect, rect]})
    runner = RecordingRunner()

    with closing(runner):
        outcome = region_mask.handle(job(**valid_params()), {"masks": masks}, runner)

        assert [(f.name, f.mime) for f in outcome.files] == [("mask.mp4", "video/mp4")]
        body = outcome.files[0].body
        assert isinstance(body, Path)
        assert body.is_file()
        assert outcome.data == {
            "width": 64,
            "height": 64,
            "frames": 4,
            "dilationPx": 0,
            "quadMask": False,
        }
        assert all(".mkv" not in arg for argv in runner.argvs for arg in argv)

        stream = probe_video_stream(body, tmp_path, "mask.mp4")
        assert stream["codec_name"] == "h264"
        assert (stream["width"], stream["height"]) == (64, 64)
        assert int(stream["nb_read_frames"]) == 4

        frames = read_gray_frames(body, tmp_path, "mask_check.mp4", 64, 64)
        assert len(frames) == 4
        inside = frames[0][24 * 64 + 24]
        outside = frames[0][2 * 64 + 2]
        assert inside > 240
        assert outside < 15


@needs_ffmpeg
def test_overflow_on_frame_zero_does_not_shift_frame_one(tmp_path: Path) -> None:
    # Frame 0 overflows well past 32*32=1024; frame 1 has a clean box in the top-left corner.
    frame0 = "1020 500"
    frame1 = box_rle(32, 0, 0, 8, 8)
    masks = write_masks(tmp_path, [frame0, frame1])
    runner = RecordingRunner()

    with closing(runner):
        outcome = region_mask.handle(
            job(engineInput={"width": 32, "height": 32, "fps": 10}, frames=2),
            {"masks": masks},
            runner,
        )

        body = outcome.files[0].body
        assert isinstance(body, Path)
        frames = read_gray_frames(body, tmp_path, "overflow.mp4", 32, 32)
        assert len(frames) == 2
        assert frames[1][0] > 240
        assert frames[1][7 * 32 + 7] > 240
        assert frames[1][16 * 32 + 16] < 15


@needs_ffmpeg
def test_dilation_expands_white_mask_area(tmp_path: Path) -> None:
    rect = box_rle(64, 24, 24, 8, 8)
    masks = write_masks(tmp_path, [rect, rect])
    r0 = RecordingRunner()
    r2 = RecordingRunner()

    with closing(r0), closing(r2):
        out0 = region_mask.handle(
            job(**valid_params(frames=2, dilationPx=0)), {"masks": masks}, r0
        )
        out2 = region_mask.handle(
            job(**valid_params(frames=2, dilationPx=2)), {"masks": masks}, r2
        )

        assert out2.data["dilationPx"] == 2
        b0, b2 = out0.files[0].body, out2.files[0].body
        assert isinstance(b0, Path) and isinstance(b2, Path)
        f0 = read_gray_frames(b0, tmp_path, "d0.mp4", 64, 64)[0]
        f2 = read_gray_frames(b2, tmp_path, "d2.mp4", 64, 64)[0]
        white0 = sum(px > 200 for px in f0)
        white2 = sum(px > 200 for px in f2)
        assert white2 > white0
        assert white0 == 64
        assert white2 == 144


@needs_ffmpeg
def test_rle_fps_and_size_resampling_with_padding(tmp_path: Path) -> None:
    # 2 RLE frames at 10 fps / 32x32 -> padded to 3, resampled to 6 frames at 20 fps / 64x64.
    rect32 = box_rle(32, 0, 0, 16, 16)
    masks = write_masks(tmp_path, {"rle": [rect32, rect32]})
    runner = RecordingRunner()

    with closing(runner):
        outcome = region_mask.handle(
            job(
                engineInput={"width": 64, "height": 64, "fps": 20},
                frames=6,
                rleWidth=32,
                rleHeight=32,
                rleFps=10,
            ),
            {"masks": masks},
            runner,
        )

        body = outcome.files[0].body
        assert isinstance(body, Path)
        frames = read_gray_frames(body, tmp_path, "resampled.mp4", 64, 64)
        assert len(frames) == 6
        assert frames[0][10 * 64 + 10] > 240
        assert frames[0][50 * 64 + 50] < 15
        assert max(frames[-1]) < 15


@needs_ffmpeg
def test_quad_mask_emits_both_files_with_inverted_full_range_polarity(tmp_path: Path) -> None:
    rect = box_rle(64, 16, 16, 16, 16)
    masks = write_masks(tmp_path, {"rle": [[16 * 64 + 17, 16], rect, rect]})
    runner = RecordingRunner()

    with closing(runner):
        outcome = region_mask.handle(
            job(**valid_params(frames=3, quadMask=True)), {"masks": masks}, runner
        )

        assert [(f.name, f.mime) for f in outcome.files] == [
            ("mask.mp4", "video/mp4"),
            ("quad_mask.mp4", "video/mp4"),
        ]
        assert outcome.data["quadMask"] is True

        quad_body = outcome.files[1].body
        assert isinstance(quad_body, Path)
        stream = probe_video_stream(quad_body, tmp_path, "quad_mask.mp4")
        assert stream["codec_name"] == "h264"
        assert stream["color_range"] == "pc"
        assert int(stream["nb_read_frames"]) == 3

        y_planes = read_yuvj420p_y_planes(quad_body, tmp_path, "quad_y.mp4", 64, 64)
        assert len(y_planes) == 3
        assert y_planes[1][24 * 64 + 24] == 0
        assert y_planes[1][2 * 64 + 2] == 255


@needs_ffmpeg
def test_kill_before_rle_decode_propagates(tmp_path: Path) -> None:
    masks = write_masks(tmp_path, {"rle": ["1 4"]})
    runner = ProcessRunner()
    runner.kill("run_timeout")

    with closing(runner), pytest.raises(ProcessKilled):
        region_mask.handle(job(**valid_params(frames=1)), {"masks": masks}, runner)
