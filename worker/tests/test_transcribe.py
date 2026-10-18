"""`transcribe` turns the clip's Chinese speech into ordered, timed segments."""

from __future__ import annotations

import difflib
import json
import re
import subprocess
from pathlib import Path
from typing import Any

import pytest
from conftest import FIXTURES, FakeModels, job_body

from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError, TransientError
from flowcortex_worker.handlers import transcribe
from flowcortex_worker.handlers.transcribe import Segment
from flowcortex_worker.runtime import ProcessRunner

SPEECH_FIXTURE = FIXTURES / "zh-two-lines.wav"
SPEECH_SIDECAR = FIXTURES / "zh-two-lines.json"


def job() -> MediaJob:
    return MediaJob.model_validate(
        job_body(capability="transcribe", params={"language": "zh"})
    )


def make_inputs(
    directory: Path, seconds: float, source: str = "sine=frequency=440"
) -> dict[str, Path]:
    """The upload (`media`) and the step-2 16 kHz mono speech track (`audio`)."""
    media, audio = directory / "media", directory / "audio"
    media.mkdir()
    audio.mkdir()
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", f"{source}:duration={seconds}",
         "-c:a", "aac", "-f", "mp4", str(media / "input")],
        check=True,
    )  # fmt: skip
    return {"media": media / "input", "audio": extract(media / "input", audio / "input")}


def extract(source: Path, target: Path) -> Path:
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-i", str(source), "-ac", "1", "-ar", "16000",
         "-c:a", "pcm_s16le", "-f", "wav", str(target)],
        check=True,
    )  # fmt: skip
    return target


def recognised(
    *segments: tuple[float, float, str], speech: tuple[tuple[float, float], ...] = ((0, 60),)
) -> dict[str, Any]:
    return {
        "segments": [{"start": a, "end": b, "text": t} for a, b, t in segments],
        "speech": [{"start": a, "end": b} for a, b in speech],
    }


def test_a_very_short_segment_joins_its_nearer_neighbour(tmp_path: Path) -> None:
    models = FakeModels(recognised((1.0, 3.0, "这雪糕"), (3.1, 3.3, "好"), (6.0, 8.0, "够了")))

    outcome = transcribe.handle(job(), make_inputs(tmp_path, 12), models)

    assert outcome.data == {
        "segments": [
            {"index": 1, "startMs": 1000, "endMs": 3300, "zh": "这雪糕好"},
            {"index": 2, "startMs": 6000, "endMs": 8000, "zh": "够了"},
        ]
    }
    [command] = models.ran("python")
    assert command[command.index("--language") + 1] == "zh"
    assert command[command.index("--prompt") + 1] == transcribe.PROMPT
    [decode] = [argv for argv in models.ran("ffmpeg") if "f32le" in argv]
    assert decode[decode.index("-ar") + 1] == "16000"


def test_a_short_segment_with_no_neighbour_is_dropped() -> None:
    assert transcribe.merge_short([Segment(1000, 1300, "好")]) == []
    assert transcribe.merge_short([Segment(1000, 1300, "好"), Segment(1400, 1600, "的")]) == [
        Segment(1000, 1600, "好的")
    ]


def test_no_segment_ends_past_the_clip(tmp_path: Path) -> None:
    models = FakeModels(recognised((0.5, 1.4, "第一句"), (1.2, 2.6, "第二句")))

    outcome = transcribe.handle(job(), make_inputs(tmp_path, 2), models)

    segments = outcome.data["segments"]
    assert [(s["startMs"], s["endMs"]) for s in segments] == [(500, 1400), (1400, 2000)]


def test_a_segment_inside_the_one_before_keeps_its_text() -> None:
    covered = [Segment(1000, 4000, "第一句"), Segment(2000, 3000, "还有")]

    assert transcribe.timeline(covered, 12000) == [Segment(1000, 4000, "第一句还有")]


def test_segment_bounds_move_onto_detected_speech(tmp_path: Path) -> None:
    models = FakeModels(
        recognised(
            (0.14, 3.52, "第一句"), (4.8, 7.4, "第二句"), speech=((0.44, 3.62), (4.92, 7.68))
        )
    )

    outcome = transcribe.handle(job(), make_inputs(tmp_path, 12), models)

    assert [(s["startMs"], s["endMs"]) for s in outcome.data["segments"]] == [
        (440, 3520), (4920, 7400)
    ]  # fmt: skip


@pytest.mark.parametrize(
    "result",
    [recognised(), recognised((5.8, 7.2, "词曲"), speech=())],
    ids=["nothing recognised", "text written over music"],
)
def test_music_only_is_no_speech_detected(tmp_path: Path, result: dict[str, Any]) -> None:
    with pytest.raises(PermanentError) as failed:
        transcribe.handle(job(), make_inputs(tmp_path, 12), FakeModels(result))

    assert failed.value.code == "no_speech_detected"


def test_a_recogniser_crash_is_retried(tmp_path: Path) -> None:
    with pytest.raises(TransientError):
        transcribe.handle(job(), make_inputs(tmp_path, 2), FakeModels(recogniser_fails=True))


@pytest.mark.parametrize(
    ("params", "drop"), [({"language": "en"}, None), ({"language": "zh"}, "audio")]
)
def test_a_wrong_language_or_a_missing_input_is_a_contract_violation(
    tmp_path: Path, params: dict[str, Any], drop: str | None
) -> None:
    inputs = make_inputs(tmp_path, 1)
    if drop:
        del inputs[drop]
    media_job = MediaJob.model_validate(job_body(capability="transcribe", params=params))

    with pytest.raises(PermanentError) as failed:
        transcribe.handle(media_job, inputs, FakeModels())

    assert failed.value.code == "contract_violation"


@pytest.mark.models
def test_music_only_is_no_speech_detected_by_the_real_model(tmp_path: Path) -> None:
    # Three pulsing notes of a C major chord: tonal, rhythmic, and no voice.
    music = (
        "aevalsrc=exprs='0.2*sin(2*PI*262*t)*(1+sin(2*PI*2*t))+0.2*sin(2*PI*330*t)"
        "+0.2*sin(2*PI*392*t)*(1+sin(2*PI*3*t))'"
    )
    inputs = make_inputs(tmp_path, 12, music)

    with pytest.raises(PermanentError) as failed:
        transcribe.handle(job(), inputs, ProcessRunner())

    assert failed.value.code == "no_speech_detected"


@pytest.mark.models
@pytest.mark.skipif(
    not SPEECH_FIXTURE.exists(), reason="the Chinese speech fixture has not been generated yet"
)
def test_two_spoken_lines_become_two_simplified_segments(tmp_path: Path) -> None:
    sidecar = json.loads(SPEECH_SIDECAR.read_text(encoding="utf-8"))
    (tmp_path / "audio").mkdir()
    inputs = {"media": SPEECH_FIXTURE, "audio": extract(SPEECH_FIXTURE, tmp_path / "audio" / "a")}

    segments = transcribe.handle(job(), inputs, ProcessRunner()).data["segments"]

    assert len(segments) == 2
    for segment, line in zip(segments, sidecar["lines"], strict=True):
        assert abs(segment["startMs"] - line["startMs"]) <= 300
        assert abs(segment["endMs"] - line["endMs"]) <= 300
        heard, said = (re.sub(r"[^\w]", "", text) for text in (segment["zh"], line["zh"]))
        assert difflib.SequenceMatcher(None, heard, said).ratio() >= 0.6
    # The traditional forms of the script's 这 个 尝 们 经.
    assert not set("這個嘗們經") & set("".join(s["zh"] for s in segments))
    assert segments[-1]["endMs"] <= sidecar["durationMs"]
