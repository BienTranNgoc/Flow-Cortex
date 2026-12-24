"""Xood MiniMax H3 (ModelArk-style task API) adapter for one ad-video clip."""

from __future__ import annotations

import json
import logging
import math
import time
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass
from typing import Any, NoReturn

from ..contracts.media_progress import VendorWait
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
    WaitReportingAbort,
)
from .contracts.provider_job import AdVideoPayload
from .vendor_jobs import (
    RESULT_GONE_STATUSES,
    WORKER_USER_AGENT,
    VendorJobEnded,
    VendorJobTimeout,
    VendorNoCapacity,
    VendorResultGone,
    probe_json,
    probe_media,
    vendor_scope,
)

log = logging.getLogger("flowcortex_provider_worker.h3")

PROVIDER_H3 = "h3"
H3_MODEL = "minimax-h3"
_MAX_VIDEO_BYTES = 100 * 1024 * 1024
_DEFAULT_DURATION_SECONDS = 5
_MIN_DURATION_SECONDS = 2
_MAX_DURATION_SECONDS = 15
# Above 480p the service stops at 8 s.
_HIGH_RES_MAX_DURATION_SECONDS = 8
_VALID_RESOLUTIONS = frozenset({"480p", "720p", "1080p"})
_MAX_REFERENCE_IMAGES = 9
_WAITING = {"queued", "running"}
_FAILED = {"failed", "cancelled"}
_WAIT_PHASES = frozenset({"in_queue", "starting_machine", "no_capacity", "rendering"})


class H3KeyRejected(PermanentError):
    """The H3 service refused the provider key (HTTP 401 or 403); never retried."""

    def __init__(self, http_status: int) -> None:
        # The ErrorCode set is closed, so the code stays provider_request_failed.
        super().__init__(
            "provider_request_failed", f"H3 provider key rejected (HTTP {http_status})"
        )


@dataclass(frozen=True)
class H3Config:
    api_key: str
    base_url: str
    allowed_video_host_suffixes: tuple[str, ...] = ()
    model: str = H3_MODEL
    resolution: str = "480p"
    ratio: str = "9:16"
    request_timeout_seconds: float = 60.0
    poll_interval_seconds: float = 12.0
    poll_timeout_seconds: float = 1800.0
    # A pool that reports no capacity this long without a break is given up; a cold start is not.
    no_capacity_give_up_seconds: float = 600.0

    def __post_init__(self) -> None:
        if urllib.parse.urlparse(self.base_url).scheme != "https":
            raise ValueError("H3 base URL must use https")


@dataclass(frozen=True)
class H3Adapter:
    config: H3Config

    def generate_script(self, payload: AdVideoPayload, reference_image: bytes | None = None) -> str:
        raise PermanentError(
            "provider_capability_unavailable", "H3 script generation is not implemented"
        )

    def generate_storyboard(
        self, request: StoryboardRequest, reference_image: bytes | None = None
    ) -> StoryboardArtifact:
        raise PermanentError(
            "provider_capability_unavailable", "H3 storyboard generation is not implemented"
        )

    def speech_identity(self) -> SpeechIdentity:
        raise PermanentError(
            "provider_capability_unavailable", "H3 speech generation is not implemented"
        )

    def generate_speech(self, request: SpeechRequest, abort: Abort) -> SpeechArtifact:
        raise PermanentError(
            "provider_capability_unavailable", "H3 speech generation is not implemented"
        )

    def video_identity(self) -> VideoIdentity:
        return VideoIdentity(
            PROVIDER_H3,
            self.config.model,
            _DEFAULT_DURATION_SECONDS,
            self.config.ratio,
            self.config.resolution,
            False,
        )

    def submit_video(self, request: VideoRequest) -> str:
        duration = request.duration_seconds or _DEFAULT_DURATION_SECONDS
        resolution = request.resolution or self.config.resolution
        if resolution not in _VALID_RESOLUTIONS:
            raise PermanentError(
                "contract_violation", f"H3 does not support resolution={resolution}"
            )
        max_duration = (
            _MAX_DURATION_SECONDS if resolution == "480p" else _HIGH_RES_MAX_DURATION_SECONDS
        )
        if not _MIN_DURATION_SECONDS <= duration <= max_duration:
            raise PermanentError(
                "contract_violation",
                f"H3 does not support durationSeconds={duration} at {resolution}",
            )
        body = json.dumps(
            {
                "model": self.config.model,
                "content": [{"type": "text", "text": request.prompt}, *_image_content(request)],
                "resolution": resolution,
                "ratio": request.aspect_ratio or self.config.ratio,
                "duration": duration,
                "generate_audio": False,
            }
        ).encode()
        response = self._json_request(self._tasks_url(), method="POST", body=body)
        task_id = _string(response, "id")
        if not task_id:
            raise PermanentError("provider_response_invalid", "H3 submit response has no task id")
        return task_id

    def await_video(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
        deadline = time.monotonic() + self.config.poll_timeout_seconds
        task_url = self._task_url(task_id)
        report_wait = abort.report_wait if isinstance(abort, WaitReportingAbort) else None
        last_key: tuple[str, int | None, tuple[int, int] | None] | None = None
        no_capacity_since: float | None = None
        while True:
            abort.check()
            response = self._json_request(task_url, method="GET", task_lookup=True)
            status = (_string(response, "status") or "").lower()
            if status == "succeeded":
                video_url = _nested_string(response, "content", "video_url")
                if not video_url:
                    raise PermanentError(
                        "provider_response_invalid", "H3 completed without a video URL"
                    )
                return VideoArtifact(self._download_video(video_url), task_id)
            if status in _FAILED or status == "expired":
                code = _nested_string(response, "error", "code") or "unknown"
                log.warning(
                    "H3 task failed", extra={"taskStatus": status, "providerErrorCode": code[:100]}
                )
                raise VendorJobEnded(
                    "expired" if status == "expired" else "failed",
                    f"H3 task ended with status {status}",
                )
            if status not in _WAITING:
                raise PermanentError(
                    "provider_response_invalid", "H3 returned an unknown task status"
                )
            wait = _wait_state(response)
            key = _wait_key(wait) if wait is not None else None
            if wait is not None and key != last_key:
                last_key = key
                if report_wait is not None:
                    report_wait(wait)
            if wait is not None and wait.phase == "no_capacity":
                now = time.monotonic()
                no_capacity_since = now if no_capacity_since is None else no_capacity_since
                if now - no_capacity_since >= self.config.no_capacity_give_up_seconds:
                    # Only signal: the capability layer cancels through the shared helper.
                    raise VendorNoCapacity(self.config.no_capacity_give_up_seconds)
            else:
                no_capacity_since = None
            if time.monotonic() >= deadline:
                raise VendorJobTimeout(PROVIDER_H3, task_id)
            remaining = max(0.0, deadline - time.monotonic())
            time.sleep(min(self.config.poll_interval_seconds, remaining))

    def cancel_video(self, task_id: str) -> CancelResult:
        request = urllib.request.Request(
            self._task_url(task_id), method="DELETE", headers=self._headers()
        )
        try:
            with urllib.request.urlopen(request, timeout=self.config.request_timeout_seconds):
                return CancelResult(confirmed=True)
        except urllib.error.HTTPError as exc:
            if exc.code == 409:
                return CancelResult(confirmed=False, reason="already rendering")
            log.warning("H3 cancel failed", extra={"status": exc.code, "providerTaskId": task_id})
            return CancelResult(confirmed=False, reason=f"HTTP {exc.code}")
        except (urllib.error.URLError, TimeoutError) as exc:
            log.warning(
                "H3 cancel failed",
                extra={"errorType": type(exc).__name__, "providerTaskId": task_id},
            )
            return CancelResult(confirmed=False, reason=type(exc).__name__)

    def probe_video(self, task_id: str) -> VendorProbe:
        body = probe_json(
            self._task_url(task_id),
            {"Authorization": f"Bearer {self.config.api_key}"},
            self.config.request_timeout_seconds,
        )
        if body is None:
            return "gone"
        status = (_string(body, "status") or "").lower()
        if status in _WAITING:
            return "running"
        if status == "expired":
            return "expired"
        if status in _FAILED:
            return "failed"
        if status == "succeeded":
            video_url = _nested_string(body, "content", "video_url")
            if not video_url or not self.allows_video_url(video_url):
                return "gone"
            return probe_media(video_url, {}, self.config.request_timeout_seconds)
        raise TransientError("H3 probe read an unknown task status")

    def vendor_scope(self) -> dict[str, str]:
        return vendor_scope(self.config.base_url, self.config.api_key)

    def allows_video_url(self, url: str) -> bool:
        parsed = urllib.parse.urlparse(url)
        host = (parsed.hostname or "").lower()
        suffixes = (s.strip().lower() for s in self.config.allowed_video_host_suffixes)
        # "a.com" is that host or any subdomain; ".a.com" is subdomains only, as in Seedance.
        return bool(
            parsed.scheme == "https" and host and any(_host_matches(host, s) for s in suffixes)
        )

    def _tasks_url(self) -> str:
        return f"{self.config.base_url.rstrip('/')}/contents/generations/tasks"

    def _task_url(self, task_id: str) -> str:
        return f"{self._tasks_url()}/{urllib.parse.quote(task_id, safe='')}"

    def _headers(self) -> dict[str, str]:
        return {
            "Authorization": f"Bearer {self.config.api_key}",
            "Content-Type": "application/json",
            "User-Agent": WORKER_USER_AGENT,
        }

    def _json_request(
        self,
        url: str,
        *,
        method: str,
        body: bytes | None = None,
        task_lookup: bool = False,
    ) -> dict[str, Any]:
        request = urllib.request.Request(url, data=body, method=method, headers=self._headers())
        try:
            with urllib.request.urlopen(
                request, timeout=self.config.request_timeout_seconds
            ) as response:
                response_body = response.read()
        except urllib.error.HTTPError as exc:
            _raise_http_error(exc, gone=frozenset({404}) if task_lookup else frozenset())
        except (urllib.error.URLError, TimeoutError) as exc:
            log.warning("H3 connection failed", extra={"errorType": type(exc).__name__})
            raise TransientError(f"H3 connection failed: {type(exc).__name__}") from exc
        try:
            parsed = json.loads(response_body)
        except json.JSONDecodeError as exc:
            raise PermanentError(
                "provider_response_invalid", "H3 response was not valid JSON"
            ) from exc
        if not isinstance(parsed, dict):
            raise PermanentError("provider_response_invalid", "H3 response was not a JSON object")
        return parsed

    def _download_video(self, url: str) -> bytes:
        if not self.allows_video_url(url):
            raise PermanentError(
                "provider_response_invalid", "H3 video URL is outside the allowed hosts"
            )
        request = urllib.request.Request(
            url, method="GET", headers={"User-Agent": WORKER_USER_AGENT}
        )
        try:
            with urllib.request.urlopen(
                request, timeout=self.config.request_timeout_seconds
            ) as response:
                body = response.read(_MAX_VIDEO_BYTES + 1)
        except urllib.error.HTTPError as exc:
            _raise_http_error(exc, gone=RESULT_GONE_STATUSES, api_call=False)
        except (urllib.error.URLError, TimeoutError) as exc:
            raise TransientError(f"H3 video download failed: {type(exc).__name__}") from exc
        if len(body) > _MAX_VIDEO_BYTES:
            raise PermanentError("provider_response_invalid", "H3 video exceeds 100 MB")
        if len(body) < 12 or body[4:8] != b"ftyp":
            raise PermanentError("provider_response_invalid", "H3 output is not an MP4 file")
        return bytes(body)


def _image_content(request: VideoRequest) -> list[dict[str, Any]]:
    references = request.reference_image_urls
    if not references and request.reference_image_url:
        references = (request.reference_image_url,)
    first_frame = request.first_frame_image_url
    if first_frame is None and references and not request.references_only:
        first_frame, references = references[0], references[1:]
    if len(references) > _MAX_REFERENCE_IMAGES:
        raise PermanentError(
            "contract_violation",
            f"H3 accepts at most {_MAX_REFERENCE_IMAGES} reference images, got {len(references)}",
        )
    # The service takes the reference images before the first frame.
    images = [(url, "reference_image") for url in references]
    if first_frame:
        images.append((first_frame, "first_frame"))
    return [{"type": "image_url", "image_url": {"url": url}, "role": role} for url, role in images]


def _host_matches(host: str, suffix: str) -> bool:
    if not suffix:
        return False
    if suffix.startswith("."):
        return host.endswith(suffix)
    return host == suffix or host.endswith(f".{suffix}")


def _nested_string(value: dict[str, Any], parent: str, child: str) -> str | None:
    nested = value.get(parent)
    result = nested.get(child) if isinstance(nested, dict) else None
    return result if isinstance(result, str) and result else None


def _count(value: Any) -> int | None:
    """A whole number of at least 0, else None (the service's own numbers are never trusted)."""
    if isinstance(value, bool) or not isinstance(value, int | float):
        return None
    return int(value) if math.isfinite(value) and value >= 0 else None


def _wait_key(wait: VendorWait) -> tuple[str, int | None, tuple[int, int] | None]:
    """What the run card shows of a wait: phase, queue position and the rounded minutes.

    Mirrors the card's rounding (frontend etaMinutesText), so a poll that only counts the
    seconds down inside the same minutes is not reported again.
    """
    high_s = wait.etaMaxSeconds
    if not high_s:
        return wait.phase, wait.queuePosition, None
    high = max(1, math.ceil(high_s / 60))
    low_s = wait.etaMinSeconds if wait.etaMinSeconds is not None else high_s
    low = min(high, max(1, math.ceil(low_s / 60)))
    return wait.phase, wait.queuePosition, (low, high)


def _wait_state(response: dict[str, Any]) -> VendorWait | None:
    """Where the service says the task stands; None when it says nothing usable."""
    h3 = response.get("h3")
    phase = h3.get("phase") if isinstance(h3, dict) else None
    if phase not in _WAIT_PHASES or not isinstance(h3, dict):
        return None
    eta = h3.get("eta_seconds")
    low = _count(eta.get("min")) if isinstance(eta, dict) else None
    high = _count(eta.get("max")) if isinstance(eta, dict) else None
    if low is None or high is None:
        low = high = None
    return VendorWait(
        phase=phase,
        queuePosition=_count(h3.get("queue_position")),
        etaMinSeconds=low,
        etaMaxSeconds=high,
    )


def _string(value: dict[str, Any], field: str) -> str | None:
    result = value.get(field)
    return result if isinstance(result, str) and result else None


def _raise_http_error(
    exc: urllib.error.HTTPError,
    *,
    gone: frozenset[int] = frozenset(),
    api_call: bool = True,
) -> NoReturn:
    log.warning("H3 HTTP request failed", extra={"status": exc.code})
    # Only the H3 API takes the key; a 403 on a result download is an expired signed URL.
    if api_call and exc.code in (401, 403):
        raise H3KeyRejected(exc.code) from exc
    if exc.code in (408, 429) or 500 <= exc.code < 600:
        raise TransientError(f"H3 HTTP {exc.code}") from exc
    if exc.code in gone:
        raise VendorResultGone(f"H3 rejected the request with HTTP {exc.code}") from exc
    raise PermanentError(
        "provider_request_failed", f"H3 rejected the request with HTTP {exc.code}"
    ) from exc
