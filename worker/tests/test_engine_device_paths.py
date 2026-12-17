"""FLOWCORTEX_TORCH_DEVICE through each engine's real load path, with fake heavy libraries."""

from __future__ import annotations

import os
import sys
from collections.abc import Callable
from pathlib import Path
from types import ModuleType, SimpleNamespace
from typing import Any

import pytest

from flowcortex_worker.engines import EXIT_UNLOADABLE, beats, role_suggest, separate, track_roles
from flowcortex_worker.engines.clay_render import SAM2_CHECKPOINT, LocalClayEngines, UnloadableError
from flowcortex_worker.engines.device import ENV_VAR
from flowcortex_worker.trend_studio.tracking import PlanMark, PlanObject, TrackPlan

BAD_DEVICES = ["gpu", "cuda"]  # an unknown name, and cuda on a machine without one


def module(name: str, **attrs: Any) -> ModuleType:
    made = ModuleType(name)
    for key, value in attrs.items():
        setattr(made, key, value)
    return made


def install(monkeypatch: pytest.MonkeyPatch, *modules: ModuleType) -> None:
    for made in modules:
        monkeypatch.setitem(sys.modules, made.__name__, made)


def fake_torch() -> ModuleType:
    return module(
        "torch",
        cuda=SimpleNamespace(is_available=lambda: False),
        set_num_threads=lambda count: None,
        get_num_threads=lambda: 1,
    )


@pytest.fixture(autouse=True)
def one_cpu(monkeypatch: pytest.MonkeyPatch) -> None:
    # os.sched_getaffinity does not exist on Windows.
    monkeypatch.setattr(os, "sched_getaffinity", lambda pid: {0}, raising=False)


def assert_refused(code: int, capsys: pytest.CaptureFixture[str]) -> None:
    assert code == EXIT_UNLOADABLE == 3
    assert ENV_VAR in capsys.readouterr().err


@pytest.mark.parametrize("value", BAD_DEVICES)
def test_separate_refuses_the_device(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path, capsys: pytest.CaptureFixture[str], value: str
) -> None:
    def never_loaded(name: str) -> Any:
        raise AssertionError("the model must not load on a refused device")

    monkeypatch.setenv(ENV_VAR, value)
    install(
        monkeypatch,
        fake_torch(),
        module("soundfile"),
        module("demucs"),
        module("demucs.apply", apply_model=None),
        module("demucs.pretrained", get_model=never_loaded),
    )
    code = separate.main(
        [
            "--input",
            str(tmp_path / "in.wav"),
            "--output-dir",
            str(tmp_path),
            "--work-dir",
            str(tmp_path),
        ]
    )
    assert_refused(code, capsys)


@pytest.mark.parametrize("value", BAD_DEVICES)
def test_beats_refuses_the_device(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path, capsys: pytest.CaptureFixture[str], value: str
) -> None:
    def never_built(**kwargs: Any) -> Any:
        raise AssertionError("the tracker must not be built on a refused device")

    monkeypatch.setenv(ENV_VAR, value)
    install(
        monkeypatch,
        fake_torch(),
        module("librosa"),
        module("soundfile"),
        module("beat_this"),
        module("beat_this.inference", Audio2Beats=never_built),
    )
    checkpoint = tmp_path / "final0.ckpt"
    checkpoint.write_bytes(b"x")
    code = beats.main(
        [
            "--input",
            str(tmp_path / "in.wav"),
            "--output",
            str(tmp_path / "out.json"),
            "--checkpoint",
            str(checkpoint),
            "--work-dir",
            str(tmp_path),
        ]
    )
    assert_refused(code, capsys)


@pytest.mark.parametrize("value", BAD_DEVICES)
def test_role_suggest_refuses_the_device(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path, capsys: pytest.CaptureFixture[str], value: str
) -> None:
    class Processor:
        @staticmethod
        def from_pretrained(path: Path, **kwargs: Any) -> object:
            return object()

    class Detector:
        @staticmethod
        def from_pretrained(path: Path, **kwargs: Any) -> Any:
            raise AssertionError("the model must not load on a refused device")

    monkeypatch.setenv(ENV_VAR, value)
    install(
        monkeypatch,
        fake_torch(),
        module("PIL"),
        module("PIL.Image"),
        module(
            "transformers", RTDetrForObjectDetection=Detector, RTDetrImageProcessor=Processor
        ),
    )
    model_dir = tmp_path / "model"
    model_dir.mkdir()
    code = role_suggest.main(
        [
            "--model-dir",
            str(model_dir),
            "--work-dir",
            str(tmp_path),
            "--output",
            str(tmp_path / "out.json"),
            str(tmp_path / "frame.jpg"),
        ]
    )
    assert_refused(code, capsys)


@pytest.mark.parametrize("value", BAD_DEVICES)
def test_track_roles_refuses_the_device(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path, capsys: pytest.CaptureFixture[str], value: str
) -> None:
    class Hydra(Exception):
        pass

    def never_built(*args: Any, **kwargs: Any) -> Any:
        raise AssertionError("SAM 2 must not be built on a refused device")

    monkeypatch.setenv(ENV_VAR, value)
    install(
        monkeypatch,
        fake_torch(),
        module("hydra"),
        module("hydra.errors", HydraException=Hydra),
        module("sam2"),
        module("sam2.build_sam", build_sam2_video_predictor=never_built),
    )
    plan = TrackPlan(
        64,
        48,
        4,
        4,
        ("a",),
        ((0,),),
        (PlanObject("a", 0, 0, 0, 4, (PlanMark(0, ((10.0, 10.0),), None, ()),)),),
    )
    (tmp_path / "plan.json").write_text(plan.to_json(), encoding="utf-8")
    model_dir = tmp_path / "sam2"
    model_dir.mkdir()
    (model_dir / track_roles.CHECKPOINT).write_bytes(b"x")
    code = track_roles.main(
        [
            "--model-dir",
            str(model_dir),
            "--work-dir",
            str(tmp_path),
            "--plan",
            str(tmp_path / "plan.json"),
            "--output",
            str(tmp_path / "out.json"),
            "--masks",
            str(tmp_path / "masks.bin"),
        ]
    )
    assert_refused(code, capsys)


def clay_engines(tmp_path: Path) -> LocalClayEngines:
    depth, detector, sam2 = tmp_path / "depth", tmp_path / "detector", tmp_path / "sam2"
    for directory in (depth, detector, sam2):
        directory.mkdir()
    (sam2 / SAM2_CHECKPOINT).write_bytes(b"x")
    return LocalClayEngines(depth_dir=depth, detector_dir=detector, sam2_dir=sam2)


def install_clay_fakes(monkeypatch: pytest.MonkeyPatch) -> None:
    class FromPretrained:
        @staticmethod
        def from_pretrained(path: Path, **kwargs: Any) -> Any:
            raise AssertionError("a model must not load on a refused device")

    class Hydra(Exception):
        pass

    install(
        monkeypatch,
        fake_torch(),
        module("hydra"),
        module("hydra.errors", HydraException=Hydra),
        module("sam2"),
        module("sam2.build_sam", build_sam2=None),
        module("sam2.sam2_image_predictor", SAM2ImagePredictor=None),
        module(
            "transformers",
            AutoImageProcessor=FromPretrained,
            AutoModelForDepthEstimation=FromPretrained,
            RTDetrForObjectDetection=FromPretrained,
            RTDetrImageProcessor=FromPretrained,
        ),
    )


@pytest.mark.parametrize("value", BAD_DEVICES)
@pytest.mark.parametrize("ensure", ["_ensure_depth", "_ensure_people"])
def test_clay_render_refuses_the_device(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path, ensure: str, value: str
) -> None:
    monkeypatch.setenv(ENV_VAR, value)
    install_clay_fakes(monkeypatch)
    engines = clay_engines(tmp_path)
    load: Callable[[], Any] = getattr(engines, ensure)
    with pytest.raises(UnloadableError, match=ENV_VAR):
        load()
