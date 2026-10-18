"""`separate_audio` stores the clip's music without the voice as `accompaniment.wav`."""

from __future__ import annotations

import subprocess
from pathlib import Path

import pytest
from conftest import FakeModels, job_body

from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError
from flowcortex_worker.handlers import separate_audio
from flowcortex_worker.runtime import ProcessRunner


def job() -> MediaJob:
    return MediaJob.model_validate(job_body(capability="separate_audio"))


def make_clip(directory: Path, seconds: float) -> Path:
    """A clip with a voice-like tone over a pulsing chord."""
    (directory / "media").mkdir()
    path = directory / "media" / "input"
    audio = (
        "aevalsrc=exprs='0.2*sin(2*PI*262*t)*(1+sin(2*PI*2*t))+0.2*sin(2*PI*392*t)"
        f"+0.3*sin(2*PI*180*t)*sin(2*PI*5*t)':s=44100:d={seconds}"
    )
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y",
         "-f", "lavfi", "-i", f"testsrc=duration={seconds}:size=64x64:rate=25",
         "-f", "lavfi", "-i", audio,
         "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest",
         "-f", "mp4", str(path)],
        check=True,
    )  # fmt: skip
    return path


def duration_seconds(path: Path) -> float:
    out = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0",
         str(path)],
        check=True, capture_output=True,
    ).stdout  # fmt: skip
    return float(out)


def stem_longer_than(source: Path, stems: Path) -> None:
    """What the model leaves: an instrumental stem a little longer than its input."""
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-i", str(source), "-af", "apad=pad_dur=0.4",
         str(stems / "source_(Instrumental)_UVR-MDX-NET-Inst_HQ_3.wav")],
        check=True,
    )  # fmt: skip


def test_the_accompaniment_lasts_exactly_as_long_as_the_clip(tmp_path: Path) -> None:
    clip = make_clip(tmp_path, 3)
    models = FakeModels(separate=stem_longer_than)

    outcome = separate_audio.handle(job(), {"media": clip}, models)

    [output] = outcome.files
    assert (output.name, output.mime) == ("accompaniment.wav", "audio/wav")
    assert isinstance(output.body, Path)
    assert abs(duration_seconds(output.body) - duration_seconds(clip)) <= 0.05
    [command] = models.ran("audio-separator")
    assert command[command.index("--model_filename") + 1] == "UVR-MDX-NET-Inst_HQ_3.onnx"
    assert command[command.index("--single_stem") + 1] == "Instrumental"


def test_a_failed_separation_is_separation_failed(tmp_path: Path) -> None:
    clip = make_clip(tmp_path, 1)

    with pytest.raises(PermanentError) as failed:
        separate_audio.handle(job(), {"media": clip}, FakeModels())

    assert failed.value.code == "separation_failed"
    assert not (clip.parent / "accompaniment.wav").exists()


def test_a_job_without_the_media_input_is_a_contract_violation() -> None:
    with pytest.raises(PermanentError) as failed:
        separate_audio.handle(job(), {}, FakeModels())

    assert failed.value.code == "contract_violation"


@pytest.mark.models
def test_the_real_model_produces_the_accompaniment_of_a_12_second_clip(tmp_path: Path) -> None:
    clip = make_clip(tmp_path, 12)

    outcome = separate_audio.handle(job(), {"media": clip}, ProcessRunner())

    assert isinstance(outcome.files[0].body, Path)
    assert abs(duration_seconds(outcome.files[0].body) - 12) <= 0.05
