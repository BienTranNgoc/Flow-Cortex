"""Video clip generation capability handler."""

from __future__ import annotations

import json

from ...contracts.media_progress import VendorTaskReport
from ...errors import PermanentError, StaleDelivery
from ..adapter import VideoAdapter, VideoIdentity, VideoRequest, WaitReportingAbort
from ..contracts.provider_job import (
    GenerateScriptJob,
    GenerateSpeechJob,
    GenerateStoryboardJob,
    GenerateVideoJob,
    VendorCandidate,
)
from ..control import JobControlSession, RunCancelledSignal, SiblingFailedSignal
from ..h3_adapter import PROVIDER_H3
from ..seedance_adapter import PROVIDER_SEEDANCE
from ..vendor_jobs import (
    VendorJobEnded,
    VendorJobTimeout,
    VendorNoCapacity,
    VendorResultGone,
    select_attach,
    vendor_fingerprint,
)
from .checkpoints import (
    _cancel_on_no_capacity,
    _cancel_on_run_cancelled,
    _cancel_on_sibling_failed,
    _guard_post_submit,
    _load_video_task,
    _report_verdict,
    _store_video_task,
    _submit_recorded,
)
from .media_helpers import _resolve_reference_images, _video_idempotency_key
from .types import (
    _CLIP_FILENAME,
    ExecutionContext,
    ProviderFile,
    ProviderOutcome,
    UnsupportedCapability,
)

# Providers that fetch the reference image themselves from a URL instead of taking its bytes.
_URL_REFERENCE_PROVIDERS = frozenset({PROVIDER_SEEDANCE, PROVIDER_H3})

# A clip length other than the adapter's default (the 10 s Showroom shot) needs the vendor to
# accept it. Veo only offers 4/6/8 s, so it is refused when the video worker boots.
_DURATION_OVERRIDE_PROVIDERS = frozenset(
    {"minimax", "wan", "fixture", PROVIDER_SEEDANCE, PROVIDER_H3}
)
# Resolution and first-frame overrides (the MC clips) are narrower.
_FULL_OVERRIDE_PROVIDERS = frozenset({"minimax", "wan", "fixture"})


def _generate_video(
    job: GenerateScriptJob | GenerateStoryboardJob | GenerateSpeechJob | GenerateVideoJob,
    adapter: VideoAdapter,
    context: ExecutionContext,
) -> ProviderOutcome:
    import flowcortex_worker.provider.capabilities as capabilities_pkg

    if not isinstance(job, GenerateVideoJob):
        raise UnsupportedCapability("generate_video received the wrong job shape")
    payload = job.params.payload
    base_identity = adapter.video_identity()
    has_duration_override = (
        payload.durationSeconds is not None
        and payload.durationSeconds != base_identity.duration_seconds
    )
    has_other_override = (
        payload.resolution is not None
        and payload.resolution.lower() != base_identity.resolution.lower()
    ) or payload.firstFrameKey is not None
    provider = base_identity.provider
    if (has_duration_override and provider not in _DURATION_OVERRIDE_PROVIDERS) or (
        has_other_override and provider not in _FULL_OVERRIDE_PROVIDERS
    ):
        raise PermanentError(
            "provider_capability_unavailable",
            f"Provider '{provider}' does not support vertical_ad_clip_v2 "
            "overrides (durationSeconds/resolution/firstFrameKey)",
        )
    effective_duration = payload.durationSeconds or base_identity.duration_seconds
    effective_resolution = payload.resolution or base_identity.resolution
    identity = VideoIdentity(
        base_identity.provider,
        base_identity.model,
        effective_duration,
        base_identity.aspect_ratio,
        effective_resolution,
        base_identity.generate_audio,
    )
    images, image_urls = _resolve_reference_images(
        job, context, by_url=identity.provider in _URL_REFERENCE_PROVIDERS
    )
    first_frame_bytes: bytes | None = None
    ref_images = images
    ref_urls = image_urls
    if job.inputs and payload.firstFrameKey:
        for idx, ref in enumerate(job.inputs):
            if ref.key == payload.firstFrameKey and idx < len(images):
                first_frame_bytes = images[idx]
                ref_images = tuple(img for i, img in enumerate(images) if i != idx)
                ref_urls = tuple(u for i, u in enumerate(image_urls) if i != idx)
                break
    request = VideoRequest(
        payload.prompt,
        payload.sourceRevisionId,
        profile=job.params.profile,
        reference_image_url=ref_urls[0] if ref_urls else None,
        reference_image_bytes=ref_images[0] if ref_images else None,
        reference_images=ref_images,
        reference_image_urls=ref_urls,
        duration_seconds=payload.durationSeconds,
        resolution=payload.resolution,
        first_frame_image_bytes=first_frame_bytes,
    )
    idempotency_key = _video_idempotency_key(request, identity)
    ledger = job.vendorLedger
    fingerprint = (
        vendor_fingerprint(identity, adapter.vendor_scope(), request) if ledger else None
    )
    session: JobControlSession | None = (
        context.control.open_session(job.runId, job.jobId, job.attempt, abort=context.abort)
        if context.control is not None
        else None
    )
    try:
        task_id = _load_video_task(context, idempotency_key, identity)
        if session is not None:
            initial = session.await_initial()
            if initial == "discard_stale":
                raise StaleDelivery(f"Job {job.jobId} attempt {job.attempt} is stale before submit")
            if initial == "cancel_run":
                if task_id is not None:
                    _cancel_on_run_cancelled(
                        adapter,
                        identity,
                        ledger,
                        task_id,
                        context,
                        job,
                        "Run was cancelled before worker resumed",
                    )
                raise PermanentError("run_cancelled", "Run was cancelled before submit")
            if initial == "cancel_sibling_failed":
                if task_id is not None:
                    _cancel_on_sibling_failed(
                        adapter,
                        identity,
                        ledger,
                        task_id,
                        context,
                        job,
                        "Sibling clip failed before worker resumed",
                    )
                raise PermanentError("sibling_failed", "Sibling clip failed before submit")
            session.start_polling()
        active_abort = WaitReportingAbort(
            session.wrapped_abort() if session is not None else context.abort,
            context.report_wait,
        )
        attached: VendorCandidate | None = None
        if task_id is None:
            if ledger is not None and fingerprint is not None:
                attached = select_attach(
                    ledger.candidates,
                    fingerprint,
                    context.probes,
                    lambda candidate, status: _report_verdict(context, candidate, status),
                )
            if attached is not None:
                task_id = attached.vendorJobId
            else:
                task_id = _submit_recorded(adapter, request, identity, ledger, fingerprint, context)
            _store_video_task(context, task_id, idempotency_key, identity)
            if session is not None and attached is None:
                _guard_post_submit(session, adapter, identity, ledger, task_id, context, job)
        try:
            video = adapter.await_video(task_id, active_abort)
        except RunCancelledSignal:
            _cancel_on_run_cancelled(
                adapter,
                identity,
                ledger,
                task_id,
                context,
                job,
                "Run was cancelled while polling video",
                attached=attached,
            )
        except SiblingFailedSignal:
            _cancel_on_sibling_failed(
                adapter,
                identity,
                ledger,
                task_id,
                context,
                job,
                "Sibling clip failed while polling video",
                attached=attached,
            )
        except VendorNoCapacity as exc:
            _cancel_on_no_capacity(
                adapter,
                identity,
                ledger,
                task_id,
                context,
                job,
                f"Vendor had no free machine for {exc.give_up_seconds:.0f} s",
                attached=attached,
            )
        except VendorJobEnded as exc:
            if attached is not None:
                _report_verdict(context, attached, exc.status)
            elif ledger is not None:
                context.report(
                    VendorTaskReport(
                        vendor=identity.provider,
                        model=identity.model,
                        vendorJobId=task_id,
                        status=exc.status,
                    )
                )
            raise
        except VendorJobTimeout as exc:
            if attached is not None:
                raise exc.with_ledger(str(attached.vendorTaskId)) from exc
            raise
        except VendorResultGone:
            if attached is None:
                raise
            _report_verdict(context, attached, "gone")
            attached = None
            task_id = _submit_recorded(adapter, request, identity, ledger, fingerprint, context)
            _store_video_task(context, task_id, idempotency_key, identity)
            if session is not None:
                _guard_post_submit(session, adapter, identity, ledger, task_id, context, job)
            try:
                video = adapter.await_video(task_id, active_abort)
            except RunCancelledSignal:
                _cancel_on_run_cancelled(
                    adapter,
                    identity,
                    ledger,
                    task_id,
                    context,
                    job,
                    "Run was cancelled while polling video",
                )
            except SiblingFailedSignal:
                _cancel_on_sibling_failed(
                    adapter,
                    identity,
                    ledger,
                    task_id,
                    context,
                    job,
                    "Sibling clip failed while polling video",
                )
            except VendorNoCapacity as exc:
                _cancel_on_no_capacity(
                    adapter,
                    identity,
                    ledger,
                    task_id,
                    context,
                    job,
                    f"Vendor had no free machine for {exc.give_up_seconds:.0f} s",
                )
    finally:
        if session is not None:
            session.close()
    if video.provider_task_id != task_id:
        raise PermanentError(
            "provider_response_invalid",
            "video adapter returned a different provider task id",
        )
    data = {
        "profile": request.profile,
        "durationSeconds": identity.duration_seconds,
        "provider": identity.provider,
        "model": identity.model,
        "aspectRatio": identity.aspect_ratio,
        "resolution": identity.resolution,
        "sourceRevisionId": str(request.source_revision_id),
        "idempotencyKey": idempotency_key,
        "providerTaskId": task_id,
        "format": "mp4",
    }
    if ledger is not None and fingerprint is not None:
        data["fingerprint"] = fingerprint
        data["requestKey"] = ledger.requestKey
    normalized = (
        capabilities_pkg._normalize_video(video.body, context)
        if effective_duration == 5
        else capabilities_pkg._normalize_video(
            video.body, context, duration_seconds=effective_duration
        )
    )
    manifest = json.dumps(data, ensure_ascii=False, sort_keys=True).encode()
    return ProviderOutcome(
        data=data,
        files=(
            ProviderFile(_CLIP_FILENAME, video.mime, normalized),
            ProviderFile("manifest.json", "application/json", manifest),
        ),
    )
