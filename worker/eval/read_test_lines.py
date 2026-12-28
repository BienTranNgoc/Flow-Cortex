"""Lets the film's own speech engine read the test lines for `hear_speech_eval.py`.

Run inside a worker image, with VIENEU_TTS_BASE_URL naming a running speech service (`infra/tts`).
Each line goes through the worker's own adapter, so request, length rules and format are a film's.

The lines are those of hear_speech_lines.json beside this script, a JSON list of
{"text": "the line", "language": "vi", "voice": "Trúc Ly", "times": 3}; `times` is how often the
line is read (default 1).
FOLDER gets one WAV for each reading, and for each language lines-<language>.json, the list
hear_speech_eval.py takes.

The adapter answers an unknown voice with its default one; here that is an error, before anything
is read. A line without a sound, or with a silent one, is named and ends the run with status 1.
"""

from __future__ import annotations

import argparse
import io
import json
import sys
import wave
from array import array
from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path
from typing import Any
from uuid import UUID

from flowcortex_worker.errors import PermanentError, TransientError
from flowcortex_worker.handlers.hear_speech import LANGUAGES
from flowcortex_worker.provider.adapter import SpeechRequest
from flowcortex_worker.provider.vieneu_adapter import VieneuSpeechAdapter, config_from_env
from flowcortex_worker.runtime import ProcessRunner

# ScriptRules.MAX_LINE in the backend.
MAX_LINE = 240
MAX_TIMES = 5
LINES = Path(__file__).with_name("hear_speech_lines.json")
# A sound whose loudest sample stays under 1 % of full scale holds no voice.
SILENT_PEAK = 327


@dataclass(frozen=True)
class Reading:
    file: str
    text: str
    language: str
    voice: str


def readings(entries: Any) -> list[Reading]:
    """Every reading to make; raises ValueError for a line a film could not hold."""
    if not isinstance(entries, list) or not entries:
        raise ValueError("the list holds no line")
    found: list[Reading] = []
    seen: set[tuple[str, str]] = set()
    for number, entry in enumerate(entries, start=1):
        text, language, voice = entry["text"], entry["language"], entry["voice"]
        times = entry.get("times", 1)
        if text != text.strip() or not 1 <= len(text) <= MAX_LINE:
            raise ValueError(f"line {number}: the text must have 1 to {MAX_LINE} characters")
        if language not in LANGUAGES:
            raise ValueError(f"line {number}: language must be one of {LANGUAGES}")
        if not voice:
            raise ValueError(f"line {number}: a voice is needed")
        if type(times) is not int or not 1 <= times <= MAX_TIMES:
            raise ValueError(f"line {number}: times must be 1 to {MAX_TIMES}")
        # The measuring script takes equal texts for readings of the same line.
        if (language, text) in seen:
            raise ValueError(f"line {number}: the text is there already, use times")
        seen.add((language, text))
        found += [
            Reading(f"{number:03d}-{time}.wav", text, language, voice)
            for time in range(1, times + 1)
        ]
    return found


def is_silent(body: bytes) -> bool:
    """Whether a 16-bit WAV holds no voice."""
    with wave.open(io.BytesIO(body)) as sound:
        samples = array("h", sound.readframes(sound.getnframes()))
    if sys.byteorder == "big":
        samples.byteswap()
    return max(map(abs, samples), default=0) < SILENT_PEAK


def request(reading: Reading) -> SpeechRequest:
    return SpeechRequest(reading.text, UUID(int=0), voice=reading.voice)


def read(adapter: VieneuSpeechAdapter, wanted: Sequence[Reading], folder: Path) -> list[str]:
    """Writes the sounds and the lists; returns what went wrong, one text for each reading."""
    processes = ProcessRunner()
    unknown = {
        reading.voice
        for reading in wanted
        if adapter.speech_identity_for(request(reading), processes).voice != reading.voice
    }
    if unknown:
        return [f"the speech service has no voice {voice!r}" for voice in sorted(unknown)]
    failed = []
    for reading in wanted:
        try:
            speech = adapter.generate_speech(request(reading), processes)
        except (PermanentError, TransientError) as refused:
            failed.append(f"{reading.file}: {refused}")
            continue
        if is_silent(speech.body):
            failed.append(f"{reading.file}: the sound is silent")
            continue
        (folder / reading.file).write_bytes(speech.body)
        print(f"{reading.file} {reading.voice} {speech.duration_ms / 1000:.1f}s", flush=True)
    for language in LANGUAGES:
        lines = [vars(reading) for reading in wanted if reading.language == language]
        if lines and not failed:
            (folder / f"lines-{language}.json").write_text(
                json.dumps(lines, ensure_ascii=False, indent=2), encoding="utf-8"
            )
    return failed


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument("folder", type=Path)
    args = parser.parse_args(argv)
    try:
        wanted = readings(json.loads(LINES.read_text(encoding="utf-8")))
    except (AttributeError, KeyError, OSError, TypeError, ValueError) as refused:
        parser.error(f"the list of lines cannot be used: {refused}")
    failed = read(VieneuSpeechAdapter(config_from_env()), wanted, args.folder)
    for failure in failed:
        print(failure, file=sys.stderr)
    print(f"read {len(wanted)} sounds" if not failed else f"{len(failed)} problems")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
