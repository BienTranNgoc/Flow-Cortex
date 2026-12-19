"""Vendor task checkpointing, artifact reuse, and sibling-failure guards."""

from __future__ import annotations

import json
import logging
from datetime import UTC, datetime
from typing import Any, Literal

from pydantic import ValidationError

from ...contracts.media_progress import VendorTaskReport
from ...errors import ErrorCode, PermanentError, StaleDelivery
from ..adapter import (
    CancelResult,
    SpeechIdentity,
    SpeechRequest,
    VideoAdapter,
    VideoIdentity,
    VideoRequest,
)
from ..contracts.provider_job import GenerateVideoJob, VendorCandidate, VendorLedger
from ..contracts.provider_speech_result import ProviderSpeechData
from ..control import JobControlSession
from .media_helpers import _speech_idempotency_key, _valid_wav
from .types import ExecutionContext, ProviderFile, ProviderOutcome

log = logging.getLogger("flowcortex_provider_worker.vendor_jobs")
_JSON_CONTENT_TYPE = "application/json"


def _submit_recorded(
    adapter: VideoAdapter,
    request: VideoRequest,
    identity: VideoIdentity,
    ledger: VendorLedger | None,
    fingerprint: str | None,
    context: ExecutionContext,
) -> str:
    """Submits a new vendor job and, when the backend runs a ledger, records it before any wait."""
    task_id = adapter.submit_video(request)
    if ledger is not None and fingerprint is not None:
        context.report(
            VendorTaskReport(
                vendor=identity.provider,
                model=identity.model,
                fingerprint=fingerprint,
                requestKey=ledger.requestKey,
                vendorJobId=task_id,
                handle={},
                status="running",
                vendorCreatedAt=datetime.now(UTC),
            )
        )
        log.info(
            "vendor_job outcome=submit ledger=- vendor=%s job=%s candidates=%d",
            identity.provider,
            task_id,
            len(ledger.candidates),
        )
    return task_id


def _guard_post_submit(
    session: JobControlSession,
    adapter: VideoAdapter,
    identity: VideoIdentity,
    ledger: VendorLedger | None,
    task_id: str,
    context: ExecutionContext,
    job: GenerateVideoJob,
) -> None:
    if session.is_stale():
        raise StaleDelivery(f"Job {job.jobId} attempt {job.attempt} became stale during submit")
    if session.is_run_cancelled():
        _cancel_on_run_cancelled(
            adapter,
            identity,
            ledger,
            task_id,
            context,
            job,
            "Run was cancelled during submit",
        )
    if session.is_sibling_failed():
        _cancel_on_sibling_failed(
            adapter,
            identity,
            ledger,
            task_id,
            context,
            job,
            "Sibling clip failed during submit",
        )


def _cancel_on_sibling_failed(
    adapter: VideoAdapter,
    identity: VideoIdentity,
    ledger: VendorLedger | None,
    task_id: str,
    context: ExecutionContext,
    job: GenerateVideoJob,
    reason: str,
    *,
    attached: VendorCandidate | None = None,
) -> Any:
    return _cancel_video_task(
        adapter,
        identity,
        ledger,
        task_id,
        context,
        job,
        reason,
        error_code="sibling_failed",
        outcome_name="cancelled_sibling_failed",
        attached=attached,
    )


def _cancel_on_no_capacity(
    adapter: VideoAdapter,
    identity: VideoIdentity,
    ledger: VendorLedger | None,
    task_id: str,
    context: ExecutionContext,
    job: GenerateVideoJob,
    reason: str,
    *,
    attached: VendorCandidate | None = None,
) -> Any:
    return _cancel_video_task(
        adapter,
        identity,
        ledger,
        task_id,
        context,
        job,
        reason,
        error_code="provider_no_capacity",
        outcome_name="no_capacity",
        attached=attached,
    )


def _cancel_on_run_cancelled(
    adapter: VideoAdapter,
    identity: VideoIdentity,
    ledger: VendorLedger | None,
    task_id: str,
    context: ExecutionContext,
    job: GenerateVideoJob,
    reason: str,
    *,
    attached: VendorCandidate | None = None,
) -> Any:
    return _cancel_video_task(
        adapter,
        identity,
        ledger,
        task_id,
        context,
        job,
        reason,
        error_code="run_cancelled",
        outcome_name="cancelled_run",
        attached=attached,
    )


def _cancel_video_task(
    adapter: VideoAdapter,
    identity: VideoIdentity,
    ledger: VendorLedger | None,
    task_id: str,
    context: ExecutionContext,
    job: GenerateVideoJob,
    reason: str,
    *,
    error_code: ErrorCode,
    outcome_name: str,
    attached: VendorCandidate | None = None,
) -> Any:
    cancel_result: CancelResult = adapter.cancel_video(task_id)
    if attached is not None:
        _report_verdict(context, attached, "failed")
    elif ledger is not None:
        context.report(
            VendorTaskReport(
                vendor=identity.provider,
                model=identity.model,
                vendorJobId=task_id,
                status="failed",
            )
        )
    if cancel_result.confirmed:
        log.info(
            "vendor_job outcome=%s vendor=%s "
            "vendorTaskId=%s runId=%s jobId=%s attempt=%s",
            outcome_name,
            identity.provider,
            task_id,
            job.runId,
            job.jobId,
            job.attempt,
        )
        raise PermanentError(error_code, f"{reason} (cancelled provider task {task_id})")
    log.warning(
        "vendor_job outcome=cancel_unconfirmed vendor=%s "
        "vendorTaskId=%s runId=%s jobId=%s attempt=%s detail=%s",
        identity.provider,
        task_id,
        job.runId,
        job.jobId,
        job.attempt,
        cancel_result.reason,
    )
    raise PermanentError(
        error_code,
        f"{reason}; cancel unconfirmed for provider task {task_id}: {cancel_result.reason}",
    )


def _report_verdict(
    context: ExecutionContext,
    candidate: VendorCandidate,
    status: Literal["failed", "expired", "gone"],
) -> None:
    context.report(
        VendorTaskReport(
            vendorTaskId=candidate.vendorTaskId,
            vendor=candidate.vendor,
            model=candidate.model,
            vendorJobId=candidate.vendorJobId,
            status=status,
        )
    )


def _report_running_vendor_task(
    context: ExecutionContext,
    ledger: VendorLedger,
    *,
    provider: str,
    model: str,
    fingerprint: str,
    task_id: str,
) -> None:
    context.report(
        VendorTaskReport(
            vendor=provider,
            model=model,
            fingerprint=fingerprint,
            requestKey=ledger.requestKey,
            vendorJobId=task_id,
            handle={},
            status="running",
            vendorCreatedAt=datetime.now(UTC),
        )
    )


def _load_video_task(
    context: ExecutionContext, idempotency_key: str, identity: VideoIdentity
) -> str | None:
    key = f"{context.output_prefix}manifest.json"
    if context.storage.head_object(context.bucket, key) is None:
        return None
    raw = context.storage.fetch_bytes(context.bucket, key, context.abort)
    try:
        checkpoint = json.loads(raw)
    except json.JSONDecodeError as exc:
        raise PermanentError(
            "provider_response_invalid", "stored video task checkpoint is invalid"
        ) from exc
    expected = {
        "idempotencyKey": idempotency_key,
        "model": identity.model,
        "provider": identity.provider,
    }
    if not isinstance(checkpoint, dict) or any(
        checkpoint.get(k) != v for k, v in expected.items()
    ):
        raise PermanentError(
            "provider_response_invalid",
            "stored video task checkpoint does not match this request",
        )
    task_id = checkpoint.get("providerTaskId")
    if not isinstance(task_id, str) or not task_id:
        raise PermanentError(
            "provider_response_invalid", "stored video task checkpoint has no provider task id"
        )
    return task_id


def _store_video_task(
    context: ExecutionContext,
    task_id: str,
    idempotency_key: str,
    identity: VideoIdentity,
) -> None:
    checkpoint = json.dumps(
        {
            "idempotencyKey": idempotency_key,
            "model": identity.model,
            "provider": identity.provider,
            "providerTaskId": task_id,
        },
        ensure_ascii=True,
        sort_keys=True,
    ).encode()
    context.storage.put(
        f"{context.output_prefix}manifest.json",
        checkpoint,
        _JSON_CONTENT_TYPE,
        context.abort,
    )


def _reuse_existing_artifact(
    context: ExecutionContext, request: SpeechRequest, identity: SpeechIdentity
) -> ProviderOutcome | None:
    wav_key = f"{context.output_prefix}speech.wav"
    manifest_key = f"{context.output_prefix}manifest.json"
    if context.storage.head_object(context.bucket, wav_key) is None:
        return None
    if context.storage.head_object(context.bucket, manifest_key) is None:
        return None
    raw_manifest = context.storage.fetch_bytes(context.bucket, manifest_key, context.abort)
    try:
        stored = ProviderSpeechData.model_validate_json(raw_manifest)
    except ValidationError:
        return None
    expected_key = _speech_idempotency_key(request, identity)
    if str(stored.sourceRevisionId) != str(request.source_revision_id):
        return None
    if (stored.provider, stored.voice, stored.speed) != (
        identity.provider,
        identity.voice,
        identity.speed,
    ):
        return None
    if stored.idempotencyKey != expected_key:
        return None
    wav_body = context.storage.fetch_bytes(context.bucket, wav_key, context.abort)
    if not _valid_wav(wav_body, stored.durationMs, identity.sample_rate):
        return None
    return ProviderOutcome(
        data=stored.model_dump(mode="json"),
        files=(
            ProviderFile("speech.wav", "audio/wav", wav_body, stored=True),
            ProviderFile("manifest.json", _JSON_CONTENT_TYPE, raw_manifest, stored=True),
        ),
    )


def _load_task_checkpoint(
    context: ExecutionContext, idempotency_key: str, provider: str, model: str
) -> str | None:
    loaded = _load_task_checkpoint_any(context, (idempotency_key,), provider, model)
    return loaded[0] if loaded is not None else None


def _load_task_checkpoint_any(
    context: ExecutionContext,
    idempotency_keys: tuple[str, ...],
    provider: str,
    model: str,
) -> tuple[str, str] | None:
    key = f"{context.output_prefix}manifest.json"
    if context.storage.head_object(context.bucket, key) is None:
        return None
    raw = context.storage.fetch_bytes(context.bucket, key, context.abort)
    try:
        checkpoint = json.loads(raw)
    except json.JSONDecodeError as exc:
        raise PermanentError(
            "provider_response_invalid", "stored task checkpoint is invalid"
        ) from exc
    stored_key = checkpoint.get("idempotencyKey") if isinstance(checkpoint, dict) else None
    if (
        not isinstance(checkpoint, dict)
        or checkpoint.get("model") != model
        or checkpoint.get("provider") != provider
        or not isinstance(stored_key, str)
        or stored_key not in idempotency_keys
    ):
        raise PermanentError(
            "provider_response_invalid",
            "stored task checkpoint does not match this request",
        )
    task_id = checkpoint.get("providerTaskId")
    if not isinstance(task_id, str) or not task_id:
        raise PermanentError(
            "provider_response_invalid", "stored task checkpoint has no provider task id"
        )
    return task_id, stored_key


def _store_task_checkpoint(
    context: ExecutionContext,
    task_id: str,
    idempotency_key: str,
    provider: str,
    model: str,
) -> None:
    checkpoint = json.dumps(
        {
            "idempotencyKey": idempotency_key,
            "model": model,
            "provider": provider,
            "providerTaskId": task_id,
        },
        ensure_ascii=True,
        sort_keys=True,
    ).encode()
    context.storage.put(
        f"{context.output_prefix}manifest.json",
        checkpoint,
        _JSON_CONTENT_TYPE,
        context.abort,
    )
