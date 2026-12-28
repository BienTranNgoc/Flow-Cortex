"""`hear_speech`: the words of one short Vietnamese or English sound, each with its times.

Only runs the server makes use it. Nothing heard is a success with an empty list: the caller
decides what silence means. The recogniser is not told what the sound should say, because it
would then tend to hear that. No message raised here holds a heard word.
"""

from __future__ import annotations

from collections.abc import Mapping
from pathlib import Path
from typing import Any

from .. import speech
from ..contracts.media_job import MediaJob
from ..errors import PermanentError, TransientError
from ..runtime import ProcessRunner
from . import HandlerOutcome

INPUT_KEY = "audio"
LANGUAGES = ("vi", "en")
# A film line has at most 240 characters (ScriptRules.MAX_LINE in the backend); read at a very
# slow four characters a second it takes this long.
MAX_SECONDS = 60


def handle(job: MediaJob, inputs: Mapping[str, Path], processes: ProcessRunner) -> HandlerOutcome:
    language = job.params.get("language")
    if language not in LANGUAGES:
        raise PermanentError(
            "contract_violation", "hear_speech needs param 'language' to be 'vi' or 'en'"
        )
    if set(inputs) != {INPUT_KEY}:
        raise PermanentError(
            "contract_violation", f"hear_speech takes exactly one input with key {INPUT_KEY!r}"
        )
    return HandlerOutcome(data={"words": hear(inputs[INPUT_KEY], language, processes)}, files=[])


def hear(audio: Path, language: str, processes: ProcessRunner) -> list[dict[str, Any]]:
    """The words of `audio` in time order; working files are written beside it."""
    samples = audio.parent / "speech.f32"
    output = audio.parent / "speech-words.json"
    try:
        # One second more than allowed is enough to tell a sound that is too long.
        if not speech.decode(audio, samples, processes, max_seconds=MAX_SECONDS + 1):
            raise PermanentError("input_rejected", "the sound could not be decoded")
        if samples.stat().st_size > MAX_SECONDS * speech.SAMPLE_RATE * speech.SAMPLE_BYTES:
            raise PermanentError(
                "duration_exceeded", f"the sound is longer than the {MAX_SECONDS}-second limit"
            )
        result = speech.run(
            speech.words_command(samples, output, language=language, vad=True), output, processes
        )
    finally:
        samples.unlink(missing_ok=True)
    if result is None:
        # The recogniser process died (out of memory, a broken model file): another delivery,
        # possibly on another worker, may get through.
        raise TransientError("the speech recogniser failed")
    try:
        words = [(str(w["word"]).strip(), _ms(w["start"]), _ms(w["end"])) for w in result["words"]]
    except (KeyError, TypeError, ValueError, OverflowError):
        raise TransientError("the speech recogniser returned an unreadable result") from None
    return [{"word": word, "startMs": start, "endMs": end} for word, start, end in words if word]


def _ms(seconds: Any) -> int:
    return round(float(seconds) * 1000)
