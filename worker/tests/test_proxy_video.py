"""The proxy_video capability: size/GOP rules, input guards and single-pass proxy encoding."""

from __future__ import annotations

import json
import shutil
import subprocess
from collections.abc import Callable
from contextlib import closing
from pathlib import Path
from typing import Any

import pytest
from conftest import job_body

from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError
from flowcortex_worker.handlers import proxy_video
from flowcortex_worker.runtime import ProcessKilled, ProcessRunner

needs_ffmpeg = pytest.mark.skipif(
    shutil.which("ffmpeg") is None, reason="ffmpeg is installed in the worker image"
)

HLS_PLAYLIST = b"#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:1.0,\nsegment.ts\n#EXT-X-ENDLIST\n"


class RecordingRunner(ProcessRunner):
    """Runs commands for real, optionally failing selected ffmpeg calls."""

    def __init__(self, fail_when: Callable[[list[str]], bool] = lambda argv: False) -> None:
        super().__init__()
        self.argvs: list[list[str]] = []
        self._fail_when = fail_when

    def run(self, argv: list[str], cwd: Path | None = None) -> subprocess.CompletedProcess[bytes]:
        self.argvs.append(argv)
        if argv[0] == "ffmpeg" and self._fail_when(argv):
            return subprocess.CompletedProcess(argv, 1, b"", b"Error: simulated encode failure\n")
        return super().run(argv, cwd)

    @property
    def encodes(self) -> list[list[str]]:
        return [argv for argv in self.argvs if argv[0] == "ffmpeg"]


class ReportRunner(ProcessRunner):
    """Answers ffprobe with a fixed report and records every command."""

    def __init__(self, report: dict[str, Any]) -> None:
        super().__init__()
        self.argvs: list[list[str]] = []
        self._report = report

    def run(self, argv: list[str], cwd: Path | None = None) -> subprocess.CompletedProcess[bytes]:
        self.argvs.append(argv)
        if argv[0] == "ffprobe":
            return subprocess.CompletedProcess(argv, 0, json.dumps(self._report).encode(), b"")
        return subprocess.CompletedProcess(argv, 0, b"", b"")


def job(**params: Any) -> MediaJob:
    return MediaJob.model_validate(job_body(params=params))


def make_clip(
    path: Path,
    *,
    size: str = "1280x720",
    seconds: int = 2,
    rate: int = 24,
    audio: bool = True,
    rotation: int = 0,
) -> Path:
    command = [
        "ffmpeg", "-v", "error", "-y",
        "-f", "lavfi", "-i", f"testsrc=size={size}:rate={rate}:duration={seconds}",
    ]  # fmt: skip
    if audio:
        command += ["-f", "lavfi", "-i", f"sine=duration={seconds}"]
    odd = any(int(side) % 2 for side in size.split("x"))
    command += ["-c:v", "libx264", "-pix_fmt", "yuv444p" if odd else "yuv420p"]
    if audio:
        command += ["-c:a", "aac"]
    target = path.with_name(f"{path.name}_upright") if rotation else path
    subprocess.run([*command, "-f", "mp4", str(target)], check=True)
    if rotation:
        subprocess.run(
            [
                "ffmpeg", "-v", "error", "-y", "-display_rotation", str(rotation),
                "-i", str(target), "-c", "copy", "-f", "mp4", str(path),
            ],
            check=True,
        )  # fmt: skip
    return path


def probe_output(body: bytes | Path, work: Path, name: str = "out.mp4") -> dict[str, Any]:
    if isinstance(body, Path):
        target = body
    else:
        target = work / name
        target.write_bytes(body)
    out = subprocess.run(
        [
            "ffprobe", "-v", "error",
            "-show_entries",
            "stream=codec_type,codec_name,width,height:stream_side_data=rotation"
            ":stream_tags=rotate:format=duration",
            "-of", "json", str(target),
        ],
        check=True, capture_output=True,
    )  # fmt: skip
    report: dict[str, Any] = json.loads(out.stdout)
    return report


def refused(call: Callable[[], object]) -> PermanentError:
    with pytest.raises(PermanentError) as caught:
        call()
    return caught.value


@pytest.mark.parametrize(
    ("source", "expected"),
    [
        ((1920, 1080), (960, 540)),
        ((1280, 720), (960, 540)),
        ((3840, 2160), (960, 540)),
        ((1080, 1920), (540, 960)),
        ((720, 1280), (540, 960)),
        ((1000, 1000), (540, 540)),
        ((1000, 700), (770, 540)),
        ((700, 1000), (540, 770)),
        ((640, 480), (640, 480)),
        ((480, 640), (480, 640)),
        ((540, 960), (540, 960)),
        ((321, 181), (320, 180)),
        ((3, 5), (2, 4)),
        ((1, 1), (2, 2)),
    ],
)
def test_proxy_size_caps_short_side_and_rounds_down_to_even(
    source: tuple[int, int], expected: tuple[int, int]
) -> None:
    assert proxy_video.proxy_size(*source) == expected


@pytest.mark.parametrize(
    ("fps", "expected"),
    [
        (23.976, 24),
        (24.0, 24),
        (25.0, 25),
        (29.97, 30),
        (60.0, 60),
        (0.2, 1),
        (0.0, 30),
        (-5.0, 30),
        (float("nan"), 30),
        (10000.0, proxy_video.MAX_GOP),
    ],
)
def test_target_gop_is_one_second_clamped(fps: float, expected: int) -> None:
    assert proxy_video.target_gop(fps) == expected


def test_wrong_or_extra_input_keys_are_contract_violation() -> None:
    runner = RecordingRunner()
    err_missing = refused(lambda: proxy_video.handle(job(), {"media": Path("/nope")}, runner))
    err_extra = refused(
        lambda: proxy_video.handle(
            job(), {"video": Path("/nope"), "extra": Path("/x")}, runner
        )
    )

    assert err_missing.code == "contract_violation"
    assert "video" in err_missing.message
    assert err_extra.code == "contract_violation"
    assert "video" in err_extra.message
    assert runner.argvs == []


@pytest.mark.parametrize(
    "payload",
    [
        HLS_PLAYLIST,
        b"\xef\xbb\xbf" + HLS_PLAYLIST,
        b"\n  " + HLS_PLAYLIST,
    ],
)
def test_hls_playlist_header_is_input_rejected_before_ffprobe(
    tmp_path: Path, payload: bytes
) -> None:
    playlist = tmp_path / "input"
    playlist.write_bytes(payload)
    runner = RecordingRunner()

    error = refused(lambda: proxy_video.handle(job(), {"video": playlist}, runner))

    assert error.code == "input_rejected"
    assert runner.argvs == []


def test_hls_container_from_ffprobe_is_input_rejected() -> None:
    report = {
        "format": {"format_name": "hls,applehttp", "duration": "10.0"},
        "streams": [
            {
                "index": 0,
                "codec_type": "video",
                "width": 1280,
                "height": 720,
                "avg_frame_rate": "30/1",
            }
        ],
    }
    runner = ReportRunner(report)

    error = refused(lambda: proxy_video.handle(job(), {"video": Path("/virtual")}, runner))

    assert error.code == "input_rejected"
    assert [argv[0] for argv in runner.argvs] == ["ffprobe"]


def test_audio_only_input_is_probe_failed() -> None:
    report = {
        "format": {"format_name": "mov,mp4,m4a,3gp,3g2,mj2", "duration": "5.0"},
        "streams": [{"index": 0, "codec_type": "audio"}],
    }
    runner = ReportRunner(report)

    error = refused(lambda: proxy_video.handle(job(), {"video": Path("/virtual")}, runner))

    assert error.code == "probe_failed"


@needs_ffmpeg
def test_landscape_clip_with_audio_encodes_540p_proxy_with_1s_gop(tmp_path: Path) -> None:
    source = make_clip(tmp_path / "input", size="1280x720", seconds=2, rate=24, audio=True)
    runner = RecordingRunner()

    with closing(runner):
        outcome = proxy_video.handle(job(), {"video": source}, runner)

        assert len(outcome.files) == 1
        out_file = outcome.files[0]
        assert out_file.name == "proxy.mp4"
        assert out_file.mime == "video/mp4"
        assert isinstance(out_file.body, Path)
        assert out_file.body.is_file()
        assert out_file.body.stat().st_size > 0
        assert outcome.data["width"] == 960
        assert outcome.data["height"] == 540
        assert outcome.data["hasAudio"] is True
        assert abs(outcome.data["durationMs"] - 2000) <= 150

        [encode] = runner.encodes
        assert encode[encode.index("-vf") + 1] == "scale=960:540:flags=lanczos,setsar=1"
        assert encode[encode.index("-c:v") + 1] == "libx264"
        assert encode[encode.index("-preset") + 1] == "ultrafast"
        assert encode[encode.index("-crf") + 1] == "28"
        assert encode[encode.index("-g") + 1] == "24"
        assert encode[encode.index("-keyint_min") + 1] == "24"
        assert encode[encode.index("-sc_threshold") + 1] == "0"
        assert encode[encode.index("-pix_fmt") + 1] == "yuv420p"
        assert encode[encode.index("-metadata:s:v:0") + 1] == "rotate=0"
        assert encode[encode.index("-c:a") + 1] == "aac"
        assert encode[encode.index("-b:a") + 1] == "128k"
        assert encode[encode.index("-movflags") + 1] == "+faststart"
        assert "-an" not in encode

        probed = probe_output(out_file.body, tmp_path)
        codecs = {s["codec_type"]: s["codec_name"] for s in probed["streams"]}
        assert codecs == {"video": "h264", "audio": "aac"}


@needs_ffmpeg
def test_portrait_silent_clip_uses_an_and_scales_short_side(tmp_path: Path) -> None:
    source = make_clip(tmp_path / "input", size="720x1280", seconds=1, rate=30, audio=False)
    runner = RecordingRunner()

    with closing(runner):
        outcome = proxy_video.handle(job(), {"video": source}, runner)

        assert (outcome.data["width"], outcome.data["height"]) == (540, 960)
        assert outcome.data["hasAudio"] is False
        [encode] = runner.encodes
        assert encode[encode.index("-vf") + 1] == "scale=540:960:flags=lanczos,setsar=1"
        assert "-an" in encode
        assert "-c:a" not in encode

        body = outcome.files[0].body
        assert isinstance(body, Path)
        probed = probe_output(body, tmp_path)
        assert {s["codec_type"] for s in probed["streams"]} == {"video"}


@needs_ffmpeg
def test_small_odd_clip_is_not_upscaled_and_rounds_down_to_even(tmp_path: Path) -> None:
    source = make_clip(tmp_path / "input", size="321x181", seconds=1, rate=25, audio=False)
    runner = RecordingRunner()

    with closing(runner):
        outcome = proxy_video.handle(job(), {"video": source}, runner)

    assert (outcome.data["width"], outcome.data["height"]) == (320, 180)
    [encode] = runner.encodes
    assert encode[encode.index("-vf") + 1] == "scale=320:180:flags=lanczos,setsar=1"


@needs_ffmpeg
def test_rotated_clip_scales_display_dimensions_and_zeros_rotation(tmp_path: Path) -> None:
    source = make_clip(
        tmp_path / "input", size="1280x720", seconds=1, rate=25, audio=False, rotation=90
    )
    runner = RecordingRunner()

    with closing(runner):
        outcome = proxy_video.handle(job(), {"video": source}, runner)

    assert (outcome.data["width"], outcome.data["height"]) == (540, 960)
    [encode] = runner.encodes
    assert encode[encode.index("-vf") + 1] == "scale=540:960:flags=lanczos,setsar=1"
    assert encode[encode.index("-metadata:s:v:0") + 1] == "rotate=0"


@needs_ffmpeg
def test_ffmpeg_failure_raises_probe_failed(tmp_path: Path) -> None:
    source = make_clip(tmp_path / "input", size="320x180", seconds=1, rate=25, audio=False)
    runner = RecordingRunner(lambda argv: True)

    with closing(runner):
        error = refused(lambda: proxy_video.handle(job(), {"video": source}, runner))

    assert error.code == "probe_failed"
    assert "ffmpeg" in error.message
    assert "simulated encode failure" in error.message


@needs_ffmpeg
def test_kill_during_encode_propagates(tmp_path: Path) -> None:
    source = make_clip(tmp_path / "input", size="320x180", seconds=1, rate=25, audio=False)

    class Killed(RecordingRunner):
        def run(
            self, argv: list[str], cwd: Path | None = None
        ) -> subprocess.CompletedProcess[bytes]:
            if argv[0] == "ffmpeg":
                raise ProcessKilled("run_timeout")
            return super().run(argv, cwd)

    runner = Killed()
    with closing(runner), pytest.raises(ProcessKilled):
        proxy_video.handle(job(), {"video": source}, runner)
