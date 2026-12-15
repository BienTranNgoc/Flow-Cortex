"""Torch device choice for the engine children, from `FLOWCORTEX_TORCH_DEVICE`.

`auto` (also unset or empty) is `cuda` when torch sees a GPU and `cpu` otherwise; the worker
images ship CPU-only torch, so `auto` is `cpu` there. `cpu` always runs on the CPU. `cuda`
refuses to run when no GPU is visible rather than quietly falling back.
"""

from __future__ import annotations

import os
from typing import Any

ENV_VAR = "FLOWCORTEX_TORCH_DEVICE"
CHOICES = ("auto", "cpu", "cuda")


class DeviceUnavailable(ValueError):
    """The configured torch device is unknown or not present on this machine."""


def torch_device(torch: Any) -> str:
    """`"cpu"` or `"cuda"` for `torch`, as `FLOWCORTEX_TORCH_DEVICE` asks."""
    raw = os.environ.get(ENV_VAR, "")
    choice = raw.strip().lower() or "auto"
    if choice not in CHOICES:
        raise DeviceUnavailable(f"{ENV_VAR}={raw!r} is not one of {', '.join(CHOICES)}")
    if choice == "cuda" and not torch.cuda.is_available():
        raise DeviceUnavailable(f"{ENV_VAR}={raw.strip()!r} but torch sees no CUDA device")
    if choice == "auto":
        return "cuda" if torch.cuda.is_available() else "cpu"
    return choice
