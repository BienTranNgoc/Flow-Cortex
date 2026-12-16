"""beat_this `final0` beat and downbeat child: `python -m flowcortex_worker.engines.beats`.

Writes `{"beats": [s], "downbeats": [s], "rms": [...], "frameMs": n}` for a mono WAV.

Every path argument is confined on its fully resolved form: the input and the output must lie
inside `--work-dir`, the checkpoint inside `--work-dir` or `MODEL_ROOT`.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from . import EXIT_UNLOADABLE
from .device import torch_device
from .paths import MODEL_ROOT, confine

CHECKPOINT = MODEL_ROOT / "beat_this" / "final0.ckpt"
RMS_FRAME = 2048
RMS_HOP = 512


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="beats")
    parser.add_argument("--input", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--checkpoint", type=Path, default=CHECKPOINT)
    parser.add_argument("--work-dir", required=True, type=Path)
    args = parser.parse_args(argv)

    try:
        work_dir = args.work_dir.resolve()
        source = confine(args.input, work_dir)
        output = confine(args.output, work_dir)
        checkpoint = confine(args.checkpoint, work_dir, MODEL_ROOT)
    except ValueError as refused:
        parser.error(str(refused))

    try:
        import librosa
        import soundfile
        import torch
        from beat_this.inference import Audio2Beats

        device = torch_device(torch)
        if not checkpoint.is_file():
            raise FileNotFoundError(f"checkpoint {checkpoint} is missing")
        tracker = Audio2Beats(checkpoint_path=str(checkpoint), device=device, dbn=False)
    except Exception as failed:
        print(f"beat_this cannot be loaded: {failed!r}", file=sys.stderr)
        return EXIT_UNLOADABLE

    samples, rate = soundfile.read(str(source), dtype="float32", always_2d=False)
    beats, downbeats = tracker(samples, rate)
    rms = librosa.feature.rms(y=samples, frame_length=RMS_FRAME, hop_length=RMS_HOP)[0]
    output.write_text(
        json.dumps(
            {
                "beats": [float(t) for t in beats],
                "downbeats": [float(t) for t in downbeats],
                "rms": [float(v) for v in rms],
                "frameMs": RMS_HOP * 1000 / rate,
            }
        ),
        encoding="utf-8",
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
