"""Structured JSON parsing, response validation, and script-shortening helpers for OpenAI."""

from __future__ import annotations

import json
import logging
import re
import time
from typing import Any, NoReturn

from ..errors import PermanentError, TransientError
from .adapter import StoryboardArtifact
from .contracts.provider_job import ProductAdPayload
from .openai_transport import (
    _AUTH_ERROR_CODES,
    _MODEL_REJECTION_CODES,
    _MODERATION_ERROR_CODES,
    _AttemptFailure,
    _extract_error_tokens,
    _FailureKind,
)
from .speech_wav import split_mc_script_segments

log = logging.getLogger("flowcortex_provider_worker.openai")

_THINK_BLOCK_RE = re.compile(
    r"<(?:think|thought)>.*?</(?:think|thought)>", re.DOTALL | re.IGNORECASE
)
_CODE_FENCE_RE = re.compile(r"```(?:json)?([^`]+)```", re.IGNORECASE)
_MAX_TRANSIENT_MESSAGE_CHARS = 300
_TRANSIENT_CONTENT_HINTS: tuple[tuple[str, str], ...] = (
    ("upstream_temporarily_unavailable", "upstream temporarily unavailable"),
    ("temporarily_unavailable", "temporarily unavailable"),
    ("service_unavailable", "service unavailable"),
    ("bad_gateway", "bad gateway"),
    ("gateway_timeout", "gateway timeout"),
    ("upstream_error", "upstream error"),
    ("please_retry", "please retry"),
    ("try_again_later", "try again later"),
    ("model_overloaded", "overloaded"),
    ("rate_limited", "rate limit"),
)
_KNOWN_FINISH_REASONS = frozenset({
    "stop",
    "length",
    "content_filter",
    "tool_calls",
    "function_call",
})


def _storyboard_prompts(result: dict[str, Any]) -> tuple[Any, Any]:
    """Read common OpenAI-compatible variants without weakening the public result contract."""
    first = result.get("scene1Prompt", result.get("scene_1_prompt", result.get("scene1")))
    second = result.get("scene2Prompt", result.get("scene_2_prompt", result.get("scene2")))
    scenes = result.get("scenes")
    if (first is None or second is None) and isinstance(scenes, list) and len(scenes) == 2:
        first, second = scenes
    return _prompt_text(first), _prompt_text(second)


def _prompt_text(value: Any) -> Any:
    if not isinstance(value, dict):
        return value
    for key in ("prompt", "visualPrompt", "visual_prompt", "description"):
        candidate = value.get(key)
        if isinstance(candidate, str):
            return candidate
    return value


def _validate_script_response(script_obj: dict[str, Any]) -> str:
    if "script" not in script_obj:
        raise PermanentError("provider_response_invalid", "provider response has no script field")
    script = script_obj["script"]
    if not isinstance(script, str):
        raise PermanentError("provider_response_invalid", "provider script field is not a string")
    if not script:
        raise PermanentError("provider_response_invalid", "provider returned an empty script")
    if len(script) > 8000:
        raise PermanentError(
            "provider_response_invalid", "provider script exceeds 8000 characters"
        )
    return script


def _validate_storyboard_response(result: dict[str, Any]) -> StoryboardArtifact:
    first, second = _storyboard_prompts(result)
    if not isinstance(first, str) or not isinstance(second, str):
        raise PermanentError(
            "provider_response_invalid", "provider storyboard fields must be strings"
        )
    first = first.strip()
    second = second.strip()
    if not first or not second or len(first) > 2500 or len(second) > 2500:
        raise PermanentError("provider_response_invalid", "provider storyboard prompts are invalid")
    if first == second:
        raise PermanentError(
            "provider_response_invalid", "provider storyboard scenes must be distinct"
        )
    return StoryboardArtifact(first, second)


def _transient_hint_for_text(text: str) -> str | None:
    normalized = text.strip().lower()
    if not normalized or len(normalized) > _MAX_TRANSIENT_MESSAGE_CHARS:
        return None
    for label, pattern in _TRANSIENT_CONTENT_HINTS:
        if pattern in normalized:
            return label
    return None


def _extract_text_content(raw: Any) -> str | None:
    if isinstance(raw, str):
        return raw
    if isinstance(raw, list):
        parts = [
            part["text"]
            for part in raw
            if isinstance(part, dict) and isinstance(part.get("text"), str)
        ]
        return "".join(parts) if parts else None
    return None


def _script_within_limit(candidate: str, is_mc: bool) -> bool:
    stripped = candidate.strip()
    if not stripped:
        return False
    if is_mc:
        parts = split_mc_script_segments(stripped)
        return (
            parts is not None
            and len(parts[0].split()) <= 14
            and len(parts[1].split()) <= 14
            and len(stripped.split()) <= 28
        )
    return len(stripped.split()) <= 26


def _shorten_budget(deadline_monotonic: float | None) -> tuple[float, float] | None:
    shorten_timeout = 15.0
    if deadline_monotonic is not None:
        remaining = deadline_monotonic - time.monotonic()
        if remaining < 8.0:
            return None
        shorten_timeout = min(15.0, remaining - 3.0)
    return shorten_timeout, time.monotonic() + shorten_timeout


def _build_shorten_prompt(script: str, payload: ProductAdPayload, is_mc: bool) -> str:
    keep_parts: list[str] = []
    if payload.price and payload.price.strip():
        keep_parts.append(f"price '{payload.price.strip()}'")
    if payload.promotion and payload.promotion.strip():
        keep_parts.append(f"promotion '{payload.promotion.strip()}'")
    if payload.cta and payload.cta.strip():
        keep_parts.append(f"exact CTA '{payload.cta.strip()}'")
    keep_note = (
        f" Keep {' and '.join(keep_parts)}; trim intro/benefits first if needed."
        if keep_parts
        else ""
    )
    if is_mc:
        return (
            "Shorten this Vietnamese product ad script into EXACTLY TWO short paragraphs "
            "separated by a blank line: Paragraph 1 (9-12 Vietnamese words, MC hook) and "
            "Paragraph 2 (9-12 Vietnamese words, product close + CTA). "
            f"Preserve all facts.{keep_note}\n\nOriginal:\n{script}"
        )
    return (
        "Shorten this Vietnamese product ad script to 18-26 whitespace-separated words "
        "total (max 2 sentences) so spoken audio stays under 9.2 seconds. Preserve key "
        f"facts.{keep_note}\n\nOriginal:\n{script}"
    )


def _contains_exact_cta(text: str, cta: str) -> bool:
    prefix = r"(?<!\w)" if cta[0].isalnum() or cta[0] == "_" else ""
    suffix = r"(?!\w)" if cta[-1].isalnum() or cta[-1] == "_" else ""
    return re.search(f"{prefix}{re.escape(cta)}{suffix}", text) is not None


def _accept_shortened_script(
    original: str, shortened: str, cta: str | None, is_mc: bool
) -> str:
    required_cta = cta.strip() if cta and cta.strip() else None
    cta_preserved = required_cta is None or _contains_exact_cta(shortened, required_cta)
    if _script_within_limit(shortened, is_mc) and cta_preserved:
        return shortened.strip()
    return original


def _decode_json_object(payload_bytes: bytes) -> dict[str, Any]:
    try:
        parsed = json.loads(payload_bytes)
    except (json.JSONDecodeError, UnicodeDecodeError) as exc:
        raise _AttemptFailure(
            PermanentError("provider_response_invalid", "provider response was not valid JSON"),
            "bad_output",
        ) from exc
    if not isinstance(parsed, dict):
        raise _AttemptFailure(
            PermanentError("provider_response_invalid", "provider response was not a JSON object"),
            "bad_output",
        )
    return parsed


def _raise_for_body_error(err: dict[str, Any], model: str) -> NoReturn:
    log_code, tokens = _extract_error_tokens(err)
    if tokens & _MODERATION_ERROR_CODES:
        log.warning(
            "provider returned moderation error in HTTP 200 body",
            extra={"providerErrorCode": log_code, "model": model},
        )
        raise _AttemptFailure(
            PermanentError(
                "provider_request_failed",
                "provider rejected the request due to content moderation",
            ),
            "moderation",
        )
    hint = _transient_hint_for_text(
        " ".join(str(err.get(k) or "") for k in ("code", "type", "message"))
    )
    log.warning(
        "provider returned error object in HTTP 200 body",
        extra={"providerErrorCode": log_code, "matchedHint": hint, "model": model},
    )
    if hint is not None:
        raise _AttemptFailure(
            TransientError(f"provider masked transient failure: {hint}"),
            "masked_transient",
        )
    if tokens & _AUTH_ERROR_CODES:
        err_kind: _FailureKind = "auth_failure"
    elif tokens & _MODEL_REJECTION_CODES:
        err_kind = "model_rejected"
    else:
        err_kind = "bad_request"
    raise _AttemptFailure(
        PermanentError(
            "provider_request_failed", "provider returned an error in HTTP 200 response"
        ),
        err_kind,
    )


def _safe_finish_reason(value: Any) -> str | None:
    if not isinstance(value, str):
        return None
    normalized = value.strip().lower()
    return normalized if normalized in _KNOWN_FINISH_REASONS else "unknown"


def _safe_token_count(value: Any) -> int | None:
    if isinstance(value, bool) or not isinstance(value, int) or value < 0:
        return None
    return value


def _extract_choice_result(parsed: dict[str, Any], model: str) -> dict[str, Any]:
    choices = parsed.get("choices")
    if not (isinstance(choices, list) and choices):
        if isinstance(parsed.get("error"), dict):
            _raise_for_body_error(parsed["error"], model)
        raise _AttemptFailure(
            PermanentError("provider_response_invalid", "provider response has no choices"),
            "bad_output",
        )
    choice = choices[0]
    if not isinstance(choice, dict):
        raise _AttemptFailure(
            PermanentError("provider_response_invalid", "provider choice is not an object"),
            "bad_output",
        )
    safe_finish_reason = _safe_finish_reason(choice.get("finish_reason"))
    if safe_finish_reason == "content_filter":
        log.warning(
            "provider filtered response content",
            extra={"finishReason": "content_filter", "model": model},
        )
        raise _AttemptFailure(
            PermanentError("provider_request_failed", "provider filtered the response"),
            "content_filter",
        )
    raw = _extract_message_content(choice, safe_finish_reason, model)
    return _parse_or_fail_content(raw, parsed, safe_finish_reason, model)


def _extract_message_content(
    choice: dict[str, Any], safe_finish_reason: str | None, model: str
) -> Any:
    message = choice.get("message")
    if not isinstance(message, dict):
        raise _AttemptFailure(
            PermanentError("provider_response_invalid", "provider response has no message object"),
            "bad_output",
        )
    refusal = message.get("refusal")
    has_refusal = bool(refusal.strip()) if isinstance(refusal, str) else bool(refusal)
    if has_refusal:
        log.warning(
            "provider refused response",
            extra={"finishReason": safe_finish_reason, "model": model},
        )
        raise _AttemptFailure(
            PermanentError("provider_request_failed", "provider refused the request"),
            "refusal",
        )
    if "content" not in message:
        raise _AttemptFailure(
            PermanentError("provider_response_invalid", "provider response has no message content"),
            "bad_output",
        )
    return message["content"]


def _parse_or_fail_content(
    raw: Any,
    parsed: dict[str, Any],
    safe_finish_reason: str | None,
    model: str,
) -> dict[str, Any]:
    try:
        result = _parse_structured_content(raw)
    except ValueError as exc:
        usage = parsed.get("usage")
        prompt_tokens = (
            _safe_token_count(usage.get("prompt_tokens")) if isinstance(usage, dict) else None
        )
        raw_text = _extract_text_content(raw)
        transient_hint = _transient_hint_for_text(raw_text) if raw_text is not None else None
        if transient_hint is not None:
            log.warning(
                "provider returned masked transient error",
                extra={
                    "finishReason": safe_finish_reason,
                    "contentLength": len(raw_text) if raw_text is not None else None,
                    "promptTokens": prompt_tokens,
                    "matchedHint": transient_hint,
                    "model": model,
                },
            )
            raise _AttemptFailure(
                TransientError(f"provider masked transient failure: {transient_hint}"),
                "masked_transient",
            ) from exc
        log.warning(
            "provider returned invalid structured content",
            extra={
                "finishReason": safe_finish_reason,
                "contentType": type(raw).__name__,
                "contentLength": len(raw) if isinstance(raw, str) else None,
                "startsWithFence": isinstance(raw, str) and raw.lstrip().startswith("```"),
                "hasJsonBrace": isinstance(raw, str) and "{" in raw,
                "promptTokens": prompt_tokens,
                "model": model,
            },
        )
        raise _AttemptFailure(
            PermanentError(
                "provider_response_invalid", "provider did not honour the response format"
            ),
            "bad_output",
        ) from exc
    if not isinstance(result, dict):
        raise _AttemptFailure(
            PermanentError(
                "provider_response_invalid", "provider structured response is not an object"
            ),
            "bad_output",
        )
    return result


def _try_json_loads(text: str) -> tuple[bool, Any]:
    try:
        return True, json.loads(text)
    except json.JSONDecodeError:
        return False, None


def _scan_json_object(cleaned: str) -> dict[str, Any] | None:
    decoder = json.JSONDecoder()
    index = cleaned.find("{")
    while index != -1:
        try:
            obj, _ = decoder.raw_decode(cleaned, index)
            if isinstance(obj, dict):
                return obj
        except json.JSONDecodeError:
            pass
        index = cleaned.find("{", index + 1)
    return None


def _parse_structured_content(raw: Any) -> Any:
    """Parse JSON from `choices[0].message.content`, tolerating proxy fences or preamble text."""
    if isinstance(raw, dict):
        return raw
    text = _extract_text_content(raw)
    if text is None or not text.strip():
        raise ValueError("content is empty or not text")
    stripped = text.strip()
    ok, parsed = _try_json_loads(stripped)
    if ok:
        return parsed

    cleaned = _THINK_BLOCK_RE.sub("", stripped).strip()
    if cleaned and cleaned != stripped:
        ok, parsed = _try_json_loads(cleaned)
        if ok:
            return parsed

    for match in _CODE_FENCE_RE.finditer(cleaned):
        candidate = match.group(1).strip()
        if candidate:
            ok, parsed = _try_json_loads(candidate)
            if ok:
                return parsed

    scanned = _scan_json_object(cleaned)
    if scanned is not None:
        return scanned
    raise ValueError("no valid JSON object in content")
