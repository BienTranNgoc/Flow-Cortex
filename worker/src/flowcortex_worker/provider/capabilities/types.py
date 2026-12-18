"""Shared types and protocols for provider capability handlers."""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass, field
from typing import Any, Protocol

from ...contracts.media_progress import VendorTaskReport, VendorWait
from ..adapter import (
    KeyframeAdapter,
    LipsyncAdapter,
    ScriptAdapter,
    SpeechAdapter,
    VideoAdapter,
)
from ..contracts.provider_job import (
    GenerateKeyframeJob,
    GenerateScriptJob,
    GenerateSpeechJob,
    GenerateStoryboardJob,
    GenerateVideoJob,
    LipsyncVideoJob,
)
from ..control import ControlClient
from ..vendor_jobs import ProbeRegistry

_CLIP_FILENAME = "clip.mp4"


class UnsupportedCapability(ValueError):
    pass


@dataclass(frozen=True)
class ProviderFile:
    name: str
    mime: str
    body: bytes
    stored: bool = False


@dataclass(frozen=True)
class ProviderOutcome:
    data: dict[str, Any]
    files: tuple[ProviderFile, ...] = ()


class ObjectStore(Protocol):
    def head_object(self, bucket: str, key: str) -> dict[str, Any] | None: ...

    def fetch_bytes(self, bucket: str, key: str, abort: Any) -> bytes: ...

    def put(self, key: str, body: bytes, mime: str, abort: Any) -> int: ...

    def presigned_get_url(self, bucket: str, key: str, *, expires_seconds: int = ...) -> str: ...


def _discard_report(report: VendorTaskReport) -> None:
    return None


def _discard_wait(wait: VendorWait) -> None:
    return None


@dataclass(frozen=True)
class ExecutionContext:
    storage: ObjectStore
    bucket: str
    output_prefix: str
    abort: Any
    report: Callable[[VendorTaskReport], None] = _discard_report
    # Where a video adapter says its vendor job waits (queue place, machine start, rendering).
    report_wait: Callable[[VendorWait], None] = _discard_wait
    probes: ProbeRegistry = field(default_factory=dict)
    control: ControlClient | None = None
    deadline_monotonic: float | None = None


AnyJob = (
    GenerateScriptJob
    | GenerateStoryboardJob
    | GenerateSpeechJob
    | GenerateKeyframeJob
    | GenerateVideoJob
    | LipsyncVideoJob
)
AnyAdapter = ScriptAdapter | SpeechAdapter | VideoAdapter | KeyframeAdapter | LipsyncAdapter

Handler = Callable[
    [
        AnyJob,
        AnyAdapter,
        ExecutionContext,
    ],
    ProviderOutcome,
]
