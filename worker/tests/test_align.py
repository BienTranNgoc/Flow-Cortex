"""`align` places each script line inside one voice file that holds every line in order."""

from __future__ import annotations

import json
import shutil
from pathlib import Path

import pytest
from conftest import FIXTURES, FakeModels

from flowcortex_worker.errors import PermanentError
from flowcortex_worker.handlers import align
from flowcortex_worker.handlers.align import Span, Word
from flowcortex_worker.runtime import ProcessRunner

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
    voice = shutil.copy(FIXTURES / "batch-Kore.wav", tmp_path / "voice.wav")
    recogniser = FakeModels(
        {"words": [{"start": 0.0, "end": 2.0, "word": "kem này đậm vị thật đấy"},
                   {"start": 6.0, "end": 7.3, "word": "không chịu đâu"}]}
    )  # fmt: skip

    with pytest.raises(PermanentError) as failed:
        align.locate(Path(voice), LINES, recogniser)

    assert failed.value.code == "voice_alignment_failed"
    assert "[2]" in failed.value.message
    assert "Đủ" not in failed.value.message
    [decode] = recogniser.ran("ffmpeg")
    assert decode[decode.index("-ar") + 1] == "16000"
    assert not (tmp_path / "voice.f32").exists()


def test_a_recogniser_crash_is_a_compose_failure(tmp_path: Path) -> None:
    voice = shutil.copy(FIXTURES / "batch-Kore.wav", tmp_path / "voice.wav")

    with pytest.raises(PermanentError) as failed:
        align.locate(Path(voice), LINES, FakeModels(recogniser_fails=True))

    assert failed.value.code == "compose_failed"


# Measured on the production host with the same model and parameters (spike "Alignment proof").
EXPECTED_SPANS_S = [(0.00, 4.20), (8.42, 11.08), (12.22, 15.28), (16.30, 18.34), (20.98, 23.78)]


@pytest.mark.models
def test_the_five_line_voice_file_is_split_where_the_lines_are_spoken(tmp_path: Path) -> None:
    voice = shutil.copy(FIXTURES / "batch-Kore.wav", tmp_path / "voice.wav")
    lines = json.loads((FIXTURES / "batch-Kore.lines.json").read_text(encoding="utf-8"))

    spans = align.locate(Path(voice), lines, ProcessRunner())

    assert len(spans) == 5
    for span, (start, end) in zip(spans, EXPECTED_SPANS_S, strict=True):
        assert abs(span.start_ms - start * 1000) <= 300
        assert abs(span.end_ms - end * 1000) <= 300
