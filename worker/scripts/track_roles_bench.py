#!/usr/bin/env python3
"""Cost measurement of the track_roles handler, run inside the trend-runtime image.

Generates three 480x854, 24 fps clips with ffmpeg (a white square moving over black; one role,
one scene of 24, 144 and 288 frames, one box mark on the scene's middle frame) and calls the real
handler with a real ProcessRunner three times per clip. Prints per-job seconds, then P50 and P95
per job and per frame*pass for each clip (the job time minus the tracker child's measured model
load, divided by the job's frame*passes), the model load and torch thread count the child
reports, the CPU model and the peak resident memory of each run's children.

Then one memory run: a 1440-frame clip of 60 scenes of 24 frames with 30 roles, each box-marked
once in its own scene (720 frame*passes). Its peak is the measured worst-case memory; the
projection beside it and the projected worst-case time are labelled as projections because the
full 5082 frame*pass job is too slow to run on every CI build.

Each run happens in a forked child so that its peak memory is not hidden by an earlier larger run.
The container runs under `--cpus=4`; the tracker sets its torch threads from its CPU set, so the
figures describe a 4-CPU pool. Exits 1 when any run fails or returns a malformed outcome.

`--quick` is the pull-request gate: only the 24-frame clip, twice, and no memory run (48
frame*passes beside the model load), so the gate stays bounded on a slow runner. It checks that
the handler and the tracker run end to end and prints the per-frame*pass cost; the full run
(default) records the figures for worker/README.md and runs on demand.

Usage: track_roles_bench.py [--quick]
"""

import argparse
import math
import multiprocessing
import re
import resource
import shutil
import subprocess
import sys
import tempfile
import time
from dataclasses import dataclass
from pathlib import Path
from types import SimpleNamespace
from typing import Any, cast

from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.engines.track_roles import CHECKPOINT, MODEL_DIR
from flowcortex_worker.errors import PermanentError, TransientError
from flowcortex_worker.handlers import track_roles
from flowcortex_worker.runtime import ProcessRunner
from flowcortex_worker.trend_studio.marks import validate_marks, validate_roles
from flowcortex_worker.trend_studio.scenes import validate_scenes
from flowcortex_worker.trend_studio.tracking import MAX_PASS_FRAMES, pass_frames

WIDTH, HEIGHT = 480, 854
FPS = 24
SQUARE = 120
TOP = 300
STEP = 10
RUNS_PER_CLIP = 3
MEMORY_ROLES = 30
MEMORY_SCENES = 60
MEMORY_SCENE_FRAMES = 24
WINDOW_BYTES_PER_FRAME = 12.6e6  # one init_state frame, Xood's measurement (design D-9)
WINDOW_FRAMES = 145
LOAD_LINE = re.compile(r"trend-engine: load=(?P<load>\d+(?:\.\d+)?) threads=(?P<threads>\d+)")


@dataclass(frozen=True)
class Clip:
    label: str
    scenes: int
    frames_per_scene: int
    roles: int
    runs: int

    @property
    def frames(self) -> int:
        return self.scenes * self.frames_per_scene


CLIPS = (
    Clip("1 scene x 24 frames", 1, 24, 1, RUNS_PER_CLIP),
    Clip("1 scene x 144 frames", 1, 144, 1, RUNS_PER_CLIP),
    Clip("1 scene x 288 frames", 1, 288, 1, RUNS_PER_CLIP),
)
QUICK_RUNS = 2
QUICK_CLIPS = (Clip("1 scene x 24 frames", 1, 24, 1, QUICK_RUNS),)
MEMORY_CLIP = Clip(
    f"{MEMORY_SCENES} scenes x {MEMORY_SCENE_FRAMES} frames, {MEMORY_ROLES} roles",
    MEMORY_SCENES,
    MEMORY_SCENE_FRAMES,
    MEMORY_ROLES,
    1,
)


@dataclass
class Run:
    clip: Clip
    seconds: float
    load_seconds: float
    threads: int
    frame_passes: int
    peak_mib: float

    @property
    def per_pass_seconds(self) -> float:
        return (self.seconds - self.load_seconds) / self.frame_passes


class RecordingRunner(ProcessRunner):
    """A real runner that keeps the tracker child's stderr, which the handler does not return."""

    def __init__(self) -> None:
        super().__init__()
        self.tracker_stderr = b""

    def run(self, argv: list[str], cwd: Path | None = None) -> subprocess.CompletedProcess[bytes]:
        completed = super().run(argv, cwd)
        if track_roles.ENGINE_MODULE in argv:
            self.tracker_stderr = completed.stderr
        return completed


def percentile(values: list[float], fraction: float) -> float:
    """Nearest rank: the smallest value with at least `fraction` of the runs at or below it."""
    ordered = sorted(values)
    return ordered[max(math.ceil(fraction * len(ordered)), 1) - 1]


def cpu_model() -> str:
    listing = subprocess.run(["lscpu"], capture_output=True, text=True, check=True).stdout
    for line in listing.splitlines():
        if line.startswith("Model name:"):
            return line.split(":", 1)[1].strip()
    raise RuntimeError("lscpu lists no model name")


def generate(clip: Clip, target: Path) -> None:
    moving = f"overlay=x='mod({STEP}*n,{WIDTH - SQUARE})':y={TOP}"
    graph = (
        f"color=c=black:s={WIDTH}x{HEIGHT}:r={FPS}:d={clip.frames / FPS}[bg];"
        f"color=c=white:s={SQUARE}x{SQUARE}:r={FPS}[sq];[bg][sq]{moving}"
    )
    subprocess.run(
        [
            *("ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y"),
            *("-f", "lavfi", "-i", graph),
            *("-frames:v", str(clip.frames), "-c:v", "libx264", "-pix_fmt", "yuv420p"),
            str(target),
        ],
        check=True,
        capture_output=True,
    )


def box_at(frame: int) -> list[float]:
    left = (STEP * frame) % (WIDTH - SQUARE)
    return [left / WIDTH, TOP / HEIGHT, (left + SQUARE) / WIDTH, (TOP + SQUARE) / HEIGHT]


def params_of(clip: Clip) -> dict[str, Any]:
    size = clip.frames_per_scene
    scenes = [
        {"index": i, "startFrame": i * size, "endFrame": (i + 1) * size} for i in range(clip.scenes)
    ]
    # One box per role on the middle frame of its own scene (the only scene when there is one).
    marks = []
    for role in range(clip.roles):
        scene = role if clip.roles > 1 else 0
        frame = scene * size + size // 2
        marks.append({"roleKey": f"r{role}", "scene": scene, "frame": frame, "box": box_at(frame)})
    return {
        "scenes": scenes,
        "roles": [{"key": f"r{r}"} for r in range(clip.roles)],
        "marks": marks,
    }


def frame_passes_of(params: dict[str, Any]) -> int:
    scenes = validate_scenes(params["scenes"])
    roles = validate_roles(params["roles"])
    return pass_frames(scenes, validate_marks(roles, params["marks"], scenes))


def measure(clip: Clip, source: Path) -> Run:
    """One job in this (forked) process, so its children's peak memory is its own."""
    params = params_of(clip)
    with tempfile.TemporaryDirectory(prefix="track-roles-bench-") as scratch:
        video = Path(scratch) / "clip.mp4"
        shutil.copyfile(source, video)
        job = cast(MediaJob, SimpleNamespace(params=params))
        runner = RecordingRunner()
        started = time.monotonic()
        outcome = track_roles.handle(job, {"video": video}, runner)
        seconds = time.monotonic() - started
        if not isinstance(outcome.data.get("trackGaps"), list) or not outcome.files:
            raise RuntimeError("the outcome has no trackGaps list or no mask archive")
        body = outcome.files[0].body
        if not isinstance(body, Path) or not body.is_file():
            raise RuntimeError("the mask archive was not written")
    loaded = LOAD_LINE.search(runner.tracker_stderr.decode("utf-8", "replace"))
    if loaded is None:
        raise RuntimeError("the tracker child printed no 'trend-engine: load=' line")
    peak_mib = resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss / 1024
    return Run(
        clip,
        seconds,
        float(loaded["load"]),
        int(loaded["threads"]),
        frame_passes_of(params),
        peak_mib,
    )


def measure_isolated(clip: Clip, source: Path) -> Run:
    with multiprocessing.get_context("fork").Pool(1) as pool:
        return pool.apply(measure, (clip, source))


def checkpoint_bytes() -> int:
    return (MODEL_DIR / CHECKPOINT).stat().st_size


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Cost of the track_roles handler")
    parser.add_argument(
        "--quick",
        action="store_true",
        help="the pull-request gate: the 24-frame clip twice, no memory run",
    )
    quick = parser.parse_args(argv).quick
    clips = QUICK_CLIPS if quick else CLIPS
    runs: list[Run] = []
    memory: Run | None = None
    with tempfile.TemporaryDirectory(prefix="track-roles-clips-") as folder:
        for clip in clips if quick else (*clips, MEMORY_CLIP):
            source = Path(folder) / f"{clip.scenes}x{clip.frames_per_scene}-{clip.roles}.mp4"
            generate(clip, source)
            for attempt in range(1, clip.runs + 1):
                try:
                    run = measure_isolated(clip, source)
                except (PermanentError, TransientError, RuntimeError, OSError) as failed:
                    print(
                        f"track roles bench: {clip.label}, run {attempt} failed: {failed!r}",
                        file=sys.stderr,
                    )
                    return 1
                if clip is MEMORY_CLIP:
                    memory = run
                else:
                    runs.append(run)
                print(
                    f"{clip.label}, run {attempt}: {run.seconds:.2f} s job, "
                    f"{run.frame_passes} frame*passes, {run.per_pass_seconds:.3f} s/frame*pass, "
                    f"model load {run.load_seconds:.2f} s, {run.threads} threads, "
                    f"peak {run.peak_mib:.0f} MiB",
                    flush=True,
                )

    print(f"\nCPU: {cpu_model()}")
    print(f"Torch threads: {sorted({run.threads for run in runs})}")
    print(f"Frame size: {WIDTH}x{HEIGHT}, runs per clip: {QUICK_RUNS if quick else RUNS_PER_CLIP}")
    for clip in clips:
        # By value: a run comes back from its forked child with a pickled copy of its clip.
        mine = [run for run in runs if run.clip == clip]
        jobs = [run.seconds for run in mine]
        passes = [run.per_pass_seconds for run in mine]
        loads = [run.load_seconds for run in mine]
        print(
            f"{clip.label} ({mine[0].frame_passes} frame*passes): "
            f"job P50 {percentile(jobs, 0.5):.2f} s P95 {percentile(jobs, 0.95):.2f} s"
            f" | per frame*pass P50 {percentile(passes, 0.5):.3f} s"
            f" P95 {percentile(passes, 0.95):.3f} s"
            f" | model load P50 {percentile(loads, 0.5):.2f} s"
            f" | peak {max(run.peak_mib for run in mine):.0f} MiB"
        )

    load_p95 = percentile([run.load_seconds for run in runs], 0.95)
    pass_p95 = percentile([run.per_pass_seconds for run in runs], 0.95)
    worst_case = load_p95 + MAX_PASS_FRAMES * pass_p95
    print(
        f"projected worst case (projection, not measured) = load P95 {load_p95:.2f} s + "
        f"{MAX_PASS_FRAMES} x per frame*pass P95 {pass_p95:.3f} s = {worst_case:.0f} s"
    )
    if memory is None:
        print("quick run: the memory run is skipped, these figures are not for worker/README.md")
        return 0
    model = checkpoint_bytes()
    projected = MEMORY_ROLES * 1440 * HEIGHT * math.ceil(WIDTH / 8) + int(
        WINDOW_FRAMES * WINDOW_BYTES_PER_FRAME
    )
    print(
        f"worst-case memory (measured, {memory.clip.label}, {memory.frame_passes} frame*passes): "
        f"{memory.peak_mib:.0f} MiB, job {memory.seconds:.2f} s"
    )
    print(
        f"projected memory (projection, not measured) = {MEMORY_ROLES} x 1440 x {HEIGHT} x "
        f"{math.ceil(WIDTH / 8)} + {WINDOW_FRAMES} x 12.6 MB + model = "
        f"{(projected + model) / 2**20:.0f} MiB"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
