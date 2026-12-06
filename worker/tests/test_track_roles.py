"""track_roles: input, scene and mark checks, clip gates, decode, plan, tracker child mapping."""

from __future__ import annotations

import json
import shutil
import subprocess
import zipfile
from collections.abc import Callable
from pathlib import Path
from types import SimpleNamespace
from typing import Any, cast

import pytest

from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError, TransientError
from flowcortex_worker.handlers import OutputFile, track_roles
from flowcortex_worker.runtime import ProcessKilled, ProcessRunner
from flowcortex_worker.trend_studio.tracking import TrackPlan

pytestmark = pytest.mark.skipif(
    shutil.which("ffmpeg") is None, reason="ffmpeg is installed in the worker image"
)

Script = Callable[[list[str]], "subprocess.CompletedProcess[bytes]"]
Lost = dict[tuple[str, int, int], set[int]]

SCENES = [
    {"index": 0, "startFrame": 0, "endFrame": 24},
    {"index": 1, "startFrame": 24, "endFrame": 72},
    {"index": 2, "startFrame": 72, "endFrame": 96},
]
ROLES = [{"key": "a"}, {"key": "p", "kind": "product"}]
BOX = [0.1, 0.2, 0.5, 0.6]
MARKS: list[dict[str, Any]] = [
    {"roleKey": "a", "scene": 0, "frame": 12, "box": BOX},
    {"roleKey": "a", "scene": 2, "frame": 84, "points": [[0.25, 0.5]], "negative": [[0.75, 0.5]]},
    {"roleKey": "p", "scene": 1, "frame": 48, "box": BOX},
    {"roleKey": "p", "scene": 1, "instance": 1, "frame": 40, "box": BOX},
]


def make_job(**params: Any) -> MediaJob:
    # The generated capability literal has no `track_roles` until the lane owner adds it.
    return cast(MediaJob, SimpleNamespace(params=params))


def full_params(**overrides: Any) -> dict[str, Any]:
    return {"scenes": SCENES, "roles": ROLES, "marks": MARKS, **overrides}


def plan_of(argv: list[str]) -> TrackPlan:
    return TrackPlan.from_json(Path(argv[argv.index("--plan") + 1]).read_text(encoding="utf-8"))


def write_masks(argv: list[str], plan: TrackPlan, drop: str | None = None, extra: str = "") -> None:
    members = ["size.npy"]
    for i in range(len(plan.roles)):
        members += [f"role_{i}.npy", f"seeds_{i}.npy"]
    with zipfile.ZipFile(argv[argv.index("--masks") + 1], "w") as archive:
        for name in [*members, *([extra] if extra else [])]:
            if name != drop:
                archive.writestr(name, b"placeholder")


def presence_report(plan: TrackPlan, lost: Lost | None = None) -> dict[str, Any]:
    """Every decoded frame present except the local frames listed per (role, scene, instance)."""
    objects = []
    for obj in plan.objects:
        gone = (lost or {}).get((obj.role, obj.scene, obj.instance), set())
        present = [
            int(obj.start + i < plan.decoded_frames and i not in gone)
            for i in range(obj.end - obj.start)
        ]
        objects.append(
            {"role": obj.role, "scene": obj.scene, "instance": obj.instance, "present": present}
        )
    return {"objects": objects}


def tracker(
    lost: Lost | None = None, edit: Callable[[dict[str, Any]], Any] | None = None
) -> Script:
    """The tracker child as the real one answers: parses the plan, writes a report and the masks."""

    def script(argv: list[str]) -> subprocess.CompletedProcess[bytes]:
        plan = plan_of(argv)
        report: Any = presence_report(plan, lost)
        if edit is not None:
            report = edit(report)
        Path(argv[argv.index("--output") + 1]).write_text(
            report if isinstance(report, str) else json.dumps(report)
        )
        write_masks(argv, plan)
        return subprocess.CompletedProcess(argv, 0, b"", b"")

    return script


def exits(code: int, stderr: str = "") -> Script:
    return lambda argv: subprocess.CompletedProcess(argv, code, b"", stderr.encode())


class ScriptedRunner(ProcessRunner):
    """Runs ffprobe and ffmpeg for real; answers the tracker child (and optionally ffmpeg) from a
    script. Records every argv."""

    def __init__(self, engine: Script | None = None, ffmpeg: Script | None = None) -> None:
        super().__init__()
        self.argvs: list[list[str]] = []
        self._engine = engine or tracker()
        self._ffmpeg = ffmpeg

    def run(self, argv: list[str], cwd: Path | None = None) -> subprocess.CompletedProcess[bytes]:
        self.argvs.append(argv)
        if argv[1:3] == ["-m", track_roles.ENGINE_MODULE]:
            return self._engine(argv)
        if argv[0] == "ffmpeg" and self._ffmpeg is not None:
            return self._ffmpeg(argv)
        return super().run(argv, cwd)

    def engine_runs(self) -> list[list[str]]:
        return [a for a in self.argvs if a[1:3] == ["-m", track_roles.ENGINE_MODULE]]

    def ffmpeg_runs(self) -> list[list[str]]:
        return [a for a in self.argvs if a[0] == "ffmpeg"]


def render(path: Path, source: str, *arguments: str) -> Path:
    subprocess.run(
        [
            "ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", source,
            *arguments, "-pix_fmt", "yuv420p", "-f", "mp4", str(path),
        ],
        check=True,
    )  # fmt: skip
    return path


@pytest.fixture(scope="module")
def source_clip(tmp_path_factory: pytest.TempPathFactory) -> Path:
    """4 s, 96 frames, 854x480 at 24 fps."""
    return render(
        tmp_path_factory.mktemp("clips") / "clip.mp4", "testsrc=duration=4:size=854x480:rate=24"
    )


@pytest.fixture
def clip(source_clip: Path, tmp_path: Path) -> Path:
    """A private copy named like a stored input (no extension): the handler writes beside it."""
    target = tmp_path / "input"
    shutil.copy(source_clip, target)
    return target


def refused(runner: ProcessRunner, source: Path, **params: Any) -> PermanentError:
    with pytest.raises(PermanentError) as caught:
        track_roles.handle(make_job(**params), {"video": source}, runner)
    return caught.value


def run_clip(runner: ProcessRunner, source: Path, **overrides: Any) -> Any:
    return track_roles.handle(make_job(**full_params(**overrides)), {"video": source}, runner)


@pytest.mark.parametrize("keys", [{"media"}, {"video", "frames"}])
def test_the_inputs_are_exactly_video(keys: set[str]) -> None:
    runner = ScriptedRunner()
    inputs = {key: Path("/nonexistent") for key in keys}
    with pytest.raises(PermanentError) as caught:
        track_roles.handle(make_job(**full_params()), inputs, runner)
    assert caught.value.code == "contract_violation"
    assert "video" in caught.value.message
    assert runner.argvs == []


@pytest.mark.parametrize(
    ("overrides", "needle"),
    [
        (
            {"scenes": [SCENES[0], {"index": 1, "startFrame": 30, "endFrame": 72}]},
            "scene 1",
        ),
        ({"roles": [{"key": "a"}, {"key": "a"}]}, "role 1"),
        ({"marks": [{"roleKey": "a", "scene": 0, "box": [0.5, 0.5, 0.1, 0.1]}]}, "mark 0"),
        ({"marks": [*MARKS[:3]], "roles": [*ROLES, {"key": "c"}]}, "role 'c'"),
    ],
    ids=["scene-gap", "duplicate-role", "bad-box", "role-never-marked"],
)
def test_a_bad_scene_role_or_mark_is_refused_before_any_process_runs(
    overrides: dict[str, Any], needle: str
) -> None:
    runner = ScriptedRunner()
    error = refused(runner, Path("/nonexistent"), **full_params(**overrides))
    assert error.code == "contract_violation"
    assert needle in error.message
    assert runner.argvs == []


def test_four_roles_on_a_sixty_second_scene_are_duration_exceeded_before_any_process() -> None:
    runner = ScriptedRunner()
    roles = [{"key": key} for key in "abcd"]
    marks = [{"roleKey": key, "scene": 0, "frame": 0, "box": BOX} for key in "abcd"]
    error = refused(
        runner,
        Path("/nonexistent"),
        scenes=[{"index": 0, "startFrame": 0, "endFrame": 1440}],
        roles=roles,
        marks=marks,
    )
    assert error.code == "duration_exceeded"
    assert "5796" in error.message
    assert "5082" in error.message
    assert runner.argvs == []


def test_a_clip_becomes_one_decode_one_tracker_and_the_gaps_of_the_report(clip: Path) -> None:
    lost: Lost = {
        ("a", 0, 0): set(range(6, 13)),
        ("p", 1, 0): set(range(10, 16)),
        ("p", 1, 1): set(range(10, 17)),
    }
    runner = ScriptedRunner(engine=tracker(lost))

    outcome = run_clip(runner, clip)

    assert outcome.data == {
        "trackGaps": [
            {"roleKey": "a", "scene": 0, "fromFrame": 6, "toFrame": 12},
            {"roleKey": "p", "scene": 1, "fromFrame": 34, "toFrame": 40, "instance": 1},
        ]
    }
    assert outcome.files == [
        OutputFile("masks.npz", "application/octet-stream", clip.parent / "masks.npz")
    ]

    [decode] = runner.ffmpeg_runs()
    assert decode[decode.index("-protocol_whitelist") + 1] == "file"
    assert decode[decode.index("-frames:v") + 1] == "96"
    [engine] = runner.engine_runs()
    plan = plan_of(engine)
    assert (plan.width, plan.height, plan.frame_count, plan.decoded_frames) == (854, 480, 96, 96)
    assert plan.roles == ("a", "p")
    assert plan.seeds == ((12, 84), (40, 48))
    assert [(o.role, o.scene, o.instance, o.start, o.end) for o in plan.objects] == [
        ("a", 0, 0, 0, 24),
        ("p", 1, 0, 24, 72),
        ("p", 1, 1, 24, 72),
        ("a", 2, 0, 72, 96),
    ]
    first, second = plan.objects[0].marks[0], plan.objects[3].marks[0]
    assert first.frame == 12
    assert first.box == pytest.approx((0.1 * 854, 0.2 * 480, 0.5 * 854, 0.6 * 480))
    assert plan.objects[1].marks[0].frame == 24  # absolute 48 in the scene starting at 24
    assert second.frame == 12
    assert second.points is not None
    assert second.points[0] == pytest.approx((0.25 * 854, 0.5 * 480))
    assert second.negative[0] == pytest.approx((0.75 * 854, 0.5 * 480))
    for path in (clip.parent / "track_plan.json", clip.parent / "track_report.json"):
        assert path.is_file()
    for flag in ("--work-dir", "--plan", "--output", "--masks"):
        assert Path(engine[engine.index(flag) + 1]).is_relative_to(clip.parent)


def test_a_product_marked_only_as_its_third_object_carries_its_instance_in_the_gap(
    clip: Path,
) -> None:
    marks = [
        {"roleKey": "p", "scene": 1, "instance": 2, "frame": 48, "box": BOX},
    ]
    lost: Lost = {("p", 1, 2): set(range(3, 10))}

    outcome = run_clip(ScriptedRunner(engine=tracker(lost)), clip, roles=[ROLES[1]], marks=marks)

    assert outcome.data["trackGaps"] == [
        {"roleKey": "p", "scene": 1, "fromFrame": 27, "toFrame": 33, "instance": 2}
    ]


def test_a_subject_lost_for_seven_frames_has_no_instance_key(clip: Path) -> None:
    outcome = run_clip(
        ScriptedRunner(engine=tracker({("a", 0, 0): set(range(0, 7))})),
        clip,
        roles=[ROLES[0]],
        marks=[MARKS[0]],
    )

    assert outcome.data["trackGaps"] == [{"roleKey": "a", "scene": 0, "fromFrame": 0, "toFrame": 6}]


def test_scene_frames_the_decode_did_not_reach_count_as_absent(tmp_path: Path) -> None:
    short = render(tmp_path / "input", "testsrc=duration=2.5:size=854x480:rate=24")
    scenes = [{"index": 0, "startFrame": 0, "endFrame": 96}]

    outcome = run_clip(
        ScriptedRunner(),
        short,
        scenes=scenes,
        roles=[ROLES[0]],
        marks=[{"roleKey": "a", "scene": 0, "frame": 10, "box": BOX}],
    )

    assert outcome.data["trackGaps"] == [
        {"roleKey": "a", "scene": 0, "fromFrame": 60, "toFrame": 95}
    ]


def test_a_clip_that_is_not_24_fps_names_its_rate_before_any_decode(tmp_path: Path) -> None:
    slow = render(tmp_path / "input", "testsrc=duration=4:size=854x480:rate=30")
    runner = ScriptedRunner()
    error = refused(runner, slow, **full_params())
    assert error.code == "contract_violation"
    assert "30/1" in error.message
    assert runner.ffmpeg_runs() == []


def test_a_clip_of_another_size_names_it_before_any_decode(tmp_path: Path) -> None:
    large = render(tmp_path / "input", "testsrc=duration=4:size=1920x1080:rate=24")
    runner = ScriptedRunner()
    error = refused(runner, large, **full_params())
    assert error.code == "contract_violation"
    assert "1920x1080" in error.message
    assert runner.ffmpeg_runs() == []


def test_a_clip_over_sixty_seconds_is_duration_exceeded_before_any_decode(tmp_path: Path) -> None:
    long_clip = render(tmp_path / "input", "testsrc=duration=61:size=160x90:rate=24")
    runner = ScriptedRunner()
    error = refused(runner, long_clip, **full_params())
    assert error.code == "duration_exceeded"
    assert runner.ffmpeg_runs() == []


def test_a_playlist_saved_as_the_clip_is_probe_failed_and_never_decoded(tmp_path: Path) -> None:
    playlist = tmp_path / "input"
    playlist.write_text("#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:2.0,\nsegment.ts\n#EXT-X-ENDLIST\n")
    runner = ScriptedRunner()
    error = refused(runner, playlist, **full_params())
    assert error.code == "probe_failed"
    assert runner.ffmpeg_runs() == []
    assert runner.engine_runs() == []


def test_an_audio_only_clip_is_probe_failed(tmp_path: Path) -> None:
    audio = render(tmp_path / "input", "sine=duration=2", "-c:a", "aac")
    runner = ScriptedRunner()
    error = refused(runner, audio, **full_params())
    assert error.code == "probe_failed"
    assert runner.ffmpeg_runs() == []


def test_a_mark_beyond_the_decoded_clip_names_role_scene_and_frame(tmp_path: Path) -> None:
    short = render(tmp_path / "input", "testsrc=duration=2.5:size=854x480:rate=24")
    scenes = [{"index": 0, "startFrame": 0, "endFrame": 96}]
    runner = ScriptedRunner()

    error = refused(
        runner,
        short,
        scenes=scenes,
        roles=[ROLES[0]],
        marks=[{"roleKey": "a", "scene": 0, "frame": 80, "box": BOX}],
    )

    assert error.code == "contract_violation"
    assert "'a'" in error.message
    assert "scene 0" in error.message
    assert "80" in error.message
    assert runner.engine_runs() == []


def test_a_failed_decode_is_probe_failed_and_masks_the_work_directory(clip: Path) -> None:
    runner = ScriptedRunner(ffmpeg=exits(1, f"{clip}: Invalid data found"))
    error = refused(runner, clip, **full_params())
    assert error.code == "probe_failed"
    assert "Invalid data found" in error.message
    assert str(clip.parent) not in error.message
    assert runner.engine_runs() == []


def test_a_decode_that_writes_no_frame_is_probe_failed(clip: Path) -> None:
    runner = ScriptedRunner(ffmpeg=exits(0))
    error = refused(runner, clip, **full_params())
    assert error.code == "probe_failed"
    assert runner.engine_runs() == []


def test_a_tracker_that_cannot_load_is_provider_capability_unavailable(clip: Path) -> None:
    error = refused(
        ScriptedRunner(engine=exits(3, "tracker cannot be loaded: ModuleNotFoundError: numpy")),
        clip,
        **full_params(),
    )
    assert error.code == "provider_capability_unavailable"
    assert "numpy" in error.message


def test_a_tracker_crash_is_provider_request_failed_with_its_last_line_and_no_path(
    clip: Path,
) -> None:
    stderr = f"Traceback\n{clip.parent}/x.py line 9\nRuntimeError: boom\n"
    error = refused(ScriptedRunner(engine=exits(1, stderr)), clip, **full_params())
    assert error.code == "provider_request_failed"
    assert "RuntimeError: boom" in error.message
    assert str(clip.parent) not in error.message


def test_a_tracker_ended_by_a_foreign_signal_is_transient(clip: Path) -> None:
    with pytest.raises(TransientError):
        run_clip(ScriptedRunner(engine=exits(-9)), clip)


def test_a_kill_during_tracking_propagates_and_is_never_an_error_result(clip: Path) -> None:
    def killed(argv: list[str]) -> subprocess.CompletedProcess[bytes]:
        raise ProcessKilled("watchdog")

    with pytest.raises(ProcessKilled):
        run_clip(ScriptedRunner(engine=killed), clip)


def one_object_dropped(report: dict[str, Any]) -> Any:
    report["objects"].pop()
    return report


def objects_swapped(report: dict[str, Any]) -> Any:
    report["objects"][1], report["objects"][2] = report["objects"][2], report["objects"][1]
    return report


def presence_one_short(report: dict[str, Any]) -> Any:
    report["objects"][0]["present"].pop()
    return report


def presence_value_two(report: dict[str, Any]) -> Any:
    report["objects"][0]["present"][3] = 2
    return report


def presence_true(report: dict[str, Any]) -> Any:
    report["objects"][0]["present"][3] = True
    return report


@pytest.mark.parametrize(
    "edit",
    [
        one_object_dropped,
        objects_swapped,
        presence_one_short,
        presence_value_two,
        presence_true,
        lambda report: "not json {",
        lambda report: [],
        lambda report: {**report, "extra": 1},
    ],
    ids=[
        "one-object-short", "reordered", "presence-one-short", "value-two", "boolean-value",
        "not-json", "not-an-object", "extra-key",
    ],
)  # fmt: skip
def test_a_report_that_does_not_match_the_plan_is_provider_response_invalid(
    clip: Path, edit: Callable[[dict[str, Any]], Any]
) -> None:
    error = refused(ScriptedRunner(engine=tracker(edit=edit)), clip, **full_params())
    assert error.code == "provider_response_invalid"


def test_a_tracker_that_exits_zero_without_a_report_is_provider_response_invalid(
    clip: Path,
) -> None:
    error = refused(ScriptedRunner(engine=exits(0)), clip, **full_params())
    assert error.code == "provider_response_invalid"


def masks_variant(**options: Any) -> Script:
    def script(argv: list[str]) -> subprocess.CompletedProcess[bytes]:
        plan = plan_of(argv)
        Path(argv[argv.index("--output") + 1]).write_text(json.dumps(presence_report(plan)))
        write_masks(argv, plan, **options)
        return subprocess.CompletedProcess(argv, 0, b"", b"")

    return script


def garbage_masks(argv: list[str]) -> subprocess.CompletedProcess[bytes]:
    plan = plan_of(argv)
    Path(argv[argv.index("--output") + 1]).write_text(json.dumps(presence_report(plan)))
    Path(argv[argv.index("--masks") + 1]).write_bytes(b"this is not a zip archive")
    return subprocess.CompletedProcess(argv, 0, b"", b"")


def report_only(argv: list[str]) -> subprocess.CompletedProcess[bytes]:
    plan = plan_of(argv)
    Path(argv[argv.index("--output") + 1]).write_text(json.dumps(presence_report(plan)))
    return subprocess.CompletedProcess(argv, 0, b"", b"")


@pytest.mark.parametrize(
    "engine",
    [
        report_only,
        garbage_masks,
        masks_variant(drop="seeds_1.npy"),
        masks_variant(drop="size.npy"),
        masks_variant(extra="role_2.npy"),
        masks_variant(extra="notes.txt"),
    ],
    ids=["no-masks", "not-a-zip", "missing-seeds", "missing-size", "extra-role", "extra-member"],
)
def test_masks_that_do_not_match_the_roles_are_provider_response_invalid(
    clip: Path, engine: Script
) -> None:
    error = refused(ScriptedRunner(engine=engine), clip, **full_params())
    assert error.code == "provider_response_invalid"
