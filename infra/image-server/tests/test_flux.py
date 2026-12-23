"""The FLUX engine with a fake pipeline: the call recipe is checked with no torch and no GPU."""

from __future__ import annotations

import io
import subprocess
import sys
from pathlib import Path
from types import ModuleType, SimpleNamespace
from typing import Any

import pytest

SERVER_DIR = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SERVER_DIR))

import flux_engine


class FakeImage:
    def __init__(self, tag: int) -> None:
        self.tag = tag

    def save(self, target: io.BytesIO, format: str) -> None:
        assert format == "PNG"
        target.write(b"\x89PNG\r\n\x1a\n" + bytes([self.tag]))


class FakePipeline:
    def __init__(self) -> None:
        self.calls: list[dict[str, Any]] = []

    def __call__(self, **kwargs: Any) -> Any:
        self.calls.append(kwargs)
        return type("Result", (), {"images": [FakeImage(len(self.calls))]})()


def test_pipeline_receives_the_t4_recipe() -> None:
    pipe = FakePipeline()
    seeds: list[int] = []

    def make_generator(seed: int) -> str:
        seeds.append(seed)
        return f"gen-{seed}"

    images = flux_engine.FluxEngine(pipe, make_generator).generate("a cat", 2, 1344, 768, 41)
    assert len(images) == 2
    assert all(image.startswith(b"\x89PNG") for image in images)
    assert seeds == [41, 42]
    expected = {
        "prompt": "a cat", "width": 1344, "height": 768, "num_inference_steps": 4,
        "guidance_scale": 0.0, "max_sequence_length": 256,
    }
    assert pipe.calls == [
        {**expected, "generator": "gen-41"},
        {**expected, "generator": "gen-42"},
    ]


class FakeVae:
    def __init__(self) -> None:
        self.enabled: list[str] = []

    def enable_slicing(self) -> None:
        self.enabled.append("slicing")

    def enable_tiling(self) -> None:
        self.enabled.append("tiling")


class FakeLoadedPipeline:
    def __init__(self) -> None:
        self.vae = FakeVae()
        self.placement: list[str] = []

    def to(self, device: str) -> FakeLoadedPipeline:
        self.placement.append(device)
        return self

    def enable_model_cpu_offload(self) -> None:
        self.placement.append("cpu offload")


def test_loaded_pipeline_stays_on_the_gpu(monkeypatch: pytest.MonkeyPatch) -> None:
    pipe = FakeLoadedPipeline()

    def fake_module(name: str, **members: Any) -> None:
        module = ModuleType(name)
        vars(module).update(members)
        monkeypatch.setitem(sys.modules, name, module)

    def loads(result: Any) -> Any:
        return SimpleNamespace(from_pretrained=lambda *args, **kwargs: result)

    fake_module("torch", float16="float16")
    fake_module(
        "diffusers", BitsAndBytesConfig=dict, FluxPipeline=loads(pipe),
        FluxTransformer2DModel=loads("transformer"),
    )
    fake_module("transformers", BitsAndBytesConfig=dict, T5EncoderModel=loads("t5"))

    flux_engine.load_flux_engine()

    assert pipe.placement == ["cuda"]
    assert pipe.vae.enabled == ["slicing", "tiling"]


def test_default_model_id_and_env_override(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("IMAGE_SERVER_MODEL", raising=False)
    assert flux_engine.model_id() == "black-forest-labs/FLUX.1-schnell"
    monkeypatch.setenv("IMAGE_SERVER_MODEL", "org/other")
    assert flux_engine.model_id() == "org/other"


def test_fixture_mode_imports_no_torch_or_diffusers() -> None:
    code = (
        f"import sys; sys.path.insert(0, {str(SERVER_DIR)!r}); import server; "
        "server.FixtureEngine().generate('x', 1, 64, 64, 1); "
        "heavy = ('torch', 'diffusers', 'transformers', 'flux_engine'); "
        "bad = [m for m in heavy if m in sys.modules]; "
        "assert not bad, bad"
    )
    subprocess.run([sys.executable, "-I", "-c", code], check=True)
