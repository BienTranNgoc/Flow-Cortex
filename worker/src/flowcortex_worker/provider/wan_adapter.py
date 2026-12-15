"""Replicate adapter for a portrait Wan 2.2 5B Fast video clip."""

from __future__ import annotations

import base64
import json
import logging
import time
import urllib.error
import urllib.request
from dataclasses import dataclass
from typing import Any, cast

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
from .replicate_client import (
    cancel_prediction,
    image_mime,
    is_replicate_delivery,
    json_request,
    model_predictions_url,
    non_empty_string,
    prediction_url,
    raise_http_error,
)
from .vendor_jobs import (
    RESULT_GONE_STATUSES,
    WORKER_USER_AGENT,
    VendorJobEnded,
    VendorJobTimeout,
    probe_json,
    probe_media,
    vendor_scope,
)

# Backwards-compatible aliases kept for callers/tests referencing the private names.
_image_mime = image_mime
_is_replicate_delivery = is_replicate_delivery
_string = non_empty_string

log = logging.getLogger("flowcortex_provider_worker.wan")

PROVIDER_WAN = "wan"
_LABEL = "Wan"
_MAX_VIDEO_BYTES = 100 * 1024 * 1024
_DOWNLOAD_ATTEMPTS = 4
_TERMINAL_FAILURES = {"failed", "canceled"}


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
            mime = image_mime(primary_bytes)
            encoded = base64.b64encode(primary_bytes).decode("ascii")
            input_body["image"] = f"data:{mime};base64,{encoded}"
        elif request.reference_image_url:
            input_body["image"] = request.reference_image_url
        response = json_request(
            model_predictions_url(self.config.base_url, self.config.model),
            api_key=self.config.api_key,
            timeout_seconds=self.config.request_timeout_seconds,
            label=_LABEL,
            method="POST",
            body=json.dumps({"input": input_body}).encode(),
            logger=log,
        )
        task_id = non_empty_string(response, "id")
        if not task_id:
            raise PermanentError(
                "provider_response_invalid", "Wan submit response has no prediction id"
            )
        return task_id

    def await_video(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
        deadline = time.monotonic() + self.config.poll_timeout_seconds
        task_url = prediction_url(self.config.base_url, task_id)
        while True:
            abort.check()
            response = json_request(
                task_url,
                api_key=self.config.api_key,
                timeout_seconds=self.config.request_timeout_seconds,
                label=_LABEL,
                method="GET",
                task_lookup=True,
                logger=log,
            )
            status = (non_empty_string(response, "status") or "").lower()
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

    def cancel_video(self, task_id: str) -> CancelResult:
        return cancel_prediction(
            prediction_url(self.config.base_url, task_id),
            api_key=self.config.api_key,
            task_id=task_id,
            label=_LABEL,
            logger=log,
        )

    def probe_video(self, task_id: str) -> VendorProbe:
        body = probe_json(
            prediction_url(self.config.base_url, task_id),
            {"Authorization": f"Bearer {self.config.api_key}"},
            self.config.request_timeout_seconds,
        )
        if body is None:
            return "gone"
        status = (non_empty_string(body, "status") or "").lower()
        if status in {"starting", "processing"}:
            return "running"
        if status in _TERMINAL_FAILURES:
            return "failed"
        if status == "succeeded":
            output = body.get("output")
            if not isinstance(output, str) or not is_replicate_delivery(output):
                return "gone"
            return probe_media(output, {}, self.config.request_timeout_seconds)
        raise TransientError("Wan probe read an unknown prediction status")

    def vendor_scope(self) -> dict[str, str]:
        return vendor_scope(self.config.base_url, self.config.api_key)

    def _download_video(self, url: str) -> bytes:
        if not is_replicate_delivery(url):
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
            raise_http_error(exc, label=_LABEL, gone=RESULT_GONE_STATUSES, logger=log)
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
