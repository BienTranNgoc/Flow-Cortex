"""The script of a card: what is left of its text, how it is broken and the box around it."""

from __future__ import annotations

import json
import re

import pytest

from flowcortex_worker.captions import card
from flowcortex_worker.captions.line_breaks import load_glyph_advances

FRAMES = [(1280, 720), (720, 1280)]
EVERY_MARK = "Nửa đêm, nước sông dữ dội dâng ngập khắp xã Hạ Ỷ, lũ về xiết"


def words(script: str) -> str:
    """The text of the last event, as the renderer gets it."""
    return script.rstrip("\n").splitlines()[-1].split(",", 4)[4]


def box(script: str) -> tuple[int, int]:
    found = re.search(r"m 0 0 l (\d+) 0 \d+ (\d+) 0 \d+$", script, re.MULTILINE)
    assert found is not None
    return int(found.group(1)), int(found.group(2))


# The server cleans a text in the same way before it is stored: the table of `CardTextTest.java`.
# Change both together.
CLEANED = [
    ("  Sáng\nhôm\tsau  ", "Sáng hôm sau"),
    ("Sáng\u2028hôm\u00a0sau", "Sáng hôm sau"),
    ("Sáng\u001fhôm\u0085sau", "Sáng hôm sau"),
    ("{\\an8}Sáng \\N sau}", "an8Sáng N sau"),
    ("Sáng 🌅 hôm sau 👨\u200d👩\u200d👧 ❤\ufe0f 👍🏽 1\ufe0f\u20e3", "Sáng hôm sau 1"),
    ("Sa\u0301ng", "Sáng"),
    ("Sá\u0007ng\u00ad h\u200bôm\ufeff", "Sáng hôm"),
    ("Trời 38°", "Trời 38°"),
]


@pytest.mark.parametrize(("text", "left"), CLEANED)
def test_a_text_is_one_line_of_words_without_commands_or_emoji(text: str, left: str) -> None:
    script = card.build_card(text, 1280, 720)

    assert words(script) == left
    assert script.count("Dialogue:") == 2


@pytest.mark.parametrize(("width", "height"), FRAMES)
def test_sixty_letters_stand_in_a_box_of_three_lines_and_four_fifths_of_the_frame(
    width: int, height: int
) -> None:
    assert len(EVERY_MARK) == 60

    script = card.build_card(EVERY_MARK, width, height)

    lines = words(script).split("\\N")
    assert 2 <= len(lines) <= 3
    assert " ".join(lines) == EVERY_MARK
    box_width, box_height = box(script)
    assert box_width <= width * 0.8
    assert box_height < height / 3


@pytest.mark.parametrize("text", ["M" * 60, "WWW " * 15])
@pytest.mark.parametrize(("width", "height"), FRAMES)
def test_sixty_of_the_widest_letters_are_set_smaller_instead_of_leaving_the_box(
    text: str, width: int, height: int
) -> None:
    script = card.build_card(text, width, height)

    assert len(words(script).split("\\N")) <= 3
    assert box(script)[0] <= width * 0.8


@pytest.mark.parametrize("text", ["", " \n ", "{}\\", "🌅"])
def test_a_text_without_a_letter_is_refused(text: str) -> None:
    with pytest.raises(ValueError, match="no letters"):
        card.build_card(text, 1280, 720)


def test_a_text_that_no_size_fits_is_refused() -> None:
    with pytest.raises(ValueError, match="does not fit"):
        card.build_card("dài " * 1000, 1280, 720)


def test_a_character_the_font_is_known_to_lack_is_refused_by_name() -> None:
    with pytest.raises(ValueError, match=r"U\+2016"):
        card.build_card("Sông \u2016", 1280, 720)


def test_the_font_of_a_card_has_a_measured_bold_face() -> None:
    table = load_glyph_advances(card.font_root() / "glyph-advances.json")

    assert card.FONT_KEY in table["fonts"]
    assert set(json.dumps(EVERY_MARK, ensure_ascii=False)[1:-1]) <= {
        chr(int(code)) for code in table["fonts"][card.FONT_KEY]["advances"]
    }
