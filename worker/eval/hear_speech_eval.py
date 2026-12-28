"""Offline measurement of `hear_speech` on local sounds with their written lines.

Run inside the audio image, where the recogniser and its model live. It downloads nothing and
makes no speech.

  FOLDER          the sounds.
  --lines FILE    JSON list, default FOLDER/lines.json; one entry for each sound:
                  {"file": "a.wav", "text": "the written line", "language": "vi",
                   "fromMs": 0, "toMs": 4200}
                  `language` is optional (--language); `fromMs` and `toMs` cut one line out of a
                  file that holds several. Entries with the same text are sounds of the same words.

Every sound is taken to be read right. Prints for each line and in sum: the verdict (BAD is a
right reading called wrong), how many texts changed by two words were not noticed (asked only of a
line that is GOOD unchanged: another one was heard too badly to say) or ended as UNKNOWN, seconds
and peak memory of the recogniser, and how far the captions' equal shares lie from the heard
times; then how much two sounds of the same words differ. It prints words of the given files only.

The comparison (`compare`) follows the backend's `LineCheck`: change both together.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import unicodedata
import wave
from collections import defaultdict
from collections.abc import Iterator, Sequence
from dataclasses import dataclass
from difflib import SequenceMatcher
from pathlib import Path
from typing import Any

from flowcortex_worker.handlers import hear_speech
from flowcortex_worker.runtime import ProcessRunner

NUMBER = "#"
# A stretch whose letters without accents agree this much is the same words in another spelling.
ALIKE = 0.6
MOST_DIFFERENCES = 1
SHORT_LINE_WORDS = 2
# A text is changed by two words only when more words than this are left to compare.
CHANGED_LINE_WORDS = 5

PERCENT = {"vi": " phần trăm ", "en": " percent "}
VI_NUMBERS = """
    không một mốt hai ba bốn tư năm lăm nhăm sáu bảy bẩy tám chín mười mươi trăm nghìn ngàn
    triệu tỷ tỉ
"""
EN_NUMBERS = """
    zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen
    sixteen seventeen eighteen nineteen twenty thirty forty fifty sixty seventy eighty ninety
    hundred thousand million billion first second third fourth fifth sixth seventh eighth ninth
    tenth eleventh twelfth twentieth thirtieth
"""
NUMBER_WORDS = {"vi": frozenset(VI_NUMBERS.split()), "en": frozenset(EN_NUMBERS.split())}
# Part of a number only between two number words.
JOINERS = {"vi": frozenset({"phẩy", "chấm", "linh", "lẻ"}), "en": frozenset({"and", "point"})}
# Part of a number also at its end ("hai triệu rưỡi", "1st").
ENDINGS = {"vi": frozenset({"rưỡi"}), "en": frozenset({"st", "nd", "rd", "th"})}
FOREIGN = {"vi": "xuyên góc", "en": "purple window"}


@dataclass(frozen=True)
class Mark:
    """One compared word, or a number, and the place in the text of the word it starts in."""

    text: str
    source: int


@dataclass(frozen=True)
class Comparison:
    verdict: str
    added: int
    left_out: int


@dataclass(frozen=True)
class Line:
    file: Path
    text: str
    language: str
    from_ms: int
    to_ms: int | None


@dataclass(frozen=True)
class Heard:
    line: Line
    words: list[dict[str, Any]]
    sound_ms: int
    seconds: float
    peak_mb: float

    @property
    def text(self) -> str:
        return " ".join(word["word"] for word in self.words)


def marks(words: Sequence[str], language: str) -> list[Mark]:
    pieces: list[Mark] = []
    for index, word in enumerate(words):
        text = unicodedata.normalize("NFC", word).lower().replace("%", PERCENT[language])
        text = re.sub(r"(?<=\w)['\u2019](?=\w)", "", text)
        pieces += [Mark(piece, index) for piece in re.findall(r"\d+|[^\W\d_]+", text)]
    return numbers(pieces, language)


def numbers(pieces: Sequence[Mark], language: str, every: bool = False) -> list[Mark]:
    """The pieces with each number as one mark: every number, or only one with a digit in it.

    Number words are everyday words too ("không", "ba", "năm"), so between two texts without digits
    they are compared as words.
    """

    def is_number(at: int) -> bool:
        return at < len(pieces) and (
            pieces[at].text == NUMBER
            or pieces[at].text.isdecimal()
            or pieces[at].text in NUMBER_WORDS[language]
        )

    found: list[Mark] = []
    at = 0
    while at < len(pieces):
        end = at
        while is_number(end) or (
            at < end < len(pieces)
            and (
                pieces[end].text in ENDINGS[language]
                or (pieces[end].text in JOINERS[language] and is_number(end + 1))
            )
        ):
            end += 1
        if end > at and (every or any(piece.text.isdecimal() for piece in pieces[at:end])):
            found.append(Mark(NUMBER, pieces[at].source))
        else:
            end = max(end, at + 1)
            found += pieces[at:end]
        at = end
    return found


def plain(stretch: Sequence[Mark]) -> str:
    """The letters of a stretch, joined, without accents."""
    letters = unicodedata.normalize("NFD", "".join(mark.text for mark in stretch))
    return "".join(c for c in letters if not unicodedata.combining(c)).replace("đ", "d")


def alike(said: Sequence[Mark], got: Sequence[Mark]) -> bool:
    return SequenceMatcher(None, plain(said), plain(got), autojunk=False).ratio() >= ALIKE


def aligned(
    written: Sequence[Mark], heard: Sequence[Mark]
) -> Iterator[tuple[str, Sequence[Mark], Sequence[Mark]]]:
    matcher = SequenceMatcher(
        None, [mark.text for mark in written], [mark.text for mark in heard], autojunk=False
    )
    for tag, a, b, c, d in matcher.get_opcodes():
        yield tag, written[a:b], heard[c:d]


def matched(
    written: Sequence[Mark], heard: Sequence[Mark], language: str
) -> tuple[list[Mark], list[Mark]]:
    """Both lists; a number one side holds in digits is one mark on the other side as well."""
    said: list[Mark] = []
    got: list[Mark] = []
    for tag, left, right in aligned(written, heard):
        digits = tag != "equal" and any(mark.text == NUMBER for mark in (*left, *right))
        said += numbers(left, language, True) if digits else left
        got += numbers(right, language, True) if digits else right
    return said, got


def compare_marks(written: Sequence[Mark], heard: Sequence[Mark]) -> Comparison:
    added = left_out = found = 0
    for tag, said, got in aligned(written, heard):
        if tag == "equal" or alike(said, got):
            found += len(said)
        else:
            added += max(len(got) - len(said), 0)
            left_out += max(len(said) - len(got), 0)
    differs = bool(added or left_out or found < len(written))
    if (
        not written
        or not heard
        or found * 2 < len(written)
        or (len(written) <= SHORT_LINE_WORDS and differs)
    ):
        verdict = "UNKNOWN"
    elif added + left_out > MOST_DIFFERENCES:
        verdict = "BAD"
    else:
        verdict = "GOOD"
    return Comparison(verdict, added, left_out)


def compare(written: str, heard: str, language: str) -> Comparison:
    said, got = marks(written.split(), language), marks(heard.split(), language)
    return compare_marks(*matched(said, got, language))


def changed_texts(text: str, language: str) -> list[str]:
    """`text` with two words taken out, and with two put in, at every place."""
    words = text.split()
    if len(words) <= CHANGED_LINE_WORDS:
        return []
    out = [words[:at] + words[at + 2 :] for at in range(len(words) - 1)]
    put_in = [[*words[:at], FOREIGN[language], *words[at:]] for at in range(len(words) + 1)]
    return [" ".join(changed) for changed in out + put_in]


def caption_offsets(
    text: str, heard: Sequence[dict[str, Any]], sound_ms: int, language: str
) -> list[int]:
    """ms between each written word's equal share of the sound and the same word heard."""
    captions: list[str] = []
    signs = ""
    for word in text.split():
        # A sign on its own stays with the word before it, at the start of a line with the one after
        # it, as in the backend's captions.
        if re.search(r"[^\W_]", word):
            captions.append(signs + word)
            signs = ""
        elif captions:
            captions[-1] += " " + word
        else:
            signs += word + " "
    if not captions:
        return []
    share = sound_ms / len(captions)
    offsets: dict[int, int] = {}
    said, got = matched(
        marks(captions, language), marks([word["word"] for word in heard], language), language
    )
    for tag, left, right in aligned(said, got):
        if tag == "equal":
            for a, b in zip(left, right, strict=True):
                gap = abs(heard[b.source]["startMs"] - a.source * share)
                offsets.setdefault(a.source, round(gap))
    return list(offsets.values())


def read_lines(folder: Path, path: Path, language: str) -> list[Line]:
    lines = []
    for number, entry in enumerate(json.loads(path.read_text(encoding="utf-8")), start=1):
        file = (folder / entry["file"]).resolve()
        if not file.is_relative_to(folder.resolve()):
            raise ValueError(f"line {number}: the file lies outside the folder")
        spoken = entry.get("language", language)
        if spoken not in hear_speech.LANGUAGES:
            raise ValueError(f"line {number}: language must be one of {hear_speech.LANGUAGES}")
        start, end = int(entry.get("fromMs", 0)), entry.get("toMs")
        if start < 0 or (end is not None and int(end) <= start):
            raise ValueError(f"line {number}: toMs must lie after fromMs")
        lines.append(Line(file, entry["text"], spoken, start, None if end is None else int(end)))
    return lines


class MeasuredRunner(ProcessRunner):
    """Runs each child and keeps the largest memory one of them held (Linux only)."""

    def __init__(self) -> None:
        super().__init__()
        self.peak_mb = 0.0

    def run(self, argv: list[str], cwd: Path | None = None) -> subprocess.CompletedProcess[bytes]:
        process = subprocess.Popen(
            argv, cwd=cwd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL
        )
        _, status, usage = os.wait4(process.pid, 0)
        process.returncode = os.waitstatus_to_exitcode(status)
        self.peak_mb = max(self.peak_mb, usage.ru_maxrss / 1024)
        return subprocess.CompletedProcess(argv, process.returncode, b"", b"")


def hear(line: Line) -> Heard:
    with tempfile.TemporaryDirectory() as tmp:
        sound = Path(tmp) / "line.wav"
        cut = ["-ss", str(line.from_ms / 1000)]
        if line.to_ms is not None:
            cut += ["-t", str((line.to_ms - line.from_ms) / 1000)]
        subprocess.run(
            ["ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
             "-i", str(line.file), *cut,
             "-vn", "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", str(sound)],
            check=True,
        )  # fmt: skip
        with wave.open(str(sound)) as opened:
            sound_ms = round(opened.getnframes() * 1000 / opened.getframerate())
        runner = MeasuredRunner()
        began = time.monotonic()
        words = hear_speech.hear(sound, line.language, runner)
        return Heard(line, words, sound_ms, time.monotonic() - began, runner.peak_mb)


def mean(values: Sequence[float]) -> float:
    return sum(values) / len(values) if values else 0.0


def report(results: Sequence[Heard]) -> None:
    verdicts: dict[str, int] = defaultdict(int)
    missed = unsure = changed = 0
    offsets: list[int] = []
    for number, heard in enumerate(results, start=1):
        line = heard.line
        result = compare(line.text, heard.text, line.language)
        verdicts[result.verdict] += 1
        texts = changed_texts(line.text, line.language) if result.verdict == "GOOD" else []
        judged = [compare(text, heard.text, line.language).verdict for text in texts]
        unnoticed, unknown = judged.count("GOOD"), judged.count("UNKNOWN")
        missed, unsure, changed = missed + unnoticed, unsure + unknown, changed + len(texts)
        off = caption_offsets(line.text, heard.words, heard.sound_ms, line.language)
        offsets += off
        print(
            f"{number} {line.file.name} {result.verdict} added={result.added}"
            f" left_out={result.left_out} changed_not_noticed={unnoticed}/{len(texts)}"
            f" changed_not_checked={unknown}/{len(texts)}"
            f" sound={heard.sound_ms / 1000:.1f}s took={heard.seconds:.1f}s"
            f" memory={heard.peak_mb:.0f}MB caption_off_mean={mean(off):.0f}ms"
            f" caption_off_max={max(off, default=0)}ms"
        )
        if result.verdict != "GOOD":
            print(f"  written: {line.text}\n  heard:   {heard.text}")
    print(
        f"sum: lines={len(results)} right_called_wrong={verdicts['BAD']}"
        f" not_checked={verdicts['UNKNOWN']} changed_not_noticed={missed}/{changed}"
        f" changed_not_checked={unsure}/{changed}"
        f" took_mean={mean([h.seconds for h in results]):.1f}s"
        f" took_max={max(h.seconds for h in results):.1f}s"
        f" memory_max={max(h.peak_mb for h in results):.0f}MB"
        f" caption_off_mean={mean(offsets):.0f}ms caption_off_max={max(offsets, default=0)}ms"
    )
    report_repeats(results)


def report_repeats(results: Sequence[Heard]) -> None:
    """How far each further sound of the same words lies from the first one."""
    same: dict[tuple[str, str], list[Heard]] = defaultdict(list)
    for heard in results:
        same[heard.line.language, heard.line.text].append(heard)
    for (language, _), sounds in same.items():
        for other in sounds[1:]:
            result = compare(sounds[0].text, other.text, language)
            print(
                f"same words: {sounds[0].line.file.name} / {other.line.file.name}"
                f" more={result.added} fewer={result.left_out}"
                f" identical={sounds[0].text == other.text}"
                f" length_difference={other.sound_ms - sounds[0].sound_ms}ms"
            )


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument("folder", type=Path)
    parser.add_argument("--lines", type=Path, help="default: lines.json in the folder")
    parser.add_argument("--language", choices=hear_speech.LANGUAGES, default="vi")
    args = parser.parse_args(argv)
    try:
        lines = read_lines(args.folder, args.lines or args.folder / "lines.json", args.language)
    except (KeyError, OSError, TypeError, ValueError) as refused:
        parser.error(f"the list of lines cannot be used: {refused}")
    if not lines:
        parser.error("the list holds no line")
    report([hear(line) for line in lines])
    return 0


if __name__ == "__main__":
    sys.exit(main())
