"""MC keyframe compositing and lip-sync capability handlers."""

from __future__ import annotations

import hashlib
import json
from typing import Any

from ...errors import PermanentError
from ..adapter import (
    FixtureProviderAdapter,
    KeyframeAdapter,
    KeyframeRequest,
    LipsyncAdapter,
    LipsyncRequest,
)
from ..contracts.provider_job import (
    GenerateKeyframeJob,
    LipsyncVideoJob,
    VendorCandidate,
    VendorLedger,
)
from ..speech_wav import extract_mc_end_ms, trim_wav
from ..vendor_jobs import select_attach
from .checkpoints import (
    _load_task_checkpoint,
    _load_task_checkpoint_any,
    _report_running_vendor_task,
    _report_verdict,
    _store_task_checkpoint,
)
from .media_helpers import _fetch_reference_images, _probe_duration_seconds
from .types import (
    _CLIP_FILENAME,
    AnyJob,
    ExecutionContext,
    ProviderFile,
    ProviderOutcome,
    UnsupportedCapability,
)


def _resolve_keyframe_task(
    adapter: KeyframeAdapter,
    request: KeyframeRequest,
    context: ExecutionContext,
    ledger: VendorLedger | None,
    idempotency_key: str,
    provider: str,
    model: str,
) -> str:
    task_id = _load_task_checkpoint(context, idempotency_key, provider, model)
    if task_id is not None:
        return task_id
    attached: VendorCandidate | None = None
    if ledger is not None:
        attached = select_attach(
            ledger.candidates,
            idempotency_key,
            context.probes,
            lambda candidate, status: _report_verdict(context, candidate, status),
        )
    if attached is not None:
        task_id = attached.vendorJobId
    else:
        task_id = adapter.submit_keyframe(request)
        if ledger is not None:
            _report_running_vendor_task(
                context,
                ledger,
                provider=provider,
                model=model,
                fingerprint=idempotency_key,
                task_id=task_id,
            )
    _store_task_checkpoint(context, task_id, idempotency_key, provider, model)
    return task_id


def _generate_keyframe(
    job: AnyJob,
    adapter: KeyframeAdapter,
    context: ExecutionContext,
) -> ProviderOutcome:
    if not isinstance(job, GenerateKeyframeJob):
        raise UnsupportedCapability("generate_keyframe received the wrong job shape")
    payload = job.params.payload
    images = _fetch_reference_images(job, context, max_images=5)
    request = KeyframeRequest(
        prompt=payload.prompt,
        source_revision_id=payload.sourceRevisionId,
        reference_images=images,
        scene_preset=payload.scenePreset,
        scene_note=payload.sceneNote,
    )
    is_fixture = isinstance(adapter, FixtureProviderAdapter) or isinstance(
        getattr(adapter, "keyframe_adapter", None), FixtureProviderAdapter
    )
    provider = "fixture" if is_fixture else "seedream"
    model = "flowcortex-fixture-v1" if is_fixture else "bytedance/seedream-4"
    image_digest = hashlib.sha256(
        b"\0".join(hashlib.sha256(img).digest() for img in images)
    ).hexdigest()
    idempotency_key = hashlib.sha256(
        "\0".join(
            (
                str(payload.sourceRevisionId),
                job.params.profile,
                payload.scenePreset or "",
                payload.sceneNote or "",
                hashlib.sha256(payload.prompt.encode()).hexdigest(),
                image_digest,
            )
        ).encode()
    ).hexdigest()
    ledger = job.vendorLedger
    task_id = _resolve_keyframe_task(
        adapter, request, context, ledger, idempotency_key, provider, model
    )
    artifact = adapter.await_keyframe(task_id, context.abort)
    data: dict[str, Any] = {
        "profile": job.params.profile,
        "provider": provider,
        "model": model,
        "width": artifact.width,
        "height": artifact.height,
        "aspectRatio": "9:16",
        "format": "jpg",
        "sourceRevisionId": str(payload.sourceRevisionId),
        "idempotencyKey": idempotency_key,
        "providerTaskId": artifact.provider_task_id,
    }
    if ledger is not None:
        data["fingerprint"] = idempotency_key
        data["requestKey"] = ledger.requestKey
    manifest = json.dumps(data, ensure_ascii=False, sort_keys=True).encode()
    return ProviderOutcome(
        data=data,
        files=(
            ProviderFile("keyframe.jpg", artifact.mime, artifact.body),
            ProviderFile("manifest.json", "application/json", manifest),
        ),
    )


def _prepare_lipsync_audio(audio_bytes: bytes, effective_duration: int) -> tuple[float, bytes]:
    mc_end_ms = extract_mc_end_ms(audio_bytes)
    if mc_end_ms is None:
        clip_duration_s = float(effective_duration)
        return clip_duration_s, trim_wav(audio_bytes, round(clip_duration_s * 1000))
    if mc_end_ms > effective_duration * 1000:
        raise PermanentError(
            "contract_violation",
            f"MC speech segment ({mc_end_ms} ms) exceeds requested lip-sync duration "
            f"({effective_duration} s)",
        )
    clip_duration_s = round(max(2.0, mc_end_ms / 1000.0), 3)
    return clip_duration_s, trim_wav(audio_bytes, mc_end_ms)


def _resolve_lipsync_task(
    adapter: LipsyncAdapter,
    request: LipsyncRequest,
    context: ExecutionContext,
    ledger: VendorLedger | None,
    idempotency_key: str,
    legacy_idempotency_key: str,
    provider: str,
    model: str,
) -> tuple[str, str]:
    loaded = _load_task_checkpoint_any(
        context, (idempotency_key, legacy_idempotency_key), provider, model
    )
    if loaded is not None:
        return loaded
    active_key = idempotency_key
    attached: VendorCandidate | None = None
    if ledger is not None:
        attached = select_attach(
            ledger.candidates,
            idempotency_key,
            context.probes,
            lambda candidate, status: _report_verdict(context, candidate, status),
        )
        if attached is None and legacy_idempotency_key != idempotency_key:
            attached = select_attach(
                ledger.candidates,
                legacy_idempotency_key,
                context.probes,
                lambda candidate, status: _report_verdict(context, candidate, status),
            )
            if attached is not None:
                active_key = legacy_idempotency_key
    if attached is not None:
        task_id = attached.vendorJobId
    else:
        task_id = adapter.submit_lipsync(request, context.abort)
        if ledger is not None:
            _report_running_vendor_task(
                context,
                ledger,
                provider=provider,
                model=model,
                fingerprint=active_key,
                task_id=task_id,
            )
    _store_task_checkpoint(context, task_id, active_key, provider, model)
    return task_id, active_key


def _lipsync_video(
    job: AnyJob,
    adapter: LipsyncAdapter,
    context: ExecutionContext,
) -> ProviderOutcome:
    import flowcortex_worker.provider.capabilities as capabilities_pkg

    if not isinstance(job, LipsyncVideoJob):
        raise UnsupportedCapability("lipsync_video received the wrong job shape")
    payload = job.params.payload
    by_key = {ref.key: ref for ref in job.inputs}
    video_ref = by_key.get("video")
    audio_ref = by_key.get("audio")
    if video_ref is None or audio_ref is None:
        raise PermanentError(
            "contract_violation",
            "lipsync_video requires both 'video' and 'audio' inputs",
        )
    video_bytes = context.storage.fetch_bytes(
        video_ref.bucket, video_ref.objectKey, context.abort
    )
    audio_bytes = context.storage.fetch_bytes(
        audio_ref.bucket, audio_ref.objectKey, context.abort
    )
    effective_duration = payload.durationSeconds or 5
    clip_duration_s, lipsync_audio = _prepare_lipsync_audio(audio_bytes, effective_duration)
    is_fixture = isinstance(adapter, FixtureProviderAdapter) or isinstance(
        getattr(adapter, "lipsync_adapter", None), FixtureProviderAdapter
    )
    provider = "fixture" if is_fixture else "kling_lipsync"
    model = "flowcortex-fixture-v1" if is_fixture else "kwaivgi/kling-lip-sync"
    request = LipsyncRequest(
        video_bytes=video_bytes,
        audio_bytes=lipsync_audio,
        source_revision_id=payload.sourceRevisionId,
        duration_seconds=clip_duration_s,
    )
    idempotency_key = hashlib.sha256(
        "\0".join(
            (
                str(payload.sourceRevisionId),
                job.params.profile,
                f"{clip_duration_s:.3f}",
                hashlib.sha256(video_bytes).hexdigest(),
                hashlib.sha256(lipsync_audio).hexdigest(),
            )
        ).encode()
    ).hexdigest()
    legacy_idempotency_key = hashlib.sha256(
        "\0".join(
            (
                str(payload.sourceRevisionId),
                job.params.profile,
                str(effective_duration),
                hashlib.sha256(video_bytes).hexdigest(),
                hashlib.sha256(audio_bytes).hexdigest(),
            )
        ).encode()
    ).hexdigest()
    ledger = job.vendorLedger
    task_id, active_key = _resolve_lipsync_task(
        adapter,
        request,
        context,
        ledger,
        idempotency_key,
        legacy_idempotency_key,
        provider,
        model,
    )
    video = adapter.await_lipsync(task_id, context.abort)
    normalized = capabilities_pkg._normalize_video(
        video.body, context, duration_seconds=clip_duration_s
    )
    probed = _probe_duration_seconds(normalized, context)
    reported_duration = (
        max(2, min(10, round(probed))) if probed is not None else effective_duration
    )
    data: dict[str, Any] = {
        "profile": job.params.profile,
        "durationSeconds": reported_duration,
        "provider": provider,
        "model": model,
        "aspectRatio": "9:16",
        "resolution": "480p",
        "sourceRevisionId": str(payload.sourceRevisionId),
        "idempotencyKey": active_key,
        "providerTaskId": video.provider_task_id,
        "format": "mp4",
    }
    if ledger is not None:
        data["fingerprint"] = active_key
        data["requestKey"] = ledger.requestKey
    manifest = json.dumps(data, ensure_ascii=False, sort_keys=True).encode()
    return ProviderOutcome(
        data=data,
        files=(
            ProviderFile(_CLIP_FILENAME, video.mime, normalized),
            ProviderFile("manifest.json", "application/json", manifest),
        ),
    )
