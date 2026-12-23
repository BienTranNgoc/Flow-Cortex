"""Finds where each script line is spoken inside one voice file holding every line in order.

The voice file comes from a single text-to-speech request, so its pauses are no reliable line
breaks. Instead the speech is recognised word by word with timestamps, the recognised letters
are matched onto the script's letters with `difflib`, and each line's span runs from its first
word's start to its last word's end. A line no recognised word maps onto cannot be placed.
"""

from __future__ import annotations

import difflib
import re
import unicodedata
from collections import Counter
from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path

from .. import speech
from ..errors import PermanentError
from ..runtime import ProcessRunner

LANGUAGE = "vi"


@dataclass(frozen=True)
class Word:
    start: float
    end: float
    text: str


@dataclass(frozen=True)
class Span:
    start_ms: int
    end_ms: int

    @property
    def duration_ms(self) -> int:
        return self.end_ms - self.start_ms


def letters(text: str) -> str:
    return re.sub(r"[^\w]", "", unicodedata.normalize("NFC", text.lower()))


def match(words: Sequence[Word], lines: Sequence[str]) -> list[Span | None]:
    """Each line's span in the voice file, or `None` for a line no recognised word maps onto.

    A word is given the line most of its matched letters belong to, so words heard out of the
    script's order still land on their own line; a word with no matched letter joins the line
    of the word before it.
    """
    heard_words = [(w, letters(w.text)) for w in words]
    heard_words = [(w, text) for w, text in heard_words if text]
    script = "".join(letters(line) for line in lines)
    line_of_char = [i for i, line in enumerate(lines) for _ in letters(line)]
    heard = "".join(text for _, text in heard_words)

    heard_to_script: dict[int, int] = {}
    matcher = difflib.SequenceMatcher(None, heard, script, autojunk=False)
    for a, b, size in matcher.get_matching_blocks():
        for k in range(size):
            heard_to_script[a + k] = b + k

    line_of_word: list[int] = []
    position = 0
    for _, text in heard_words:
        hits = [
            line_of_char[heard_to_script[p]]
            for p in range(position, position + len(text))
            if p in heard_to_script
        ]
        if hits:
            counts = Counter(hits)
            line_of_word.append(max(sorted(counts), key=counts.__getitem__))
        else:
            line_of_word.append(line_of_word[-1] if line_of_word else 0)
        position += len(text)

    spans: list[Span | None] = []
    for i in range(len(lines)):
        placed = [w for (w, _), line in zip(heard_words, line_of_word, strict=True) if line == i]
        spans.append(
            Span(round(placed[0].start * 1000), round(placed[-1].end * 1000)) if placed else None
        )
    return spans


def locate(voice: Path, lines: Sequence[str], processes: ProcessRunner) -> list[Span]:
    """Recognises `voice` and places every line in it.

    Raises `voice_alignment_failed` when a line cannot be placed, and `compose_failed` when the
    voice cannot be decoded or recognised at all.
    """
    samples = voice.parent / "voice.f32"
    output = voice.parent / "voice-words.json"
    try:
        if not speech.decode(voice, samples, processes):
            raise PermanentError("compose_failed", "the voice file could not be decoded")
        result = speech.run(
            speech.words_command(samples, output, language=LANGUAGE), output, processes
        )
    finally:
        samples.unlink(missing_ok=True)
    if result is None:
        raise PermanentError("compose_failed", "the voice file could not be recognised")
    try:
        words = [
            Word(float(w["start"]), float(w["end"]), str(w["word"])) for w in result["words"]
        ]
    except (KeyError, TypeError, ValueError):
        raise PermanentError(
            "compose_failed", "the recogniser returned an unreadable word list"
        ) from None
    spans = match(words, lines)
    missing = [i + 1 for i, span in enumerate(spans) if span is None]
    if missing:
        raise PermanentError(
            "voice_alignment_failed",
            f"{len(missing)} of {len(lines)} voiced lines could not be found in the voice file "
            f"(line positions {missing})",
        )
    return [span for span in spans if span is not None]
