"""clay_render handler: input/param checks, clip gates, plan staging, child mapping, registry."""

from __future__ import annotations

import json
import shutil
import struct
import subprocess
import sys
import zipfile
from collections.abc import Callable
from pathlib import Path
from types import SimpleNamespace
from typing import Any, cast

import pytest

from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.engines import EXIT_UNLOADABLE
from flowcortex_worker.engines.clay_render import EXIT_CLIP_SHORT, EXIT_LEAK_REJECTED
from flowcortex_worker.errors import PermanentError, TransientError
from flowcortex_worker.handlers import OutputFile, clay_render
from flowcortex_worker.handlers.registry import load_handlers
from flowcortex_worker.runtime import ProcessKilled, ProcessRunner
from flowcortex_worker.trend_studio.clay_plan import (
    SINGLE_ROLE_GREY,
    ClayPlan,
    ClayReport,
)
from flowcortex_worker.trend_studio.palette import PALETTE, SOURCE_TINTS

_NEEDS_FFMPEG = pytest.mark.skipif(
    shutil.which("ffmpeg") is None, reason="ffmpeg is installed in the worker image"
)

Script = Callable[[list[str]], subprocess.CompletedProcess[bytes]]


def make_job(**params: Any) -> MediaJob:
    return cast(MediaJob, SimpleNamespace(params=params))


def default_roles() -> list[dict[str, Any]]:
    return [
        {"key": "host", "name": "Host", "kind": "subject", "colour": list(PALETTE[0])},
        {"key": "bottle", "name": "Bottle", "kind": "product", "colour": list(PALETTE[1])},
    ]


def _npy_size(frames: int, height: int, width: int) -> bytes:
    header = "{'descr': '<i4', 'fortran_order': False, 'shape': (3,), }"
    pad = (64 - (10 + len(header) + 1) % 64) % 64
    header_bytes = (header + " " * pad + "\n").encode("latin1")
    return (
        b"\x93NUMPY\x01\x00"
        + struct.pack("<H", len(header_bytes))
        + header_bytes
        + struct.pack("<3i", frames, height, width)
    )


def write_masks_npz(
    path: Path, frames: int = 96, height: int = 480, width: int = 854, role_count: int = 2
) -> Path:
    with zipfile.ZipFile(path, "w") as archive:
        archive.writestr("size.npy", _npy_size(frames, height, width))
        for i in range(role_count):
            archive.writestr(f"role_{i}.npy", b"placeholder")
    return path


def plan_of(argv: list[str]) -> ClayPlan:
    return ClayPlan.from_json(Path(argv[argv.index("--plan") + 1]).read_text(encoding="utf-8"))


def ok_engine(
    *,
    person_leak_frames: int | None = None,
    skip_mp4: str | None = None,
    empty_mp4: str | None = None,
) -> Script:
    def script(argv: list[str]) -> subprocess.CompletedProcess[bytes]:
        work = Path(argv[argv.index("--work-dir") + 1])
        plan = plan_of(argv)
        names = tuple(f"clay_{i:02d}.mp4" for i in range(len(plan.passes)))
        for name in names:
            if name == skip_mp4:
                continue
            (work / name).write_bytes(b"" if name == empty_mp4 else b"ftypmp4-stub")
        report = ClayReport(
            status="ok",
            passes=names,
            person_leak_frames=person_leak_frames,
        )
        Path(argv[argv.index("--output") + 1]).write_text(report.to_json(), encoding="utf-8")
        return subprocess.CompletedProcess(argv, 0, b"", b"")

    return script


def exits(code: int, stderr: str = "", report_text: str | None = None) -> Script:
    def script(argv: list[str]) -> subprocess.CompletedProcess[bytes]:
        if report_text is not None:
            Path(argv[argv.index("--output") + 1]).write_text(report_text, encoding="utf-8")
        return subprocess.CompletedProcess(argv, code, b"", stderr.encode())

    return script


class ScriptedRunner(ProcessRunner):
    def __init__(self, engine: Script | None = None) -> None:
        super().__init__()
        self.argvs: list[list[str]] = []
        self._engine = engine or ok_engine()

    def run(self, argv: list[str], cwd: Path | None = None) -> subprocess.CompletedProcess[bytes]:
        self.argvs.append(argv)
        if argv[1:3] == ["-m", clay_render.ENGINE_MODULE]:
            return self._engine(argv)
        return super().run(argv, cwd)

    def engine_runs(self) -> list[list[str]]:
        return [a for a in self.argvs if a[1:3] == ["-m", clay_render.ENGINE_MODULE]]


def render_clip(path: Path, source: str, *arguments: str) -> Path:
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
    return render_clip(
        tmp_path_factory.mktemp("clay_clips") / "clip.mp4",
        "testsrc=duration=4:size=854x480:rate=24",
    )


@pytest.fixture
def work_inputs(source_clip: Path, tmp_path: Path) -> dict[str, Path]:
    video = tmp_path / "video"
    shutil.copy(source_clip, video)
    masks = write_masks_npz(tmp_path / "masks.npz")
    return {"video": video, "masks": masks}


def refused(
    runner: ProcessRunner, inputs: dict[str, Path], **params: Any
) -> PermanentError:
    with pytest.raises(PermanentError) as caught:
        clay_render.handle(make_job(**params), inputs, runner)
    return caught.value


def test_registry_loads_clay_render_by_default_and_explicitly() -> None:
    assert "clay_render" in load_handlers(frozenset({"clay_render"}))
    assert "clay_render" in load_handlers(None)


def test_handler_and_engine_import_without_ml_libraries() -> None:
    code = (
        "import sys\n"
        "for mod in ('numpy', 'cv2', 'torch', 'transformers', 'sam2'):\n"
        "    sys.modules[mod] = None\n"
        "import flowcortex_worker.handlers.clay_render\n"
        "import flowcortex_worker.engines.clay_render\n"
    )
    completed = subprocess.run([sys.executable, "-c", code], capture_output=True, text=True)
    assert completed.returncode == 0, completed.stderr


@_NEEDS_FFMPEG
def test_input_keys_must_be_video_and_masks(work_inputs: dict[str, Path]) -> None:
    runner = ScriptedRunner()
    for bad in (
        {"video": work_inputs["video"]},
        {"masks": work_inputs["masks"]},
        {**work_inputs, "extra": work_inputs["masks"]},
    ):
        err = refused(runner, bad, roles=default_roles())
        assert err.code == "contract_violation"


@_NEEDS_FFMPEG
def test_clip_gates_reject_audio_only_wrong_fps_wrong_size_and_too_long(
    tmp_path: Path,
) -> None:
    masks = write_masks_npz(tmp_path / "masks.npz")
    runner = ScriptedRunner()

    audio_only = tmp_path / "audio.mp4"
    subprocess.run(
        [
            "ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "sine=frequency=440:duration=1",
            "-f", "mp4", str(audio_only),
        ],
        check=True,
    )  # fmt: skip
    assert (
        refused(runner, {"video": audio_only, "masks": masks}, roles=default_roles()).code
        == "probe_failed"
    )

    wrong_fps = render_clip(tmp_path / "fps30.mp4", "testsrc=duration=1:size=854x480:rate=30")
    assert (
        refused(runner, {"video": wrong_fps, "masks": masks}, roles=default_roles()).code
        == "contract_violation"
    )

    wrong_size = render_clip(tmp_path / "small.mp4", "testsrc=duration=1:size=320x240:rate=24")
    assert (
        refused(runner, {"video": wrong_size, "masks": masks}, roles=default_roles()).code
        == "contract_violation"
    )

    too_long = render_clip(tmp_path / "long.mp4", "color=c=black:duration=61:size=854x480:rate=24")
    assert (
        refused(runner, {"video": too_long, "masks": masks}, roles=default_roles()).code
        == "duration_exceeded"
    )


@_NEEDS_FFMPEG
def test_masks_dimension_count_and_corruption_checks(
    work_inputs: dict[str, Path], tmp_path: Path
) -> None:
    runner = ScriptedRunner()

    wrong_dim = write_masks_npz(tmp_path / "wrong_dim.npz", frames=96, height=640, width=640)
    assert (
        refused(
            runner, {"video": work_inputs["video"], "masks": wrong_dim}, roles=default_roles()
        ).code
        == "contract_violation"
    )

    wrong_count = write_masks_npz(tmp_path / "wrong_count.npz", role_count=1)
    assert (
        refused(
            runner, {"video": work_inputs["video"], "masks": wrong_count}, roles=default_roles()
        ).code
        == "contract_violation"
    )

    corrupt = tmp_path / "corrupt.npz"
    corrupt.write_bytes(b"not a zip")
    assert (
        refused(
            runner, {"video": work_inputs["video"], "masks": corrupt}, roles=default_roles()
        ).code
        == "input_rejected"
    )


@_NEEDS_FFMPEG
def test_param_validation_errors(work_inputs: dict[str, Path], tmp_path: Path) -> None:
    runner = ScriptedRunner()
    assert refused(runner, work_inputs, roles=[]).code == "contract_violation"
    assert (
        refused(
            runner,
            work_inputs,
            roles=[{"key": "a", "colour": [1, 2, 3]}],
        ).code
        == "contract_violation"
    )
    assert (
        refused(
            runner,
            work_inputs,
            roles=[
                {
                    "key": "a",
                    "kind": "subject",
                    "colour": list(PALETTE[0]),
                    "keepAsFilmed": True,
                }
            ],
        ).code
        == "contract_violation"
    )
    four_subjects = [
        {"key": f"s{i}", "kind": "subject", "colour": list(PALETTE[i])} for i in range(4)
    ]
    assert (
        refused(runner, work_inputs, roles=four_subjects, mode="source").code
        == "contract_violation"
    )
    assert (
        refused(runner, work_inputs, roles=default_roles(), mode="invalid").code
        == "contract_violation"
    )
    assert (
        refused(runner, work_inputs, roles=default_roles(), cuts=[-1]).code == "contract_violation"
    )
    assert (
        refused(
            runner,
            work_inputs,
            roles=default_roles(),
            mode="source",
            faceWaivers=[{"fromFrame": 5, "toFrame": 1}],
        ).code
        == "contract_violation"
    )
    assert (
        refused(
            runner, work_inputs, roles=default_roles(), mode="source", extras=[{"key": "host"}]
        ).code
        == "contract_violation"
    )

    huge_masks = write_masks_npz(tmp_path / "huge.npz", frames=2880, role_count=2)
    passes = [
        {"startFrame": i * 720, "endFrame": (i + 1) * 720 - 1, "padFrames": 0} for i in range(4)
    ]
    assert (
        refused(
            runner,
            {"video": work_inputs["video"], "masks": huge_masks},
            roles=default_roles(),
            mode="source",
            passes=passes,
            cleanOverlay=True,
        ).code
        == "duration_exceeded"
    )


@_NEEDS_FFMPEG
def test_clay_mode_single_and_multi_pass_happy_path(work_inputs: dict[str, Path]) -> None:
    runner = ScriptedRunner()
    outcome = clay_render.handle(
        make_job(roles=default_roles(), cuts=[48], keepExtras=True),
        work_inputs,
        runner,
    )
    assert len(runner.engine_runs()) == 1
    assert outcome.data == {
        "passes": [{"startFrame": 0, "endFrame": 95, "padFrames": 0, "file": "clay_00.mp4"}]
    }
    assert outcome.files == [
        OutputFile("clay_00.mp4", "video/mp4", work_inputs["video"].parent / "clay_00.mp4")
    ]
    saved_plan = ClayPlan.from_json(
        (work_inputs["video"].parent / "clay_plan.json").read_text(encoding="utf-8")
    )
    assert saved_plan.mode == "clay"
    assert saved_plan.cuts == (48,)
    assert saved_plan.keep_extras is True
    assert saved_plan.roles[0].colour == PALETTE[0]

    multi_passes = [
        {"startFrame": 0, "endFrame": 47, "padFrames": 8},
        {"startFrame": 40, "endFrame": 111, "padFrames": 16},
    ]
    multi_runner = ScriptedRunner()
    multi = clay_render.handle(
        make_job(roles=default_roles(), passes=multi_passes),
        work_inputs,
        multi_runner,
    )
    assert [p["file"] for p in multi.data["passes"]] == ["clay_00.mp4", "clay_01.mp4"]
    assert [f.name for f in multi.files] == ["clay_00.mp4", "clay_01.mp4"]


@_NEEDS_FFMPEG
def test_clay_mode_ignores_source_only_params(work_inputs: dict[str, Path]) -> None:
    runner = ScriptedRunner(engine=ok_engine(person_leak_frames=4))
    outcome = clay_render.handle(
        make_job(
            roles=default_roles(),
            mode="clay",
            extras=[{"key": "bystander"}],
            cleanOverlay=True,
            faceGate=True,
            faceWaivers=[{"fromFrame": 5, "toFrame": 1}],
        ),
        work_inputs,
        runner,
    )
    assert "personLeakFrames" not in outcome.data
    saved_plan = ClayPlan.from_json(
        (work_inputs["video"].parent / "clay_plan.json").read_text(encoding="utf-8")
    )
    assert saved_plan.mode == "clay"
    assert saved_plan.extra_keys == ()
    assert saved_plan.clean_overlay is False
    assert saved_plan.face_gate is False
    assert saved_plan.waivers == ()


@_NEEDS_FFMPEG
def test_source_mode_applies_tints_stages_external_masks_and_reports_person_leaks(
    source_clip: Path, tmp_path: Path
) -> None:
    video_dir = tmp_path / "video_dir"
    masks_dir = tmp_path / "masks_dir"
    video_dir.mkdir()
    masks_dir.mkdir()
    video = video_dir / "clip"
    shutil.copy(source_clip, video)
    masks = write_masks_npz(masks_dir / "masks.npz", role_count=3)

    runner = ScriptedRunner(engine=ok_engine(person_leak_frames=7))
    outcome = clay_render.handle(
        make_job(
            roles=default_roles(),
            extras=[{"key": "bystander"}],
            mode="source",
            faceGate=True,
            cleanOverlay=False,
        ),
        {"video": video, "masks": masks},
        runner,
    )
    assert outcome.data["personLeakFrames"] == 7
    saved_plan = ClayPlan.from_json((video_dir / "clay_plan.json").read_text(encoding="utf-8"))
    assert saved_plan.mode == "source"
    assert saved_plan.roles[0].colour == SINGLE_ROLE_GREY
    assert saved_plan.roles[1].colour == PALETTE[1]
    assert saved_plan.extra_keys == ("bystander",)
    assert saved_plan.masks_file == "clay_masks.npz"
    assert (video_dir / "clay_masks.npz").is_file()

    two_subjects = [
        {"key": "s1", "kind": "subject", "colour": list(PALETTE[0])},
        {"key": "s2", "kind": "subject", "colour": list(PALETTE[1])},
    ]
    masks2 = write_masks_npz(video_dir / "masks2.npz", role_count=2)
    clay_render.handle(
        make_job(roles=two_subjects, mode="source"),
        {"video": video, "masks": masks2},
        ScriptedRunner(),
    )
    plan2 = ClayPlan.from_json((video_dir / "clay_plan.json").read_text(encoding="utf-8"))
    assert (plan2.roles[0].colour, plan2.roles[1].colour) == (SOURCE_TINTS[0], SOURCE_TINTS[1])


@_NEEDS_FFMPEG
def test_source_mode_face_leak_returns_report_and_crops(work_inputs: dict[str, Path]) -> None:
    def face_leak_engine(argv: list[str]) -> subprocess.CompletedProcess[bytes]:
        work = Path(argv[argv.index("--work-dir") + 1])
        (work / "face_report.json").write_text(json.dumps({"version": 1, "tracks": []}))
        (work / "face_1.jpg").write_bytes(b"\xff\xd8\xff\xd9")
        report = ClayReport(
            status="face_leak",
            passes=(),
            person_leak_frames=3,
            message="A real person's face is visible at 0.5 s (1 face tracks).",
            first_frame=12,
            face_leak_frames=4,
            face_tracks=1,
            waived_face_frames=2,
            kept_role_name="Bottle",
            face_files=("face_report.json", "face_1.jpg"),
        )
        Path(argv[argv.index("--output") + 1]).write_text(report.to_json(), encoding="utf-8")
        return subprocess.CompletedProcess(argv, 0, b"", b"")

    outcome = clay_render.handle(
        make_job(roles=default_roles(), mode="source", faceGate=True),
        work_inputs,
        ScriptedRunner(engine=face_leak_engine),
    )
    assert outcome.data["rejected"] is True
    assert outcome.data["reason"] == "face_leak"
    assert outcome.data["faceTracks"] == 1
    assert outcome.data["keptRoleName"] == "Bottle"
    assert outcome.data["personLeakFrames"] == 3
    assert outcome.files == [
        OutputFile(
            "face_report.json",
            "application/json",
            work_inputs["video"].parent / "face_report.json",
        ),
        OutputFile(
            "face_1.jpg",
            "image/jpeg",
            work_inputs["video"].parent / "face_1.jpg",
        ),
    ]


@_NEEDS_FFMPEG
def test_engine_exit_codes_and_invalid_outputs(work_inputs: dict[str, Path]) -> None:
    with pytest.raises(TransientError):
        clay_render.handle(
            make_job(roles=default_roles()), work_inputs, ScriptedRunner(engine=exits(-9))
        )

    def killed(_argv: list[str]) -> subprocess.CompletedProcess[bytes]:
        raise ProcessKilled("watchdog")

    with pytest.raises(ProcessKilled):
        clay_render.handle(
            make_job(roles=default_roles()), work_inputs, ScriptedRunner(engine=killed)
        )

    err_unload = refused(
        ScriptedRunner(engine=exits(EXIT_UNLOADABLE, "missing weights")),
        work_inputs,
        roles=default_roles(),
    )
    assert err_unload.code == "provider_capability_unavailable"

    err_short = refused(
        ScriptedRunner(engine=exits(EXIT_CLIP_SHORT, "clip ended at 10")),
        work_inputs,
        roles=default_roles(),
    )
    assert err_short.code == "input_rejected"

    leak_report = ClayReport(
        status="body_leak",
        passes=(),
        person_leak_frames=2,
        first_frame=24,
        message="A real person's body is visible in the kept source background at 1.0 s.",
    ).to_json()
    err_leak = refused(
        ScriptedRunner(engine=exits(EXIT_LEAK_REJECTED, "stderr fallback", leak_report)),
        work_inputs,
        roles=default_roles(),
        mode="source",
    )
    assert err_leak.code == "input_rejected"
    assert "1.0 s" in err_leak.message

    err_leak_fallback = refused(
        ScriptedRunner(engine=exits(EXIT_LEAK_REJECTED, "body visible at 2.0 s")),
        work_inputs,
        roles=default_roles(),
        mode="source",
    )
    assert err_leak_fallback.code == "input_rejected"
    assert "2.0 s" in err_leak_fallback.message

    err_body_zero = refused(
        ScriptedRunner(engine=exits(0, "", leak_report)),
        work_inputs,
        roles=default_roles(),
        mode="source",
    )
    assert err_body_zero.code == "input_rejected"

    work = work_inputs["video"].parent
    err_fail = refused(
        ScriptedRunner(engine=exits(1, f"{work}/crash.py: boom\n")),
        work_inputs,
        roles=default_roles(),
    )
    assert err_fail.code == "provider_request_failed"
    assert str(work) not in err_fail.message

    assert (
        refused(
            ScriptedRunner(engine=exits(0, "", "not json {")),
            work_inputs,
            roles=default_roles(),
        ).code
        == "provider_response_invalid"
    )
    assert (
        refused(
            ScriptedRunner(engine=ok_engine(skip_mp4="clay_00.mp4")),
            work_inputs,
            roles=default_roles(),
        ).code
        == "provider_response_invalid"
    )
    assert (
        refused(
            ScriptedRunner(engine=ok_engine(empty_mp4="clay_00.mp4")),
            work_inputs,
            roles=default_roles(),
        ).code
        == "provider_response_invalid"
    )

    def missing_crop_engine(argv: list[str]) -> subprocess.CompletedProcess[bytes]:
        work_dir = Path(argv[argv.index("--work-dir") + 1])
        (work_dir / "face_report.json").write_text("{}")
        report = ClayReport(
            status="face_leak",
            passes=(),
            message="face leaked",
            face_files=("face_report.json", "face_1.jpg"),
        )
        Path(argv[argv.index("--output") + 1]).write_text(report.to_json(), encoding="utf-8")
        return subprocess.CompletedProcess(argv, 0, b"", b"")

    assert (
        refused(
            ScriptedRunner(engine=missing_crop_engine),
            work_inputs,
            roles=default_roles(),
            mode="source",
            faceGate=True,
        ).code
        == "provider_response_invalid"
    )
