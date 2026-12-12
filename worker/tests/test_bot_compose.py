"""Tests for `bot_compose` layout, audio helpers and handler."""

from __future__ import annotations

import json
import shutil
import subprocess
from pathlib import Path
from typing import Any

import pytest
from conftest import job_body
from PIL import Image

from flowcortex_worker.bot_compose import audio, layout
from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError
from flowcortex_worker.handlers import bot_compose
from flowcortex_worker.runtime import ProcessRunner

needs_ffmpeg = pytest.mark.skipif(
    shutil.which("ffmpeg") is None,
    reason="ffmpeg is installed in the worker image",
)


def job_with(**params: Any) -> MediaJob:
    return MediaJob.model_validate(job_body(capability="probe", params=params))


class FakeRunner(ProcessRunner):
    def __init__(self, probe_durations: dict[str, float] | None = None) -> None:
        super().__init__()
        self.calls: list[list[str]] = []
        self._durations = probe_durations or {}

    def run(self, argv: list[str], cwd: Path | None = None) -> subprocess.CompletedProcess[bytes]:
        self.calls.append(list(argv))
        if argv[0] == "ffprobe":
            target = Path(argv[-1]).name
            duration = self._durations.get(target, 1.0)
            payload = {
                "format": {"duration": str(duration)},
                "streams": [{"codec_type": "audio", "codec_name": "pcm_s16le"}],
            }
            return subprocess.CompletedProcess(argv, 0, json.dumps(payload).encode(), b"")
        out_path = Path(argv[-1])
        if str(out_path) != "-":
            out_path.write_bytes(b"wav")
        return subprocess.CompletedProcess(argv, 0, b"", b"")


def _make_png(path: Path, size: tuple[int, int], color: tuple[int, int, int, int]) -> Path:
    Image.new("RGBA", size, color).save(path)
    return path


def _make_clip(path: Path, duration: float = 1.0) -> Path:
    subprocess.run(
        [
            "ffmpeg", "-v", "error", "-y",
            "-f", "lavfi", "-i", f"testsrc=duration={duration}:size=360x640:rate=30",
            "-c:v", "libx264", "-pix_fmt", "yuv420p", str(path),
        ],
        check=True,
    )  # fmt: skip
    return path


def _make_wav(path: Path, duration: float = 0.8, freq: int = 440) -> Path:
    subprocess.run(
        [
            "ffmpeg", "-v", "error", "-y",
            "-f", "lavfi", "-i", f"sine=frequency={freq}:sample_rate=48000:duration={duration}",
            "-c:a", "pcm_s16le", str(path),
        ],
        check=True,
    )  # fmt: skip
    return path


def test_place_inside_accepts_safe_rect_and_rejects_outside() -> None:
    assert layout.place_inside(100, 300, 400, 200, "box") == (100, 300)

    with pytest.raises(PermanentError) as exc:
        layout.place_inside(10, 300, 400, 200, "left-overflow")
    assert exc.value.code == "contract_violation"
    assert "safe zone" in exc.value.message

    with pytest.raises(PermanentError) as exc2:
        layout.place_inside(700, 300, 400, 200, "right-overflow")
    assert exc2.value.code == "contract_violation"


def test_unknown_font_is_rejected() -> None:
    with pytest.raises(PermanentError) as exc:
        layout.font_path("not-a-shipped-font", 700)

    assert exc.value.code == "contract_violation"
    assert "not-a-shipped-font" in exc.value.message


def test_be_vietnam_pro_resolves_from_library_or_repo_fonts() -> None:
    ttf = layout.font_path("be-vietnam-pro", 700)

    assert ttf.is_file()
    assert ttf.name == "be-vietnam-pro-700.ttf"


def test_narrow_logo_is_rejected_on_end_card(tmp_path: Path) -> None:
    ttf = layout.font_path("be-vietnam-pro", 700)
    # 600x170 canvas with only a 20px wide white bar in the centre: scales 1:1 to 20px < 96px.
    narrow = Image.new("RGBA", (600, 170), (0, 0, 0, 0))
    for y in range(20, 150):
        for x in range(290, 310):
            narrow.putpixel((x, y), (255, 255, 255, 255))
    logo = tmp_path / "narrow.png"
    narrow.save(logo)

    with pytest.raises(PermanentError) as exc:
        layout.render_end_card(
            logo,
            "Flow-Cortex",
            ttf,
            (12, 27, 33),
            (255, 255, 255),
            (12, 27, 33),
            tmp_path / "card.png",
        )

    assert exc.value.code == "contract_violation"
    assert "96" in exc.value.message


def test_missing_and_unexpected_inputs_are_rejected(tmp_path: Path) -> None:
    runner = FakeRunner()
    logo = _make_png(tmp_path / "logo.png", (300, 100), (255, 255, 255, 255))
    shot = tmp_path / "shot_1.mp4"
    shot.write_bytes(b"clip")
    job = job_with(
        shots=[{"id": "S1", "kind": "clip", "start": 0.0, "end": 1.0}],
        endCard={"tagline": "Test", "words": ["Test"]},
    )

    with pytest.raises(PermanentError) as missing:
        bot_compose.handle(job, {"shot_1": shot}, runner)
    assert missing.value.code == "contract_violation"
    assert "logo" in missing.value.message
    assert runner.calls == []

    with pytest.raises(PermanentError) as extra:
        bot_compose.handle(job, {"logo": logo, "shot_1": shot, "bogus": shot}, runner)
    assert extra.value.code == "contract_violation"
    assert "bogus" in extra.value.message
    assert runner.calls == []


def test_handler_rejects_text_outside_safe_zone_before_ffmpeg(tmp_path: Path) -> None:
    runner = FakeRunner()
    logo = _make_png(tmp_path / "logo.png", (300, 100), (255, 255, 255, 255))
    shot = tmp_path / "shot_1.mp4"
    shot.write_bytes(b"clip")
    job = job_with(
        shots=[{"id": "S1", "kind": "clip", "start": 0.0, "end": 1.0}],
        texts=[
            {
                "id": "T1",
                "content": "Out of bounds",
                "start": 0.0,
                "end": 0.8,
                "box": {"x": 0, "y": 50, "w": 300, "h": 120},
            }
        ],
        endCard={"tagline": "Flow", "words": ["Flow"]},
    )

    try:
        with pytest.raises(PermanentError) as exc:
            bot_compose.handle(job, {"logo": logo, "shot_1": shot}, runner)
    finally:
        runner.close()

    assert exc.value.code == "contract_violation"
    assert "safe zone" in exc.value.message
    assert runner.calls == []


def test_handler_rejects_unknown_font_before_ffmpeg(tmp_path: Path) -> None:
    runner = FakeRunner()
    logo = _make_png(tmp_path / "logo.png", (300, 100), (255, 255, 255, 255))
    shot = tmp_path / "shot_1.mp4"
    shot.write_bytes(b"clip")
    job = job_with(
        shots=[{"id": "S1", "kind": "clip", "start": 0.0, "end": 1.0}],
        brand={"font": {"slug": "mystery-font", "weight": 700}},
        endCard={"tagline": "Flow", "words": ["Flow"]},
    )

    try:
        with pytest.raises(PermanentError) as exc:
            bot_compose.handle(job, {"logo": logo, "shot_1": shot}, runner)
    finally:
        runner.close()

    assert exc.value.code == "contract_violation"
    assert "mystery-font" in exc.value.message
    assert runner.calls == []


def test_ui_motion_branches() -> None:
    start_w, end_w = layout.ui_motion((1200, 400), "none")
    assert start_w[0] == 0.0
    assert end_w[2] == 1200.0
    assert end_w[0] > start_w[0]

    z_start, z_end = layout.ui_motion((800, 800), "zoom")
    assert z_start == (0.0, 0.0, 800.0, 800.0)
    assert z_end[2] - z_end[0] == pytest.approx(800.0 / 1.18)


def test_split_caption_and_times() -> None:
    chunks = layout.split_caption("one two three four five six seven eight nine", max_words=5)
    assert len(chunks) == 2
    assert all(len(c.split()) <= 5 for c in chunks)
    times = layout.caption_times(chunks, 1.0, 3.0)
    assert times[0][0] == 1.0
    assert times[-1][1] == 3.0


def test_voice_stem_caps_tempo_and_flags_overrun(tmp_path: Path) -> None:
    vo_fast = tmp_path / "vo_fast.wav"
    vo_fit = tmp_path / "vo_fit.wav"
    vo_fast.write_bytes(b"wav")
    vo_fit.write_bytes(b"wav")
    runner = FakeRunner({"vo_fast.wav": 3.0, "vo_fit.wav": 0.8})

    facts = audio.voice_stem(
        [
            {"id": "V1", "wav": vo_fast, "start": 0.0, "end": 1.0},
            {"id": "V2", "wav": vo_fit, "start": 1.0, "end": 2.0},
        ],
        total_s=5.0,
        out=tmp_path / "voice.wav",
        processes=runner,
    )

    assert facts[0]["id"] == "V1"
    assert facts[0]["tempo"] == 1.25
    assert facts[0]["overrun"] is True
    assert facts[0]["endSec"] == pytest.approx(2.4)
    assert facts[1]["id"] == "V2"
    assert facts[1]["tempo"] == 1.0
    assert facts[1]["overrun"] is False
    filter_call = next(c for c in runner.calls if c[0] == "ffmpeg")
    fc = filter_call[filter_call.index("-filter_complex") + 1]
    assert "atempo=1.2500,asetpts=N/SR/TB,adelay=0|0" in fc


def test_render_text_allows_small_size_below_default_min() -> None:
    ttf = layout.font_path("be-vietnam-pro", 700)
    image = layout.render_text(ttf, "Small caption", max_w=600, size=18, max_h=120)

    assert image.width > 0
    assert image.height > 0


def test_loudnorm_two_pass_handles_silent_and_malformed_json(tmp_path: Path) -> None:
    src = tmp_path / "in.wav"
    out = tmp_path / "out.wav"
    src.write_bytes(b"wav")

    class LoudnormRunner(ProcessRunner):
        def __init__(self, stderr: bytes) -> None:
            super().__init__()
            self.calls: list[list[str]] = []
            self._stderr = stderr

        def run(
            self, argv: list[str], cwd: Path | None = None
        ) -> subprocess.CompletedProcess[bytes]:
            self.calls.append(list(argv))
            if argv[-1] == "-":
                return subprocess.CompletedProcess(argv, 0, b"", self._stderr)
            Path(argv[-1]).write_bytes(b"wav")
            return subprocess.CompletedProcess(argv, 0, b"", b"")

    silent_json = json.dumps({"input_i": "-inf", "input_tp": "-inf"}).encode()
    silent_runner = LoudnormRunner(silent_json)
    audio.loudnorm_two_pass(src, out, -14.0, -1.5, silent_runner)
    assert len(silent_runner.calls) == 2
    assert "-af" not in silent_runner.calls[1]

    malformed_json = json.dumps({"input_i": "-16.0"}).encode()
    bad_runner = LoudnormRunner(malformed_json)
    with pytest.raises(PermanentError) as exc:
        audio.loudnorm_two_pass(src, out, -14.0, -1.5, bad_runner)
    assert exc.value.code == "compose_failed"
    assert "loudnorm" in exc.value.message


def test_path_traversal_and_duplicate_ids_stay_inside_scratch(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    logo = _make_png(tmp_path / "logo.png", (320, 100), (255, 255, 255, 255))
    ui_a = _make_png(tmp_path / "ui_a.png", (400, 300), (80, 120, 200, 255))
    ui_b = _make_png(tmp_path / "ui_b.png", (300, 400), (200, 120, 80, 255))
    vo = tmp_path / "vo_1.wav"
    vo.write_bytes(b"wav")

    class ScriptedRunner(FakeRunner):
        def run(
            self, argv: list[str], cwd: Path | None = None
        ) -> subprocess.CompletedProcess[bytes]:
            self.calls.append(list(argv))
            if argv[0] == "ffprobe":
                payload = {
                    "format": {"duration": "4.0"},
                    "streams": [
                        {
                            "codec_type": "video",
                            "width": 1080,
                            "height": 1920,
                            "avg_frame_rate": "30/1",
                            "codec_name": "h264",
                            "pix_fmt": "yuv420p",
                        },
                        {"codec_type": "audio", "codec_name": "aac"},
                    ],
                }
                return subprocess.CompletedProcess(argv, 0, json.dumps(payload).encode(), b"")
            if argv[-1] == "-":
                if any("loudnorm" in a for a in argv):
                    block = json.dumps(
                        {
                            "input_i": "-14.0",
                            "input_tp": "-2.0",
                            "input_lra": "3.0",
                            "input_thresh": "-24.0",
                            "target_offset": "0.0",
                        }
                    ).encode()
                    return subprocess.CompletedProcess(argv, 0, b"", block)
                ebur = b"Summary:\n  I:         -14.0 LUFS\n  Peak:      -2.0 dBFS\n"
                return subprocess.CompletedProcess(argv, 0, b"", ebur)
            Path(argv[-1]).write_bytes(b"data")
            return subprocess.CompletedProcess(argv, 0, b"", b"")

    def fake_ui(
        image_path: Path,
        shot: dict[str, Any],
        bg: tuple[int, int, int],
        out: Path,
        outline: tuple[int, int, int],
        processes: ProcessRunner,
    ) -> list[int]:
        x, y, rw, rh = layout.plan_ui_placement(image_path, shot)
        out.write_bytes(b"mp4")
        return [x, y, x + rw, y + rh]

    monkeypatch.setattr(bot_compose, "render_ui_segment", fake_ui)
    job = job_with(
        shots=[
            {
                "id": "../evil",
                "kind": "ui",
                "start": 0.0,
                "end": 0.5,
                "box": {"x": 100, "y": 300, "w": 400, "h": 300},
            },
            {
                "id": "../evil",
                "kind": "ui",
                "start": 0.5,
                "end": 1.0,
                "box": {"x": 300, "y": 400, "w": 400, "h": 400},
            },
        ],
        voiceOver=[{"id": "../evil", "text": "Tiny caption", "start": 0.0, "end": 0.8}],
        texts=[
            {
                "id": "../evil",
                "content": "First",
                "start": 0.0,
                "end": 0.5,
                "box": {"x": 120, "y": 320, "w": 600, "h": 140},
            },
            {
                "id": "../evil",
                "content": "Second",
                "start": 0.5,
                "end": 1.0,
                "box": {"x": 120, "y": 500, "w": 600, "h": 140},
            },
        ],
        captions={"sizePx": 18, "zoneY": [1060, 1248]},
        endCard={"tagline": "Safe", "words": ["Safe"]},
    )

    runner = ScriptedRunner()
    try:
        outcome = bot_compose.handle(
            job,
            {"logo": logo, "shot_1": ui_a, "shot_2": ui_b, "vo_1": vo},
            runner,
        )
        scratch = runner.scratch_dir()
        assert (scratch / "cap_000_000.png").is_file()
        assert (scratch / "txt_000.png").is_file()
        assert (scratch / "txt_001.png").is_file()
    finally:
        runner.close()

    ui_entries = [p for p in outcome.data["placedTexts"] if p["kind"] == "ui"]
    txt_entries = [p for p in outcome.data["placedTexts"] if p["kind"] == "text"]
    assert len(ui_entries) == 2
    assert ui_entries[0]["bbox"] != ui_entries[1]["bbox"]
    assert [t["text"] for t in txt_entries] == ["First", "Second"]


@needs_ffmpeg
def test_bot_compose_with_music_input_and_empty_voiceover(tmp_path: Path) -> None:
    shot_1 = _make_clip(tmp_path / "shot_1.mp4", duration=1.0)
    music = _make_wav(tmp_path / "music.wav", duration=1.0, freq=220)
    logo = _make_png(tmp_path / "logo.png", (320, 100), (255, 255, 255, 255))

    job = job_with(
        shots=[{"id": "S1", "kind": "clip", "start": 0.0, "end": 1.0}],
        voiceOver=[],
        captions={"sizePx": 18, "zoneY": [1060, 1248]},
        endCard={"tagline": "Music Only", "words": ["Music", "Only"]},
    )
    runner = ProcessRunner()
    try:
        outcome = bot_compose.handle(
            job,
            {"logo": logo, "shot_1": shot_1, "music": music},
            runner,
        )
        by_name = {f.name: f for f in outcome.files}
        video_path = by_name["video.mp4"].body
        assert isinstance(video_path, Path) and video_path.is_file()
        probed = audio.probe_media(video_path, runner)
        assert probed["width"] == layout.W
        assert probed["height"] == layout.H
        assert probed["vcodec"] == "h264"
        assert probed["acodec"] == "aac"
    finally:
        runner.close()

    assert outcome.data["voiceOver"] == []
    assert [p["kind"] for p in outcome.data["placedTexts"]] == ["end_card"]


@needs_ffmpeg
def test_bot_compose_smoke_render_produces_video_placed_texts_and_end_card(
    tmp_path: Path,
) -> None:
    shot_1 = _make_clip(tmp_path / "shot_1.mp4", duration=1.0)
    shot_2 = _make_png(tmp_path / "shot_2.png", (640, 480), (40, 120, 220, 255))
    vo_1 = _make_wav(tmp_path / "vo_1.wav", duration=0.8)
    logo = _make_png(tmp_path / "logo.png", (320, 100), (255, 255, 255, 255))

    job = job_with(
        shots=[
            {"id": "S1", "kind": "clip", "start": 0.0, "end": 1.0, "sourceStart": 0.0},
            {
                "id": "S2",
                "kind": "ui",
                "start": 1.0,
                "end": 1.5,
                "box": {"x": 120, "y": 340, "w": 800, "h": 600},
                "highlight": "box",
            },
        ],
        voiceOver=[
            {"id": "V1", "text": "Xin chào Flow Cortex", "start": 0.1, "end": 1.1},
        ],
        texts=[
            {
                "id": "T1",
                "content": "Demo Title",
                "start": 0.0,
                "end": 0.9,
                "box": {"x": 120, "y": 320, "w": 760, "h": 200},
            }
        ],
        captions={"sizePx": 52, "zoneY": [1060, 1248]},
        brand={
            "font": {"slug": "be-vietnam-pro", "weight": 700},
            "textColor": "#FFFFFF",
            "strokeColor": "#0C1B21",
            "backgroundColor": "#0C1B21",
            "accentColor": "#105AFF",
        },
        endCard={"tagline": "Flow-Cortex", "words": ["Flow-Cortex"]},
        loudness={"targetLufs": -14.0, "truePeakDb": -1.0},
    )

    runner = ProcessRunner()
    try:
        outcome = bot_compose.handle(
            job,
            {"logo": logo, "shot_1": shot_1, "shot_2": shot_2, "vo_1": vo_1},
            runner,
        )
        by_name = {f.name: f for f in outcome.files}
        assert set(by_name) == {"video.mp4", "placed_texts.json", "end_card.png"}
        assert by_name["video.mp4"].mime == "video/mp4"
        assert by_name["placed_texts.json"].mime == "application/json"
        assert by_name["end_card.png"].mime == "image/png"

        video_path = by_name["video.mp4"].body
        placed_path = by_name["placed_texts.json"].body
        card_path = by_name["end_card.png"].body
        assert isinstance(video_path, Path) and video_path.is_file()
        assert isinstance(placed_path, Path) and placed_path.is_file()
        assert isinstance(card_path, Path) and card_path.is_file()

        probed = audio.probe_media(video_path, runner)
        assert probed["width"] == layout.W
        assert probed["height"] == layout.H
        assert probed["fps"] == pytest.approx(layout.FPS, abs=0.5)
        assert probed["vcodec"] == "h264"
        assert probed["acodec"] == "aac"
        assert probed["durationSec"] == pytest.approx(4.5, abs=0.2)

        placed = json.loads(placed_path.read_text(encoding="utf-8"))
        kinds = {item["kind"] for item in placed}
        assert kinds == {"caption", "text", "ui", "end_card"}
        for item in placed:
            assert set(item) == {"id", "kind", "text", "start", "end", "bbox"}
            x0, y0, x1, y1 = item["bbox"]
            if item["kind"] == "end_card":
                assert item["bbox"] == [0, 0, layout.W, layout.H]
            else:
                assert x0 >= layout.SAFE["x_min"]
                assert y0 >= layout.SAFE["y_min"]
                assert x1 <= layout.SAFE["x_max"]
                assert y1 <= layout.SAFE["y_max"]

        with Image.open(card_path) as card_img:
            assert card_img.size == (layout.W, layout.H)
    finally:
        runner.close()

    assert outcome.data["endCard"]["logoWidthPx"] >= layout.MIN_LOGO_PX
    assert outcome.data["mainDurationSec"] == pytest.approx(1.5)
    assert outcome.data["voiceOver"][0]["id"] == "V1"
    assert outcome.data["voiceOver"][0]["overrun"] is False
    assert outcome.data["placedTexts"] == placed
