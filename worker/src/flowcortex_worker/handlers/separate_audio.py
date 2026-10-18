"""`separate_audio`: the clip's music without the original voice, as `accompaniment.wav`.

`audio-separator` runs the UVR-MDX-NET-Inst_HQ_3 model in a child process on the upload's
audio at its original quality (44.1 kHz stereo, not the 16 kHz speech track). The
instrumental stem is then padded or trimmed to exactly the clip's duration.
"""

from __future__ import annotations

import os
from collections.abc import Mapping
from pathlib import Path

from ..contracts.media_job import MediaJob
from ..errors import PermanentError
from ..runtime import ProcessRunner
from . import HandlerOutcome, OutputFile, probe

OUTPUT_NAME = "accompaniment.wav"
OUTPUT_MIME = "audio/wav"
MODEL = "UVR-MDX-NET-Inst_HQ_3.onnx"
MODEL_DIR_ENV = "FLOWCORTEX_SEPARATOR_MODEL_DIR"
DEFAULT_MODEL_DIR = "/models/audio-separator"
SAMPLE_RATE = 44100


def handle(_job: MediaJob, inputs: Mapping[str, Path], processes: ProcessRunner) -> HandlerOutcome:
    media = inputs.get("media")
    if media is None:
        raise PermanentError("contract_violation", "separate_audio needs an input with key 'media'")
    duration_ms = probe.duration_ms(media, processes)
    if duration_ms is None:
        raise PermanentError("separation_failed", "the clip's duration could not be read")
    workdir = media.parent
    source = workdir / "source.wav"
    stems = workdir / "stems"
    stems.mkdir(exist_ok=True)
    output = workdir / OUTPUT_NAME

    decoded = processes.run(
        [
            "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
            "-protocol_whitelist", "file", "-i", str(media),
            "-map", "0:a:0", "-vn", "-ac", "2", "-ar", str(SAMPLE_RATE), "-c:a", "pcm_s16le",
            str(source),
        ]
    )  # fmt: skip
    if decoded.returncode != 0 or not source.is_file():
        raise PermanentError("separation_failed", "the clip's audio could not be decoded")

    separated = processes.run(
        [
            "audio-separator", str(source),
            "--model_filename", MODEL,
            "--model_file_dir", os.environ.get(MODEL_DIR_ENV, DEFAULT_MODEL_DIR),
            "--output_dir", str(stems),
            "--output_format", "WAV",
            "--single_stem", "Instrumental",
        ]
    )  # fmt: skip
    source.unlink(missing_ok=True)
    instrumental = sorted(stems.glob("*(Instrumental)*.wav"))
    if separated.returncode != 0 or not instrumental:
        raise PermanentError("separation_failed", "the separation model produced no music stem")

    seconds = f"{duration_ms / 1000:.3f}"
    fitted = processes.run(
        [
            "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
            "-protocol_whitelist", "file", "-i", str(instrumental[0]),
            "-af", f"apad=whole_dur={seconds},atrim=end={seconds}",
            "-ac", "2", "-ar", str(SAMPLE_RATE), "-c:a", "pcm_s16le", str(output),
        ]
    )  # fmt: skip
    if fitted.returncode != 0 or not output.is_file() or output.stat().st_size == 0:
        output.unlink(missing_ok=True)
        raise PermanentError("separation_failed", "the music stem could not be written")
    return HandlerOutcome(
        data={"durationMs": duration_ms, "sampleRate": SAMPLE_RATE, "channels": 2},
        files=[OutputFile(OUTPUT_NAME, OUTPUT_MIME, output)],
    )
