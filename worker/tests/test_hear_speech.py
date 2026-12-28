"""`hear_speech` turns one Vietnamese or English sound into timed words.

The runs of the real model are in tests/engines/test_engines.py.
"""

from __future__ import annotations

import subprocess
from pathlib import Path
from typing import Any

import pytest
from conftest import FakeRecogniser, job_body

from flowcortex_worker import speech
from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError, TransientError
from flowcortex_worker.handlers import hear_speech

SECRET = "bí-mật"


def job(**params: Any) -> MediaJob:
    return MediaJob.model_validate(job_body(capability="hear_speech", params=params))


def sound(directory: Path, seconds: float = 1.0) -> dict[str, Path]:
    path = directory / "line.wav"
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-f", "lavfi",
         "-i", f"sine=frequency=440:duration={seconds}",
         "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", str(path)],
        check=True,
    )  # fmt: skip
    return {"audio": path}


def heard(*words: tuple[Any, Any, Any]) -> dict[str, Any]:
    return {"words": [{"start": a, "end": b, "word": w} for a, b, w in words]}


@pytest.mark.parametrize("language", ["vi", "en"])
def test_each_heard_word_has_its_start_and_end_in_ms_and_no_file_is_written(
    tmp_path: Path, language: str
) -> None:
    recogniser = FakeRecogniser(heard((0.12, 0.4, " Xin"), (0.4, 0.8504, " chào."), (0.9, 1, " ")))

    outcome = hear_speech.handle(job(language=language), sound(tmp_path), recogniser)

    assert outcome.data == {
        "words": [
            {"word": "Xin", "startMs": 120, "endMs": 400},
            {"word": "chào.", "startMs": 400, "endMs": 850},
        ]
    }
    assert outcome.files == []
    [command] = recogniser.ran_speech()
    assert command[command.index("--language") + 1] == language


def test_nothing_heard_is_a_success(tmp_path: Path) -> None:
    outcome = hear_speech.handle(job(language="vi"), sound(tmp_path), FakeRecogniser(heard()))

    assert outcome.data == {"words": []}


def test_the_recogniser_filters_silence_and_is_never_given_the_written_words(
    tmp_path: Path,
) -> None:
    recogniser = FakeRecogniser(heard())
    params = {"language": "vi", "prompt": SECRET, "text": SECRET, "initial_prompt": SECRET}

    hear_speech.handle(job(**params), sound(tmp_path), recogniser)

    [command] = recogniser.ran_speech()
    assert "--vad" in command
    assert "--prompt" not in command
    assert not [part for part in command if SECRET in part]


def test_the_other_callers_run_the_recogniser_as_before(tmp_path: Path) -> None:
    samples, output = tmp_path / "in.f32", tmp_path / "out.json"

    words = speech.words_command(samples, output, language="vi")
    segments = speech.segments_command(samples, output, language="zh", prompt="p")
    recogniser = FakeRecogniser()
    speech.decode(sound(tmp_path)["audio"], samples, recogniser)

    assert words[3:] == [
        "words", "--language", "vi", "--work-dir", str(tmp_path), str(samples), str(output),
    ]  # fmt: skip
    assert "--vad" not in segments
    [decode] = recogniser.ran_ffmpeg()
    assert "-t" not in decode


@pytest.mark.parametrize("params", [{}, {"language": "zh"}, {"language": None}, {"language": []}])
def test_every_other_language_is_refused(tmp_path: Path, params: dict[str, Any]) -> None:
    recogniser = FakeRecogniser(heard())

    with pytest.raises(PermanentError) as failed:
        hear_speech.handle(job(**params), {"audio": tmp_path / "never-read"}, recogniser)

    assert failed.value.code == "contract_violation"
    assert recogniser.commands == []


@pytest.mark.parametrize("keys", [[], ["media"], ["audio", "media"]])
def test_it_takes_exactly_one_audio(tmp_path: Path, keys: list[str]) -> None:
    with pytest.raises(PermanentError) as failed:
        hear_speech.handle(
            job(language="vi"), {key: tmp_path / key for key in keys}, FakeRecogniser(heard())
        )

    assert failed.value.code == "contract_violation"


def test_a_recogniser_crash_is_retried(tmp_path: Path) -> None:
    with pytest.raises(TransientError):
        hear_speech.handle(
            job(language="vi"), sound(tmp_path), FakeRecogniser(recogniser_fails=True)
        )


def test_a_sound_that_cannot_be_decoded_is_permanent(tmp_path: Path) -> None:
    broken = tmp_path / "line.wav"
    broken.write_bytes(b"no sound at all")
    recogniser = FakeRecogniser(heard())

    with pytest.raises(PermanentError) as failed:
        hear_speech.handle(job(language="vi"), {"audio": broken}, recogniser)

    assert failed.value.code == "input_rejected"
    assert recogniser.ran_speech() == []
    assert not (tmp_path / "speech.f32").exists()


def test_a_sound_longer_than_a_line_is_refused_before_the_model_runs(tmp_path: Path) -> None:
    recogniser = FakeRecogniser(heard())

    with pytest.raises(PermanentError) as failed:
        hear_speech.handle(
            job(language="vi"), sound(tmp_path, hear_speech.MAX_SECONDS + 30), recogniser
        )

    assert failed.value.code == "duration_exceeded"
    assert recogniser.ran_speech() == []
    # A sound of hours is not decoded to its end only to be refused.
    [decode] = recogniser.ran_ffmpeg()
    assert decode[decode.index("-t") + 1] == str(hear_speech.MAX_SECONDS + 1)


def test_a_sound_of_exactly_the_limit_is_heard(tmp_path: Path) -> None:
    inputs = sound(tmp_path, hear_speech.MAX_SECONDS)

    outcome = hear_speech.handle(job(language="vi"), inputs, FakeRecogniser(heard()))

    assert outcome.data == {"words": []}


@pytest.mark.parametrize(
    "result",
    [
        heard((SECRET, 1.0, "a")),
        heard((float("nan"), 1.0, SECRET)),
        heard((0.0, float("inf"), SECRET)),
        {"words": [{"word": SECRET}]},
        {"words": [SECRET]},
        {SECRET: []},
    ],
)
def test_an_unreadable_result_is_retried_and_its_message_holds_no_heard_word(
    tmp_path: Path, result: dict[str, Any]
) -> None:
    with pytest.raises(TransientError) as failed:
        hear_speech.handle(job(language="vi"), sound(tmp_path), FakeRecogniser(result))

    assert SECRET not in str(failed.value)
    assert failed.value.__suppress_context__


def test_a_heard_word_reaches_no_log_line(
    tmp_path: Path, caplog: pytest.LogCaptureFixture, capfd: pytest.CaptureFixture[str]
) -> None:
    caplog.set_level("DEBUG")

    hear_speech.handle(job(language="vi"), sound(tmp_path), FakeRecogniser(heard((0, 0.5, SECRET))))

    printed = capfd.readouterr()
    assert SECRET not in caplog.text + printed.out + printed.err
