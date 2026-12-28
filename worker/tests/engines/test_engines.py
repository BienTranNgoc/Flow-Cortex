"""The engine children against their real models; runs inside the audio image only."""

from __future__ import annotations

import difflib
import json
import os
import re
import shutil
import subprocess
import sys
import unicodedata
import uuid
from pathlib import Path
from typing import Any

import pytest

pytest.importorskip("torch")

import numpy as np
import soundfile

from flowcortex_worker.audio.beat_grid import shape_result
from flowcortex_worker.audio.speaker_turns import turns
from flowcortex_worker.audio.windows import window_plan
from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError
from flowcortex_worker.handlers import align, compose_sales_dub, hear_speech, transcribe
from flowcortex_worker.runtime import ProcessRunner

pytestmark = pytest.mark.engines

WORKER_ROOT = Path(__file__).resolve().parents[2]
FIXTURES = Path(__file__).resolve().parent / "fixtures"
GAP_SECONDS = 0.6
DIALOGUE = [
    ("kal", "Good morning everyone and welcome to the weekly meeting about our new product launch"),
    ("slt", "Thank you very much I am happy to be here and I have some numbers to share with you"),
    (
        "kal",
        "Great please go ahead and tell us how the first week of sales went in the north region",
    ),
    ("slt", "The north region sold three thousand units which is much better than we expected"),
    ("kal", "That is wonderful news and I think we should increase the budget for advertising"),
    ("slt", "I agree with you and I will prepare a detailed plan for the marketing team by friday"),
]


def run_engine(module: str, work: Path, *args: str) -> None:
    subprocess.run(
        [
            sys.executable,
            *("-m", f"flowcortex_worker.engines.{module}"),
            *args,
            *("--work-dir", str(work)),
        ],
        check=True,
        capture_output=True,
        text=True,
        timeout=900,
    )


def flite_line(voice: str, text: str, target: Path) -> Any:
    subprocess.run(
        [
            *("ffmpeg", "-nostdin", "-y", "-f", "lavfi", "-i", f"flite=text={text}:voice={voice}"),
            *("-ac", "1", "-ar", "16000", str(target)),
        ],
        check=True,
        capture_output=True,
    )
    samples, _ = soundfile.read(str(target), dtype="float32")
    return samples


def dialogue_wav(folder: Path) -> tuple[Path, list[tuple[int, int]]]:
    rate = 16000
    gap = np.zeros(int(GAP_SECONDS * rate), dtype="float32")
    pieces: list[Any] = []
    truth: list[tuple[int, int]] = []
    cursor = 0
    for index, (voice, text) in enumerate(DIALOGUE):
        line = flite_line(voice, text, folder / f"line{index}.wav")
        truth.append((round(cursor * 1000 / rate), round((cursor + len(line)) * 1000 / rate)))
        pieces += [line, gap]
        cursor += len(line) + len(gap)
    target = folder / "dialogue.wav"
    soundfile.write(str(target), np.concatenate(pieces), rate)
    return target, truth


def diarize(wav: Path, output: Path) -> list[dict[str, int]]:
    run_engine("speakers", wav.parent, "--input", str(wav), "--output", str(output))
    raw = json.loads(output.read_text(encoding="utf-8"))
    return turns((float(a), float(b), int(label)) for a, b, label in raw)


def test_separation_writes_both_stems_over_two_windows(tmp_path: Path) -> None:
    rate, seconds = 44100, 70
    clock = np.arange(rate * seconds) / rate
    tones = np.stack(
        [np.sin(2 * np.pi * 220 * clock), np.sin(2 * np.pi * 880 * clock)], axis=1
    ).astype("float32")
    source = tmp_path / "tones.wav"
    soundfile.write(str(source), 0.3 * tones, rate)
    assert len(window_plan(rate * seconds, rate)) == 2

    run_engine("separate", tmp_path, "--input", str(source), "--output-dir", str(tmp_path))

    vocals = soundfile.info(str(tmp_path / "vocals.wav"))
    background = soundfile.info(str(tmp_path / "no_vocals.wav"))
    assert vocals.frames == background.frames == rate * seconds


def test_two_voices_taking_turns_are_two_speakers(tmp_path: Path) -> None:
    wav, truth = dialogue_wav(tmp_path)

    found = diarize(wav, tmp_path / "turns.json")

    assert {turn["label"] for turn in found} == {1, 2}
    assert [turn["label"] for turn in found] == [1, 2, 1, 2, 1, 2]
    for turn, (start, end) in zip(found, truth, strict=True):
        assert start <= (turn["fromMs"] + turn["toMs"]) / 2 <= end


def test_the_same_clip_twice_gives_identical_turns(tmp_path: Path) -> None:
    wav, _ = dialogue_wav(tmp_path)

    first = diarize(wav, tmp_path / "first.json")
    second = diarize(wav, tmp_path / "second.json")

    assert first == second


def drum_loop(rate: int, seconds: int, bpm: int) -> Any:
    """A 4/4 loop: kick on beats 1 and 3, snare on 2 and 4, hats every eighth, bass on the bar."""
    rng = np.random.default_rng(7)
    out = np.zeros(rate * seconds, dtype="float64")
    beat = 60.0 / bpm

    def sound_time(length: float) -> Any:
        return np.arange(int(length * rate)) / rate

    def put(at: float, sound: Any) -> None:
        start = int(at * rate)
        chunk = sound[: len(out) - start]
        out[start : start + len(chunk)] += chunk

    tk = sound_time(0.3)
    kick = np.sin(2 * np.pi * (50 * tk + 70 * (1 - np.exp(-tk * 30)) / 30)) * np.exp(-tk * 14)
    ts = sound_time(0.15)
    snare = (
        rng.standard_normal(len(ts)) * np.exp(-ts * 30) * 0.6
        + np.sin(2 * np.pi * 190 * ts) * np.exp(-ts * 25) * 0.4
    )
    th = sound_time(0.04)
    hat = np.diff(rng.standard_normal(len(th) + 1)) * np.exp(-th * 90) * 0.3
    tb = sound_time(beat * 3.8)
    bass = (np.sin(2 * np.pi * 55 * tb) + 0.5 * np.sin(2 * np.pi * 110 * tb)) * np.exp(-tb * 1.2)
    for n in range(int(seconds / beat)):
        at, position = n * beat, n % 4
        if position in (0, 2):
            put(at, kick)
        if position in (1, 3):
            put(at, snare)
        if position == 0:
            put(at, bass * 0.8)
        put(at, hat)
        put(at + beat / 2, hat)
    return (out / max(float(np.max(np.abs(out))), 1e-9) * 0.9).astype("float32")


def test_a_120_bpm_click_track_is_read_as_120(tmp_path: Path) -> None:
    rate, seconds = 22050, 30
    source = tmp_path / "click.wav"
    soundfile.write(str(source), drum_loop(rate, seconds, 120), rate)
    result = tmp_path / "beats.json"

    run_engine("beats", tmp_path, "--input", str(source), "--output", str(result))

    raw = json.loads(result.read_text(encoding="utf-8"))
    shaped = shape_result(
        raw["beats"], raw["downbeats"], raw["rms"], raw["frameMs"], seconds * 1000
    )
    assert abs(float(str(shaped["bpm"])) - 120.0) <= 1


def sales_job(capability: str, **params: Any) -> MediaJob:
    run_id = str(uuid.uuid4())
    return MediaJob.model_validate(
        {
            "schemaVersion": "1",
            "jobId": str(uuid.uuid4()),
            "runId": run_id,
            "correlationId": run_id,
            "stepOrder": 1,
            "capability": capability,
            "inputs": [{"key": "media", "bucket": "uploads", "objectKey": "u/1"}],
            "params": params,
            "outputPrefix": f"runs/{run_id}/steps/1/",
            "attempt": 1,
            "maxRuntimeSeconds": 300,
            "maxInputBytes": 1_000_000,
            "issuedAt": "2026-01-01T00:00:00Z",
        }
    )


def speech_track(source: str, target: Path, *before: str) -> Path:
    """`source` as the 16 kHz mono track extract_audio writes."""
    subprocess.run(
        [
            *("ffmpeg", "-nostdin", "-y", *before, "-i", source),
            *("-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", "-f", "wav", str(target)),
        ],
        check=True,
        capture_output=True,
    )
    return target


def test_two_spoken_lines_become_two_simplified_segments(tmp_path: Path) -> None:
    clip = FIXTURES / "zh-two-lines.wav"
    sidecar = json.loads((FIXTURES / "zh-two-lines.json").read_text(encoding="utf-8"))
    inputs = {"media": clip, "audio": speech_track(str(clip), tmp_path / "audio.wav")}

    outcome = transcribe.handle(sales_job("transcribe", language="zh"), inputs, ProcessRunner())

    segments = outcome.data["segments"]
    assert len(segments) == 2
    for segment, line in zip(segments, sidecar["lines"], strict=True):
        assert abs(segment["startMs"] - line["startMs"]) <= 300
        assert abs(segment["endMs"] - line["endMs"]) <= 300
        heard, said = (re.sub(r"[^\w]", "", text) for text in (segment["zh"], line["zh"]))
        assert difflib.SequenceMatcher(None, heard, said).ratio() >= 0.6
    # The traditional forms of the script's 这 个 尝 们 经.
    assert not set("這個嘗們經") & set("".join(s["zh"] for s in segments))
    assert segments[-1]["endMs"] <= sidecar["durationMs"]


def test_music_only_is_no_speech_detected(tmp_path: Path) -> None:
    # Three pulsing notes of a C major chord: tonal, rhythmic, and no voice.
    music = (
        "aevalsrc=exprs='0.2*sin(2*PI*262*t)*(1+sin(2*PI*2*t))+0.2*sin(2*PI*330*t)"
        "+0.2*sin(2*PI*392*t)*(1+sin(2*PI*3*t))':duration=12"
    )
    track = speech_track(music, tmp_path / "audio.wav", "-f", "lavfi")

    with pytest.raises(PermanentError) as failed:
        transcribe.handle(
            sales_job("transcribe"), {"media": track, "audio": track}, ProcessRunner()
        )

    assert failed.value.code == "no_speech_detected"


def test_the_five_line_voice_file_is_split_where_the_lines_are_spoken(tmp_path: Path) -> None:
    # Measured with the same model and parameters on another host.
    expected = [(0.00, 4.20), (8.42, 11.08), (12.22, 15.28), (16.30, 18.34), (20.98, 23.78)]
    voice = Path(shutil.copy(FIXTURES / "batch-Kore.wav", tmp_path / "voice.wav"))
    lines = json.loads((FIXTURES / "batch-Kore.lines.json").read_text(encoding="utf-8"))

    spans = align.locate(voice, lines, ProcessRunner())

    assert len(spans) == 5
    # The model puts a line's end somewhere in the pause after it, not always at the same place.
    next_starts = [start for start, _ in expected[1:]] + [24.20]
    for span, (start, end), next_start in zip(spans, expected, next_starts, strict=True):
        assert abs(span.start_ms - start * 1000) <= 300
        assert end * 1000 - 300 <= span.end_ms <= next_start * 1000


def plain_letters(text: str) -> str:
    letters = unicodedata.normalize("NFD", text.lower()).replace("đ", "d")
    return re.sub(r"[^a-z0-9]", "", letters)


def test_the_five_vietnamese_lines_are_heard_with_their_times(tmp_path: Path) -> None:
    voice = Path(shutil.copy(FIXTURES / "batch-Kore.wav", tmp_path / "voice.wav"))
    lines = json.loads((FIXTURES / "batch-Kore.lines.json").read_text(encoding="utf-8"))
    length_ms = soundfile.info(str(voice)).duration * 1000

    outcome = hear_speech.handle(
        sales_job("hear_speech", language="vi"), {"audio": voice}, ProcessRunner()
    )

    words = outcome.data["words"]
    # A small model mixes up tones and a syllable here and there, so accents are left out and the
    # bound is the one the Chinese lines above keep.
    said, heard = plain_letters(" ".join(lines)), plain_letters(" ".join(w["word"] for w in words))
    assert difflib.SequenceMatcher(None, heard, said, autojunk=False).ratio() >= 0.6
    starts = [w["startMs"] for w in words]
    assert starts == sorted(starts)
    assert all(0 <= w["startMs"] <= w["endMs"] <= length_ms + 100 for w in words)
    # The voice-activity filter keeps up to 0.4 s around speech, so a first word may start early;
    # one second is less than the shortest pause between two of the lines.
    spans = align.match(
        [align.Word(w["startMs"] / 1000, w["endMs"] / 1000, w["word"]) for w in words], lines
    )
    for span, start in zip(spans, (0, 8420, 12220, 16300, 20980), strict=True):
        assert span is not None
        assert abs(span.start_ms - start) <= 1000


def test_an_english_line_is_heard(tmp_path: Path) -> None:
    voice, text = DIALOGUE[1]
    flite_line(voice, text, tmp_path / "line.wav")

    outcome = hear_speech.handle(
        sales_job("hear_speech", language="en"), {"audio": tmp_path / "line.wav"}, ProcessRunner()
    )

    heard = plain_letters(" ".join(w["word"] for w in outcome.data["words"]))
    assert difflib.SequenceMatcher(None, heard, plain_letters(text)).ratio() >= 0.6


def test_silence_is_heard_as_no_words(tmp_path: Path) -> None:
    silence = speech_track("anullsrc=r=16000:cl=mono:d=3", tmp_path / "line.wav", "-f", "lavfi")

    outcome = hear_speech.handle(
        sales_job("hear_speech", language="vi"), {"audio": silence}, ProcessRunner()
    )

    assert outcome.data == {"words": []}


def test_the_hearing_evaluation_measures_the_five_lines(
    capsys: pytest.CaptureFixture[str],
) -> None:
    done = subprocess.run(
        [
            *(sys.executable, "eval/hear_speech_eval.py", str(FIXTURES)),
            *("--lines", str(FIXTURES / "batch-Kore.eval.json")),
        ],
        cwd=WORKER_ROOT,
        capture_output=True,
        encoding="utf-8",
        env=os.environ | {"PYTHONIOENCODING": "utf-8"},
        timeout=600,
    )

    # The numbers belong in the log of the run; how good they are is not judged here.
    with capsys.disabled():
        print(f"\n{done.stdout}{done.stderr}")
    assert done.returncode == 0
    assert "sum: lines=5 " in done.stdout


def test_the_image_burns_the_label_and_the_vietnamese_subtitles(tmp_path: Path) -> None:
    for key in ("media", "music", "voice", "manifest"):
        (tmp_path / key).mkdir()
    inputs = {key: tmp_path / key / "input" for key in ("media", "music", "voice", "manifest")}
    shutil.copy(FIXTURES / "batch-Kore.wav", inputs["voice"])
    lines = json.loads((FIXTURES / "batch-Kore.lines.json").read_text(encoding="utf-8"))
    inputs["manifest"].write_text(
        json.dumps(
            {
                "segments": [
                    {"index": i + 1, "startMs": i * 5000, "endMs": i * 5000 + 4500, "vi": line}
                    for i, line in enumerate(lines)
                ]
            }
        ),
        encoding="utf-8",
    )
    subprocess.run(
        [
            *("ffmpeg", "-nostdin", "-y", "-f", "lavfi", "-i"),
            *("testsrc=duration=25:size=360x640:rate=10", "-pix_fmt", "yuv420p"),
            *("-f", "mp4", str(inputs["media"])),
        ],
        check=True,
        capture_output=True,
    )
    subprocess.run(
        [
            *("ffmpeg", "-nostdin", "-y", "-f", "lavfi", "-i", "sine=duration=25"),
            *("-ac", "2", "-c:a", "aac", "-f", "mp4", str(inputs["music"])),
        ],
        check=True,
        capture_output=True,
    )

    outcome = compose_sales_dub.handle(sales_job("compose_sales_dub"), inputs, ProcessRunner())

    assert outcome.data["voicedLines"] == 5
    assert [file.name for file in outcome.files] == ["dubbed.mp4"]


def test_the_beat_evaluation_script_prints_its_help() -> None:
    done = subprocess.run(
        [sys.executable, "eval/beats_eval.py", "--help"],
        cwd=WORKER_ROOT,
        capture_output=True,
        text=True,
        timeout=120,
    )

    assert done.returncode == 0
