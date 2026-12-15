"""Tests for `segment_splice` handler and `video_ops.splice` helpers."""

from __future__ import annotations

import json
import shutil
import subprocess
from pathlib import Path
from typing import Any

import pytest
from conftest import job_body

from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError
from flowcortex_worker.handlers import segment_splice
from flowcortex_worker.runtime import ProcessRunner
from flowcortex_worker.video_ops import splice

needs_ffmpeg = pytest.mark.skipif(
    shutil.which("ffmpeg") is None,
    reason="ffmpeg is installed in the worker image",
)


def job_with(**params: Any) -> MediaJob:
    return MediaJob.model_validate(job_body(capability="probe", params=params))


class FakeRunner(ProcessRunner):
    def __init__(self, responses: list[subprocess.CompletedProcess[bytes]] | None = None) -> None:
        super().__init__()
        self.calls: list[list[str]] = []
        self._responses = list(responses or [])

    def run(self, argv: list[str], cwd: Path | None = None) -> subprocess.CompletedProcess[bytes]:
        self.calls.append(list(argv))
        if self._responses:
            return self._responses.pop(0)
        return subprocess.CompletedProcess(argv, 0, b"", b"")


def staged(root: Path, *keys: str) -> dict[str, Path]:
    inputs: dict[str, Path] = {}
    for key in keys:
        directory = root / key
        directory.mkdir(parents=True, exist_ok=True)
        path = directory / "input"
        path.write_bytes(b"placeholder")
        inputs[key] = path
    return inputs


def _probe_json_response(
    duration_s: float, fps: str = "25/1"
) -> subprocess.CompletedProcess[bytes]:
    payload = {
        "format": {"format_name": "mov,mp4,m4a,3gp,3g2,mj2", "duration": str(duration_s)},
        "streams": [
            {
                "index": 0,
                "codec_type": "video",
                "width": 160,
                "height": 120,
                "avg_frame_rate": fps,
                "disposition": {"attached_pic": 0},
            }
        ],
    }
    return subprocess.CompletedProcess(["ffprobe"], 0, json.dumps(payload).encode(), b"")


def _make_video(
    path: Path,
    *,
    color: str = "blue",
    size: str = "160x120",
    fps: int = 25,
    frames: int = 50,
    with_audio: bool = True,
    audio_freq: int = 440,
) -> Path:
    duration = frames / fps
    argv = [
        "ffmpeg", "-v", "error", "-y",
        "-f", "lavfi", "-i", f"color=c={color}:s={size}:r={fps}:d={duration:.6f}",
    ]  # fmt: skip
    if with_audio:
        sine = f"sine=frequency={audio_freq}:sample_rate=44100:duration={duration:.6f}"
        argv += ["-f", "lavfi", "-i", sine]
    argv += ["-frames:v", str(frames), "-c:v", "libx264", "-pix_fmt", "yuv420p"]
    if with_audio:
        argv += ["-c:a", "aac", "-shortest"]
    argv.append(str(path))
    subprocess.run(argv, check=True)
    return path


def test_missing_source_input_is_rejected(tmp_path: Path) -> None:
    runner = FakeRunner()
    inputs = staged(tmp_path, "piece_0")
    job = job_with(pieces=[{"index": 0, "startMs": 0, "endMs": 1000}])

    with pytest.raises(PermanentError) as exc:
        segment_splice.handle(job, inputs, runner)

    assert exc.value.code == "contract_violation"
    assert "source" in exc.value.message
    assert runner.calls == []


def test_unexpected_input_key_is_rejected(tmp_path: Path) -> None:
    runner = FakeRunner()
    inputs = staged(tmp_path, "source", "piece_99")
    job = job_with(pieces=[{"index": 0, "startMs": 0, "endMs": 1000}])

    with pytest.raises(PermanentError) as exc:
        segment_splice.handle(job, inputs, runner)

    assert exc.value.code == "contract_violation"
    assert "piece_99" in exc.value.message
    assert runner.calls == []


def test_overlapping_windows_are_rejected(tmp_path: Path) -> None:
    runner = FakeRunner()
    inputs = staged(tmp_path, "source")
    job = job_with(
        pieces=[
            {"index": 0, "startMs": 0, "endMs": 1200},
            {"index": 1, "startMs": 1000, "endMs": 2000},
        ]
    )

    with pytest.raises(PermanentError) as exc:
        segment_splice.handle(job, inputs, runner)

    assert exc.value.code == "contract_violation"
    assert "overlap" in exc.value.message
    assert runner.calls == []


def test_gap_between_windows_is_rejected(tmp_path: Path) -> None:
    runner = FakeRunner()
    inputs = staged(tmp_path, "source")
    job = job_with(
        pieces=[
            {"index": 0, "startMs": 0, "endMs": 900},
            {"index": 1, "startMs": 1000, "endMs": 2000},
        ]
    )

    with pytest.raises(PermanentError) as exc:
        segment_splice.handle(job, inputs, runner)

    assert exc.value.code == "contract_violation"
    assert "gap" in exc.value.message
    assert runner.calls == []


def test_duplicate_piece_index_is_rejected(tmp_path: Path) -> None:
    runner = FakeRunner()
    inputs = staged(tmp_path, "source")
    job = job_with(
        pieces=[
            {"index": 1, "startMs": 0, "endMs": 1000},
            {"index": 1, "startMs": 1000, "endMs": 2000},
        ]
    )

    with pytest.raises(PermanentError) as exc:
        segment_splice.handle(job, inputs, runner)

    assert exc.value.code == "contract_violation"
    assert "duplicate" in exc.value.message
    assert runner.calls == []


def test_first_window_not_starting_at_zero_is_rejected(tmp_path: Path) -> None:
    runner = FakeRunner()
    inputs = staged(tmp_path, "source")
    job = job_with(pieces=[{"index": 0, "startMs": 100, "endMs": 1000}])

    with pytest.raises(PermanentError) as exc:
        segment_splice.handle(job, inputs, runner)

    assert exc.value.code == "contract_violation"
    assert "0" in exc.value.message
    assert runner.calls == []


@pytest.mark.parametrize("audio_from", ["both", "", 1, True])
def test_invalid_audio_from_is_rejected(tmp_path: Path, audio_from: Any) -> None:
    runner = FakeRunner()
    inputs = staged(tmp_path, "source")
    job = job_with(
        pieces=[{"index": 0, "startMs": 0, "endMs": 1000}],
        audioFrom=audio_from,
    )

    with pytest.raises(PermanentError) as exc:
        segment_splice.handle(job, inputs, runner)

    assert exc.value.code == "contract_violation"
    assert "audioFrom" in exc.value.message
    assert runner.calls == []


@pytest.mark.parametrize("engine", ["", "   ", 42, True])
def test_invalid_engine_is_rejected(tmp_path: Path, engine: Any) -> None:
    runner = FakeRunner()
    inputs = staged(tmp_path, "source")
    job = job_with(
        pieces=[{"index": 0, "startMs": 0, "endMs": 1000}],
        engine=engine,
    )

    with pytest.raises(PermanentError) as exc:
        segment_splice.handle(job, inputs, runner)

    assert exc.value.code == "contract_violation"
    assert "engine" in exc.value.message
    assert runner.calls == []


def test_duration_mismatch_is_rejected(tmp_path: Path) -> None:
    runner = FakeRunner([_probe_json_response(duration_s=2.0, fps="25/1")])
    inputs = staged(tmp_path, "source")
    job = job_with(pieces=[{"index": 0, "startMs": 0, "endMs": 5000}])

    with pytest.raises(PermanentError) as exc:
        segment_splice.handle(job, inputs, runner)

    assert exc.value.code == "input_rejected"
    assert "5000" in exc.value.message


def test_frame_boundaries_maps_vfr_and_reordered_pts_with_exact_fractions(tmp_path: Path) -> None:
    # Unsorted (B-frame demux order) non-uniform PTS in 1/1000 s time_base, including an N/A pts.
    tb_resp = subprocess.CompletedProcess(["ffprobe"], 0, b"1/1000\n", b"")
    pts_csv = b"0,0\n250,100\n40,40\nN/A,120\n900,500\n500,250\n"
    pts_resp = subprocess.CompletedProcess(["ffprobe"], 0, pts_csv, b"")
    runner = FakeRunner([tb_resp, pts_resp])

    boundaries = splice.frame_boundaries(tmp_path / "src.mp4", [0, 40, 121, 500, 950], runner)

    # Sorted pts_ms: [0, 40, 120, 250, 500, 900]
    assert boundaries == [0, 1, 3, 4, 6]


def test_negative_initial_pts_pins_first_window_to_frame_zero(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    pts_lines = "\n".join(f"{-40 + 40 * i},{-40 + 40 * i}" for i in range(25)) + "\n"
    runner = FakeRunner(
        [
            _probe_json_response(duration_s=1.0, fps="25/1"),
            subprocess.CompletedProcess(["ffprobe"], 0, b"25\n", b""),
            subprocess.CompletedProcess(["ffprobe"], 0, b"1/1000\n", b""),
            subprocess.CompletedProcess(["ffprobe"], 0, pts_lines.encode(), b""),
            subprocess.CompletedProcess(["ffprobe"], 0, b"25\n", b""),
        ]
    )
    captured_windows: list[dict[str, Any]] = []

    def fake_splice(
        source_path: Path,
        windows: list[dict[str, Any]],
        fitted: dict[int, Path],
        width: int,
        height: int,
        fps: float,
        work_dir: Path,
        processes: ProcessRunner,
    ) -> Path:
        captured_windows.extend(windows)
        out = work_dir / "spliced.mp4"
        out.write_bytes(b"mp4")
        return out

    def fake_mux(
        video_only_path: Path,
        source_path: Path,
        mute_audio: bool,
        duration_sec: float,
        engine: str,
        out_path: Path,
        processes: ProcessRunner,
    ) -> None:
        out_path.write_bytes(b"mp4")

    monkeypatch.setattr(segment_splice, "splice_frames", fake_splice)
    monkeypatch.setattr(segment_splice, "mux_audio_and_mark", fake_mux)

    inputs = staged(tmp_path, "source")
    job = job_with(
        pieces=[
            {"index": 0, "startMs": 0, "endMs": 500},
            {"index": 1, "startMs": 500, "endMs": 1000},
        ]
    )
    try:
        segment_splice.handle(job, inputs, runner)
    finally:
        runner.close()

    assert [(w["start"], w["end"]) for w in captured_windows] == [(0, 14), (14, 25)]
    assert sum(w["end"] - w["start"] for w in captured_windows) == 25


@needs_ffmpeg
def test_splice_preserves_exact_frame_count_on_one_frame_short_edited_piece(
    tmp_path: Path,
) -> None:
    source = _make_video(tmp_path / "source.mp4", color="blue", size="160x120", fps=25, frames=50)
    # 1 frame short (24 instead of 25) and different geometry (120x90).
    piece_1 = _make_video(
        tmp_path / "piece_1.mp4",
        color="red",
        size="120x90",
        fps=25,
        frames=24,
        with_audio=True,
        audio_freq=880,
    )
    job = job_with(
        pieces=[
            {"index": 1, "startMs": 1000, "endMs": 2000},
            {"index": 0, "startMs": 0, "endMs": 1000},
        ],
        engine="wan-27",
    )
    runner = ProcessRunner()
    try:
        outcome = segment_splice.handle(job, {"source": source, "piece_1": piece_1}, runner)
        (out_file,) = outcome.files
        assert (out_file.name, out_file.mime) == ("composite.mp4", "video/mp4")
        assert isinstance(out_file.body, Path) and out_file.body.is_file()
        assert splice.frame_count(out_file.body, runner) == 50
        assert splice.has_audio_stream(out_file.body, runner) is True
    finally:
        runner.close()

    assert outcome.data["width"] == 160
    assert outcome.data["height"] == 120
    assert outcome.data["engine"] == "wan-27"
    assert outcome.data["shots"] == [
        {"index": 0, "status": "skipped"},
        {"index": 1, "status": "edited"},
    ]


@needs_ffmpeg
def test_silent_source_with_edited_audio_builds_valid_audio_track(tmp_path: Path) -> None:
    source = _make_video(
        tmp_path / "source.mp4",
        color="green",
        size="128x96",
        fps=25,
        frames=50,
        with_audio=False,
    )
    piece_1 = _make_video(
        tmp_path / "piece_1.mp4",
        color="yellow",
        size="128x96",
        fps=25,
        frames=25,
        with_audio=True,
        audio_freq=660,
    )
    job = job_with(
        pieces=[
            {"index": 0, "startMs": 0, "endMs": 1000},
            {"index": 1, "startMs": 1000, "endMs": 2000},
        ],
        audioFrom="edited",
    )
    runner = ProcessRunner()
    try:
        outcome = segment_splice.handle(job, {"source": source, "piece_1": piece_1}, runner)
        (out_file,) = outcome.files
        assert isinstance(out_file.body, Path)
        assert splice.frame_count(out_file.body, runner) == 50
        assert splice.has_audio_stream(out_file.body, runner) is True
    finally:
        runner.close()

    assert outcome.data["engine"] == "flowcortex"
    assert outcome.data["shots"] == [
        {"index": 0, "status": "skipped"},
        {"index": 1, "status": "edited"},
    ]


@needs_ffmpeg
def test_silent_source_with_source_audio_mode_stays_silent(tmp_path: Path) -> None:
    source = _make_video(
        tmp_path / "source.mp4",
        color="purple",
        size="128x96",
        fps=25,
        frames=25,
        with_audio=False,
    )
    job = job_with(pieces=[{"index": 0, "startMs": 0, "endMs": 1000}])
    runner = ProcessRunner()
    try:
        outcome = segment_splice.handle(job, {"source": source}, runner)
        (out_file,) = outcome.files
        assert isinstance(out_file.body, Path)
        assert splice.frame_count(out_file.body, runner) == 25
        assert splice.has_audio_stream(out_file.body, runner) is False
    finally:
        runner.close()

    assert outcome.data["shots"] == [{"index": 0, "status": "skipped"}]
