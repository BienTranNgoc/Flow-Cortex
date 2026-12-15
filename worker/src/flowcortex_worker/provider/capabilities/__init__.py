"""Provider capability dispatcher and shared execution contracts."""

from __future__ import annotations

from typing import cast

from ..contracts.provider_job import ProviderJob
from .checkpoints import _store_video_task
from .mc_media import _generate_keyframe, _lipsync_video
from .media_helpers import (
    _normalize_video,
    _resolve_reference_images,
    _speech_idempotency_key,
    _video_idempotency_key,
)
from .script_storyboard import _generate_script, _generate_storyboard
from .speech import _generate_speech
from .types import (
    AnyAdapter,
    AnyJob,
    ExecutionContext,
    Handler,
    ObjectStore,
    ProviderFile,
    ProviderOutcome,
    UnsupportedCapability,
)
from .video import _generate_video

__all__ = [
    "AnyAdapter",
    "AnyJob",
    "ExecutionContext",
    "Handler",
    "ObjectStore",
    "ProviderFile",
    "ProviderOutcome",
    "UnsupportedCapability",
    "_normalize_video",
    "_resolve_reference_images",
    "_speech_idempotency_key",
    "_store_video_task",
    "_video_idempotency_key",
    "execute",
]


def execute(
    job: ProviderJob,
    adapter: AnyAdapter,
    context: ExecutionContext,
) -> ProviderOutcome:
    request = job.root
    key = (request.capability, request.params.profile)
    try:
        handler = _CAPABILITIES[key]
    except KeyError as exc:
        raise UnsupportedCapability(f"Unsupported provider capability/profile: {key}") from exc
    return handler(request, adapter, context)


_CAPABILITIES: dict[tuple[str, str], Handler] = cast(
    dict[tuple[str, str], Handler],
    {
        ("generate_script", "product_ad_v1"): _generate_script,
        ("generate_storyboard", "product_ad_storyboard_v1"): _generate_storyboard,
        ("generate_speech", "vi_voice_v1"): _generate_speech,
        ("generate_keyframe", "vertical_ad_keyframe_v1"): _generate_keyframe,
        ("generate_video", "vertical_ad_clip_v1"): _generate_video,
        ("generate_video", "vertical_ad_clip_v2"): _generate_video,
        ("lipsync_video", "vertical_ad_lipsync_v1"): _lipsync_video,
    },
)
