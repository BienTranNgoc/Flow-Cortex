"""The capabilities this worker runs. An unknown capability is refused, never defaulted."""

from __future__ import annotations

from ..errors import PermanentError
from . import (
    Handler,
    HandlerOutcome,
    OutputFile,
    align_audio,
    compose_dub,
    extract_audio,
    probe,
    render_video,
    separate_audio,
    transcribe,
)

__all__ = [
    "HANDLERS",
    "Handler",
    "HandlerOutcome",
    "OutputFile",
    "resolve"
    ]

HANDLERS: dict[str, Handler] = {
    "probe": probe.handle,
    "extract_audio": extract_audio.handle,
    "align_audio": align_audio.handle,
    "render_video": render_video.handle,
    "transcribe": transcribe.handle,
    "separate_audio": separate_audio.handle,
    "compose_dub": compose_dub.handle,
    }


def resolve(capability: str) -> Handler:
    try:
        return HANDLERS[capability]
    except KeyError:
        raise PermanentError(
            "contract_violation", f"capability {capability!r} is not registered"
        ) from None
