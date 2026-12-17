"""engines.device: FLOWCORTEX_TORCH_DEVICE resolution, and that every torch engine uses it."""

from __future__ import annotations

import re
from pathlib import Path
from types import SimpleNamespace
from typing import Any

import pytest

from flowcortex_worker.engines import device
from flowcortex_worker.engines.device import ENV_VAR, DeviceUnavailable, torch_device

ENGINES = Path(device.__file__).parent


def fake_torch(cuda: bool) -> Any:
    return SimpleNamespace(cuda=SimpleNamespace(is_available=lambda: cuda))


@pytest.mark.parametrize(
    ("value", "cuda", "expected"),
    [
        (None, False, "cpu"),
        (None, True, "cuda"),
        ("", True, "cuda"),
        ("auto", False, "cpu"),
        ("auto", True, "cuda"),
        ("cpu", True, "cpu"),
        ("cpu", False, "cpu"),
        ("cuda", True, "cuda"),
        ("  CUDA ", True, "cuda"),
        (" Auto\n", False, "cpu"),
        ("CPU", True, "cpu"),
    ],
)
def test_resolves_device(
    monkeypatch: pytest.MonkeyPatch, value: str | None, cuda: bool, expected: str
) -> None:
    if value is None:
        monkeypatch.delenv(ENV_VAR, raising=False)
    else:
        monkeypatch.setenv(ENV_VAR, value)
    assert torch_device(fake_torch(cuda)) == expected


def test_cuda_requested_without_gpu_is_refused(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv(ENV_VAR, "cuda")
    with pytest.raises(DeviceUnavailable, match=rf"{ENV_VAR}='cuda'"):
        torch_device(fake_torch(False))


@pytest.mark.parametrize("value", ["gpu", "cuda:0", "mps", "1"])
def test_unknown_value_is_refused(monkeypatch: pytest.MonkeyPatch, value: str) -> None:
    monkeypatch.setenv(ENV_VAR, value)
    with pytest.raises(DeviceUnavailable, match=ENV_VAR):
        torch_device(fake_torch(True))


@pytest.mark.parametrize(
    "name", ["separate", "track_roles", "beats", "role_suggest", "clay_render"]
)
def test_engine_resolves_device_through_helper(name: str) -> None:
    source = (ENGINES / f"{name}.py").read_text(encoding="utf-8")
    assert "torch_device(" in source
    # No engine may pin a device or probe CUDA on its own again.
    assert not re.search(r"\bdevice=[\"']cpu[\"']", source)
    assert "cuda.is_available" not in source
