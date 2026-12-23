"""Speech generation capability handler."""

from __future__ import annotations

import json
from typing import cast

from ..adapter import SpeechAdapter, SpeechIdentity, SpeechRequest
from ..contracts.provider_job import (
    GenerateScriptJob,
    GenerateSpeechJob,
    GenerateStoryboardJob,
    GenerateVideoJob,
)
from ..edge_adapter import resolve_edge_voice
from ..speech_wav import make_music_only_wav, split_mc_script_segments
from ..vieneu_adapter import VieneuSpeechAdapter
from .checkpoints import _reuse_existing_artifact
from .media_helpers import _speech_idempotency_key
from .types import ExecutionContext, ProviderFile, ProviderOutcome, UnsupportedCapability


def _resolve_speech_identity(base: SpeechIdentity, request: SpeechRequest) -> SpeechIdentity:
    if base.provider not in {"azure", "edge"}:
        return base
    resolved_voice = resolve_edge_voice(request, base.voice)
    return SpeechIdentity(base.provider, resolved_voice, base.speed, base.sample_rate)


def _primary_speech_identity(
    adapter: SpeechAdapter, request: SpeechRequest, context: ExecutionContext
) -> SpeechIdentity:
    inner = getattr(adapter, "speech_adapter", adapter)
    if isinstance(inner, VieneuSpeechAdapter):
        # Only the service's voice list tells whether the requested voice will be used.
        return inner.speech_identity_for(request, context.abort)
    return _resolve_speech_identity(adapter.speech_identity(), request)


def _fallback_speech_identity(adapter: SpeechAdapter) -> SpeechIdentity | None:
    getter = getattr(adapter, "fallback_speech_identity", None)
    if callable(getter):
        return cast(SpeechIdentity, getter())
    inner = getattr(adapter, "speech_adapter", None)
    inner_getter = getattr(inner, "fallback_speech_identity", None) if inner is not None else None
    if callable(inner_getter):
        return cast(SpeechIdentity, inner_getter())
    return None


def _generate_speech(
    job: GenerateScriptJob | GenerateStoryboardJob | GenerateSpeechJob | GenerateVideoJob,
    adapter: SpeechAdapter,
    context: ExecutionContext,
) -> ProviderOutcome:
    if not isinstance(job, GenerateSpeechJob):
        raise UnsupportedCapability("generate_speech received the wrong job shape")
    payload = job.params.payload
    if payload.audioMode == "music_only" and payload.templateId != "mc-v1":
        silent_wav = make_music_only_wav(10_000)
        silent_identity = SpeechIdentity("silent", "music-only", "+0%", 24_000)
        silent_req = SpeechRequest(payload.script, payload.sourceRevisionId)
        data = {
            "profile": silent_req.profile,
            "durationMs": 10_000,
            "provider": silent_identity.provider,
            "voice": silent_identity.voice,
            "speed": silent_identity.speed,
            "sourceRevisionId": str(silent_req.source_revision_id),
            "idempotencyKey": _speech_idempotency_key(silent_req, silent_identity),
            "format": "wav",
        }
        manifest = json.dumps(data, ensure_ascii=False, sort_keys=True).encode()
        return ProviderOutcome(
            data=data,
            files=(
                ProviderFile("speech.wav", "audio/wav", silent_wav),
                ProviderFile("manifest.json", "application/json", manifest),
            ),
        )
    mc_hook = payload.mcHookScript
    product_close = payload.productCloseScript
    if payload.templateId == "mc-v1" and not mc_hook and not product_close:
        inferred = split_mc_script_segments(payload.script)
        if inferred is not None:
            mc_hook, product_close = inferred
    request = SpeechRequest(
        payload.script,
        payload.sourceRevisionId,
        voice=payload.voice,
        voice_gender=payload.voiceGender,
        mc_hook_script=mc_hook,
        product_close_script=product_close,
    )
    identity = _primary_speech_identity(adapter, request, context)
    fallback_base = _fallback_speech_identity(adapter)
    fallback_identity = (
        _resolve_speech_identity(fallback_base, request)
        if fallback_base is not None
        else None
    )
    reused = _reuse_existing_artifact(context, request, identity)
    if reused is None and fallback_identity is not None:
        reused = _reuse_existing_artifact(context, request, fallback_identity)
    if reused is not None:
        return reused
    speech = adapter.generate_speech(request, context.abort)
    if (speech.provider, speech.voice, speech.speed) == (
        identity.provider,
        identity.voice,
        identity.speed,
    ):
        effective_identity = identity
    elif fallback_identity is not None and (speech.provider, speech.voice, speech.speed) == (
        fallback_identity.provider,
        fallback_identity.voice,
        fallback_identity.speed,
    ):
        effective_identity = fallback_identity
    else:
        raise ValueError("speech adapter returned an identity different from its configuration")
    data = {
        "profile": request.profile,
        "durationMs": speech.duration_ms,
        "provider": speech.provider,
        "voice": speech.voice,
        "speed": speech.speed,
        "sourceRevisionId": str(request.source_revision_id),
        "idempotencyKey": _speech_idempotency_key(request, effective_identity),
        "format": "wav",
    }
    manifest = json.dumps(data, ensure_ascii=False, sort_keys=True).encode()
    return ProviderOutcome(
        data=data,
        files=(
            ProviderFile("speech.wav", speech.mime, speech.body),
            ProviderFile("manifest.json", "application/json", manifest),
        ),
    )
