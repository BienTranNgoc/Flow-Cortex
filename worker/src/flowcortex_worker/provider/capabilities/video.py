"""Video clip generation capability handler."""

from __future__ import annotations

import base64
import json
import logging
from collections.abc import Callable
from dataclasses import replace
from typing import Any, Literal

from ...contracts.media_progress import VendorTaskReport
from ...errors import PermanentError, StaleDelivery
from ..adapter import (
    VideoAdapter,
    VideoArtifact,
    VideoIdentity,
    VideoRequest,
    WaitReportingAbort,
)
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
    _VideoTaskContext,
)
from .media_helpers import _resolve_reference_images, _video_idempotency_key
from .opening_frame import check_opening_frame, fit_opening_picture
from .types import (
    _CLIP_FILENAME,
    ExecutionContext,
    ProviderFile,
    ProviderOutcome,
    UnsupportedCapability,
)

log = logging.getLogger("flowcortex_provider_worker.vendor_jobs")

# Providers that fetch the reference image themselves from a URL instead of taking its bytes.
_URL_REFERENCE_PROVIDERS = frozenset({PROVIDER_SEEDANCE, PROVIDER_H3})

# A clip length other than the adapter's default (the 10 s Showroom shot) needs the vendor to
# accept it. Veo only offers 4/6/8 s, so it is refused when the video worker boots.
_DURATION_OVERRIDE_PROVIDERS = frozenset(
    {"minimax", "wan", "fixture", PROVIDER_SEEDANCE, PROVIDER_H3}
)
# Resolution and first-frame overrides (the MC clips) are narrower.
_FULL_OVERRIDE_PROVIDERS = frozenset({"minimax", "wan", "fixture", PROVIDER_H3})

# Providers that take a per-job shape and a fitted first frame.
_FILM_PROVIDERS = frozenset({"fixture", PROVIDER_H3})

# H3 shrinks a first frame of any other size and paints black borders and areas into the clip.
_H3_OUTPUT_SIZES = {
    ("9:16", "480p"): (480, 832),
    ("9:16", "720p"): (768, 1344),
    # Not measured: the portrait 480p size turned on its side.
    ("16:9", "480p"): (832, 480),
    ("16:9", "720p"): (1344, 768),
}


def _split_first_frame(
    job: GenerateVideoJob,
    first_frame_key: str | None,
    images: tuple[bytes, ...],
    image_urls: tuple[str, ...],
) -> tuple[bytes | None, str | None, tuple[bytes, ...], tuple[str, ...]]:
    if not job.inputs or not first_frame_key:
        return None, None, images, image_urls
    for idx, ref in enumerate(job.inputs):
        if ref.key == first_frame_key and idx < len(images):
            ref_images = tuple(img for i, img in enumerate(images) if i != idx)
            ref_urls = tuple(u for i, u in enumerate(image_urls) if i != idx)
            return images[idx], image_urls[idx] if image_urls else None, ref_images, ref_urls
    return None, None, images, image_urls


def _build_video_request(
    job: GenerateVideoJob,
    adapter: VideoAdapter,
    context: ExecutionContext,
) -> tuple[VideoIdentity, VideoRequest]:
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
    aspect_ratio = payload.aspectRatio or base_identity.aspect_ratio
    fit_first_frame = bool(payload.fitFirstFrame)
    if provider not in _FILM_PROVIDERS and (
        fit_first_frame or aspect_ratio != base_identity.aspect_ratio
    ):
        raise PermanentError(
            "provider_capability_unavailable",
            f"Provider '{provider}' does not support the aspectRatio and fitFirstFrame options",
        )
    identity = VideoIdentity(
        base_identity.provider,
        base_identity.model,
        payload.durationSeconds or base_identity.duration_seconds,
        aspect_ratio,
        payload.resolution or base_identity.resolution,
        base_identity.generate_audio,
    )
    images, image_urls = _resolve_reference_images(
        job, context, by_url=identity.provider in _URL_REFERENCE_PROVIDERS
    )
    first_frame_bytes, first_frame_url, ref_images, ref_urls = _split_first_frame(
        job, payload.firstFrameKey, images, image_urls
    )
    # Without this the first reference would silently stand in for the named picture.
    if fit_first_frame and payload.firstFrameKey is not None and first_frame_bytes is None:
        raise PermanentError(
            "contract_violation", f"firstFrameKey '{payload.firstFrameKey}' names no input"
        )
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
        first_frame_image_url=first_frame_url,
        aspect_ratio=payload.aspectRatio,
        fit_first_frame=fit_first_frame,
    )
    return identity, request


def _start_control_session(
    session: JobControlSession,
    task: _VideoTaskContext,
    resumed_task_id: str | None,
) -> None:
    initial = session.await_initial()
    if initial == "discard_stale":
        raise StaleDelivery(
            f"Job {task.job.jobId} attempt {task.job.attempt} is stale before submit"
        )
    if initial == "cancel_run":
        if resumed_task_id is not None:
            _cancel_on_run_cancelled(
                task, resumed_task_id, "Run was cancelled before worker resumed"
            )
        raise PermanentError("run_cancelled", "Run was cancelled before submit")
    if initial == "cancel_sibling_failed":
        if resumed_task_id is not None:
            _cancel_on_sibling_failed(
                task, resumed_task_id, "Sibling clip failed before worker resumed"
            )
        raise PermanentError("sibling_failed", "Sibling clip failed before submit")
    session.start_polling()


def _submit_and_checkpoint(
    task: _VideoTaskContext,
    request: VideoRequest,
    idempotency_key: str,
    fingerprint: str | None,
    session: JobControlSession | None,
) -> str:
    task_id = _submit_recorded(
        task.adapter,
        request,
        task.identity,
        task.ledger,
        fingerprint,
        task.context,
    )
    _store_video_task(task.context, task_id, idempotency_key, task.identity)
    if session is not None:
        _guard_post_submit(session, task, task_id)
    return task_id


def _acquire_video_task(
    task: _VideoTaskContext,
    resumed_task_id: str | None,
    request: VideoRequest,
    idempotency_key: str,
    fingerprint: str | None,
    session: JobControlSession | None,
) -> tuple[str, VendorCandidate | None]:
    if resumed_task_id is not None:
        return resumed_task_id, None
    attached: VendorCandidate | None = None
    if task.ledger is not None and fingerprint is not None:
        attached = select_attach(
            task.ledger.candidates,
            fingerprint,
            task.context.probes,
            lambda candidate, status: _report_verdict(task.context, candidate, status),
        )
    if attached is not None:
        _store_video_task(task.context, attached.vendorJobId, idempotency_key, task.identity)
        return attached.vendorJobId, attached
    task_id = _submit_and_checkpoint(task, request, idempotency_key, fingerprint, session)
    return task_id, None


def _await_video_or_cancel(
    task: _VideoTaskContext,
    task_id: str,
    active_abort: WaitReportingAbort,
    *,
    attached: VendorCandidate | None = None,
) -> VideoArtifact:
    try:
        return task.adapter.await_video(task_id, active_abort)
    except RunCancelledSignal:
        _cancel_on_run_cancelled(
            task, task_id, "Run was cancelled while polling video", attached=attached
        )
    except SiblingFailedSignal:
        _cancel_on_sibling_failed(
            task, task_id, "Sibling clip failed while polling video", attached=attached
        )
    except VendorNoCapacity as exc:
        _cancel_on_no_capacity(task, task_id, exc.message, attached=attached)


def _report_ended(
    task: _VideoTaskContext,
    task_id: str,
    attached: VendorCandidate | None,
    status: Literal["failed", "expired"],
) -> None:
    if attached is not None:
        _report_verdict(task.context, attached, status)
    elif task.ledger is not None:
        task.context.report(
            VendorTaskReport(
                vendor=task.identity.provider,
                model=task.identity.model,
                vendorJobId=task_id,
                status=status,
            )
        )


def _await_video_with_replacement(
    task: _VideoTaskContext,
    task_id: str,
    attached: VendorCandidate | None,
    active_abort: WaitReportingAbort,
    *,
    replace_task: Callable[[], str],
) -> tuple[VideoArtifact, str]:
    try:
        return _await_video_or_cancel(task, task_id, active_abort, attached=attached), task_id
    except VendorJobEnded as exc:
        _report_ended(task, task_id, attached, exc.status)
        raise
    except VendorJobTimeout as exc:
        if attached is not None:
            raise exc.with_ledger(str(attached.vendorTaskId)) from exc
        raise
    except VendorResultGone:
        if attached is None:
            raise
        _report_verdict(task.context, attached, "gone")
        replacement_id = replace_task()
        return _await_video_or_cancel(task, replacement_id, active_abort), replacement_id


def _sent_first_frame(request: VideoRequest) -> bytes | None:
    """The picture H3 opens the clip on; mirrors `h3_adapter._image_content`."""
    if request.first_frame_image_bytes:
        return request.first_frame_image_bytes
    return request.reference_images[0] if request.reference_images else None


def _output_size(identity: VideoIdentity) -> tuple[int, int] | None:
    return _H3_OUTPUT_SIZES.get((identity.aspect_ratio, identity.resolution.lower()))


def _with_fitted_first_frame(request: VideoRequest, identity: VideoIdentity) -> VideoRequest:
    """A `fit_first_frame` job sends one picture, inline at the output size, or fails here.

    Any other job is returned unchanged.
    """
    if not request.fit_first_frame:
        return request
    size = _output_size(identity)
    picture = _sent_first_frame(request)
    fitted = fit_opening_picture(picture, size) if size and picture else None
    if fitted is None:
        raise PermanentError(
            "input_rejected",
            f"the first frame picture cannot be brought to the {identity.aspect_ratio} "
            f"{identity.resolution} clip size",
        )
    return replace(
        request,
        reference_images=(),
        reference_image_urls=(),
        reference_image_bytes=None,
        reference_image_url=None,
        first_frame_image_bytes=fitted,
        first_frame_image_url="data:image/jpeg;base64," + base64.b64encode(fitted).decode(),
    )


def _opens_broken(
    task: _VideoTaskContext, request: VideoRequest, video: VideoArtifact, render: int
) -> bool:
    picture = _sent_first_frame(request) if task.identity.provider == PROVIDER_H3 else None
    if picture is None:
        return False
    check = check_opening_frame(picture, video.body, task.context.abort)
    log.log(
        logging.INFO if check.verdict == "ok" else logging.WARNING,
        "vendor_job outcome=opening_frame_%s vendor=%s vendorTaskId=%s brokenShare=%s render=%d",
        check.verdict,
        task.identity.provider,
        video.provider_task_id,
        "-" if check.share is None else f"{check.share:.3f}",
        render,
    )
    return check.verdict == "broken"


def _await_matching_video(
    task: _VideoTaskContext,
    task_id: str,
    attached: VendorCandidate | None,
    active_abort: WaitReportingAbort,
    request: VideoRequest,
    *,
    replace_task: Callable[[VideoRequest], str],
) -> tuple[VideoArtifact, str]:
    """Waits for the clip. A `fit_first_frame` clip must open on the sent picture, with at most one
    replacement in all.
    """
    if not request.fit_first_frame:
        return _await_video_with_replacement(
            task, task_id, attached, active_abort, replace_task=lambda: replace_task(request)
        )
    # shortcut: one replacement per delivery; count it in the checkpoint if crashes make it add up.
    replaced = False
    broken = 0
    while True:
        video, final_id = _await_video_with_replacement(
            task, task_id, attached, active_abort, replace_task=lambda: replace_task(request)
        )
        if final_id != task_id:
            attached, replaced = None, True
        if not _opens_broken(task, request, video, render=2 if replaced else 1):
            return video, final_id
        broken += 1
        _report_ended(task, final_id, attached, "failed")
        if replaced:
            raise PermanentError(
                "provider_response_invalid",
                "The opening frame of the clip did not match the sent picture"
                + (" twice" if broken > 1 else ""),
            )
        task_id, attached, replaced = replace_task(request), None, True


def _generate_video(
    job: GenerateScriptJob | GenerateStoryboardJob | GenerateSpeechJob | GenerateVideoJob,
    adapter: VideoAdapter,
    context: ExecutionContext,
) -> ProviderOutcome:
    import flowcortex_worker.provider.capabilities as capabilities_pkg

    if not isinstance(job, GenerateVideoJob):
        raise UnsupportedCapability("generate_video received the wrong job shape")
    identity, request = _build_video_request(job, adapter, context)
    idempotency_key = _video_idempotency_key(request, identity)
    ledger = job.vendorLedger
    fingerprint = (
        vendor_fingerprint(identity, adapter.vendor_scope(), request) if ledger else None
    )
    # After the keys: they identify the ask by its original pictures.
    sent_request = _with_fitted_first_frame(request, identity)
    session: JobControlSession | None = (
        context.control.open_session(job.runId, job.jobId, job.attempt, abort=context.abort)
        if context.control is not None
        else None
    )
    task = _VideoTaskContext(adapter, identity, ledger, context, job)
    try:
        resumed_task_id = _load_video_task(context, idempotency_key, identity)
        if session is not None:
            _start_control_session(session, task, resumed_task_id)
        active_abort = WaitReportingAbort(
            session.wrapped_abort() if session is not None else context.abort,
            context.report_wait,
        )
        task_id, attached = _acquire_video_task(
            task,
            resumed_task_id,
            sent_request,
            idempotency_key,
            fingerprint,
            session,
        )
        video, task_id = _await_matching_video(
            task,
            task_id,
            attached,
            active_abort,
            sent_request,
            replace_task=lambda replacement: _submit_and_checkpoint(
                task, replacement, idempotency_key, fingerprint, session
            ),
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
    normalise_options: dict[str, Any] = {}
    if identity.duration_seconds != 5:
        normalise_options["duration_seconds"] = identity.duration_seconds
    if request.fit_first_frame:
        # The delivered size is kept, so a join that fills its frame shows no bars.
        normalise_options["size"] = _output_size(identity)
    elif request.aspect_ratio is not None:
        normalise_options["aspect_ratio"] = request.aspect_ratio
    normalized = capabilities_pkg._normalize_video(video.body, context, **normalise_options)
    manifest = json.dumps(data, ensure_ascii=False, sort_keys=True).encode()
    return ProviderOutcome(
        data=data,
        files=(
            ProviderFile(_CLIP_FILENAME, video.mime, normalized),
            ProviderFile("manifest.json", "application/json", manifest),
        ),
    )
