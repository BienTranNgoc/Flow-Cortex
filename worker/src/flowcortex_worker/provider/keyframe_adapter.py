"""Replicate adapter for 9:16 keyframe compositing via bytedance/seedream-4."""

from __future__ import annotations

import json
import logging
import tempfile
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from ..errors import PermanentError, TransientError
from .adapter import Abort, KeyframeArtifact, KeyframeRequest, VendorProbe, VideoAbort
from .prompts.templates import scene_setting_instruction
from .replicate_client import (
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

log = logging.getLogger("flowcortex_provider_worker.seedream")

PROVIDER_SEEDREAM = "seedream"
_LABEL = "Seedream"
_MAX_IMAGE_BYTES = 25 * 1024 * 1024
_TERMINAL_FAILURES = {"failed", "canceled"}
_KEYFRAME_WIDTH = 720
_KEYFRAME_HEIGHT = 1280


@dataclass(frozen=True)
class SeedreamConfig:
    api_key: str
    base_url: str = "https://api.replicate.com/v1"
    model: str = "bytedance/seedream-4"
    size: str = "1K"
    request_timeout_seconds: float = 60.0
    poll_interval_seconds: float = 3.0
    poll_timeout_seconds: float = 180.0


@dataclass(frozen=True)
class SeedreamKeyframeAdapter:
    config: SeedreamConfig

    def submit_keyframe(self, request: KeyframeRequest) -> str:
        uploaded_urls = [
            upload_image(
                self.config.base_url,
                api_key=self.config.api_key,
                timeout_seconds=self.config.request_timeout_seconds,
                label=_LABEL,
                image_bytes=img,
                filename_prefix="ref",
                index=idx,
            )
            for idx, img in enumerate(request.reference_images, start=1)
        ]
        setting = scene_setting_instruction(request.scene_preset, request.scene_note)
        prompt = request.prompt
        if setting:
            prompt = (
                f"{prompt}\n\nUse these instructions for the background, "
                f"overriding any earlier setting: {setting}"
            )
        input_body: dict[str, Any] = {
            "prompt": prompt,
            "aspect_ratio": "9:16",
            "size": self.config.size,
            "max_images": 1,
        }
        if uploaded_urls:
            input_body["image_input"] = uploaded_urls
        response = json_request(
            model_predictions_url(self.config.base_url, self.config.model),
            api_key=self.config.api_key,
            timeout_seconds=self.config.request_timeout_seconds,
            label=_LABEL,
            method="POST",
            body=json.dumps({"input": input_body}).encode(),
        )
        task_id = non_empty_string(response, "id")
        if not task_id:
            raise PermanentError(
                "provider_response_invalid", "Seedream submit response has no prediction id"
            )
        return task_id

    def await_keyframe(self, task_id: str, abort: Abort) -> KeyframeArtifact:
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
            )
            status = (non_empty_string(response, "status") or "").lower()
            if status == "succeeded":
                image_url = extract_output_url(response.get("output"))
                if not image_url:
                    raise PermanentError(
                        "provider_response_invalid", "Seedream completed without an image URL"
                    )
                raw = self._download_image(
                    image_url, task_id=task_id, abort=abort, deadline=deadline
                )
                normalized = _normalize_keyframe_jpeg(raw, abort)
                return KeyframeArtifact(
                    body=normalized,
                    width=_KEYFRAME_WIDTH,
                    height=_KEYFRAME_HEIGHT,
                    provider_task_id=task_id,
                )
            if status in _TERMINAL_FAILURES:
                raise VendorJobEnded("failed", f"Seedream prediction ended with status {status}")
            if status not in {"starting", "processing"}:
                raise PermanentError(
                    "provider_response_invalid", "Seedream returned an unknown prediction status"
                )
            if time.monotonic() >= deadline:
                raise VendorJobTimeout(PROVIDER_SEEDREAM, task_id)
            time.sleep(
                min(self.config.poll_interval_seconds, max(0.0, deadline - time.monotonic()))
            )

    def probe_keyframe(self, task_id: str) -> VendorProbe:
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
            url = extract_output_url(body.get("output"))
            if not url or not is_replicate_delivery(url):
                return "gone"
            return probe_media(url, {}, self.config.request_timeout_seconds)
        raise TransientError("Seedream probe read an unknown prediction status")

    def vendor_scope(self) -> dict[str, str]:
        return vendor_scope(self.config.base_url, self.config.api_key)

    def _download_image(
        self, url: str, *, task_id: str, abort: VideoAbort, deadline: float
    ) -> bytes:
        if not is_replicate_delivery(url):
            raise PermanentError(
                "provider_response_invalid", "Seedream output URL outside Replicate"
            )
        body = download_replicate_media(
            url,
            provider=PROVIDER_SEEDREAM,
            label=_LABEL,
            task_id=task_id,
            max_bytes=_MAX_IMAGE_BYTES,
            request_timeout_seconds=self.config.request_timeout_seconds,
            abort=abort,
            deadline=deadline,
            on_http_error=lambda exc: raise_http_error(
                exc, label=_LABEL, gone=RESULT_GONE_STATUSES
            ),
            logger=log,
        )
        if len(body) > _MAX_IMAGE_BYTES or len(body) < 12:
            raise PermanentError("provider_response_invalid", "Seedream output image size invalid")
        return bytes(body)


def _normalize_keyframe_jpeg(raw: bytes, abort: Abort) -> bytes:
    with tempfile.TemporaryDirectory(prefix="flowcortex-kf-") as directory:
        src = Path(directory) / "in.img"
        dst = Path(directory) / "keyframe.jpg"
        src.write_bytes(raw)
        completed = abort.run(
            [
                "ffmpeg",
                "-nostdin",
                "-hide_banner",
                "-loglevel",
                "error",
                "-y",
                "-i",
                str(src),
                "-vf",
                f"scale={_KEYFRAME_WIDTH}:{_KEYFRAME_HEIGHT}:force_original_aspect_ratio=increase,"
                f"crop={_KEYFRAME_WIDTH}:{_KEYFRAME_HEIGHT}",
                "-q:v",
                "3",
                str(dst),
            ]
        )
        if completed.returncode != 0 or not dst.is_file() or dst.stat().st_size == 0:
            raise PermanentError(
                "provider_response_invalid", "keyframe image could not be normalized"
            )
        return dst.read_bytes()
