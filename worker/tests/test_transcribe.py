"""`transcribe` turns the clip's Chinese speech into ordered, timed segments.

The runs of the real model are in tests/engines/test_engines.py.
"""

from __future__ import annotations

import subprocess
from pathlib import Path
from typing import Any

import pytest
from conftest import FakeRecogniser, job_body

from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError, TransientError
from flowcortex_worker.handlers import transcribe
from flowcortex_worker.handlers.transcribe import Segment


def job() -> MediaJob:
    return MediaJob.model_validate(job_body(capability="transcribe", params={"language": "zh"}))


def make_inputs(directory: Path, seconds: float) -> dict[str, Path]:
    """The upload (`media`) and the 16 kHz mono speech track of extract_audio (`audio`)."""
    media, audio = directory / "media", directory / "audio"
    media.mkdir()
    audio.mkdir()
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-f", "lavfi",
         "-i", f"sine=frequency=440:duration={seconds}",
         "-c:a", "aac", "-f", "mp4", str(media / "input")],
        check=True,
    )  # fmt: skip
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-i", str(media / "input"), "-ac", "1", "-ar", "16000",
         "-c:a", "pcm_s16le", "-f", "wav", str(audio / "input")],
        check=True,
    )  # fmt: skip
    return {"media": media / "input", "audio": audio / "input"}


def recognised(
    *segments: tuple[float, float, str], speech: tuple[tuple[float, float], ...] = ((0, 60),)
) -> dict[str, Any]:
    return {
        "segments": [{"start": a, "end": b, "text": t} for a, b, t in segments],
        "speech": [{"start": a, "end": b} for a, b in speech],
    }


def test_a_very_short_segment_joins_its_nearer_neighbour(tmp_path: Path) -> None:
    recogniser = FakeRecogniser(
        recognised((1.0, 3.0, "这雪糕"), (3.1, 3.3, "好"), (6.0, 8.0, "够了"))
    )

    outcome = transcribe.handle(job(), make_inputs(tmp_path, 12), recogniser)

    assert outcome.data == {
        "segments": [
            {"index": 1, "startMs": 1000, "endMs": 3300, "zh": "这雪糕好"},
            {"index": 2, "startMs": 6000, "endMs": 8000, "zh": "够了"},
        ]
    }
    assert outcome.files == []
    [command] = recogniser.ran_speech()
    assert command[command.index("--language") + 1] == "zh"
    assert command[command.index("--prompt") + 1] == transcribe.PROMPT
    [decode] = [argv for argv in recogniser.ran_ffmpeg() if "f32le" in argv]
    assert decode[decode.index("-ar") + 1] == "16000"


def test_a_short_segment_with_no_neighbour_is_dropped() -> None:
    assert transcribe.merge_short([Segment(1000, 1300, "好")]) == []
    assert transcribe.merge_short([Segment(1000, 1300, "好"), Segment(1400, 1600, "的")]) == [
        Segment(1000, 1600, "好的")
    ]


def test_no_segment_ends_past_the_clip(tmp_path: Path) -> None:
    recogniser = FakeRecogniser(recognised((0.5, 1.4, "第一句"), (1.2, 2.6, "第二句")))

    outcome = transcribe.handle(job(), make_inputs(tmp_path, 2), recogniser)

    segments = outcome.data["segments"]
    assert [(s["startMs"], s["endMs"]) for s in segments] == [(500, 1400), (1400, 2000)]


def test_a_segment_inside_the_one_before_keeps_its_text() -> None:
    covered = [Segment(1000, 4000, "第一句"), Segment(2000, 3000, "还有")]

    assert transcribe.timeline(covered, 12000) == [Segment(1000, 4000, "第一句还有")]


def test_segment_bounds_move_onto_detected_speech(tmp_path: Path) -> None:
    recogniser = FakeRecogniser(
        recognised(
            (0.14, 3.52, "第一句"), (4.8, 7.4, "第二句"), speech=((0.44, 3.62), (4.92, 7.68))
        )
    )

    outcome = transcribe.handle(job(), make_inputs(tmp_path, 12), recogniser)

    assert [(s["startMs"], s["endMs"]) for s in outcome.data["segments"]] == [
        (440, 3520),
        (4920, 7400),
    ]


@pytest.mark.parametrize(
    "result",
    [recognised(), recognised((5.8, 7.2, "词曲"), speech=())],
    ids=["nothing recognised", "text written over music"],
)
def test_music_only_is_no_speech_detected(tmp_path: Path, result: dict[str, Any]) -> None:
    with pytest.raises(PermanentError) as failed:
        transcribe.handle(job(), make_inputs(tmp_path, 12), FakeRecogniser(result))

    assert failed.value.code == "no_speech_detected"


def test_a_recogniser_crash_is_retried(tmp_path: Path) -> None:
    with pytest.raises(TransientError):
        transcribe.handle(job(), make_inputs(tmp_path, 2), FakeRecogniser(recogniser_fails=True))


@pytest.mark.parametrize(
    ("params", "drop"),
    [({"language": "en"}, None), ({"language": "zh"}, "audio"), ({"language": "zh"}, "media")],
)
def test_a_wrong_language_or_a_missing_input_is_a_contract_violation(
    tmp_path: Path, params: dict[str, Any], drop: str | None
) -> None:
    inputs = make_inputs(tmp_path, 1)
    if drop:
        del inputs[drop]
    media_job = MediaJob.model_validate(job_body(capability="transcribe", params=params))

    with pytest.raises(PermanentError) as failed:
        transcribe.handle(media_job, inputs, FakeRecogniser())

    assert failed.value.code == "contract_violation"
