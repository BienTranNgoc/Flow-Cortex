"""The comparison and the sums of eval/hear_speech_eval.py; its run on real sounds is in
tests/engines/test_engines.py."""

from __future__ import annotations

import importlib.util
import json
import sys
import unicodedata
from pathlib import Path
from types import ModuleType
from typing import Any

import pytest

SCRIPT = Path(__file__).resolve().parents[1] / "eval" / "hear_speech_eval.py"


def load() -> ModuleType:
    spec = importlib.util.spec_from_file_location("hear_speech_eval", SCRIPT)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    # A dataclass looks its own module up while the class is made.
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


evaluation = load()


@pytest.mark.parametrize(
    ("language", "written", "heard"),
    [
        ("vi", "Hoà bình cho mọi người nhé", "hòa bình cho mọi người nhé."),
        ("vi", "Đi thôi các bạn ơi", unicodedata.normalize("NFD", "đi thôi các bạn ơi")),
        ("vi", "Giảm 20% cho khách mới", "giảm hai mươi phần trăm cho khách mới"),
        ("vi", "Bây giờ là 3 giờ 15 rồi", "bây giờ là ba giờ mười lăm rồi"),
        ("vi", "Cái này 5.000 đồng thôi", "cái này năm nghìn đồng thôi"),
        ("vi", "Nặng 2,5 cân đấy nhé", "nặng hai phẩy năm cân đấy nhé"),
        ("vi", "Tôi có hai triệu rưỡi thôi", "tôi có 2.500.000 thôi"),
        ("vi", "Ba mươi hai bạn đi học", "32 bạn đi học"),
        ("vi", "Guga đi đâu thế cậu", "gu ga đi đâu thế cậu"),
        ("en", "I'm twenty-three years old today", "I am 23 years old today"),
        ("en", "She came in 1st this morning", "she came in first this morning"),
    ],
)
def test_the_same_words_in_another_spelling_are_good(
    language: str, written: str, heard: str
) -> None:
    result = evaluation.compare(written, heard, language)

    assert (result.verdict, result.added, result.left_out) == ("GOOD", 0, 0)


@pytest.mark.parametrize(
    ("written", "heard", "verdict", "added", "left_out"),
    [
        ("Hôm nay trời đẹp quá", "Bà nói hôm nay trời đẹp quá", "BAD", 2, 0),
        ("Hôm nay trời đẹp quá các cậu", "hôm nay trời đẹp quá", "BAD", 0, 2),
        ("Hôm nay trời đẹp quá", "hôm nay trời đẹp", "GOOD", 0, 1),
        ("Hôm nay trời đẹp quá", "", "UNKNOWN", 0, 5),
        ("Hôm nay trời đẹp quá", "xin cảm ơn mọi người", "UNKNOWN", 0, 0),
        ("Không!", "không", "GOOD", 0, 0),
        # Number words are everyday words too: "no", "dad".
        ("Không, ba không đi.", "Ba đi", "BAD", 0, 2),
        ("Không, ba không đi lúc 3 giờ.", "Ba đi lúc ba giờ", "BAD", 0, 2),
        ("Đi thôi", "đi", "UNKNOWN", 0, 1),
        ("...", "xin chào", "UNKNOWN", 2, 0),
    ],
)
def test_verdicts(written: str, heard: str, verdict: str, added: int, left_out: int) -> None:
    result = evaluation.compare(written, heard, "vi")

    assert (result.verdict, result.added, result.left_out) == (verdict, added, left_out)


def test_a_changed_text_has_two_words_more_or_less_than_the_line() -> None:
    line = "một hai ba bốn năm sáu"

    changed = evaluation.changed_texts(line, "vi")

    assert {len(text.split()) for text in changed} == {4, 8}
    assert len(changed) == 5 + 7
    assert evaluation.changed_texts("chỉ có năm từ thôi", "vi") == []


def test_the_caption_offset_is_measured_against_equal_shares_of_the_sound() -> None:
    heard = [
        {"word": "Xin", "startMs": 0, "endMs": 200},
        {"word": "chào", "startMs": 700, "endMs": 900},
        {"word": "bạn.", "startMs": 1000, "endMs": 1200},
    ]

    # Equal shares of 1500 ms start at 0, 500 and 1000.
    assert evaluation.caption_offsets("Xin chào bạn!", heard, 1500, "vi") == [0, 200, 0]
    # Signs on their own take no share, wherever they stand.
    assert evaluation.caption_offsets("- Xin chào ... bạn !", heard, 1500, "vi") == [0, 200, 0]


def test_changed_texts_are_counted_only_for_a_line_that_was_heard_well(
    capsys: pytest.CaptureFixture[str],
) -> None:
    text = "Hôm nay trời đẹp quá các cậu"

    def heard(said: str) -> Any:
        words = [{"word": word, "startMs": 0, "endMs": 1} for word in said.split()]
        return evaluation.Heard(
            evaluation.Line(Path("a.wav"), text, "vi", 0, None), words, 1000, 1.0, 1.0
        )

    evaluation.report([heard(text), heard("xin cảm ơn mọi người")])

    first, second, *_, total = [
        line for line in capsys.readouterr().out.splitlines() if "changed_not_noticed" in line
    ]
    assert "GOOD" in first and "changed_not_noticed=0/14" in first
    assert "UNKNOWN" in second and "changed_not_noticed=0/0" in second
    assert "right_called_wrong=0 not_checked=1 changed_not_noticed=0/14" in total


def test_a_cut_outside_its_sound_or_a_file_outside_the_folder_is_refused(tmp_path: Path) -> None:
    def lines(**entry: Any) -> Path:
        path = tmp_path / "lines.json"
        path.write_text(json.dumps([{"file": "a.wav", "text": "x"} | entry]), encoding="utf-8")
        return path

    assert evaluation.read_lines(tmp_path, lines(), "vi")[0].language == "vi"
    with pytest.raises(ValueError, match="outside"):
        evaluation.read_lines(tmp_path, lines(file="../b.wav"), "vi")
    with pytest.raises(ValueError, match="toMs"):
        evaluation.read_lines(tmp_path, lines(fromMs=500, toMs=500), "vi")
