"""Shared Replicate HTTP, multipart file upload, cancel, and error helpers."""

from __future__ import annotations

import json
import logging
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from typing import Any, NoReturn

from ..errors import PermanentError, TransientError
from .adapter import CancelResult
from .vendor_jobs import WORKER_USER_AGENT, VendorResultGone

_MIME_EXTENSIONS = {
    "image/png": "png",
    "image/jpeg": "jpg",
    "image/gif": "gif",
    "image/webp": "webp",
}
_CANCEL_ATTEMPTS = 3
_CANCEL_RETRY_DELAYS = (1.0, 2.0)
_CANCEL_TIMEOUT_SECONDS = 10.0
_CANCEL_SETTLED_STATUSES = {"canceled", "cancelled", "succeeded", "failed"}


def non_empty_string(value: dict[str, Any], field: str) -> str | None:
    result = value.get(field)
    return result if isinstance(result, str) and result else None


def is_replicate_delivery(url: str) -> bool:
    parsed = urllib.parse.urlparse(url)
    hostname = parsed.hostname or ""
    return parsed.scheme == "https" and (
        hostname == "replicate.delivery" or hostname.endswith(".replicate.delivery")
    )


def image_mime(body: bytes) -> str:
    if body[:8] == b"\x89PNG\r\n\x1a\n":
        return "image/png"
    if body[:3] == b"\xff\xd8\xff":
        return "image/jpeg"
    if body[:6] in (b"GIF87a", b"GIF89a"):
        return "image/gif"
    if body[:4] == b"RIFF" and body[8:12] == b"WEBP":
        return "image/webp"
    raise PermanentError("input_rejected", "product image format is not supported")


def extract_output_url(output: Any) -> str | None:
    if isinstance(output, str) and output:
        return output
    if isinstance(output, list):
        for item in output:
            if isinstance(item, str) and item:
                return item
    return None


def model_predictions_url(base_url: str, model: str) -> str:
    model_path = "/".join(urllib.parse.quote(part, safe="") for part in model.split("/"))
    return f"{base_url.rstrip('/')}/models/{model_path}/predictions"


def prediction_url(base_url: str, task_id: str) -> str:
    return f"{base_url.rstrip('/')}/predictions/{urllib.parse.quote(task_id)}"


def raise_http_error(
    exc: urllib.error.HTTPError,
    *,
    label: str,
    gone: frozenset[int] = frozenset(),
    logger: logging.Logger | None = None,
) -> NoReturn:
    if logger is not None:
        logger.warning("%s HTTP request failed", label, extra={"status": exc.code})
    if exc.code in (408, 429) or 500 <= exc.code < 600:
        raise TransientError(f"{label} HTTP {exc.code}") from exc
    if exc.code in gone:
        raise VendorResultGone(f"{label} rejected the request with HTTP {exc.code}") from exc
    raise PermanentError(
        "provider_request_failed", f"{label} rejected the request with HTTP {exc.code}"
    ) from exc


def json_request(
    url: str,
    *,
    api_key: str,
    timeout_seconds: float,
    label: str,
    method: str,
    body: bytes | None = None,
    task_lookup: bool = False,
    logger: logging.Logger | None = None,
) -> dict[str, Any]:
    req = urllib.request.Request(
        url,
        data=body,
        method=method,
        headers={
            "Authorization": f"Bearer {api_key}",
            "Content-Type": "application/json",
            "User-Agent": WORKER_USER_AGENT,
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout_seconds) as response:
            response_body = response.read()
    except urllib.error.HTTPError as exc:
        raise_http_error(
            exc,
            label=label,
            gone=frozenset({404}) if task_lookup else frozenset(),
            logger=logger,
        )
    except (urllib.error.URLError, TimeoutError) as exc:
        if logger is not None:
            logger.warning("%s connection failed", label, extra={"errorType": type(exc).__name__})
        raise TransientError(f"{label} connection failed: {type(exc).__name__}") from exc
    try:
        parsed = json.loads(response_body)
    except json.JSONDecodeError as exc:
        raise PermanentError(
            "provider_response_invalid", f"{label} response was not valid JSON"
        ) from exc
    if not isinstance(parsed, dict):
        raise PermanentError(
            "provider_response_invalid", f"{label} response was not a JSON object"
        )
    return parsed


def upload_binary(
    base_url: str,
    *,
    api_key: str,
    timeout_seconds: float,
    label: str,
    payload: bytes,
    filename: str,
    mime: str,
    logger: logging.Logger | None = None,
) -> str:
    boundary = f"----FlowCortexBoundary{uuid.uuid4().hex}"
    body = (
        (
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="content"; filename="{filename}"\r\n'
            f"Content-Type: {mime}\r\n\r\n"
        ).encode()
        + payload
        + f"\r\n--{boundary}--\r\n".encode()
    )
    req = urllib.request.Request(
        f"{base_url.rstrip('/')}/files",
        data=body,
        method="POST",
        headers={
            "Authorization": f"Bearer {api_key}",
            "Content-Type": f"multipart/form-data; boundary={boundary}",
            "User-Agent": WORKER_USER_AGENT,
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout_seconds) as response:
            response_body = response.read()
    except urllib.error.HTTPError as exc:
        raise_http_error(exc, label=label, logger=logger)
    except (urllib.error.URLError, TimeoutError) as exc:
        if logger is not None:
            logger.warning("%s file upload failed", label, extra={"errorType": type(exc).__name__})
        raise TransientError(f"{label} file upload failed: {type(exc).__name__}") from exc
    try:
        parsed = json.loads(response_body)
    except json.JSONDecodeError as exc:
        raise PermanentError(
            "provider_response_invalid", f"{label} file upload response was not valid JSON"
        ) from exc
    urls = parsed.get("urls") if isinstance(parsed, dict) else None
    file_url = non_empty_string(urls, "get") if isinstance(urls, dict) else None
    if not file_url:
        raise PermanentError(
            "provider_response_invalid", f"{label} file upload response has no urls.get"
        )
    return file_url


def upload_image(
    base_url: str,
    *,
    api_key: str,
    timeout_seconds: float,
    label: str,
    image_bytes: bytes,
    filename_prefix: str,
    index: int,
    logger: logging.Logger | None = None,
) -> str:
    mime = image_mime(image_bytes)
    ext = _MIME_EXTENSIONS.get(mime, "jpg")
    return upload_binary(
        base_url,
        api_key=api_key,
        timeout_seconds=timeout_seconds,
        label=label,
        payload=image_bytes,
        filename=f"{filename_prefix}_{index}.{ext}",
        mime=mime,
        logger=logger,
    )


def _cancel_attempt(
    url: str, *, api_key: str, task_id: str, label: str, attempt: int, logger: logging.Logger
) -> tuple[CancelResult | None, str]:
    req = urllib.request.Request(
        url,
        data=b"",
        method="POST",
        headers={
            "Authorization": f"Bearer {api_key}",
            "User-Agent": WORKER_USER_AGENT,
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=_CANCEL_TIMEOUT_SECONDS) as response:
            parsed = json.loads(response.read())
        if not isinstance(parsed, dict):
            return None, "cancel response was not a JSON object"
        status = (non_empty_string(parsed, "status") or "").lower()
        if status in _CANCEL_SETTLED_STATUSES:
            logger.info(
                "%s prediction cancel settled",
                label,
                extra={"providerTaskId": task_id, "taskStatus": status},
            )
            return CancelResult(confirmed=True, status=status), ""
        return None, f"unexpected prediction status '{status or 'missing'}'"
    except urllib.error.HTTPError as exc:
        reason = f"HTTP {exc.code}"
        logger.warning(
            "%s prediction cancel HTTP error",
            label,
            extra={"providerTaskId": task_id, "status": exc.code, "cancelAttempt": attempt},
        )
        if exc.code not in (408, 429) and not (500 <= exc.code < 600):
            return CancelResult(confirmed=False, reason=reason), reason
        return None, reason
    except (urllib.error.URLError, TimeoutError, ValueError) as exc:
        reason = type(exc).__name__
        logger.warning(
            "%s prediction cancel failed",
            label,
            extra={"providerTaskId": task_id, "errorType": reason, "cancelAttempt": attempt},
        )
        return None, reason


def cancel_prediction(
    task_url: str, *, api_key: str, task_id: str, label: str, logger: logging.Logger
) -> CancelResult:
    url = f"{task_url}/cancel"
    last_reason = "cancel request failed"
    for attempt in range(1, _CANCEL_ATTEMPTS + 1):
        result, last_reason = _cancel_attempt(
            url, api_key=api_key, task_id=task_id, label=label, attempt=attempt, logger=logger
        )
        if result is not None:
            return result
        if attempt < _CANCEL_ATTEMPTS:
            time.sleep(_CANCEL_RETRY_DELAYS[attempt - 1])
    logger.warning(
        "%s prediction %s cancel unconfirmed after retries",
        label,
        task_id,
        extra={"providerTaskId": task_id, "reason": last_reason},
    )
    return CancelResult(confirmed=False, reason=last_reason)
