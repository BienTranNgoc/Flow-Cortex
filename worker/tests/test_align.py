"""`align` places each script line inside one voice file that holds every line in order.

The split of the real five-line voice file by the real model is in tests/engines/test_engines.py.
"""

from __future__ import annotations

import shutil
from pathlib import Path

import pytest
from conftest import SPEECH_FIXTURES, FakeRecogniser

from flowcortex_worker.errors import PermanentError
from flowcortex_worker.handlers import align
from flowcortex_worker.handlers.align import Span, Word

LINES = ["Kem này đậm vị thật đấy", "Đủ rồi đấy các cậu", "Không chịu đâu"]


def words(*heard: tuple[float, float, str]) -> list[Word]:
    return [Word(start, end, text) for start, end, text in heard]


def test_words_heard_out_of_order_and_misheard_still_land_on_their_line() -> None:
    heard = words(
        (0.0, 0.3, "này"), (0.3, 0.6, "kêm"), (0.6, 0.9, "vị"), (0.9, 1.2, "đậm"),
        (1.2, 1.6, "thật"), (1.6, 2.0, "đấy"),
        (3.0, 3.2, "rồi"), (3.2, 3.4, "đủ"), (3.4, 3.8, "đấy"), (3.8, 4.4, "cậu"),
        (4.4, 4.8, "các"),
        (6.0, 6.4, "không"), (6.4, 6.9, "chịu"), (6.9, 7.3, "đỏ"),
    )  # fmt: skip

    assert align.match(heard, LINES) == [Span(0, 2000), Span(3000, 4800), Span(6000, 7300)]


def test_a_line_no_recognised_word_maps_onto_has_no_span() -> None:
    heard = words(
        (0.0, 1.0, "kem này đậm vị"), (1.0, 2.0, "thật đấy"), (6.0, 7.3, "không chịu đâu")
    )

    spans = align.match(heard, LINES)

    assert spans[1] is None
    assert spans[0] == Span(0, 2000)
    assert spans[2] == Span(6000, 7300)


def test_locate_names_the_missing_line_without_its_text(tmp_path: Path) -> None:
    voice = shutil.copy(SPEECH_FIXTURES / "batch-Kore.wav", tmp_path / "voice.wav")
    recogniser = FakeRecogniser(
        {"words": [{"start": 0.0, "end": 2.0, "word": "kem này đậm vị thật đấy"},
                   {"start": 6.0, "end": 7.3, "word": "không chịu đâu"}]}
    )  # fmt: skip

    with pytest.raises(PermanentError) as failed:
        align.locate(Path(voice), LINES, recogniser)

    assert failed.value.code == "voice_alignment_failed"
    assert "[2]" in failed.value.message
    assert "Đủ" not in failed.value.message
    [decode] = recogniser.ran_ffmpeg()
    assert decode[decode.index("-ar") + 1] == "16000"
    assert not (tmp_path / "voice.f32").exists()


def test_a_recogniser_crash_is_a_compose_failure(tmp_path: Path) -> None:
    voice = shutil.copy(SPEECH_FIXTURES / "batch-Kore.wav", tmp_path / "voice.wav")

    with pytest.raises(PermanentError) as failed:
        align.locate(Path(voice), LINES, FakeRecogniser(recogniser_fails=True))

    assert failed.value.code == "compose_failed"
