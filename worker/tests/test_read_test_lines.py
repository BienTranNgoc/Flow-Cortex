"""The pure parts of eval/read_test_lines.py and the test lines themselves; the engine reads them
only in .github/workflows/hear-speech-eval.yml."""

from __future__ import annotations

import importlib.util
import io
import json
import sys
import unicodedata
import wave
from array import array
from pathlib import Path
from types import ModuleType
from typing import Any

import pytest

from flowcortex_worker.errors import TransientError
from flowcortex_worker.provider.adapter import SpeechArtifact, SpeechIdentity, SpeechRequest

EVAL = Path(__file__).resolve().parents[1] / "eval"


def load() -> ModuleType:
    spec = importlib.util.spec_from_file_location("read_test_lines", EVAL / "read_test_lines.py")
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    # A dataclass looks its own module up while the class is made.
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


reader = load()
LINE = {"text": "Đi thôi.", "language": "vi", "voice": "Trúc Ly"}


def wav(*samples: int) -> bytes:
    out = io.BytesIO()
    with wave.open(out, "wb") as sound:
        sound.setnchannels(1)
        sound.setsampwidth(2)
        sound.setframerate(24_000)
        sound.writeframes(array("h", samples).tobytes())
    return out.getvalue()


class FakeAdapter:
    """Answers `sounds` in order; an unknown voice becomes the default one, as in the real one."""

    def __init__(self, *sounds: bytes | Exception) -> None:
        self.sounds = list(sounds)
        self.requests: list[SpeechRequest] = []

    def speech_identity_for(self, request: SpeechRequest, abort: Any) -> SpeechIdentity:
        voice = "Hải Đăng" if request.voice == "Hải Đăng" else "Trúc Ly"
        return SpeechIdentity("vieneu", voice, "+0%", 24_000)

    def generate_speech(self, request: SpeechRequest, abort: Any) -> SpeechArtifact:
        self.requests.append(request)
        sound = self.sounds.pop(0)
        if isinstance(sound, Exception):
            raise sound
        return SpeechArtifact(sound, 1000, "vieneu", request.voice or "", "+0%")


def test_the_test_lines_are_lines_of_a_film() -> None:
    entries = json.loads((EVAL / "hear_speech_lines.json").read_text(encoding="utf-8"))

    wanted = reader.readings(entries)

    languages = [entry["language"] for entry in entries]
    assert (languages.count("vi"), languages.count("en")) == (60, 20)
    assert [entry["times"] for entry in entries if "times" in entry] == [3] * 10
    assert len(wanted) == 100
    # The two voices of a film (flowcortex.film.voices) read all the English lines.
    assert {e["voice"] for e in entries if e["language"] == "en"} == {"Trúc Ly", "Hải Đăng"}
    for entry in entries:
        assert unicodedata.is_normalized("NFC", entry["text"])
        # A film cuts stage directions in brackets; the engine would act them.
        assert not set("[]") & set(entry["text"])


def test_a_line_is_read_as_often_as_asked_with_one_file_for_each_reading() -> None:
    wanted = reader.readings([LINE, LINE | {"text": "Vâng.", "times": 2}])

    assert [(reading.file, reading.text) for reading in wanted] == [
        ("001-1.wav", "Đi thôi."),
        ("002-1.wav", "Vâng."),
        ("002-2.wav", "Vâng."),
    ]


@pytest.mark.parametrize(
    "entries",
    [
        [],
        {},
        [LINE, LINE],
        [LINE | {"text": ""}],
        [LINE | {"text": " Đi thôi."}],
        [LINE | {"text": "a" * 241}],
        [LINE | {"language": "zh"}],
        [LINE | {"voice": ""}],
        [LINE | {"times": 0}],
        [LINE | {"times": True}],
    ],
)
def test_a_list_that_cannot_be_measured_is_refused(entries: Any) -> None:
    with pytest.raises(ValueError):
        reader.readings(entries)


@pytest.mark.parametrize(
    ("samples", "silent"),
    [((), True), ((0, 0, 0), True), ((5, -300), True), ((0, -32768), False), ((900,), False)],
)
def test_a_sound_without_a_voice_is_silent(samples: tuple[int, ...], silent: bool) -> None:
    assert reader.is_silent(wav(*samples)) is silent


def test_the_sounds_are_written_with_one_list_for_each_language(tmp_path: Path) -> None:
    adapter = FakeAdapter(wav(9000), wav(9000))
    english = {"text": "Run!", "language": "en", "voice": "Hải Đăng"}

    assert reader.read(adapter, reader.readings([LINE, english]), tmp_path) == []

    assert [(request.script, request.voice) for request in adapter.requests] == [
        ("Đi thôi.", "Trúc Ly"),
        ("Run!", "Hải Đăng"),
    ]
    listed = json.loads((tmp_path / "lines-en.json").read_text(encoding="utf-8"))
    assert listed == [{"file": "002-1.wav", **english}]
    assert (tmp_path / "lines-vi.json").is_file()
    assert (tmp_path / "001-1.wav").read_bytes() == wav(9000)


def test_an_unknown_voice_ends_the_run_before_anything_is_read(tmp_path: Path) -> None:
    adapter = FakeAdapter()

    failed = reader.read(adapter, reader.readings([LINE | {"voice": "Kore"}]), tmp_path)

    assert failed == ["the speech service has no voice 'Kore'"]
    assert adapter.requests == []


@pytest.mark.parametrize("bad", [wav(0, 0), TransientError("VieNeu TTS failed with HTTP 500")])
def test_a_line_without_a_sound_is_named_and_leaves_no_list(
    bad: bytes | Exception, tmp_path: Path
) -> None:
    adapter = FakeAdapter(bad, wav(9000))

    failed = reader.read(adapter, reader.readings([LINE, LINE | {"text": "Vâng."}]), tmp_path)

    assert len(failed) == 1 and failed[0].startswith("001-1.wav: ")
    assert [path.name for path in tmp_path.iterdir()] == ["002-1.wav"]
