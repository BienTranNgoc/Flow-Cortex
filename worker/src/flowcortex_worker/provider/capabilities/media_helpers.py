"""Reference media loading, normalization, probing, and idempotency-key helpers."""

from __future__ import annotations

import hashlib
import io
import tempfile
import wave
from pathlib import Path

from ...errors import PermanentError
from ..adapter import SpeechIdentity, SpeechRequest, VideoIdentity, VideoRequest
from ..contracts.provider_job import (
    GenerateKeyframeJob,
    GenerateScriptJob,
    GenerateStoryboardJob,
    GenerateVideoJob,
)
from .types import _CLIP_FILENAME, ExecutionContext

_CLIP_WIDTH = 480
_CLIP_HEIGHT = 854
_CLIP_CRF = "18"


def _resolve_reference_images(
    job: GenerateVideoJob, context: ExecutionContext, *, by_url: bool
) -> tuple[tuple[bytes, ...], tuple[str, ...]]:
    """Returns (images, urls) of the job's reference images (0..3)."""
    images = _fetch_reference_images(job, context)
    if not images:
        return (), ()
    if not by_url or not job.inputs:
        return images, ()
    urls = tuple(
        context.storage.presigned_get_url(
            ref.bucket, ref.objectKey, expires_seconds=job.maxRuntimeSeconds
        )
        for ref in job.inputs
    )
    return images, urls


def _fetch_reference_images(
    job: GenerateStoryboardJob | GenerateVideoJob | GenerateKeyframeJob,
    context: ExecutionContext,
    *,
    max_images: int = 4,
) -> tuple[bytes, ...]:
    inputs = job.inputs or ()
    if not inputs:
        return ()
    if len(inputs) > max_images:
        raise PermanentError(
            "contract_violation",
            f"{job.capability} accepts at most {max_images} reference images",
        )
    bodies: list[bytes] = []
    for reference in inputs:
        body = context.storage.fetch_bytes(reference.bucket, reference.objectKey, context.abort)
        if not _looks_like_image(body):
            raise PermanentError(
                "input_rejected",
                f"reference image '{reference.key}' is not a recognised image format",
            )
        bodies.append(body)
    return tuple(bodies)


def _fetch_reference_image(
    job: GenerateScriptJob | GenerateStoryboardJob | GenerateVideoJob, context: ExecutionContext
) -> bytes | None:
    inputs = job.inputs or ()
    if not inputs:
        return None
    if len(inputs) > 1:
        raise PermanentError(
            "contract_violation",
            f"{job.capability} accepts at most one reference image",
        )
    reference = inputs[0]
    body = context.storage.fetch_bytes(reference.bucket, reference.objectKey, context.abort)
    if not _looks_like_image(body):
        raise PermanentError(
            "input_rejected",
            f"reference image '{reference.key}' is not a recognised image format",
        )
    return body


def _looks_like_image(body: bytes) -> bool:
    if len(body) < 12:
        return False
    if body[:8] == b"\x89PNG\r\n\x1a\n":
        return True
    if body[:3] == b"\xff\xd8\xff":
        return True
    if body[:6] in (b"GIF87a", b"GIF89a"):
        return True
    return bool(body[:4] == b"RIFF" and body[8:12] == b"WEBP")


def _normalize_video(
    body: bytes,
    context: ExecutionContext,
    *,
    duration_seconds: float | int = 5,
    aspect_ratio: str = "9:16",
    size: tuple[int, int] | None = None,
) -> bytes:
    """`size` fills that exact frame without bars; without it the clip is padded to 480p."""
    width, height = (
        (_CLIP_HEIGHT, _CLIP_WIDTH) if aspect_ratio == "16:9" else (_CLIP_WIDTH, _CLIP_HEIGHT)
    )
    if size is None:
        video_filter = (
            f"scale={width}:{height}:force_original_aspect_ratio=decrease,"
            f"pad={width}:{height}:(ow-iw)/2:(oh-ih)/2:black"
        )
    else:
        frame = f"{size[0]}:{size[1]}"
        video_filter = f"scale={frame}:force_original_aspect_ratio=increase,crop={frame},setsar=1"
    with tempfile.TemporaryDirectory(prefix="flowcortex-video-") as directory:
        source = Path(directory) / "source.mp4"
        output = Path(directory) / _CLIP_FILENAME
        source.write_bytes(body)
        completed = context.abort.run(
            [
                "ffmpeg",
                "-nostdin",
                "-hide_banner",
                "-loglevel",
                "error",
                "-y",
                "-i",
                str(source),
                "-t",
                str(duration_seconds),
                "-vf",
                video_filter,
                "-an",
                "-c:v",
                "libx264",
                "-preset",
                "fast",
                "-crf",
                _CLIP_CRF,
                "-pix_fmt",
                "yuv420p",
                "-movflags",
                "+faststart",
                str(output),
            ]
        )
        if completed.returncode != 0 or not output.is_file() or output.stat().st_size == 0:
            raise PermanentError(
                "provider_response_invalid", "generated video could not be normalized"
            )
        return output.read_bytes()


def _valid_wav(body: bytes, duration_ms: int, sample_rate: int) -> bool:
    try:
        with wave.open(io.BytesIO(body), "rb") as audio:
            frames = audio.getnframes()
            actual_rate = audio.getframerate()
            valid = (
                audio.getnchannels() == 1
                and audio.getsampwidth() == 2
                and actual_rate == sample_rate
            )
    except (EOFError, wave.Error):
        return False
    actual_duration = max(1, round(frames * 1000 / actual_rate)) if actual_rate else 0
    return valid and frames > 0 and actual_duration == duration_ms


def _speech_idempotency_key(request: SpeechRequest, identity: SpeechIdentity) -> str:
    value = "\0".join(
        (
            str(request.source_revision_id),
            request.profile,
            identity.provider,
            identity.voice,
            identity.speed,
        )
    )
    return hashlib.sha256(value.encode()).hexdigest()


def _video_idempotency_key(request: VideoRequest, identity: VideoIdentity) -> str:
    if len(request.reference_images) > 1:
        image_digest = hashlib.sha256(
            b"\0".join(hashlib.sha256(img).digest() for img in request.reference_images)
        ).hexdigest()
    elif request.reference_image_bytes or request.reference_image_url:
        image_digest = hashlib.sha256(request.reference_image_bytes or b"").hexdigest()
    else:
        image_digest = ""
    first_frame_digest = (
        hashlib.sha256(request.first_frame_image_bytes).hexdigest()
        if request.first_frame_image_bytes
        else ""
    )
    parts = [
        str(request.source_revision_id),
        request.profile,
        identity.provider,
        identity.model,
        str(identity.duration_seconds),
        identity.aspect_ratio,
        identity.resolution,
        str(identity.generate_audio).lower(),
        hashlib.sha256(request.prompt.encode()).hexdigest(),
        image_digest,
    ]
    if first_frame_digest:
        parts.append(first_frame_digest)
    if request.fit_first_frame:
        parts.append("fitFirstFrame")
    return hashlib.sha256("\0".join(parts).encode()).hexdigest()


def _probe_duration_seconds(body: bytes, context: ExecutionContext) -> float | None:
    with tempfile.TemporaryDirectory(prefix="flowcortex-probe-") as directory:
        path = Path(directory) / _CLIP_FILENAME
        path.write_bytes(body)
        if not hasattr(context.abort, "run"):
            return None
        completed = context.abort.run(
            [
                "ffprobe",
                "-v",
                "error",
                "-show_entries",
                "format=duration",
                "-of",
                "default=noprint_wrappers=1:nokey=1",
                str(path),
            ]
        )
        if completed.returncode != 0:
            return None
        try:
            value = float((completed.stdout or b"").decode().strip())
            return value if value > 0 else None
        except ValueError:
            return None
