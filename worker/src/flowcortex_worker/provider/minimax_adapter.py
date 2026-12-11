"""Replicate adapter for MiniMax H3 Lite/Highspeed multi-reference video generation."""

from __future__ import annotations

import json
import logging
import time
from dataclasses import dataclass
from typing import Any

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
    extract_output_url,
    is_replicate_delivery,
    json_request,
    model_predictions_url,
    non_empty_string,
    prediction_url,
    raise_http_error,
    upload_image,
)
from .vendor_jobs import (
    RESULT_GONE_STATUSES,
    VendorJobEnded,
    VendorJobTimeout,
    download_replicate_media,
    probe_json,
    probe_media,
    vendor_scope,
)

log = logging.getLogger("flowcortex_provider_worker.minimax")

PROVIDER_MINIMAX = "minimax"
_LABEL = "MiniMax"
_MAX_VIDEO_BYTES = 100 * 1024 * 1024
_TERMINAL_FAILURES = {"failed", "canceled"}
_VALID_RESOLUTIONS = {"480P", "768P"}
_VALID_RATIOS = {"21:9", "16:9", "4:3", "1:1", "3:4", "9:16"}


@dataclass(frozen=True)
class MinimaxConfig:
    api_key: str
    base_url: str = "https://api.replicate.com/v1"
    model: str = "minimax/h3-lite"
    resolution: str = "768P"
    duration: int = 5
    aspect_ratio: str = "9:16"
    request_timeout_seconds: float = 60.0
    poll_interval_seconds: float = 5.0
    poll_timeout_seconds: float = 480.0


@dataclass(frozen=True)
class MinimaxAdapter:
    config: MinimaxConfig

    def generate_script(
        self, payload: ProductAdPayload, reference_image: bytes | None = None
    ) -> str:
        raise PermanentError(
            "provider_capability_unavailable", "MiniMax script generation is not implemented"
        )

    def generate_storyboard(
        self, request: StoryboardRequest, reference_image: bytes | None = None
    ) -> StoryboardArtifact:
        raise PermanentError(
            "provider_capability_unavailable", "MiniMax storyboard generation is not implemented"
        )

    def speech_identity(self) -> SpeechIdentity:
        raise PermanentError(
            "provider_capability_unavailable", "MiniMax speech generation is not implemented"
        )

    def generate_speech(self, request: SpeechRequest, abort: Abort) -> SpeechArtifact:
        raise PermanentError(
            "provider_capability_unavailable", "MiniMax speech generation is not implemented"
        )

    def video_identity(self) -> VideoIdentity:
        resolution = self.config.resolution.strip().upper()
        if resolution not in _VALID_RESOLUTIONS:
            raise PermanentError(
                "contract_violation", "MiniMax resolution must be 480P or 768P"
            )
        if not 4 <= self.config.duration <= 10:
            raise PermanentError(
                "contract_violation", "MiniMax duration must be between 4 and 10 seconds"
            )
        if self.config.aspect_ratio not in _VALID_RATIOS:
            raise PermanentError(
                "contract_violation",
                f"Unsupported MiniMax aspect ratio '{self.config.aspect_ratio}'",
            )
        return VideoIdentity(
            PROVIDER_MINIMAX,
            self.config.model,
            self.config.duration,
            self.config.aspect_ratio,
            resolution.lower(),
            False,
        )

    def submit_video(self, request: VideoRequest) -> str:
        identity = self.video_identity()
        duration = request.duration_seconds or identity.duration_seconds
        if not 4 <= duration <= 10:
            raise PermanentError(
                "contract_violation", "MiniMax duration must be between 4 and 10 seconds"
            )
        resolution = (request.resolution or identity.resolution).strip().upper()
        if resolution not in _VALID_RESOLUTIONS:
            raise PermanentError(
                "contract_violation", "MiniMax resolution must be 480P or 768P"
            )
        input_body: dict[str, Any] = {
            "prompt": request.prompt,
            "duration": duration,
            "resolution": resolution,
            "ratio": identity.aspect_ratio,
        }
        # MiniMax H3 rejects first_frame_image combined with reference_image_urls (E006).
        if request.first_frame_image_bytes:
            input_body["first_frame_image"] = upload_image(
                self.config.base_url,
                api_key=self.config.api_key,
                timeout_seconds=self.config.request_timeout_seconds,
                label=_LABEL,
                image_bytes=request.first_frame_image_bytes,
                filename_prefix="reference",
                index=0,
                logger=log,
            )
        else:
            reference_urls = self._resolve_reference_urls(request)
            if reference_urls:
                input_body["reference_image_urls"] = reference_urls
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
                "provider_response_invalid", "MiniMax submit response has no prediction id"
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
                video_url = extract_output_url(response.get("output"))
                if not video_url:
                    raise PermanentError(
                        "provider_response_invalid", "MiniMax completed without a video URL"
                    )
                return VideoArtifact(
                    self._download_video(
                        video_url, task_id=task_id, abort=abort, deadline=deadline
                    ),
                    task_id,
                )
            if status in _TERMINAL_FAILURES:
                log.warning("MiniMax prediction failed", extra={"taskStatus": status})
                raise VendorJobEnded("failed", f"MiniMax prediction ended with status {status}")
            if status not in {"starting", "processing"}:
                raise PermanentError(
                    "provider_response_invalid", "MiniMax returned an unknown prediction status"
                )
            if time.monotonic() >= deadline:
                raise VendorJobTimeout(PROVIDER_MINIMAX, task_id)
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
            output = extract_output_url(body.get("output"))
            if not output or not is_replicate_delivery(output):
                return "gone"
            return probe_media(output, {}, self.config.request_timeout_seconds)
        raise TransientError("MiniMax probe read an unknown prediction status")

    def vendor_scope(self) -> dict[str, str]:
        return vendor_scope(self.config.base_url, self.config.api_key)

    def _resolve_reference_urls(self, request: VideoRequest) -> list[str]:
        if request.reference_image_urls:
            return list(request.reference_image_urls)
        images = request.reference_images or (
            (request.reference_image_bytes,) if request.reference_image_bytes else ()
        )
        if images:
            return [
                upload_image(
                    self.config.base_url,
                    api_key=self.config.api_key,
                    timeout_seconds=self.config.request_timeout_seconds,
                    label=_LABEL,
                    image_bytes=image_bytes,
                    filename_prefix="reference",
                    index=index,
                    logger=log,
                )
                for index, image_bytes in enumerate(images, start=1)
            ]
        if request.reference_image_url:
            return [request.reference_image_url]
        return []

    def _download_video(
        self, url: str, *, task_id: str, abort: VideoAbort, deadline: float
    ) -> bytes:
        if not is_replicate_delivery(url):
            raise PermanentError(
                "provider_response_invalid", "MiniMax video URL is outside Replicate"
            )
        body = download_replicate_media(
            url,
            provider=PROVIDER_MINIMAX,
            label="MiniMax video",
            task_id=task_id,
            max_bytes=_MAX_VIDEO_BYTES,
            request_timeout_seconds=self.config.request_timeout_seconds,
            abort=abort,
            deadline=deadline,
            on_http_error=lambda exc: raise_http_error(
                exc, label=_LABEL, gone=RESULT_GONE_STATUSES, logger=log
            ),
            logger=log,
        )
        if len(body) > _MAX_VIDEO_BYTES:
            raise PermanentError("provider_response_invalid", "MiniMax video exceeds 100 MB")
        if len(body) < 12 or body[4:8] != b"ftyp":
            raise PermanentError("provider_response_invalid", "MiniMax output is not an MP4 file")
        return body
