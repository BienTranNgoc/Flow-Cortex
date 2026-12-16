"""The audio children refuse any path that leaves their work directory, before any load."""

from __future__ import annotations

import os
import sys
from collections.abc import Callable
from dataclasses import dataclass
from pathlib import Path
from types import ModuleType
from typing import Any

import pytest

from flowcortex_worker.engines import EXIT_UNLOADABLE, beats, separate, speakers
from flowcortex_worker.engines.device import ENV_VAR


def module(name: str, **attrs: Any) -> ModuleType:
    made = ModuleType(name)
    for key, value in attrs.items():
        setattr(made, key, value)
    return made


def install(monkeypatch: pytest.MonkeyPatch, *modules: ModuleType) -> None:
    for made in modules:
        monkeypatch.setitem(sys.modules, made.__name__, made)


def unreadable(*args: Any, **kwargs: Any) -> Any:
    raise RuntimeError("fake library: no real audio here")


@dataclass(frozen=True)
class Engine:
    name: str
    main: Callable[[list[str]], int]
    output_flag: str
    models_flag: str | None
    fakes: Callable[[], list[ModuleType]]

    def argv(
        self,
        work: Path | None,
        *,
        source: Path,
        output: Path,
        models: Path | None = None,
    ) -> list[str]:
        out = ["--input", str(source), self.output_flag, str(output)]
        if work is not None:
            out += ["--work-dir", str(work)]
        if models is not None and self.models_flag:
            out += [self.models_flag, str(models)]
        return out


def beats_fakes() -> list[ModuleType]:
    return [
        module("torch"),
        module("librosa"),
        module("soundfile"),
        module("beat_this"),
        module("beat_this.inference", Audio2Beats=unreadable),
    ]


def separate_fakes() -> list[ModuleType]:
    return [
        module("torch"),
        module("soundfile"),
        module("demucs"),
        module("demucs.apply", apply_model=None),
        module("demucs.pretrained", get_model=unreadable),
    ]


def speakers_fakes() -> list[ModuleType]:
    return [module("sherpa_onnx"), module("soundfile", read=unreadable)]


ENGINES = [
    Engine("beats", beats.main, "--output", "--checkpoint", beats_fakes),
    Engine("separate", separate.main, "--output-dir", None, separate_fakes),
    Engine("speakers", speakers.main, "--output", "--models-dir", speakers_fakes),
]
EVERY = pytest.mark.parametrize("engine", ENGINES, ids=lambda engine: engine.name)
WITH_MODELS = pytest.mark.parametrize(
    "engine", [e for e in ENGINES if e.models_flag], ids=lambda engine: engine.name
)


@pytest.fixture(autouse=True)
def fake_runtime(monkeypatch: pytest.MonkeyPatch) -> None:
    # os.sched_getaffinity does not exist on Windows. An unknown device (or a fake library that
    # cannot read) stops every engine right after its path checks, so an accepted argument list
    # ends in EXIT_UNLOADABLE and never reaches real work.
    monkeypatch.setattr(os, "sched_getaffinity", lambda pid: {0}, raising=False)
    monkeypatch.setenv(ENV_VAR, "gpu")


@pytest.fixture
def work(tmp_path: Path) -> Path:
    directory = tmp_path / "work"
    directory.mkdir()
    (directory / "in.wav").write_bytes(b"x")
    return directory


@pytest.fixture
def outside(tmp_path: Path) -> Path:
    directory = tmp_path / "outside"
    directory.mkdir()
    (directory / "in.wav").write_bytes(b"x")
    return directory


@pytest.fixture
def model_root(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> Path:
    root = tmp_path / "models"
    root.mkdir()
    monkeypatch.setattr(beats, "MODEL_ROOT", root, raising=False)
    monkeypatch.setattr(speakers, "MODEL_ROOT", root, raising=False)
    return root


def symlink(link: Path, target: Path) -> None:
    try:
        link.symlink_to(target)
    except (OSError, NotImplementedError) as unsupported:
        pytest.skip(f"this OS cannot create symlinks here: {unsupported!r}")


def output_in(work: Path) -> Path:
    return work / "result"


def refused(
    engine: Engine, argv: list[str], capsys: pytest.CaptureFixture[str], reason: str
) -> None:
    with pytest.raises(SystemExit) as stopped:
        engine.main(argv)
    assert stopped.value.code == 2
    assert reason in capsys.readouterr().err


@EVERY
def test_an_input_with_parent_segments_is_refused(
    engine: Engine, work: Path, outside: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    sneaky = work / ".." / "outside" / "in.wav"
    refused(engine, engine.argv(work, source=sneaky, output=output_in(work)), capsys, "'..'")


@EVERY
def test_an_output_with_parent_segments_is_refused(
    engine: Engine, work: Path, outside: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    sneaky = work / ".." / "outside" / "result"
    refused(engine, engine.argv(work, source=work / "in.wav", output=sneaky), capsys, "'..'")
    assert not (outside / "result").exists()


@EVERY
def test_an_absolute_input_outside_the_work_directory_is_refused(
    engine: Engine, work: Path, outside: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    argv = engine.argv(work, source=outside / "in.wav", output=output_in(work))
    refused(engine, argv, capsys, "outside the allowed directories")


@EVERY
def test_an_absolute_output_outside_the_work_directory_is_refused(
    engine: Engine, work: Path, outside: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    argv = engine.argv(work, source=work / "in.wav", output=outside / "result")
    refused(engine, argv, capsys, "outside the allowed directories")
    assert not (outside / "result").exists()


@EVERY
def test_an_input_symlink_leaving_the_work_directory_is_refused(
    engine: Engine, work: Path, outside: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    link = work / "link.wav"
    symlink(link, outside / "in.wav")
    refused(
        engine,
        engine.argv(work, source=link, output=output_in(work)),
        capsys,
        "outside the allowed directories",
    )


@EVERY
def test_an_output_symlink_leaving_the_work_directory_is_refused(
    engine: Engine, work: Path, outside: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    link = work / "result"
    symlink(link, outside / "result")
    refused(
        engine,
        engine.argv(work, source=work / "in.wav", output=link),
        capsys,
        "outside the allowed directories",
    )
    assert not (outside / "result").exists()


@EVERY
def test_a_missing_work_directory_argument_is_an_argparse_error(
    engine: Engine, work: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    argv = engine.argv(None, source=work / "in.wav", output=output_in(work))
    refused(engine, argv, capsys, "--work-dir")


@EVERY
def test_a_new_output_inside_the_work_directory_reaches_the_load(
    engine: Engine, monkeypatch: pytest.MonkeyPatch, work: Path
) -> None:
    argv = engine.argv(work, source=work / "in.wav", output=output_in(work))
    assert not output_in(work).exists()
    install(monkeypatch, *engine.fakes())

    assert engine.main(argv) == EXIT_UNLOADABLE
    assert not output_in(work).exists()


@WITH_MODELS
def test_a_model_path_under_the_model_root_is_accepted(
    engine: Engine, monkeypatch: pytest.MonkeyPatch, work: Path, model_root: Path
) -> None:
    models = model_root / "sub" / "final0.ckpt"
    argv = engine.argv(work, source=work / "in.wav", output=output_in(work), models=models)
    install(monkeypatch, *engine.fakes())

    assert engine.main(argv) == EXIT_UNLOADABLE


@WITH_MODELS
def test_a_model_path_inside_the_work_directory_is_accepted(
    engine: Engine, monkeypatch: pytest.MonkeyPatch, work: Path, model_root: Path
) -> None:
    models = work / "final0.ckpt"
    argv = engine.argv(work, source=work / "in.wav", output=output_in(work), models=models)
    install(monkeypatch, *engine.fakes())

    assert engine.main(argv) == EXIT_UNLOADABLE


@WITH_MODELS
def test_a_model_path_outside_both_roots_is_refused(
    engine: Engine,
    work: Path,
    outside: Path,
    model_root: Path,
    capsys: pytest.CaptureFixture[str],
) -> None:
    argv = engine.argv(
        work, source=work / "in.wav", output=output_in(work), models=outside / "final0.ckpt"
    )
    refused(engine, argv, capsys, "outside the allowed directories")
