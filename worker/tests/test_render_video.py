"""The skeleton slideshow capability validates bindings and emits a fixed vertical MP4."""

from __future__ import annotations

import json
import logging
import shutil
import subprocess
from pathlib import Path
from typing import Any, cast

import pytest
from conftest import UPLOAD_BUCKET, job_body

from flowcortex_worker import telemetry
from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError
from flowcortex_worker.handlers import render_video
from flowcortex_worker.runtime import ProcessRunner


def make_job(keys: list[str], profile: str = render_video.PROFILE) -> MediaJob:
    return MediaJob.model_validate(
        job_body(
            inputs=[
                {"key": key, "bucket": UPLOAD_BUCKET, "objectKey": f"u-1/{key}"}
                for key in keys
            ],
            params={"profile": profile},
        )
    )


def make_inputs(directory: Path, keys: list[str]) -> dict[str, Path]:
    directory.mkdir(parents=True, exist_ok=True)
    resolved = {}
    for key in keys:
        path = directory / key
        path.write_bytes(key.encode())
        resolved[key] = path
    return resolved


def make_media_inputs(
    directory: Path, speech_seconds: float = 10.0, words: bytes | None = None
) -> tuple[list[str], dict[str, Path]]:
    keys = ["image_1", "image_2", "speech", "generated_video_1", "generated_video_2"]
    if words is not None:
        keys.append("speech_words")
    resolved = make_inputs(directory, keys)
    if words is not None:
        resolved["speech_words"].write_bytes(words)
    subprocess.run(
        [
            "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
            "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=24000",
            "-t", str(speech_seconds),
            "-c:a", "pcm_s16le", "-ac", "1", "-f", "wav", str(resolved["speech"]),
        ],
        check=True,
    )
    for index, colour in enumerate(("red", "blue"), start=1):
        subprocess.run(
            [
                "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
                "-f", "lavfi", "-i", f"color=c={colour}:s=480x832:r=24", "-t", "5",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-f", "mp4",
                str(resolved[f"generated_video_{index}"]),
            ],
            check=True,
        )
    return keys, resolved


def inspect_video(path: Path) -> dict[str, Any]:
    completed = subprocess.run(
        [
            "ffprobe",
            "-v",
            "error",
            "-show_entries",
            "format=duration:stream=codec_type,codec_name,width,height,pix_fmt,"
            "r_frame_rate,sample_rate,channels,duration",
            "-of",
            "json",
            str(path),
        ],
        check=True,
        capture_output=True,
    )
    return cast(dict[str, Any], json.loads(completed.stdout))


@pytest.mark.skipif(
    shutil.which("ffmpeg") is None,
    reason="ffmpeg is installed in the worker image",
)
def test_fixture_is_deterministic_vertical_mp4_with_audio(tmp_path: Path) -> None:
    keys, first_inputs = make_media_inputs(tmp_path / "first")
    first = render_video.handle(
        make_job(keys),
        first_inputs,
        ProcessRunner(),
    )
    first_video, first_manifest = first.files
    assert isinstance(first_video.body, Path)
    first_bytes = first_video.body.read_bytes()

    second_keys, second_inputs = make_media_inputs(tmp_path / "second")
    second = render_video.handle(
        make_job(second_keys),
        second_inputs,
        ProcessRunner(),
    )
    second_video, _ = second.files
    assert isinstance(second_video.body, Path)

    assert (first_video.name, first_video.mime) == ("video.mp4", "video/mp4")
    assert first_bytes == second_video.body.read_bytes()
    report = inspect_video(first_video.body)
    video = next(stream for stream in report["streams"] if stream["codec_type"] == "video")
    audio = next(stream for stream in report["streams"] if stream["codec_type"] == "audio")
    assert (video["codec_name"], video["width"], video["height"]) == ("h264", 720, 1280)
    assert audio["codec_name"] == "aac"
    duration = float(report["format"]["duration"])
    assert 9.9 <= duration <= 10.1

    expected = {
        "aspectRatio": "9:16",
        "clipStretch": 1.0,
        "durationSeconds": round(duration, 3),
        "height": 1280,
        "imageCount": 2,
        "profile": "vertical_ad_v1",
        "renderer": "generated_clip",
        "subtitles": False,
        "width": 720,
    }
    assert first.data == expected
    assert (first_manifest.name, first_manifest.mime) == ("manifest.json", "application/json")
    assert isinstance(first_manifest.body, bytes)
    assert json.loads(first_manifest.body) == expected


@pytest.mark.parametrize("profile", ["", "vertical_ad_v2", "product_ad_v1"])
def test_unknown_profile_is_rejected(tmp_path: Path, profile: str) -> None:
    keys = ["image_1", "speech", "generated_video_1", "generated_video_2"]
    with pytest.raises(PermanentError) as failed:
        render_video.handle(
            make_job(keys, profile),
            make_inputs(tmp_path, keys),
            ProcessRunner(),
        )

    assert failed.value.code == "contract_violation"


@pytest.mark.parametrize(
    "keys",
    [
        ["speech", "generated_video_1", "generated_video_2"],
        [
            *[f"image_{index}" for index in range(1, 12)],
            "speech",
            "generated_video_1",
            "generated_video_2",
        ],
        ["image_1"],
        ["image_1", "image_3", "speech", "generated_video_1", "generated_video_2"],
        ["image_2", "image_1", "speech", "generated_video_1", "generated_video_2"],
        ["image_1", "speech", "generated_video_1", "generated_video_2", "subtitle"],
        ["image_1", "image_1", "speech", "generated_video_1", "generated_video_2"],
        ["image_1", "speech", "speech", "generated_video_1", "generated_video_2"],
        ["image_1", "speech", "generated_video_1"],
    ],
    ids=[
        "no-image",
        "too-many-images",
        "no-speech",
        "image-gap",
        "wrong-image-order",
        "extra-input",
        "duplicate-image",
        "duplicate-speech",
        "missing-second-video",
    ],
)
def test_invalid_input_bindings_are_rejected(tmp_path: Path, keys: list[str]) -> None:
    with pytest.raises(PermanentError) as failed:
        render_video.handle(
            make_job(keys),
            make_inputs(tmp_path, keys),
            ProcessRunner(),
        )

    assert failed.value.code == "contract_violation"


def test_resolved_inputs_must_match_declared_inputs(tmp_path: Path) -> None:
    keys = ["image_1", "speech", "generated_video_1", "generated_video_2"]
    inputs = make_inputs(tmp_path, keys)
    del inputs["image_1"]

    with pytest.raises(PermanentError) as failed:
        render_video.handle(make_job(keys), inputs, ProcessRunner())

    assert failed.value.code == "contract_violation"


def test_empty_speech_is_rejected(tmp_path: Path) -> None:
    keys = ["image_1", "speech", "generated_video_1", "generated_video_2"]
    inputs = make_inputs(tmp_path, keys)
    inputs["speech"].write_bytes(b"")

    with pytest.raises(PermanentError, match="non-empty speech"):
        render_video.handle(
            make_job(keys),
            inputs,
            ProcessRunner(),
        )


needs_ffmpeg = pytest.mark.skipif(
    shutil.which("ffmpeg") is None,
    reason="ffmpeg is installed in the worker image",
)

PRICE_WORDS = [
    {"text": "Giá", "startMs": 100, "endMs": 430},
    {"text": "chỉ", "startMs": 420, "endMs": 710},
    {"text": "24.999.000đ.", "startMs": 710, "endMs": 3000},
    {"text": "Mua", "startMs": 3840, "endMs": 4120},
    {"text": "ngay!", "startMs": 4110, "endMs": 4440},
]


def words_file(words: Any) -> bytes:
    return json.dumps(words, ensure_ascii=False).encode()


def render(
    directory: Path,
    caplog: pytest.LogCaptureFixture,
    speech_seconds: float = 10.0,
    words: bytes | None = None,
    processes: ProcessRunner | None = None,
) -> tuple[MediaJob, Any, list[logging.LogRecord]]:
    keys, inputs = make_media_inputs(directory, speech_seconds, words)
    job = make_job(keys)
    caplog.clear()
    with (
        caplog.at_level(logging.DEBUG),
        telemetry.job_scope({"runId": str(job.runId), "jobId": str(job.jobId)}),
    ):
        outcome = render_video.handle(job, inputs, processes or ProcessRunner())
    return job, outcome, list(caplog.records)


def completion(records: list[logging.LogRecord]) -> dict[str, Any]:
    rendered = [record for record in records if record.getMessage() == "product video rendered"]
    assert len(rendered) == 1
    return vars(rendered[0])


def skip_lines(records: list[logging.LogRecord]) -> list[logging.LogRecord]:
    return [record for record in records if "subtitles skipped:" in record.getMessage()]


def logged_text(records: list[logging.LogRecord]) -> str:
    return "\n".join(f"{record.getMessage()} {vars(record)!r}" for record in records)


@needs_ffmpeg
@pytest.mark.parametrize(
    ("speech_seconds", "target", "stretch"),
    [(9.288, 10.0, 1.0), (11.45, 11.45, 1.145), (15.0, 15.0, 1.5)],
    ids=["short-speech-keeps-10s", "longer-speech-slows-clips", "speech-at-the-cap"],
)
def test_video_length_follows_the_speech(
    tmp_path: Path,
    caplog: pytest.LogCaptureFixture,
    speech_seconds: float,
    target: float,
    stretch: float,
) -> None:
    _, outcome, records = render(tmp_path, caplog, speech_seconds)

    video_file, _ = outcome.files
    report = inspect_video(video_file.body)
    video = next(stream for stream in report["streams"] if stream["codec_type"] == "video")
    audio = next(stream for stream in report["streams"] if stream["codec_type"] == "audio")
    duration = float(report["format"]["duration"])
    assert abs(duration - target) <= 0.1
    assert (video["codec_name"], video["pix_fmt"], video["r_frame_rate"]) == (
        "h264",
        "yuv420p",
        "30/1",
    )
    assert (video["width"], video["height"]) == (720, 1280)
    assert (audio["codec_name"], audio["sample_rate"], audio["channels"]) == ("aac", "48000", 2)
    assert float(audio["duration"]) >= speech_seconds - 0.05
    assert outcome.data["clipStretch"] == stretch
    assert outcome.data["durationSeconds"] == round(duration, 3)
    assert (outcome.data["width"], outcome.data["height"]) == (720, 1280)
    done = completion(records)
    assert done["speechMs"] == round(speech_seconds * 1000)
    assert done["targetMs"] == round(target * 1000)
    assert done["clipStretch"] == stretch


def dialogue_lines(document: str) -> list[str]:
    return [line for line in document.splitlines() if line.startswith("Dialogue:")]


def test_karaoke_lines_follow_the_word_timings() -> None:
    words = render_video._parse_words(words_file(PRICE_WORDS))
    document, shown = render_video._karaoke(words, 10_000)

    assert shown == 5
    assert "PlayResX: 720" in document
    assert "PlayResY: 1280" in document
    assert "Style: Karaoke,DejaVu Sans,52,&H00FFFFFF,&H80FFFFFF,&H00000000," in document
    assert dialogue_lines(document) == [
        "Dialogue: 0,0:00:00.10,0:00:03.00,Karaoke,{\\kf32}Giá {\\kf29}chỉ {\\kf229}24.999.000đ.",
        "Dialogue: 0,0:00:03.84,0:00:04.44,Karaoke,{\\kf27}Mua {\\kf33}ngay!",
    ]


def test_karaoke_lines_hold_at_most_five_words_and_escape_markup() -> None:
    texts = ["a", "b", "c", "d", "e{", "f}", "g\\h", "i\nj"]
    words = render_video._parse_words(
        words_file(
            [
                {"text": text, "startMs": index * 100, "endMs": index * 100 + 90}
                for index, text in enumerate(texts)
            ]
        )
    )

    assert dialogue_lines(render_video._karaoke(words, 10_000)[0]) == [
        "Dialogue: 0,0:00:00.00,0:00:00.49,Karaoke,"
        "{\\kf10}a {\\kf10}b {\\kf10}c {\\kf10}d {\\kf9}e\\{",
        "Dialogue: 0,0:00:00.50,0:00:00.79,Karaoke,{\\kf10}f\\} {\\kf10}g\\⁠h {\\kf9}i j",
    ]


def test_karaoke_times_are_clamped_to_the_video() -> None:
    words = render_video._parse_words(
        words_file(
            [
                {"text": "one", "startMs": 9_800, "endMs": 10_400},
                {"text": "two", "startMs": 10_500, "endMs": 10_900},
            ]
        )
    )

    assert dialogue_lines(render_video._karaoke(words, 10_000)[0]) == [
        "Dialogue: 0,0:00:09.80,0:00:10.00,Karaoke,{\\kf20}one",
    ]


@pytest.mark.parametrize(
    "raw",
    [
        b"not json",
        b"",
        words_file({"text": "Giá", "startMs": 0, "endMs": 1}),
        words_file(["Giá"]),
        words_file([{"text": "", "startMs": 0, "endMs": 100}]),
        words_file([{"text": "   ", "startMs": 0, "endMs": 100}]),
        words_file([{"startMs": 0, "endMs": 100}]),
        words_file([{"text": "a", "startMs": 0.5, "endMs": 100}]),
        words_file([{"text": "a", "startMs": True, "endMs": 100}]),
        words_file([{"text": "a", "startMs": "0", "endMs": 100}]),
        words_file([{"text": "a", "startMs": -10, "endMs": 100}]),
        words_file([{"text": "a", "startMs": 500, "endMs": 200}]),
        words_file([{"text": "a", "startMs": 500, "endMs": 500}]),
        words_file(
            [
                {"text": "a", "startMs": 500, "endMs": 900},
                {"text": "b", "startMs": 400, "endMs": 950},
            ]
        ),
        words_file(
            [
                {"text": "a", "startMs": 500, "endMs": 900},
                {"text": "b", "startMs": 500, "endMs": 950},
            ]
        ),
    ],
    ids=[
        "not-json",
        "empty-file",
        "not-an-array",
        "item-not-an-object",
        "empty-text",
        "blank-text",
        "missing-text",
        "fractional-start",
        "boolean-start",
        "string-start",
        "negative-start",
        "end-before-start",
        "end-at-start",
        "starts-going-back",
        "repeated-start",
    ],
)
def test_invalid_word_timings_are_refused(raw: bytes) -> None:
    with pytest.raises(ValueError):
        render_video._parse_words(raw)


INVALID_PRICE_WORDS = [{"text": "Giá", "startMs": 500, "endMs": 200}]


@needs_ffmpeg
@pytest.mark.parametrize(
    ("words", "enabled", "reason"),
    [
        (None, True, "no word timings"),
        (words_file([]), True, "no word timings"),
        (words_file(INVALID_PRICE_WORDS), True, "invalid word timings"),
        (words_file(PRICE_WORDS), False, "disabled"),
    ],
    ids=["absent", "empty", "invalid", "switched-off"],
)
def test_subtitles_are_skipped_without_failing_the_render(
    tmp_path: Path,
    caplog: pytest.LogCaptureFixture,
    monkeypatch: pytest.MonkeyPatch,
    words: bytes | None,
    enabled: bool,
    reason: str,
) -> None:
    monkeypatch.setattr(render_video, "SUBTITLES_ENABLED", enabled)

    job, outcome, records = render(tmp_path, caplog, 9.288, words)

    assert outcome.data["subtitles"] is False
    assert abs(outcome.data["durationSeconds"] - 10.0) <= 0.1
    skipped = skip_lines(records)
    assert [record.getMessage() for record in skipped] == [f"subtitles skipped: {reason}"]
    assert skipped[0].levelno == logging.WARNING
    assert getattr(skipped[0], "runId", None) == str(job.runId)
    assert completion(records)["subtitlesSkipped"] == reason
    text = logged_text(records)
    assert "Giá" not in text
    assert "24.999.000đ" not in text


@needs_ffmpeg
def test_valid_word_timings_burn_subtitles(
    tmp_path: Path, caplog: pytest.LogCaptureFixture, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setattr(render_video, "SUBTITLES_ENABLED", True)

    _, outcome, records = render(tmp_path, caplog, 9.288, words_file(PRICE_WORDS))

    assert outcome.data["subtitles"] is True
    assert skip_lines(records) == []
    assert completion(records)["subtitleWords"] == 5
    text = logged_text(records)
    assert "Giá" not in text
    assert "24.999.000đ" not in text
    assert not any(path.suffix == ".ass" for path in tmp_path.iterdir())


class FailingComposition(ProcessRunner):
    """Fails every ffmpeg run whose filter graph matches `fails`; records each composition."""

    def __init__(self, fails: str) -> None:
        super().__init__()
        self.fails = fails
        self.compositions: list[str] = []

    def run(self, argv: list[str]) -> subprocess.CompletedProcess[bytes]:
        if argv[0] == "ffmpeg":
            graph = argv[argv.index("-filter_complex") + 1]
            self.compositions.append(graph)
            if self.fails in graph:
                return subprocess.CompletedProcess(argv, 1, b"", b"")
        return super().run(argv)


@needs_ffmpeg
def test_a_failing_subtitle_pass_renders_again_without_subtitles(
    tmp_path: Path, caplog: pytest.LogCaptureFixture, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setattr(render_video, "SUBTITLES_ENABLED", True)
    processes = FailingComposition(fails=",ass=")

    job, outcome, records = render(tmp_path, caplog, 9.288, words_file(PRICE_WORDS), processes)

    assert [",ass=" in graph for graph in processes.compositions] == [True, False]
    assert outcome.data["subtitles"] is False
    assert abs(outcome.data["durationSeconds"] - 10.0) <= 0.1
    skipped = skip_lines(records)
    assert [record.getMessage() for record in skipped] == [
        "subtitles skipped: subtitle render failed"
    ]
    assert skipped[0].levelno == logging.WARNING
    assert getattr(skipped[0], "runId", None) == str(job.runId)
    assert completion(records)["subtitlesSkipped"] == "subtitle render failed"
    text = logged_text(records)
    assert "Giá" not in text
    assert "24.999.000đ" not in text
    assert not any(path.suffix == ".ass" for path in tmp_path.iterdir())


@needs_ffmpeg
@pytest.mark.parametrize(
    ("words", "compositions"),
    [(None, 1), (words_file(PRICE_WORDS), 2)],
    ids=["without-subtitles", "after-the-retry"],
)
def test_a_failing_composition_without_subtitles_still_fails(
    tmp_path: Path,
    caplog: pytest.LogCaptureFixture,
    monkeypatch: pytest.MonkeyPatch,
    words: bytes | None,
    compositions: int,
) -> None:
    monkeypatch.setattr(render_video, "SUBTITLES_ENABLED", True)
    processes = FailingComposition(fails="concat=")

    with pytest.raises(PermanentError, match="could not be composed") as failed:
        render(tmp_path, caplog, 9.288, words, processes)

    assert failed.value.code == "contract_violation"
    assert len(processes.compositions) == compositions
    assert not (tmp_path / "video.mp4").exists()


@pytest.mark.parametrize(
    ("environ", "enabled"),
    [
        ({}, True),
        ({"PRODUCT_VIDEO_SUBTITLES_ENABLED": "true"}, True),
        ({"PRODUCT_VIDEO_SUBTITLES_ENABLED": "false"}, False),
        ({"PRODUCT_VIDEO_SUBTITLES_ENABLED": "FALSE"}, False),
        ({"PRODUCT_VIDEO_SUBTITLES_ENABLED": " False "}, False),
        ({"PRODUCT_VIDEO_SUBTITLES_ENABLED": "0"}, True),
        ({"PRODUCT_VIDEO_SUBTITLES_ENABLED": "no"}, True),
        ({"PRODUCT_VIDEO_SUBTITLES_ENABLED": ""}, True),
    ],
)
def test_only_false_switches_subtitles_off(environ: dict[str, str], enabled: bool) -> None:
    assert render_video._subtitles_enabled(environ) is enabled
