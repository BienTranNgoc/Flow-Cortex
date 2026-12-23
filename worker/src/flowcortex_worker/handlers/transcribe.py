"""`transcribe`: the clip's Chinese speech as ordered, timed segments.

faster-whisper `small` runs in a child process (`flowcortex_worker.speech`) on samples ffmpeg
decoded from the step-2 speech track. A prompt written in simplified characters keeps the
output simplified; segment bounds are moved onto detected speech and clamped to the clip's
duration; a segment shorter than `MIN_SEGMENT_MS` is merged into its nearer neighbour, or
dropped when it has none.
"""

from __future__ import annotations

from collections.abc import Mapping, Sequence
from dataclasses import dataclass, replace
from pathlib import Path
from typing import Any

from .. import speech
from ..contracts.media_job import MediaJob
from ..errors import PermanentError, TransientError
from ..runtime import ProcessRunner
from . import HandlerOutcome, probe

LANGUAGE = "zh"
# Two words, no punctuation: a punctuated sentence as the prompt made the model return 30 s
# segments on continuous narration.
PROMPT = "简体中文"
MIN_SEGMENT_MS = 500


@dataclass(frozen=True)
class Segment:
    start_ms: int
    end_ms: int
    zh: str

    @property
    def duration_ms(self) -> int:
        return self.end_ms - self.start_ms


def handle(job: MediaJob, inputs: Mapping[str, Path], processes: ProcessRunner) -> HandlerOutcome:
    language = job.params.get("language", LANGUAGE)
    if language != LANGUAGE:
        raise PermanentError("contract_violation", "transcribe supports only language 'zh'")
    for key in ("media", "audio"):
        if key not in inputs:
            raise PermanentError(
                "contract_violation", f"transcribe needs an input with key {key!r}"
            )
    duration_ms = probe.duration_ms(inputs["media"], processes)
    if duration_ms is None:
        raise PermanentError("contract_violation", "the clip's duration could not be read")

    audio = inputs["audio"]
    samples = audio.parent / "speech.f32"
    output = audio.parent / "speech-segments.json"
    try:
        if not speech.decode(audio, samples, processes):
            raise PermanentError("no_speech_detected", "the speech track has no decodable audio")
        result = speech.run(
            speech.segments_command(samples, output, language=LANGUAGE, prompt=PROMPT),
            output,
            processes,
        )
    finally:
        samples.unlink(missing_ok=True)
    if result is None:
        # The recogniser process died (out of memory, a broken model file): another delivery,
        # possibly on another worker, may get through.
        raise TransientError("the speech recogniser failed")

    recognised, speech_ranges = _recognised(result)
    segments = merge_short(timeline(trim_to_speech(recognised, speech_ranges), duration_ms))
    if not segments:
        raise PermanentError("no_speech_detected", "no speech was found in the clip")
    return HandlerOutcome(
        data={
            "segments": [
                {"index": i, "startMs": s.start_ms, "endMs": s.end_ms, "zh": s.zh}
                for i, s in enumerate(segments, start=1)
            ]
        },
        files=[],
    )


def timeline(recognised: Sequence[Segment], duration_ms: int) -> list[Segment]:
    """Ascending, non-overlapping segments inside `[0, duration_ms]` with non-empty text.

    A segment the one before it already covers keeps its text by joining that segment.
    """
    ordered: list[Segment] = []
    for segment in sorted(recognised, key=lambda s: s.start_ms):
        text = segment.zh.strip()
        start = max(segment.start_ms, ordered[-1].end_ms if ordered else 0, 0)
        end = min(segment.end_ms, duration_ms)
        if not text:
            continue
        if start < end:
            ordered.append(Segment(start, end, text))
        elif ordered and segment.start_ms < duration_ms:
            ordered[-1] = replace(ordered[-1], zh=ordered[-1].zh + text)
    return ordered


def merge_short(segments: Sequence[Segment], min_ms: int = MIN_SEGMENT_MS) -> list[Segment]:
    """Merges each segment shorter than `min_ms` into the neighbour with the smaller gap.

    The merged range spans both and the texts join in time order; on equal gaps the earlier
    neighbour wins. A short segment with no neighbour is dropped.
    """
    merged = list(segments)
    while True:
        short = next((i for i, s in enumerate(merged) if s.duration_ms < min_ms), None)
        if short is None:
            return merged
        if len(merged) == 1:
            return []
        segment = merged[short]
        before = segment.start_ms - merged[short - 1].end_ms if short > 0 else None
        after = merged[short + 1].start_ms - segment.end_ms if short + 1 < len(merged) else None
        if after is None or (before is not None and before <= after):
            previous = merged[short - 1]
            merged[short - 1 : short + 1] = [
                replace(previous, end_ms=segment.end_ms, zh=previous.zh + segment.zh)
            ]
        else:
            following = merged[short + 1]
            merged[short : short + 2] = [
                replace(following, start_ms=segment.start_ms, zh=segment.zh + following.zh)
            ]


def trim_to_speech(
    segments: Sequence[Segment], speech_ranges: Sequence[tuple[int, int]]
) -> list[Segment]:
    """Moves each segment's bounds inward onto the detected speech it overlaps.

    A segment that overlaps no detected speech is text the model wrote over music or
    silence, and is dropped.
    """
    trimmed = []
    for segment in segments:
        overlapping = [
            (start, end)
            for start, end in speech_ranges
            if start < segment.end_ms and end > segment.start_ms
        ]
        if not overlapping:
            continue
        start = max(segment.start_ms, overlapping[0][0])
        end = min(segment.end_ms, overlapping[-1][1])
        trimmed.append(replace(segment, start_ms=start, end_ms=end))
    return trimmed


def _recognised(result: Mapping[str, Any]) -> tuple[list[Segment], list[tuple[int, int]]]:
    try:
        segments = [
            Segment(_ms(s["start"]), _ms(s["end"]), str(s["text"])) for s in result["segments"]
        ]
        speech_ranges = sorted((_ms(r["start"]), _ms(r["end"])) for r in result["speech"])
    except (KeyError, TypeError, ValueError):
        raise TransientError("the speech recogniser returned an unreadable result") from None
    return segments, speech_ranges


def _ms(seconds: Any) -> int:
    return round(float(seconds) * 1000)

