"""The real still and concat_video handlers, run with the job params of one composed video.

contracts/examples/composed-video-jobs.json is what the backend compiler produces for a three-scene
plan; a backend test holds the two equal.
"""

from __future__ import annotations

import json
import shutil
import subprocess
from pathlib import Path
from typing import Any

import pytest
from conftest import CONTRACTS, job_body
from PIL import Image

from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.handlers import concat_video, still
from flowcortex_worker.runtime import ProcessRunner

needs_ffmpeg = pytest.mark.skipif(
    shutil.which("ffmpeg") is None,
    reason="ffmpeg is installed in the worker image",
)

EXAMPLE = CONTRACTS / "examples" / "composed-video-jobs.json"
# One picture per scene, each of another format and shape: portrait, landscape, square.
PICTURES = [("PNG", (720, 1280)), ("JPEG", (1280, 720)), ("WEBP", (640, 640))]
VOICE_SECONDS = 24


def job(capability: str, params: dict[str, Any]) -> MediaJob:
    return MediaJob.model_validate(job_body(capability=capability, params=params))


def probe(path: Path, *entries: str) -> dict[str, Any]:
    out = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", *entries, "-of", "json", str(path)],
        check=True,
        capture_output=True,
    )
    report: dict[str, Any] = json.loads(out.stdout)
    return report


@needs_ffmpeg
def test_three_pictures_and_a_voice_become_one_vertical_video(tmp_path: Path) -> None:
    example = json.loads(EXAMPLE.read_text(encoding="utf-8"))
    runner = ProcessRunner()
    clips: dict[str, Path] = {}
    scenes = zip(example["still"], PICTURES, strict=True)
    for number, (params, (image_format, size)) in enumerate(scenes, start=1):
        directory = tmp_path / f"scene_{number}"
        directory.mkdir()
        image = directory / "input"
        Image.new("RGB", size, (40 * number, 90, 160)).save(image, format=image_format)
        made = still.handle(job("still", params), {"image": image}, runner)
        clip = made.files[0].body
        assert isinstance(clip, Path)
        clips[f"clip_{number}"] = clip
    voice = tmp_path / "speech.wav"
    subprocess.run(
        [
            "ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i",
            f"sine=frequency=330:duration={VOICE_SECONDS}", str(voice),
        ],
        check=True,
    )  # fmt: skip

    try:
        outcome = concat_video.handle(
            job("concat_video", example["concatVideo"]), {**clips, "narration": voice}, runner
        )
        (file,) = outcome.files
        assert file.name == "video.mp4"
        assert isinstance(file.body, Path)
        report = probe(file.body, "stream=codec_type,width,height:format=duration")
    finally:
        runner.close()

    streams = {stream["codec_type"]: stream for stream in report["streams"]}
    assert (streams["video"]["width"], streams["video"]["height"]) == (720, 1280)
    assert "audio" in streams
    pictures_seconds = sum(params["durationSec"] for params in example["still"])
    longer = max(pictures_seconds, VOICE_SECONDS)
    assert float(report["format"]["duration"]) == pytest.approx(longer, abs=0.5)
