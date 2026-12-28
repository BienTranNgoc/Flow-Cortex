"""faster-whisper speech recognition, run as a child process of a job.

Handlers start it through the job's `ProcessRunner`, so the run-time watchdog can kill it and
the model's memory goes back to the host when it exits. It reads raw 16 kHz mono float32
samples that ffmpeg decoded (faster-whisper's own file decoding is not used) and writes its
result as JSON to a file. Nothing here logs recognised text.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
from pathlib import Path
from typing import Any

from .engines.paths import confine
from .runtime import ProcessRunner

SAMPLE_RATE = 16000
SAMPLE_BYTES = 4
MODEL_DIR_ENV = "FLOWCORTEX_WHISPER_MODEL_DIR"
DEFAULT_MODEL_DIR = "/app/models/faster-whisper-small"
SPEECH_PAD_MS = 100


def decode(
    source: Path, target: Path, processes: ProcessRunner, *, max_seconds: int | None = None
) -> bool:
    """Decodes the first audio stream of `source` to raw 16 kHz mono float32 at `target`.

    With `max_seconds` it stops there, so a sound of hours costs no more than one of that length.
    """
    completed = processes.run(
        [
            "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
            "-protocol_whitelist", "file", "-i", str(source),
            *(() if max_seconds is None else ("-t", str(max_seconds))),
            "-map", "0:a:0", "-vn", "-ac", "1", "-ar", str(SAMPLE_RATE), "-f", "f32le", str(target),
        ]
    )  # fmt: skip
    return completed.returncode == 0 and target.is_file() and target.stat().st_size > 0


def segments_command(samples: Path, output: Path, *, language: str, prompt: str) -> list[str]:
    return [
        sys.executable, "-m", "flowcortex_worker.speech", "segments",
        "--language", language, "--prompt", prompt,
        "--work-dir", str(output.parent), str(samples), str(output),
    ]  # fmt: skip


def words_command(samples: Path, output: Path, *, language: str, vad: bool = False) -> list[str]:
    """`vad` skips what is no speech, over which the model would otherwise invent words."""
    return [
        sys.executable, "-m", "flowcortex_worker.speech", "words",
        "--language", language, *(("--vad",) if vad else ()),
        "--work-dir", str(output.parent), str(samples), str(output),
    ]  # fmt: skip


def run(argv: list[str], output: Path, processes: ProcessRunner) -> dict[str, Any] | None:
    """Runs one recognition command; `None` when the recogniser failed or wrote nothing."""
    completed = processes.run(argv)
    if completed.returncode != 0 or not output.is_file():
        return None
    try:
        result: dict[str, Any] = json.loads(output.read_text(encoding="utf-8"))
    except ValueError:
        return None
    return result


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="python -m flowcortex_worker.speech")
    parser.add_argument("mode", choices=["segments", "words"])
    parser.add_argument("--language", required=True)
    parser.add_argument("--prompt")
    parser.add_argument("--vad", action="store_true", help="words mode: skip what is no speech")
    parser.add_argument("--work-dir", required=True, type=Path)
    parser.add_argument("samples", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args(argv)
    try:
        work_dir = args.work_dir.resolve()
        samples = confine(args.samples, work_dir)
        output = confine(args.output, work_dir)
    except ValueError as refused:
        parser.error(str(refused))

    import numpy as np
    from faster_whisper import WhisperModel
    from faster_whisper.vad import VadOptions, get_speech_timestamps

    audio = np.fromfile(samples, dtype=np.float32)
    model = WhisperModel(
        os.environ.get(MODEL_DIR_ENV, DEFAULT_MODEL_DIR),
        device="cpu",
        compute_type="int8",
        cpu_threads=len(os.sched_getaffinity(0)),
        local_files_only=True,
    )
    result: dict[str, Any]
    if args.mode == "segments":
        # Without the voice-activity filter the model writes subtitle credits over music.
        # Word timestamps bound each segment by its words, not by 30 s decoding windows.
        found, _ = model.transcribe(
            audio,
            language=args.language,
            initial_prompt=args.prompt,
            vad_filter=True,
            word_timestamps=True,
        )
        # The model starts the first word of a stretch at the padded edge of its window;
        # tight speech regions let the handler move segment bounds onto the speech itself.
        regions = get_speech_timestamps(
            audio, VadOptions(speech_pad_ms=SPEECH_PAD_MS, min_silence_duration_ms=500)
        )
        result = {
            "segments": [{"start": s.start, "end": s.end, "text": s.text} for s in found],
            "speech": [
                {"start": r["start"] / SAMPLE_RATE, "end": r["end"] / SAMPLE_RATE}
                for r in regions
            ],
        }
    else:
        found, _ = model.transcribe(
            audio,
            language=args.language,
            word_timestamps=True,
            beam_size=1,
            condition_on_previous_text=False,
            vad_filter=args.vad,
        )
        result = {
            "words": [
                {"start": w.start, "end": w.end, "word": w.word}
                for s in found
                for w in (s.words or [])
            ]
        }
    output.write_text(json.dumps(result, ensure_ascii=False), encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
