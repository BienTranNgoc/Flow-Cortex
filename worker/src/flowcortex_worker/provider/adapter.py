from __future__ import annotations

import hashlib
import io
import subprocess
import tempfile
import wave
from collections.abc import Callable
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Literal, Protocol
from uuid import UUID

from ..contracts.media_progress import VendorWait
from ..errors import PermanentError
from .contracts.provider_job import AdVideoPayload

VendorProbe = Literal["running", "succeeded", "failed", "expired", "gone"]


class Abort(Protocol):
    """The job's kill switch: subprocesses and transfers must stop when it fires."""

    def check(self) -> None: ...

    def on_kill(self, callback: Callable[[], None]) -> None: ...

    def run(self, argv: list[str]) -> subprocess.CompletedProcess[bytes]: ...


@dataclass(frozen=True)
class SpeechArtifact:
    body: bytes
    duration_ms: int
    provider: str
    voice: str
    speed: str
    mime: str = "audio/wav"


@dataclass(frozen=True)
class StoryboardRequest:
    script: str
    source_revision_id: UUID
    template_id: str | None = None
    scene_preset: str | None = None
    scene_note: str | None = None
    mc_hook_script: str | None = None
    product_close_script: str | None = None
    reference_roles: tuple[str, ...] = ()


@dataclass(frozen=True)
class StoryboardArtifact:
    scene_1_prompt: str
    scene_2_prompt: str
    keyframe_prompt: str | None = None


@dataclass(frozen=True)
class SpeechRequest:
    script: str
    source_revision_id: UUID
    profile: str = "vi_voice_v1"
    voice: str | None = None
    voice_gender: str | None = None
    mc_hook_script: str | None = None
    product_close_script: str | None = None


@dataclass(frozen=True)
class SpeechIdentity:
    provider: str
    voice: str
    speed: str
    sample_rate: int


@dataclass(frozen=True)
class KeyframeRequest:
    prompt: str
    source_revision_id: UUID
    profile: str = "vertical_ad_keyframe_v1"
    reference_images: tuple[bytes, ...] = ()
    scene_preset: str | None = None
    scene_note: str | None = None


@dataclass(frozen=True)
class KeyframeArtifact:
    body: bytes
    width: int
    height: int
    provider_task_id: str
    format: str = "jpg"
    mime: str = "image/jpeg"


@dataclass(frozen=True)
class VideoRequest:
    prompt: str
    source_revision_id: UUID
    profile: str = "vertical_ad_clip_v1"
    reference_image_url: str | None = None
    reference_image_bytes: bytes | None = None
    reference_images: tuple[bytes, ...] = ()
    reference_image_urls: tuple[str, ...] = ()
    duration_seconds: int | None = None
    resolution: str | None = None
    first_frame_image_bytes: bytes | None = None
    first_frame_image_url: str | None = None
    aspect_ratio: str | None = None
    # The first frame is scaled to the delivered size and is the only picture sent.
    fit_first_frame: bool = False


@dataclass(frozen=True)
class LipsyncRequest:
    video_bytes: bytes
    audio_bytes: bytes
    source_revision_id: UUID
    duration_seconds: float = 5.0
    profile: str = "vertical_ad_lipsync_v1"


@dataclass(frozen=True)
class VideoIdentity:
    provider: str
    model: str
    duration_seconds: int
    aspect_ratio: str
    resolution: str
    generate_audio: bool


@dataclass(frozen=True)
class VideoArtifact:
    body: bytes
    provider_task_id: str
    mime: str = "video/mp4"


@dataclass(frozen=True)
class CancelResult:
    confirmed: bool
    status: str | None = None
    reason: str | None = None


class ScriptAbort(Protocol):
    def check(self) -> None: ...


class VideoAbort(Protocol):
    def check(self) -> None: ...


class WaitReportingAbort:
    """A VideoAbort that also carries where the adapter reports its vendor job's wait state.

    Every other attribute (`wait`, `run`, ...) is the wrapped abort's, so an adapter that has no
    wait state to report works with it unchanged.
    """

    def __init__(self, abort: VideoAbort, report_wait: Callable[[VendorWait], None]) -> None:
        self._abort = abort
        self.report_wait = report_wait

    def check(self) -> None:
        self._abort.check()

    def __getattr__(self, name: str) -> Any:
        return getattr(self._abort, name)


class ScriptAdapter(Protocol):
    def generate_script(
        self,
        payload: AdVideoPayload,
        reference_image: bytes | None = None,
        *,
        abort: ScriptAbort | None = None,
        deadline_monotonic: float | None = None,
    ) -> str: ...
    def generate_storyboard(
        self,
        request: StoryboardRequest,
        reference_image: bytes | None = None,
        *,
        reference_images: tuple[bytes, ...] = (),
        abort: ScriptAbort | None = None,
        deadline_monotonic: float | None = None,
    ) -> StoryboardArtifact: ...
class SpeechAdapter(Protocol):
    def speech_identity(self) -> SpeechIdentity: ...
    def generate_speech(self, request: SpeechRequest, abort: Abort) -> SpeechArtifact: ...


class VideoAdapter(Protocol):
    def video_identity(self) -> VideoIdentity: ...
    def submit_video(self, request: VideoRequest) -> str: ...
    def await_video(self, task_id: str, abort: VideoAbort) -> VideoArtifact: ...
    def probe_video(self, task_id: str) -> VendorProbe:
        """One look at a vendor job: running, succeeded (result still retrievable), failed,
        expired or gone. Raises when the vendor cannot answer."""
        ...

    def vendor_scope(self) -> dict[str, str]:
        """Endpoint host and key hash that scope this adapter's job ids (see `vendor_scope`)."""
        ...

    def cancel_video(self, task_id: str) -> CancelResult: ...


class KeyframeAdapter(Protocol):
    def submit_keyframe(self, request: KeyframeRequest) -> str: ...
    def await_keyframe(self, task_id: str, abort: Abort) -> KeyframeArtifact: ...
    def probe_keyframe(self, task_id: str) -> VendorProbe: ...
    def vendor_scope(self) -> dict[str, str]: ...


class LipsyncAdapter(Protocol):
    def submit_lipsync(self, request: LipsyncRequest, abort: Abort) -> str: ...
    def await_lipsync(self, task_id: str, abort: VideoAbort) -> VideoArtifact: ...
    def probe_lipsync(self, task_id: str) -> VendorProbe: ...
    def vendor_scope(self) -> dict[str, str]: ...


class ProviderAdapter(
    ScriptAdapter, SpeechAdapter, VideoAdapter, KeyframeAdapter, LipsyncAdapter, Protocol
):
    """A provider that handles every capability. Capability-scoped adapters implement
    only the relevant sub-protocol and are routed by CapabilityProviderAdapter."""


@dataclass(frozen=True)
class CapabilityProviderAdapter:
    """Routes each provider capability independently.

    Script and speech have different security, cost and availability characteristics. Keeping the
    routing here lets one worker use OpenAI for copy and Edge for speech without either adapter
    pretending to support the other capability.
    """

    script_adapter: ScriptAdapter
    speech_adapter: SpeechAdapter
    video_adapter: VideoAdapter
    keyframe_adapter: KeyframeAdapter | None = None
    lipsync_adapter: LipsyncAdapter | None = None

    def generate_script(
        self,
        payload: AdVideoPayload,
        reference_image: bytes | None = None,
        *,
        abort: ScriptAbort | None = None,
        deadline_monotonic: float | None = None,
    ) -> str:
        return self.script_adapter.generate_script(
            payload,
            reference_image,
            abort=abort,
            deadline_monotonic=deadline_monotonic,
        )

    def generate_storyboard(
        self,
        request: StoryboardRequest,
        reference_image: bytes | None = None,
        *,
        reference_images: tuple[bytes, ...] = (),
        abort: ScriptAbort | None = None,
        deadline_monotonic: float | None = None,
    ) -> StoryboardArtifact:
        return self.script_adapter.generate_storyboard(
            request,
            reference_image,
            reference_images=reference_images,
            abort=abort,
            deadline_monotonic=deadline_monotonic,
        )

    def speech_identity(self) -> SpeechIdentity:
        return self.speech_adapter.speech_identity()

    def generate_speech(self, request: SpeechRequest, abort: Abort) -> SpeechArtifact:
        return self.speech_adapter.generate_speech(request, abort)

    def video_identity(self) -> VideoIdentity:
        return self.video_adapter.video_identity()

    def submit_video(self, request: VideoRequest) -> str:
        return self.video_adapter.submit_video(request)

    def await_video(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
        return self.video_adapter.await_video(task_id, abort)

    def probe_video(self, task_id: str) -> VendorProbe:
        return self.video_adapter.probe_video(task_id)

    def vendor_scope(self) -> dict[str, str]:
        return self.video_adapter.vendor_scope()

    def cancel_video(self, task_id: str) -> CancelResult:
        return self.video_adapter.cancel_video(task_id)

    def _require_keyframe_adapter(self) -> KeyframeAdapter:
        if self.keyframe_adapter is None:
            raise PermanentError(
                "provider_capability_unavailable", "Keyframe adapter is not configured"
            )
        return self.keyframe_adapter

    def _require_lipsync_adapter(self) -> LipsyncAdapter:
        if self.lipsync_adapter is None:
            raise PermanentError(
                "provider_capability_unavailable", "Lipsync adapter is not configured"
            )
        return self.lipsync_adapter

    def submit_keyframe(self, request: KeyframeRequest) -> str:
        return self._require_keyframe_adapter().submit_keyframe(request)

    def await_keyframe(self, task_id: str, abort: Abort) -> KeyframeArtifact:
        return self._require_keyframe_adapter().await_keyframe(task_id, abort)

    def probe_keyframe(self, task_id: str) -> VendorProbe:
        return self._require_keyframe_adapter().probe_keyframe(task_id)

    def submit_lipsync(self, request: LipsyncRequest, abort: Abort) -> str:
        return self._require_lipsync_adapter().submit_lipsync(request, abort)

    def await_lipsync(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
        return self._require_lipsync_adapter().await_lipsync(task_id, abort)

    def probe_lipsync(self, task_id: str) -> VendorProbe:
        return self._require_lipsync_adapter().probe_lipsync(task_id)


class FixtureProviderAdapter:
    """Deterministic local adapter for development and contract tests."""

    def generate_script(
        self,
        payload: AdVideoPayload,
        reference_image: bytes | None = None,
        *,
        abort: ScriptAbort | None = None,
        deadline_monotonic: float | None = None,
    ) -> str:
        _ = (reference_image, deadline_monotonic)
        if abort is not None:
            abort.check()
        parts = [
            f"Khám phá {payload.productName}.",
            payload.description,
        ]
        if payload.price:
            parts.append(f"Giá: {payload.price}.")
        if payload.promotion:
            parts.append(f"Ưu đãi: {payload.promotion}.")
        if payload.cta:
            parts.append(payload.cta)
        else:
            parts.append("Mua ngay hôm nay!")
        return " ".join(parts)

    def generate_storyboard(
        self,
        request: StoryboardRequest,
        reference_image: bytes | None = None,
        *,
        reference_images: tuple[bytes, ...] = (),
        abort: ScriptAbort | None = None,
        deadline_monotonic: float | None = None,
    ) -> StoryboardArtifact:
        _ = (request, reference_image, reference_images, deadline_monotonic)
        if abort is not None:
            abort.check()
        return StoryboardArtifact(
            "Vertical 9:16 opening product hero shot, smooth push-in, soft even studio lighting, "
            "clean minimalist backdrop, realistic commercial photography.",
            "Vertical 9:16 product-in-use benefit shot followed by a clean centered closing hero "
            "frame, natural movement, realistic commercial lighting.",
        )

    def speech_identity(self) -> SpeechIdentity:
        return SpeechIdentity("fixture", "silence", "+0%", 16_000)

    def generate_speech(self, request: SpeechRequest, abort: Abort) -> SpeechArtifact:
        abort.check()
        # Capped at the 10 s video (contracts/limits.json adVideoDurationSeconds): the
        # backend fails a longer speech step, and the offline path must still complete a run.
        duration_ms = min(10_000, max(4_000, len(request.script) * 55))
        frames = duration_ms * 16
        output = io.BytesIO()
        with wave.open(output, "wb") as wav:
            wav.setnchannels(1)
            wav.setsampwidth(2)
            wav.setframerate(16_000)
            wav.writeframes(b"\0\0" * frames)
        return SpeechArtifact(output.getvalue(), duration_ms, "fixture", "silence", "+0%")

    def video_identity(self) -> VideoIdentity:
        return VideoIdentity(
            "fixture",
            "flowcortex-fixture-v1",
            5,
            "9:16",
            "480p",
            False,
        )

    def submit_video(self, request: VideoRequest) -> str:
        digest = hashlib.sha256(
            f"{request.source_revision_id}|{request.prompt}".encode()
        ).hexdigest()[:16]
        return f"fixture-{digest}"

    def probe_video(self, task_id: str) -> VendorProbe:
        _ = task_id
        return "succeeded"

    def vendor_scope(self) -> dict[str, str]:
        return {"endpoint": "fixture", "account": "fixture"}

    def cancel_video(self, task_id: str) -> CancelResult:
        _ = task_id
        return CancelResult(confirmed=True, status="canceled")

    def await_video(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
        abort.check()
        with tempfile.TemporaryDirectory(prefix="flowcortex-fixture-video-") as directory:
            output = Path(directory) / "clip.mp4"
            completed = subprocess.run(
                [
                    "ffmpeg",
                    "-nostdin",
                    "-hide_banner",
                    "-loglevel",
                    "error",
                    "-y",
                    "-f",
                    "lavfi",
                    "-i",
                    "testsrc=duration=5:size=720x1280:rate=24",
                    "-an",
                    "-c:v",
                    "libx264",
                    "-preset",
                    "fast",
                    "-pix_fmt",
                    "yuv420p",
                    "-movflags",
                    "+faststart",
                    str(output),
                ],
                check=False,
                capture_output=True,
            )
            if completed.returncode != 0 or not output.is_file() or output.stat().st_size == 0:
                raise PermanentError(
                    "provider_response_invalid", "fixture video could not be generated"
                )
            return VideoArtifact(output.read_bytes(), task_id)

    def submit_keyframe(self, request: KeyframeRequest) -> str:
        digest = hashlib.sha256(
            f"{request.source_revision_id}|{request.prompt}".encode()
        ).hexdigest()[:16]
        return f"fixture-kf-{digest}"

    def probe_keyframe(self, task_id: str) -> VendorProbe:
        return "succeeded"

    def await_keyframe(self, task_id: str, abort: VideoAbort) -> KeyframeArtifact:
        abort.check()
        with tempfile.TemporaryDirectory(prefix="flowcortex-fixture-kf-") as directory:
            output = Path(directory) / "keyframe.jpg"
            completed = subprocess.run(
                [
                    "ffmpeg",
                    "-nostdin",
                    "-hide_banner",
                    "-loglevel",
                    "error",
                    "-y",
                    "-f",
                    "lavfi",
                    "-i",
                    "color=c=0x223344:s=720x1280",
                    "-frames:v",
                    "1",
                    "-q:v",
                    "5",
                    str(output),
                ],
                check=False,
                capture_output=True,
            )
            if completed.returncode != 0 or not output.is_file() or output.stat().st_size == 0:
                raise PermanentError(
                    "provider_response_invalid", "fixture keyframe could not be generated"
                )
            return KeyframeArtifact(
                body=output.read_bytes(),
                width=720,
                height=1280,
                provider_task_id=task_id,
            )

    def submit_lipsync(self, request: LipsyncRequest, abort: Abort) -> str:
        digest = hashlib.sha256(
            f"{request.source_revision_id}|{len(request.video_bytes)}".encode()
        ).hexdigest()[:16]
        return f"fixture-ls-{digest}"

    def probe_lipsync(self, task_id: str) -> VendorProbe:
        return "succeeded"

    def await_lipsync(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
        return self.await_video(task_id, abort)
