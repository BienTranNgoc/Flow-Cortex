"""The ASS script of a card: a few words in the middle of the frame, in one dark box."""

from __future__ import annotations

import unicodedata
from pathlib import Path

from .ass import clean_word
from .fonts import FONT_LIBRARY_DIR
from .line_breaks import FontMetrics, GlyphTable, break_lines, font_metrics, load_glyph_advances
from .style import ass_color

FONT = "Be Vietnam Pro"
FONT_KEY = f"{FONT}:700"
# The directory of the image, else the fonts of the repository.
FONT_ROOTS = (FONT_LIBRARY_DIR, Path(__file__).resolve().parents[3] / "fonts")
MAX_LINES = 3
# The box, its padding included, against the width of the frame.
MAX_WIDTH = 0.8
BOX_COLOUR = "#061016"
BOX_TRANSPARENCY = 15
# The ASS font size against the shorter side of the frame.
SIZE_WIDE = 0.071
SIZE_UPRIGHT = 0.085
# Longer than any film: the words stay from the first frame of a card to its last.
START, END = "0:00:00.00", "9:59:59.99"

_KEYCAP = 0x20E3
_FIRST_PICTOGRAPH = 0x2190


def font_root() -> Path:
    return next((root for root in FONT_ROOTS if root.is_dir()), FONT_ROOTS[0])


def font_dir() -> Path:
    return font_root() / "be-vietnam-pro"


def clean_text(text: str) -> str:
    """`text` as one line without emoji and invisible characters, which the font does not draw.
    `CardText.java` cleans a text the same way before it is stored: change both together."""
    kept = "".join(char for char in clean_word(text) if not _dropped(char))
    return " ".join(kept.split())


def _dropped(char: str) -> bool:
    code, category = ord(char), unicodedata.category(char)
    return (
        category.startswith("C")
        or (category in ("So", "Sk") and code >= _FIRST_PICTOGRAPH)
        or 0xFE00 <= code <= 0xFE0F
        or code == _KEYCAP
    )


def card_lines(
    text: str, table: GlyphTable, width: int, height: int
) -> tuple[list[str], int, float]:
    """The lines of a cleaned text, the font size and the width of the longest line, all in pixels.
    A text too long for three lines is set smaller; raises `ValueError` when none fits."""
    metrics = font_metrics(table, FONT_KEY)
    share = SIZE_WIDE if width >= height else SIZE_UPRIGHT
    largest = round(min(width, height) * share)
    for size in range(largest, largest // 5, -1):
        room = width * MAX_WIDTH - 2 * _padding(size)[0]
        lines: list[str] = []
        position = 0
        for start, end in break_lines(text, metrics, size, room):
            lines.append(text[position:start])
            position = end
        lines.append(text[position:])
        longest = max(_width(line, metrics, size) for line in lines)
        if len(lines) <= MAX_LINES and longest <= room:
            return lines, size, longest
    raise ValueError(f"the text of a card does not fit in {MAX_LINES} lines")


def _padding(size: int) -> tuple[int, int]:
    return round(size * 0.6), round(size * 0.35)


def _width(line: str, metrics: FontMetrics, size: int) -> float:
    advances = metrics["advances"]
    widest = max(advances.values())
    units = sum(advances.get(str(ord(char)), widest) for char in line)
    return units * size / (metrics["winAscent"] + metrics["winDescent"])


def build_card(text: str, width: int, height: int) -> str:
    """The script for a frame of `width` x `height`. Raises `ValueError` for a text that is empty,
    does not fit or has a letter the font is known to lack; `audit_libass` finds the others."""
    cleaned = clean_text(text)
    if not cleaned:
        raise ValueError("the text of a card has no letters")
    table = load_glyph_advances(font_root() / "glyph-advances.json")
    advances = font_metrics(table, FONT_KEY)["advances"]
    known = set(table.get("codepoints", []))
    missing = sorted(
        {char for char in cleaned if ord(char) in known and str(ord(char)) not in advances}
    )
    if missing:
        raise ValueError(
            f"font '{FONT}' lacks " + " ".join(f"U+{ord(char):04X}" for char in missing)
        )
    lines, size, longest = card_lines(cleaned, table, width, height)
    across, along = _padding(size)
    box_width, box_height = round(longest) + 2 * across, len(lines) * size + 2 * along
    colour = ass_color(BOX_COLOUR, BOX_TRANSPARENCY)
    # One drawn box for all lines: the box of an ASS style is drawn per line and is darker where
    # two of them overlap.
    box = (
        f"{{\\p1\\1c&H{colour[4:]}&\\1a&H{colour[2:4]}&}}"
        f"m 0 0 l {box_width} 0 {box_width} {box_height} 0 {box_height}"
    )
    return (
        f"[Script Info]\nScriptType: v4.00+\nPlayResX: {width}\nPlayResY: {height}\n"
        # No line is broken by the renderer.
        "WrapStyle: 2\n\n"
        "[V4+ Styles]\nFormat: Name,Fontname,Fontsize,PrimaryColour,SecondaryColour,"
        "OutlineColour,BackColour,Bold,BorderStyle,Outline,Shadow,Alignment,MarginV\n"
        f"Style: Card,{FONT},{size},&H00FFFFFF,&H00FFFFFF,&H00000000,&H00000000,-1,1,0,0,5,0\n\n"
        "[Events]\nFormat: Layer,Start,End,Style,Text\n"
        f"Dialogue: 0,{START},{END},Card,{box}\n"
        f"Dialogue: 1,{START},{END},Card," + "\\N".join(lines) + "\n"
    )
