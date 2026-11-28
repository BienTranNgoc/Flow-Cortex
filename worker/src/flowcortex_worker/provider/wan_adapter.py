"""Replicate adapter for a portrait Wan 2.2 5B Fast video clip."""

from __future__ import annotations

import base64
import json
import logging
import time
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass
from typing import Any, NoReturn, cast

from ..errors import PermanentError, TransientError
from .adapter import (
    Abort,
    CancelResult,
    SpeechArtifact,
    SpeechIdentity,
    SpeechRequest,
    StoryboardArtifact,
    StoryboardRequest,
    VendorProbe,
    VideoAbort,
    VideoArtifact,
    VideoIdentity,
    VideoRequest,
)
from .contracts.provider_job import ProductAdPayload
from .vendor_jobs import (
    RESULT_GONE_STATUSES,
    WORKER_USER_AGENT,
    VendorJobEnded,
    VendorJobTimeout,
    VendorResultGone,
    probe_json,
    probe_media,
    vendor_scope,
)

log = logging.getLogger("flowcortex_provider_worker.wan")

PROVIDER_WAN = "wan"
_MAX_VIDEO_BYTES = 100 * 1024 * 1024
_DOWNLOAD_ATTEMPTS = 4
_TERMINAL_FAILURES = {"failed", "canceled"}
_CANCEL_ATTEMPTS = 3
_CANCEL_RETRY_DELAYS = (1.0, 2.0)
_CANCEL_TIMEOUT_SECONDS = 10.0
_CANCEL_SETTLED_STATUSES = {"canceled", "cancelled", "succeeded", "failed"}


@dataclass(frozen=True)
class WanConfig:
    api_key: str
    base_url: str = "https://api.replicate.com/v1"
    model: str = "wan-video/wan-2.2-5b-fast"
    resolution: str = "480p"
    frames_per_second: int = 24
    num_frames: int = 121
    request_timeout_seconds: float = 60.0
    poll_interval_seconds: float = 5.0
    poll_timeout_seconds: float = 480.0


@dataclass(frozen=True)
class WanAdapter:
    config: WanConfig

    def generate_script(
        self, payload: ProductAdPayload, reference_image: bytes | None = None
    ) -> str:
        raise PermanentError(
            "provider_capability_unavailable", "Wan script generation is not implemented"
        )

    def generate_storyboard(
        self, request: StoryboardRequest, reference_image: bytes | None = None
    ) -> StoryboardArtifact:
        raise PermanentError(
            "provider_capability_unavailable", "Wan storyboard generation is not implemented"
        )

    def speech_identity(self) -> SpeechIdentity:
        raise PermanentError(
            "provider_capability_unavailable", "Wan speech generation is not implemented"
        )

    def generate_speech(self, request: SpeechRequest, abort: Abort) -> SpeechArtifact:
        raise PermanentError(
            "provider_capability_unavailable", "Wan speech generation is not implemented"
        )

    def video_identity(self) -> VideoIdentity:
        if self.config.resolution not in {"480p", "720p"}:
            raise PermanentError(
                "contract_violation", "Wan resolution must be 480p or 720p"
            )
        if not 81 <= self.config.num_frames <= 121:
            raise PermanentError(
                "contract_violation", "Wan num_frames must be between 81 and 121"
            )
        if not 5 <= self.config.frames_per_second <= 30:
            raise PermanentError(
                "contract_violation", "Wan FPS must be between 5 and 30"
            )
        return VideoIdentity(
            PROVIDER_WAN,
            self.config.model,
            5,
            "9:16",
            self.config.resolution,
            False,
        )

    def submit_video(self, request: VideoRequest) -> str:
        effective_resolution = request.resolution or self.config.resolution
        if effective_resolution not in {"480p", "720p"}:
            raise PermanentError(
                "contract_violation",
                f"Wan resolution must be 480p or 720p, got '{effective_resolution}'",
            )
        if request.duration_seconds is not None:
            effective_fps, effective_frames = _fit_duration(
                request.duration_seconds, self.config.frames_per_second
            )
        else:
            effective_fps, effective_frames = (
                self.config.frames_per_second,
                self.config.num_frames,
            )
        model_path = "/".join(
            urllib.parse.quote(part, safe="") for part in self.config.model.split("/")
        )
        input_body: dict[str, Any] = {
            "prompt": request.prompt,
            "go_fast": True,
            "num_frames": effective_frames,
            "resolution": effective_resolution,
            "aspect_ratio": "9:16",
            "sample_shift": 8,
            "frames_per_second": effective_fps,
            "disable_safety_checker": False,
        }
        primary_bytes = request.first_frame_image_bytes or request.reference_image_bytes
        if primary_bytes:
            mime = _image_mime(primary_bytes)
            encoded = base64.b64encode(primary_bytes).decode("ascii")
            input_body["image"] = f"data:{mime};base64,{encoded}"
        elif request.reference_image_url:
            input_body["image"] = request.reference_image_url
        body = json.dumps({"input": input_body}).encode()
        response = self._json_request(
            f"{self.config.base_url.rstrip('/')}/models/{model_path}/predictions",
            method="POST",
            body=body,
        )
        task_id = _string(response, "id")
        if not task_id:
            raise PermanentError(
                "provider_response_invalid", "Wan submit response has no prediction id"
            )
        return task_id

    def await_video(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
        deadline = time.monotonic() + self.config.poll_timeout_seconds
        task_url = self._task_url(task_id)
        while True:
            abort.check()
            response = self._json_request(task_url, method="GET", task_lookup=True)
            status = (_string(response, "status") or "").lower()
            if status == "succeeded":
                output = response.get("output")
                video_url = output if isinstance(output, str) else None
                if not video_url:
                    raise PermanentError(
                        "provider_response_invalid", "Wan completed without a video URL"
                    )
                return VideoArtifact(self._download_video(video_url), task_id)
            if status in _TERMINAL_FAILURES:
                # Replicate's `error` is free text with no machine code; it can echo paths,
                # prompts or tokens, so only the fixed status reaches logs and members.
                log.warning("Wan prediction failed", extra={"taskStatus": status})
                raise VendorJobEnded("failed", f"Wan prediction ended with status {status}")
            if status not in {"starting", "processing"}:
                raise PermanentError(
                    "provider_response_invalid", "Wan returned an unknown prediction status"
                )
            if time.monotonic() >= deadline:
                raise VendorJobTimeout(PROVIDER_WAN, task_id)
            remaining = max(0.0, deadline - time.monotonic())
            delay = min(self.config.poll_interval_seconds, remaining)
            wait_fn = getattr(abort, "wait", None)
            if callable(wait_fn):
                wait_fn(delay)
            else:
                time.sleep(delay)

    def _cancel_video_attempt(
        self, url: str, task_id: str, attempt: int
    ) -> tuple[CancelResult | None, str]:
        request = urllib.request.Request(
            url,
            data=b"",
            method="POST",
            headers={
                "Authorization": f"Bearer {self.config.api_key}",
                "User-Agent": WORKER_USER_AGENT,
            },
        )
        try:
            with urllib.request.urlopen(request, timeout=_CANCEL_TIMEOUT_SECONDS) as response:
                parsed = json.loads(response.read())
            if not isinstance(parsed, dict):
                return None, "cancel response was not a JSON object"
            status = (_string(parsed, "status") or "").lower()
            if status in _CANCEL_SETTLED_STATUSES:
                log.info(
                    "Wan prediction cancel settled",
                    extra={"providerTaskId": task_id, "taskStatus": status},
                )
                return CancelResult(confirmed=True, status=status), ""
            return None, f"unexpected prediction status '{status or 'missing'}'"
        except urllib.error.HTTPError as exc:
            reason = f"HTTP {exc.code}"
            log.warning(
                "Wan prediction cancel HTTP error",
                extra={
                    "providerTaskId": task_id,
                    "status": exc.code,
                    "cancelAttempt": attempt,
                },
            )
            if exc.code not in (408, 429) and not (500 <= exc.code < 600):
                return CancelResult(confirmed=False, reason=reason), reason
            return None, reason
        except (urllib.error.URLError, TimeoutError, ValueError) as exc:
            reason = type(exc).__name__
            log.warning(
                "Wan prediction cancel failed",
                extra={
                    "providerTaskId": task_id,
                    "errorType": reason,
                    "cancelAttempt": attempt,
                },
            )
            return None, reason

    def cancel_video(self, task_id: str) -> CancelResult:
        url = f"{self._task_url(task_id)}/cancel"
        last_reason = "cancel request failed"
        for attempt in range(1, _CANCEL_ATTEMPTS + 1):
            result, last_reason = self._cancel_video_attempt(url, task_id, attempt)
            if result is not None:
                return result
            if attempt < _CANCEL_ATTEMPTS:
                time.sleep(_CANCEL_RETRY_DELAYS[attempt - 1])
        log.warning(
            "Wan prediction %s cancel unconfirmed after retries",
            task_id,
            extra={"providerTaskId": task_id, "reason": last_reason},
        )
        return CancelResult(confirmed=False, reason=last_reason)

    def probe_video(self, task_id: str) -> VendorProbe:
        body = probe_json(
            self._task_url(task_id),
            {"Authorization": f"Bearer {self.config.api_key}"},
            self.config.request_timeout_seconds,
        )
        if body is None:
            return "gone"
        status = (_string(body, "status") or "").lower()
        if status in {"starting", "processing"}:
            return "running"
        if status in _TERMINAL_FAILURES:
            return "failed"
        if status == "succeeded":
            output = body.get("output")
            if not isinstance(output, str) or not _is_replicate_delivery(output):
                return "gone"
            return probe_media(output, {}, self.config.request_timeout_seconds)
        raise TransientError("Wan probe read an unknown prediction status")

    def vendor_scope(self) -> dict[str, str]:
        return vendor_scope(self.config.base_url, self.config.api_key)

    def _task_url(self, task_id: str) -> str:
        return f"{self.config.base_url.rstrip('/')}/predictions/{urllib.parse.quote(task_id)}"

    def _json_request(
        self,
        url: str,
        *,
        method: str,
        body: bytes | None = None,
        task_lookup: bool = False,
    ) -> dict[str, Any]:
        request = urllib.request.Request(
            url,
            data=body,
            method=method,
            headers={
                "Authorization": f"Bearer {self.config.api_key}",
                "Content-Type": "application/json",
                "User-Agent": WORKER_USER_AGENT,
            },
        )
        try:
            with urllib.request.urlopen(
                request, timeout=self.config.request_timeout_seconds
            ) as response:
                response_body = response.read()
        except urllib.error.HTTPError as exc:
            _raise_http_error(exc, gone=frozenset({404}) if task_lookup else frozenset())
        except (urllib.error.URLError, TimeoutError) as exc:
            log.warning("Wan connection failed", extra={"errorType": type(exc).__name__})
            raise TransientError(f"Wan connection failed: {type(exc).__name__}") from exc
        try:
            parsed = json.loads(response_body)
        except json.JSONDecodeError as exc:
            raise PermanentError(
                "provider_response_invalid", "Wan response was not valid JSON"
            ) from exc
        if not isinstance(parsed, dict):
            raise PermanentError(
                "provider_response_invalid", "Wan response was not a JSON object"
            )
        return parsed

    def _download_video(self, url: str) -> bytes:
        if not _is_replicate_delivery(url):
            raise PermanentError(
                "provider_response_invalid", "Wan video URL is outside Replicate"
            )
        last_error: TransientError | None = None
        for attempt in range(1, _DOWNLOAD_ATTEMPTS + 1):
            try:
                body = self._download_once(url)
                break
            except TransientError as exc:
                last_error = exc
                if attempt == _DOWNLOAD_ATTEMPTS:
                    raise
                log.warning(
                    "Wan video download will retry",
                    extra={"downloadAttempt": attempt, "errorType": type(exc.__cause__).__name__},
                )
                time.sleep(float(2 ** (attempt - 1)))
        else:  # pragma: no cover - the loop either returns bytes or raises
            raise last_error or TransientError("Wan video download failed")
        if len(body) > _MAX_VIDEO_BYTES:
            raise PermanentError("provider_response_invalid", "Wan video exceeds 100 MB")
        if len(body) < 12 or body[4:8] != b"ftyp":
            raise PermanentError("provider_response_invalid", "Wan output is not an MP4 file")
        return body

    def _download_once(self, url: str) -> bytes:
        try:
            req = urllib.request.Request(
                url,
                method="GET",
                headers={"User-Agent": WORKER_USER_AGENT},
            )
            with urllib.request.urlopen(
                req,
                timeout=self.config.request_timeout_seconds,
            ) as response:
                return cast(bytes, response.read(_MAX_VIDEO_BYTES + 1))
        except urllib.error.HTTPError as exc:
            _raise_http_error(exc, gone=RESULT_GONE_STATUSES)
        except (urllib.error.URLError, TimeoutError) as exc:
            raise TransientError(f"Wan video download failed: {type(exc).__name__}") from exc


def _fit_duration(duration_seconds: int, configured_fps: int) -> tuple[int, int]:
    """Frame rate and frame count for a clip of `duration_seconds`.

    Wan accepts 81-121 frames at 5-30 fps. The configured rate is kept when it fits; a longer
    clip lowers the rate instead (10 s -> 12 fps x 120 + 1 = 121 frames).
    """
    for fps in (configured_fps, min(30, 120 // max(duration_seconds, 1))):
        frames = duration_seconds * fps + 1
        if 5 <= fps <= 30 and 81 <= frames <= 121:
            return fps, frames
    raise PermanentError(
        "contract_violation",
        f"Wan does not support durationSeconds={duration_seconds}",
    )


def _string(value: dict[str, Any], field: str) -> str | None:
    result = value.get(field)
    return result if isinstance(result, str) and result else None


def _is_replicate_delivery(url: str) -> bool:
    parsed = urllib.parse.urlparse(url)
    hostname = parsed.hostname or ""
    return parsed.scheme == "https" and (
        hostname == "replicate.delivery" or hostname.endswith(".replicate.delivery")
    )


def _raise_http_error(
    exc: urllib.error.HTTPError, *, gone: frozenset[int] = frozenset()
) -> NoReturn:
    log.warning("Wan HTTP request failed", extra={"status": exc.code})
    if exc.code in (408, 429) or 500 <= exc.code < 600:
        raise TransientError(f"Wan HTTP {exc.code}") from exc
    if exc.code in gone:
        raise VendorResultGone(f"Wan rejected the request with HTTP {exc.code}") from exc
    raise PermanentError(
        "provider_request_failed", f"Wan rejected the request with HTTP {exc.code}"
    ) from exc


def _image_mime(body: bytes) -> str:
    if body[:8] == b"\x89PNG\r\n\x1a\n":
        return "image/png"
    if body[:3] == b"\xff\xd8\xff":
        return "image/jpeg"
    if body[:6] in (b"GIF87a", b"GIF89a"):
        return "image/gif"
    if body[:4] == b"RIFF" and body[8:12] == b"WEBP":
        return "image/webp"
    raise PermanentError("input_rejected", "product image format is not supported")
