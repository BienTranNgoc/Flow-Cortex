"""Bounded HTTP transport, timeout budgeting, and error classification for OpenAI."""

from __future__ import annotations

import contextlib
import http.client
import json
import logging
import re
import threading
import time
import urllib.error
import urllib.request
from datetime import UTC, datetime
from email.utils import parsedate_to_datetime
from typing import Any, Literal, NoReturn

from ..errors import PermanentError, TransientError
from ..runtime import ProcessKilled
from .adapter import ScriptAbort
from .vendor_jobs import VendorJobTimeout, read_bounded_response

log = logging.getLogger("flowcortex_provider_worker.openai")

_FALLBACK_ATTEMPT_CAP_SECONDS = 45.0
_FALLBACK_DEADLINE_RESERVE_SECONDS = 10.0
_FALLBACK_MIN_BUDGET_SECONDS = 1.0
_MAX_ERROR_BODY_BYTES = 65_536
_REQUEST_TIMED_OUT_MSG = "provider request timed out"


class _NoopAbort:
    def check(self) -> None:
        return None


_NOOP_ABORT = _NoopAbort()

_FailureKind = Literal[
    "moderation",
    "content_filter",
    "refusal",
    "transport",
    "retryable_http",
    "masked_transient",
    "auth_failure",
    "model_rejected",
    "bad_output",
    "bad_request",
]

_SAFE_ERROR_TOKEN_RE = re.compile(r"^[A-Za-z0-9_.:/-]{1,100}$")
_TERMINAL_PERMANENT_CODES = frozenset({
    "input_rejected",
    "contract_violation",
    "run_timeout",
    "provider_capability_unavailable",
})

_MODERATION_ERROR_CODES = frozenset({
    "content_policy_violation",
    "content_filter",
    "moderation_blocked",
    "policy_violation",
    "safety_violation",
    "safety_blocked",
    "input_moderation",
    "output_moderation",
    "prohibited_content",
    "unsafe_content",
    "sensitive_content",
    "responsible_ai_policy_violation",
})

_AUTH_ERROR_CODES = frozenset({
    "invalid_api_key",
    "authentication_error",
    "unauthorized",
    "invalid_auth",
    "permission_denied",
    "access_denied",
    "forbidden",
    "insufficient_permissions",
    "account_deactivated",
    "billing_not_active",
    "insufficient_quota",
})

_MODEL_REJECTION_CODES = frozenset({
    "model_not_found",
    "model_not_available",
    "model_unavailable",
    "model_not_supported",
    "unsupported_model",
    "invalid_model",
    "model_access_denied",
    "model_not_allowed",
    "model_permission_denied",
    "no_such_model",
    "deployment_not_found",
    "engine_not_found",
})

_FAILURE_POLICY: dict[_FailureKind, tuple[bool, str]] = {
    "moderation": (False, "moderation"),
    "content_filter": (False, "content_filter"),
    "refusal": (False, "refusal"),
    "transport": (True, "transport_failure"),
    "retryable_http": (True, "upstream_transient"),
    "masked_transient": (True, "upstream_transient"),
    "auth_failure": (True, "auth_failure"),
    "model_rejected": (True, "model_rejected"),
    "bad_output": (True, "bad_output"),
    "bad_request": (False, "bad_request"),
}


class _AttemptFailure(Exception):
    def __init__(self, error: PermanentError | TransientError, kind: _FailureKind) -> None:
        super().__init__(str(error))
        self.error = error
        self.kind: _FailureKind = kind


def _reraise_unwrapped(exc: Exception) -> NoReturn:
    if isinstance(exc, _AttemptFailure):
        raise exc.error from exc.__cause__
    raise exc


def _classify_http_error(status: int, tokens: frozenset[str]) -> _FailureKind:
    if tokens & _MODERATION_ERROR_CODES:
        return "moderation"
    if status in (408, 429) or 500 <= status < 600:
        return "retryable_http"
    if status in (401, 403):
        return "auth_failure"
    if tokens & _MODEL_REJECTION_CODES:
        return "model_rejected"
    return "bad_request"


def _classify_failure(exc: BaseException) -> tuple[bool, str]:
    if isinstance(exc, ProcessKilled):
        return False, "aborted"
    if isinstance(exc, PermanentError) and exc.code in _TERMINAL_PERMANENT_CODES:
        return False, exc.code
    if isinstance(exc, _AttemptFailure):
        return _FAILURE_POLICY[exc.kind]
    if isinstance(exc, PermanentError) and exc.code == "provider_response_invalid":
        return True, "bad_output"
    return False, "terminal_error"


def _sanitize_error_token(value: Any) -> str | None:
    if isinstance(value, bool) or not isinstance(value, str | int):
        return None
    text = str(value).strip()
    if not text or not _SAFE_ERROR_TOKEN_RE.match(text):
        return None
    return text


def _extract_error_tokens(err: dict[str, Any]) -> tuple[str, frozenset[str]]:
    code = _sanitize_error_token(err.get("code"))
    error_type = _sanitize_error_token(err.get("type"))
    tokens = frozenset(t.lower() for t in (code, error_type) if t is not None)
    return code or error_type or "unknown", tokens


def _primary_attempt_timeout(
    deadline_monotonic: float | None, request_timeout_seconds: float
) -> float:
    cap = min(_FALLBACK_ATTEMPT_CAP_SECONDS, request_timeout_seconds)
    if deadline_monotonic is None:
        return cap
    usable = deadline_monotonic - time.monotonic() - _FALLBACK_DEADLINE_RESERVE_SECONDS
    if usable < _FALLBACK_MIN_BUDGET_SECONDS:
        raise PermanentError(
            "run_timeout", "insufficient remaining job runtime before provider request"
        )
    if usable < 2.0:
        return min(cap, usable)
    return min(cap, usable / 2.0)


def _fallback_attempt_timeout(
    deadline_monotonic: float | None, request_timeout_seconds: float
) -> float | None:
    cap = min(_FALLBACK_ATTEMPT_CAP_SECONDS, request_timeout_seconds)
    if deadline_monotonic is None:
        return cap
    usable = deadline_monotonic - time.monotonic() - _FALLBACK_DEADLINE_RESERVE_SECONDS
    if usable < _FALLBACK_MIN_BUDGET_SECONDS:
        return None
    return min(cap, usable)


def _resolve_primary_timeout(
    fallback_model: str | None,
    deadline_monotonic: float | None,
    max_timeout_seconds: float | None,
    request_timeout_seconds: float,
) -> float:
    if max_timeout_seconds is not None:
        budget = max(_FALLBACK_MIN_BUDGET_SECONDS, max_timeout_seconds)
        if fallback_model is not None:
            return max(_FALLBACK_MIN_BUDGET_SECONDS, budget / 2.0)
        return budget
    if fallback_model is None:
        return request_timeout_seconds
    return _primary_attempt_timeout(deadline_monotonic, request_timeout_seconds)


def _resolve_fallback_timeout(
    deadline_monotonic: float | None,
    max_timeout_seconds: float | None,
    request_timeout_seconds: float,
) -> float | None:
    if max_timeout_seconds is None:
        return _fallback_attempt_timeout(deadline_monotonic, request_timeout_seconds)
    remaining_budget = (
        max_timeout_seconds
        if deadline_monotonic is None
        else deadline_monotonic - time.monotonic()
    )
    if remaining_budget < _FALLBACK_MIN_BUDGET_SECONDS:
        return None
    return min(max_timeout_seconds, remaining_budget)


def _open_and_read_http(
    request: urllib.request.Request,
    *,
    socket_timeout: float,
    attempt_deadline: float | None,
    abort: ScriptAbort | None,
    model: str,
) -> bytes:
    with urllib.request.urlopen(request, timeout=socket_timeout) as response:
        if attempt_deadline is None:
            return bytes(response.read())
        if isinstance(response, http.client.HTTPResponse):
            return read_bounded_response(
                response,
                max_bytes=4 * 1024 * 1024,
                provider="openai",
                task_id=model,
                abort=abort if abort is not None else _NOOP_ABORT,
                deadline=attempt_deadline,
            )
        if time.monotonic() >= attempt_deadline:
            raise VendorJobTimeout("openai", model)
        raw = bytes(response.read())
        if time.monotonic() >= attempt_deadline:
            raise VendorJobTimeout("openai", model)
        return raw


def _run_bounded_http_thread(
    request: urllib.request.Request,
    *,
    socket_timeout: float,
    attempt_deadline: float,
    abort: ScriptAbort | None,
    model: str,
) -> bytes:
    result_box: list[bytes] = []
    error_box: list[Exception] = []
    done = threading.Event()

    def _worker() -> None:
        try:
            result_box.append(
                _open_and_read_http(
                    request,
                    socket_timeout=socket_timeout,
                    attempt_deadline=attempt_deadline,
                    abort=abort,
                    model=model,
                )
            )
        except Exception as exc:
            error_box.append(exc)
        finally:
            done.set()

    thread = threading.Thread(target=_worker, daemon=True)
    thread.start()
    if not done.wait(timeout=max(0.0, attempt_deadline - time.monotonic())):
        raise VendorJobTimeout("openai", model)
    if error_box:
        raise error_box[0]
    return result_box[0]


def _fetch_http_payload(
    request: urllib.request.Request,
    *,
    timeout: float,
    attempt_deadline: float | None,
    abort: ScriptAbort | None,
    model: str,
) -> bytes:
    socket_timeout = timeout
    if attempt_deadline is not None:
        remaining = attempt_deadline - time.monotonic()
        if remaining <= 0:
            raise _AttemptFailure(
                TransientError("provider request deadline exceeded"),
                "transport",
            )
        socket_timeout = min(timeout, max(0.001, remaining))
    try:
        if attempt_deadline is None:
            return _open_and_read_http(
                request,
                socket_timeout=socket_timeout,
                attempt_deadline=None,
                abort=abort,
                model=model,
            )
        return _run_bounded_http_thread(
            request,
            socket_timeout=socket_timeout,
            attempt_deadline=attempt_deadline,
            abort=abort,
            model=model,
        )
    except VendorJobTimeout as exc:
        log.warning(_REQUEST_TIMED_OUT_MSG, extra={"model": model})
        raise _AttemptFailure(TransientError(_REQUEST_TIMED_OUT_MSG), "transport") from exc
    except urllib.error.HTTPError as exc:
        _handle_http_error(exc, attempt_deadline=attempt_deadline, abort=abort, model=model)
    except (http.client.HTTPException, OSError) as exc:
        log.warning(
            "provider connection failed",
            extra={"errorType": type(exc).__name__, "model": model},
        )
        raise _AttemptFailure(
            TransientError(f"provider connection failed: {type(exc).__name__}"),
            "transport",
        ) from exc


def _handle_http_error(
    exc: urllib.error.HTTPError,
    *,
    attempt_deadline: float | None,
    abort: ScriptAbort | None,
    model: str,
) -> NoReturn:
    if attempt_deadline is not None and time.monotonic() >= attempt_deadline:
        with contextlib.suppress(Exception):
            exc.close()
        raise _AttemptFailure(TransientError(_REQUEST_TIMED_OUT_MSG), "transport") from exc
    log_code, tokens = _read_http_error_tokens(
        exc, attempt_deadline=attempt_deadline, abort=abort, model=model
    )
    log.warning(
        "provider HTTP request failed",
        extra={"status": exc.code, "providerErrorCode": log_code, "model": model},
    )
    kind = _classify_http_error(exc.code, tokens)
    if kind == "retryable_http":
        error: PermanentError | TransientError = TransientError(
            f"provider HTTP {exc.code}",
            retry_after_seconds=_retry_after_seconds(exc),
        )
    else:
        error = PermanentError(
            "provider_request_failed",
            f"provider rejected the request with HTTP {exc.code}",
        )
    raise _AttemptFailure(error, kind) from exc


def _read_http_error_tokens(
    exc: urllib.error.HTTPError,
    *,
    attempt_deadline: float | None = None,
    abort: ScriptAbort | None = None,
    model: str = "openai",
) -> tuple[str, frozenset[str]]:
    """Read at most 64 KiB from HTTPError, close it, and extract only sanitized code/type."""
    raw = b""
    try:
        if attempt_deadline is not None and isinstance(exc.fp, http.client.HTTPResponse):
            raw = read_bounded_response(
                exc.fp,
                max_bytes=_MAX_ERROR_BODY_BYTES,
                provider="openai",
                task_id=model,
                abort=abort if abort is not None else _NOOP_ABORT,
                deadline=attempt_deadline,
            )
        else:
            raw = exc.read(_MAX_ERROR_BODY_BYTES)
    except Exception:
        raw = b""
    finally:
        with contextlib.suppress(Exception):
            exc.close()
    try:
        body = json.loads(raw)
    except (json.JSONDecodeError, UnicodeDecodeError, TypeError):
        return "unknown", frozenset()
    if isinstance(body, dict) and isinstance(body.get("error"), dict):
        return _extract_error_tokens(body["error"])
    return "unknown", frozenset()


def _retry_after_seconds(exc: urllib.error.HTTPError) -> float | None:
    value = exc.headers.get("Retry-After") if exc.headers else None
    if not value:
        return None
    try:
        return max(0.0, float(value))
    except ValueError:
        try:
            retry_at = parsedate_to_datetime(value)
            if retry_at.tzinfo is None:
                retry_at = retry_at.replace(tzinfo=UTC)
            return max(0.0, (retry_at - datetime.now(UTC)).total_seconds())
        except (TypeError, ValueError, OverflowError):
            return None
