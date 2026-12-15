"""Replicate adapter for kwaivgi/kling-lip-sync with automatic local 720p upscale."""

from __future__ import annotations

import json
import logging
import tempfile
import time
from dataclasses import dataclass
from pathlib import Path

from ..errors import PermanentError, TransientError
from .adapter import Abort, LipsyncRequest, VendorProbe, VideoAbort, VideoArtifact
from .replicate_client import (
    is_replicate_delivery,
    json_request,
    model_predictions_url,
    non_empty_string,
    prediction_url,
    raise_http_error,
    upload_binary,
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

log = logging.getLogger("flowcortex_provider_worker.kling_lipsync")

PROVIDER_KLING_LIPSYNC = "kling_lipsync"
_LABEL = "Kling LipSync"
_MAX_VIDEO_BYTES = 100 * 1024 * 1024
_TERMINAL_FAILURES = {"failed", "canceled"}


@dataclass(frozen=True)
class KlingLipsyncConfig:
    api_key: str
    base_url: str = "https://api.replicate.com/v1"
    model: str = "kwaivgi/kling-lip-sync"
    request_timeout_seconds: float = 60.0
    poll_interval_seconds: float = 5.0
    poll_timeout_seconds: float = 480.0


@dataclass(frozen=True)
class KlingLipsyncAdapter:
    config: KlingLipsyncConfig

    def submit_lipsync(self, request: LipsyncRequest, abort: Abort) -> str:
        video_720p = _upscale_to_720p(
            request.video_bytes, abort, max_duration_seconds=request.duration_seconds
        )
        video_url = upload_binary(
            self.config.base_url,
            api_key=self.config.api_key,
            timeout_seconds=self.config.request_timeout_seconds,
            label=_LABEL,
            payload=video_720p,
            filename="clip_720p.mp4",
            mime="video/mp4",
        )
        audio_url = upload_binary(
            self.config.base_url,
            api_key=self.config.api_key,
            timeout_seconds=self.config.request_timeout_seconds,
            label=_LABEL,
            payload=request.audio_bytes,
            filename="mc_hook.wav",
            mime="audio/wav",
        )
        body = json.dumps({"input": {"video_url": video_url, "audio_file": audio_url}}).encode()
        response = json_request(
            model_predictions_url(self.config.base_url, self.config.model),
            api_key=self.config.api_key,
            timeout_seconds=self.config.request_timeout_seconds,
            label=_LABEL,
            method="POST",
            body=body,
        )
        task_id = non_empty_string(response, "id")
        if not task_id:
            raise PermanentError(
                "provider_response_invalid", "Kling LipSync submit response has no prediction id"
            )
        return task_id

    def await_lipsync(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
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
                output = response.get("output")
                video_url = output if isinstance(output, str) and output else None
                if not video_url:
                    raise PermanentError(
                        "provider_response_invalid", "Kling LipSync completed without a video URL"
                    )
                return VideoArtifact(
                    self._download_video(
                        video_url, task_id=task_id, abort=abort, deadline=deadline
                    ),
                    task_id,
                )
            if status in _TERMINAL_FAILURES:
                log.warning("Kling LipSync prediction failed", extra={"taskStatus": status})
                raise VendorJobEnded(
                    "failed", f"Kling LipSync prediction ended with status {status}"
                )
            if status not in {"starting", "processing"}:
                raise PermanentError(
                    "provider_response_invalid", "Kling LipSync returned an unknown status"
                )
            if time.monotonic() >= deadline:
                raise VendorJobTimeout(PROVIDER_KLING_LIPSYNC, task_id)
            time.sleep(
                min(self.config.poll_interval_seconds, max(0.0, deadline - time.monotonic()))
            )

    def probe_lipsync(self, task_id: str) -> VendorProbe:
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
        raise TransientError("Kling LipSync probe read an unknown status")

    def vendor_scope(self) -> dict[str, str]:
        return vendor_scope(self.config.base_url, self.config.api_key)

    def _download_video(
        self, url: str, *, task_id: str, abort: VideoAbort, deadline: float
    ) -> bytes:
        if not is_replicate_delivery(url):
            raise PermanentError("provider_response_invalid", "Kling LipSync URL outside Replicate")
        body = download_replicate_media(
            url,
            provider=PROVIDER_KLING_LIPSYNC,
            label=_LABEL,
            task_id=task_id,
            max_bytes=_MAX_VIDEO_BYTES,
            request_timeout_seconds=self.config.request_timeout_seconds,
            abort=abort,
            deadline=deadline,
            on_http_error=lambda exc: raise_http_error(
                exc, label=_LABEL, gone=RESULT_GONE_STATUSES
            ),
            logger=log,
        )
        if len(body) > _MAX_VIDEO_BYTES or len(body) < 12 or body[4:8] != b"ftyp":
            raise PermanentError(
                "provider_response_invalid", "Kling LipSync output is not a valid MP4"
            )
        return bytes(body)


def _upscale_to_720p(
    video_bytes: bytes, abort: Abort, *, max_duration_seconds: float | None = None
) -> bytes:
    """kwaivgi/kling-lip-sync requires >= 720p input; local ffmpeg upscale is free."""
    with tempfile.TemporaryDirectory(prefix="flowcortex-lipsync-") as directory:
        src = Path(directory) / "in.mp4"
        dst = Path(directory) / "up720p.mp4"
        src.write_bytes(video_bytes)
        cmd = [
            "ffmpeg",
            "-nostdin",
            "-hide_banner",
            "-loglevel",
            "error",
            "-y",
            "-i",
            str(src),
        ]
        if max_duration_seconds is not None and max_duration_seconds > 0:
            cmd.extend(["-t", f"{max_duration_seconds:.3f}"])
        cmd.extend(
            [
                "-vf",
                "scale=720:1280:flags=lanczos:force_original_aspect_ratio=decrease,"
                "pad=720:1280:(ow-iw)/2:(oh-ih)/2:black,setsar=1",
                "-an",
                "-c:v",
                "libx264",
                "-preset",
                "fast",
                "-pix_fmt",
                "yuv420p",
                str(dst),
            ]
        )
        completed = abort.run(cmd)
        if completed.returncode != 0 or not dst.is_file() or dst.stat().st_size == 0:
            raise PermanentError(
                "provider_response_invalid", "video could not be upscaled for lip-sync"
            )
        return dst.read_bytes()
