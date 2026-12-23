"""Unit tests for the Seedance and Veo video adapters, and the generate_video capability.

The HTTP layer is hand-rolled with ``urllib.request``; these tests mock it so the adapters
are exercised through their real call site without a network round trip. FFmpeg
post-processing is skipped when ``ffmpeg`` is not on PATH.
"""

from __future__ import annotations

import dataclasses
import importlib
import io
import json
import shutil
import subprocess
import tempfile
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any, cast
from unittest.mock import MagicMock
from uuid import UUID

import jsonschema
import pytest
from pydantic import ValidationError

from flowcortex_worker.errors import PermanentError, TransientError
from flowcortex_worker.provider import seedance_adapter, veo_adapter
from flowcortex_worker.provider.adapter import (
    CancelResult,
    FixtureProviderAdapter,
    VendorProbe,
    VideoAbort,
    VideoArtifact,
    VideoIdentity,
    VideoRequest,
)
from flowcortex_worker.provider.capabilities import ExecutionContext, execute
from flowcortex_worker.provider.contracts.provider_job import ProviderJob
from flowcortex_worker.provider.contracts.provider_video_result import ProviderVideoData
from flowcortex_worker.provider.vendor_jobs import (
    WORKER_USER_AGENT,
    VendorJobEnded,
    VendorJobTimeout,
    VendorResultGone,
)

REVISION_ID = UUID("a71ea3ba-d72a-4c2c-985c-3a7fd98853c4")
RUN_ID = "0b7e1d2c-3a4b-4c5d-8e6f-7a8b9c0d1e2f"
JOB_ID = "5f0c7c1e-8f7e-4a53-9a38-2f6d6f3f9c11"
BUCKET = "flowcortex-media"

needs_ffmpeg = pytest.mark.skipif(
    shutil.which("ffmpeg") is None,
    reason="ffmpeg is installed in the worker image",
)


def _http_response(body: dict[str, Any] | bytes) -> MagicMock:
    response = MagicMock()
    payload = body if isinstance(body, bytes) else json.dumps(body).encode("utf-8")
    response.read = MagicMock(return_value=payload)
    response.__enter__ = MagicMock(return_value=response)
    response.__exit__ = MagicMock(return_value=False)
    return response


def _capture_urlopen(monkeypatch: pytest.MonkeyPatch) -> dict[str, Any]:
    captured: dict[str, Any] = {"calls": [], "responses": []}

    def fake_urlopen(request: Any, timeout: float = 0) -> MagicMock:
        captured["calls"].append(
            {
                "url": request.full_url,
                "method": request.method,
                "headers": dict(request.headers),
                "body": json.loads(request.data.decode("utf-8")) if request.data else None,
                "timeout": timeout,
            }
        )
        if not captured["responses"]:
            raise AssertionError("no canned response left")
        body = captured["responses"].pop(0)
        return _http_response(body)

    monkeypatch.setattr(urllib.request, "urlopen", fake_urlopen)
    return captured


def _valid_mp4(size: int = 4096) -> bytes:
    # `ftyp` box starts at byte offset 4 — the adapter only checks body[4:8] == b"ftyp".
    header = b"\0\0\0\x20ftypisom" + b"\0" * 16
    return header + b"\0" * max(0, size - len(header))


def _decodable_mp4(size: str = "180x320", duration: int = 1) -> bytes:
    completed = subprocess.run(
        [
            "ffmpeg",
            "-nostdin",
            "-hide_banner",
            "-loglevel",
            "error",
            "-f",
            "lavfi",
            "-i",
            f"color=c=black:s={size}:d={duration}",
            "-an",
            "-c:v",
            "libx264",
            "-pix_fmt",
            "yuv420p",
            "-movflags",
            "frag_keyframe+empty_moov",
            "-f",
            "mp4",
            "pipe:1",
        ],
        check=True,
        capture_output=True,
    )
    return completed.stdout


def _assert_normalized_clip(body: bytes) -> float:
    with tempfile.TemporaryDirectory(prefix="flowcortex-probe-") as directory:
        path = Path(directory) / "clip.mp4"
        path.write_bytes(body)
        completed = subprocess.run(
            [
                "ffprobe",
                "-v",
                "error",
                "-show_entries",
                "format=duration:stream=codec_type,codec_name,width,height",
                "-of",
                "json",
                str(path),
            ],
            check=True,
            capture_output=True,
        )
    report = cast(dict[str, Any], json.loads(completed.stdout))
    video_streams = [s for s in report["streams"] if s["codec_type"] == "video"]
    audio_streams = [s for s in report["streams"] if s["codec_type"] == "audio"]
    assert len(video_streams) == 1
    assert audio_streams == []
    assert (
        video_streams[0]["codec_name"],
        video_streams[0]["width"],
        video_streams[0]["height"],
    ) == ("h264", 480, 854)
    return float(report["format"]["duration"])


class _Abort:
    def check(self) -> None:
        return

    def run(self, argv: list[str]) -> subprocess.CompletedProcess[bytes]:
        return subprocess.run(argv, check=False, capture_output=True)


def _fast_config(config: Any, **overrides: Any) -> Any:
    return dataclasses.replace(config, poll_interval_seconds=0.0, **overrides)


class _NoLedgerAdapter:
    """The vendor-job half of VideoAdapter for fakes whose jobs never carry a ledger."""

    def probe_video(self, task_id: str) -> VendorProbe:
        raise AssertionError("a job without a ledger is never probed")

    def vendor_scope(self) -> dict[str, str]:
        raise AssertionError("a job without a ledger has no fingerprint")

    def cancel_video(self, task_id: str) -> CancelResult:
        return CancelResult(confirmed=False, reason="not implemented")


# ---------------------------------------------------------------------------
# Seedance adapter
# ---------------------------------------------------------------------------


def _seedance() -> seedance_adapter.SeedanceAdapter:
    return seedance_adapter.SeedanceAdapter(
        seedance_adapter.SeedanceConfig(
            api_key="sk-seedance-test",
            base_url="https://dashscope.aliyuncs.com/api/v1",
        )
    )


def test_seedance_submit_sends_required_parameters(monkeypatch: pytest.MonkeyPatch) -> None:
    captured = _capture_urlopen(monkeypatch)
    captured["responses"].append({"output": {"task_id": "seedance-task-1"}})

    task_id = _seedance().submit_video(VideoRequest("Hook. Lợi ích. CTA.", REVISION_ID))

    assert task_id == "seedance-task-1"
    call = captured["calls"][0]
    assert call["method"] == "POST"
    assert call["url"].endswith("/api/v1/services/aigc/video-generation/video-synthesis")
    assert call["headers"]["Authorization"] == "Bearer sk-seedance-test"
    assert call["headers"]["X-dashscope-async"] == "enable"
    body = call["body"]
    assert body["model"] == seedance_adapter.SeedanceConfig.model
    params = body["parameters"]
    assert params["duration"] == 5
    assert params["resolution"] == "480p"
    assert params["ratio"] == "9:16"
    assert params["generate_audio"] is False


def test_seedance_submits_the_requested_ten_second_duration(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    captured = _capture_urlopen(monkeypatch)
    captured["responses"].append({"output": {"task_id": "seedance-task-10"}})
    captured["responses"].append({"id": "cgt-10"})

    _seedance().submit_video(VideoRequest("prompt", REVISION_ID, duration_seconds=10))
    assert captured["calls"][0]["body"]["parameters"]["duration"] == 10

    _byteplus().submit_video(VideoRequest("prompt", REVISION_ID, duration_seconds=10))
    assert captured["calls"][1]["body"]["duration"] == 10


def test_seedance_rejects_a_duration_outside_its_range() -> None:
    with pytest.raises(PermanentError, match="does not support durationSeconds=3"):
        _seedance().submit_video(VideoRequest("prompt", REVISION_ID, duration_seconds=3))


def test_seedance_poll_continues_while_pending(monkeypatch: pytest.MonkeyPatch) -> None:
    adapter = seedance_adapter.SeedanceAdapter(
        _fast_config(_seedance().config, poll_timeout_seconds=5.0)
    )
    captured = _capture_urlopen(monkeypatch)
    captured["responses"] = [
        {"output": {"task_status": "PENDING"}},
        {"output": {"task_status": "RUNNING"}},
        {
            "output": {
                "task_status": "SUCCEEDED",
                "video_url": "https://cdn.aliyuncs.com/seedance/clip.mp4",
            }
        },
    ]
    monkeypatch.setattr(
        seedance_adapter.SeedanceAdapter,
        "_download_video",
        lambda self, url: _valid_mp4(2048),
    )

    artifact = adapter.await_video("seedance-task-1", _Abort())
    assert artifact.provider_task_id == "seedance-task-1"
    assert artifact.body[4:8] == b"ftyp"


def test_seedance_terminal_status_is_permanent(monkeypatch: pytest.MonkeyPatch) -> None:
    adapter = seedance_adapter.SeedanceAdapter(_fast_config(_seedance().config))
    captured = _capture_urlopen(monkeypatch)
    captured["responses"].append(
        {"output": {"task_status": "FAILED", "code": "content_audit"}}
    )

    with pytest.raises(PermanentError, match="task ended with status FAILED"):
        adapter.await_video("seedance-task-2", _Abort())


@pytest.mark.parametrize("status", [408, 429, 500, 503])
def test_seedance_retryable_http_error_is_transient(
    monkeypatch: pytest.MonkeyPatch, status: int
) -> None:
    def fake_urlopen(request: Any, timeout: float = 0) -> MagicMock:
        raise urllib.error.HTTPError(
            request.full_url,
            status,
            "upstream",
            cast(Any, {}),
            io.BytesIO(b'{"code":"busy"}'),
        )

    monkeypatch.setattr(urllib.request, "urlopen", fake_urlopen)
    with pytest.raises(TransientError):
        _seedance().submit_video(VideoRequest("prompt", REVISION_ID))


def test_seedance_non_retryable_http_error_is_permanent(monkeypatch: pytest.MonkeyPatch) -> None:
    def fake_urlopen(request: Any, timeout: float = 0) -> MagicMock:
        raise urllib.error.HTTPError(
            request.full_url,
            403,
            "rejected",
            cast(Any, {}),
            io.BytesIO(b'{"code":"forbidden"}'),
        )

    monkeypatch.setattr(urllib.request, "urlopen", fake_urlopen)
    with pytest.raises(PermanentError) as raised:
        _seedance().submit_video(VideoRequest("prompt", REVISION_ID))
    assert raised.value.code == "provider_request_failed"


def test_seedance_rejects_video_url_outside_aliyun(monkeypatch: pytest.MonkeyPatch) -> None:
    adapter = seedance_adapter.SeedanceAdapter(_fast_config(_seedance().config))
    captured = _capture_urlopen(monkeypatch)
    captured["responses"].append(
        {
            "output": {
                "task_status": "SUCCEEDED",
                "video_url": "https://example.com/clip.mp4",
            }
        }
    )

    with pytest.raises(PermanentError, match="outside Alibaba Cloud"):
        adapter.await_video("seedance-task-3", _Abort())


def test_seedance_rejects_non_mp4_bytes(monkeypatch: pytest.MonkeyPatch) -> None:
    """The MP4 magic check runs inside `_download_video` itself; the test exercises it
    by mocking `urllib.request.urlopen` to return a body whose ftyp box is missing."""
    adapter = seedance_adapter.SeedanceAdapter(_fast_config(_seedance().config))
    response = MagicMock()
    response.read = MagicMock(return_value=b"x" * 12 + b"not-an-mp4")
    response.__enter__ = MagicMock(return_value=response)
    response.__exit__ = MagicMock(return_value=False)
    monkeypatch.setattr(urllib.request, "urlopen", MagicMock(return_value=response))

    with pytest.raises(PermanentError, match="not an MP4 file"):
        adapter._download_video("https://cdn.aliyuncs.com/seedance/clip.mp4")


def test_seedance_timeout_is_transient(monkeypatch: pytest.MonkeyPatch) -> None:
    adapter = seedance_adapter.SeedanceAdapter(
        _fast_config(_seedance().config, poll_timeout_seconds=0.0)
    )
    captured = _capture_urlopen(monkeypatch)
    captured["responses"].append({"output": {"task_status": "RUNNING"}})

    with pytest.raises(TransientError, match="timed out"):
        adapter.await_video("seedance-task-5", _Abort())


# ---------------------------------------------------------------------------
# Veo adapter
# ---------------------------------------------------------------------------


def _veo() -> veo_adapter.VeoAdapter:
    return veo_adapter.VeoAdapter(veo_adapter.VeoConfig(api_key="veo-test-key"))


def test_veo_submit_sends_six_seconds_then_normalises(monkeypatch: pytest.MonkeyPatch) -> None:
    captured = _capture_urlopen(monkeypatch)
    captured["responses"].append({"name": "operations/veo-1"})

    operation = _veo().submit_video(VideoRequest("Hook. Lợi ích. CTA.", REVISION_ID))

    assert operation == "operations/veo-1"
    call = captured["calls"][0]
    assert call["method"] == "POST"
    assert "/models/veo-3.1-fast-generate-preview:predictLongRunning" in call["url"]
    assert call["headers"]["X-goog-api-key"] == "veo-test-key"
    params = call["body"]["parameters"]
    assert params["aspectRatio"] == "9:16"
    assert params["durationSeconds"] == "6"
    assert params["resolution"] == "720p"


def test_veo_poll_completes_when_done(monkeypatch: pytest.MonkeyPatch) -> None:
    adapter = veo_adapter.VeoAdapter(
        _fast_config(_veo().config, poll_timeout_seconds=5.0)
    )
    captured = _capture_urlopen(monkeypatch)
    captured["responses"] = [
        {"done": False},
        {
            "done": True,
            "response": {
                "generateVideoResponse": {
                    "generatedSamples": [
                        {"video": {"uri": "https://storage.googleapis.com/veo/clip.mp4"}}
                    ]
                }
            },
        },
    ]
    monkeypatch.setattr(
        veo_adapter.VeoAdapter,
        "_download_video",
        lambda self, url: _valid_mp4(4096),
    )

    artifact = adapter.await_video("operations/veo-1", _Abort())
    assert artifact.provider_task_id == "operations/veo-1"


def test_veo_rejects_invalid_operation_name(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(urllib.request, "urlopen", MagicMock())
    with pytest.raises(PermanentError, match="operation name is invalid"):
        _veo().await_video("not-an-operation", _Abort())


def test_veo_operation_error_is_permanent(monkeypatch: pytest.MonkeyPatch) -> None:
    adapter = veo_adapter.VeoAdapter(_fast_config(_veo().config))
    captured = _capture_urlopen(monkeypatch)
    captured["responses"].append({"done": True, "error": {"code": "policy_violation"}})

    with pytest.raises(PermanentError, match="completed with an error"):
        adapter.await_video("operations/veo-2", _Abort())


@pytest.mark.parametrize("status", [408, 429, 500, 503])
def test_veo_retryable_http_error_is_transient(
    monkeypatch: pytest.MonkeyPatch, status: int
) -> None:
    def fake_urlopen(request: Any, timeout: float = 0) -> MagicMock:
        raise urllib.error.HTTPError(
            request.full_url,
            status,
            "upstream",
            cast(Any, {}),
            io.BytesIO(b""),
        )

    monkeypatch.setattr(urllib.request, "urlopen", fake_urlopen)
    with pytest.raises(TransientError):
        _veo().submit_video(VideoRequest("prompt", REVISION_ID))


def test_veo_rejects_url_outside_googleapis(monkeypatch: pytest.MonkeyPatch) -> None:
    adapter = veo_adapter.VeoAdapter(_fast_config(_veo().config))
    captured = _capture_urlopen(monkeypatch)
    captured["responses"].append(
        {
            "done": True,
            "response": {
                "generateVideoResponse": {
                    "generatedSamples": [{"video": {"uri": "https://example.com/clip.mp4"}}]
                }
            },
        }
    )

    with pytest.raises(PermanentError, match="outside Google APIs"):
        adapter.await_video("operations/veo-3", _Abort())


# ---------------------------------------------------------------------------
# generate_video capability (executor level)
# ---------------------------------------------------------------------------


def _video_job() -> ProviderJob:
    return ProviderJob.model_validate(_video_job_dict())


def _video_job_dict() -> dict[str, Any]:
    return {
        "schemaVersion": "1",
        "jobId": JOB_ID,
        "runId": RUN_ID,
        "correlationId": RUN_ID,
        "stepOrder": 4,
        "capability": "generate_video",
        "params": {
            "profile": "vertical_ad_clip_v1",
            "payload": {
                "prompt": (
                    "A premium brown baseball cap rotating slowly "
                    "on a clean studio pedestal"
                ),
                "sourceRevisionId": str(REVISION_ID),
            },
        },
        "outputPrefix": f"runs/{RUN_ID}/steps/4/attempts/1/",
        "attempt": 1,
        "maxRuntimeSeconds": 600,
        "issuedAt": "2026-10-15T00:00:00Z",
    }


def _empty_context() -> ExecutionContext:
    storage = MagicMock()
    storage.head_object.return_value = None
    storage.fetch_bytes.return_value = b""
    return ExecutionContext(
        storage=storage,
        bucket=BUCKET,
        output_prefix=f"runs/{RUN_ID}/steps/4/attempts/1/",
        abort=MagicMock(),
    )


@needs_ffmpeg
def test_video_capability_normalises_clip_to_five_seconds() -> None:
    """End-to-end: submit a clip and normalize it to the configured vertical output."""

    class _Adapter(_NoLedgerAdapter):
        def video_identity(self) -> VideoIdentity:
            return VideoIdentity(
                "seedance", "ByteDance-Seedance-1.5-pro", 5, "9:16", "480p", False
            )

        def submit_video(self, request: VideoRequest) -> str:
            return "seedance-task-1"

        def await_video(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
            return VideoArtifact(_decodable_mp4(), task_id)

    context = dataclasses.replace(_empty_context(), abort=_Abort())
    outcome = execute(_video_job(), _Adapter(), context)
    data = ProviderVideoData.model_validate(outcome.data)
    assert data.provider == "seedance"
    assert data.durationSeconds == 5
    assert data.aspectRatio == "9:16"
    assert data.resolution == "480p"
    assert data.providerTaskId == "seedance-task-1"
    clip, manifest = outcome.files
    assert clip.name == "clip.mp4"
    _assert_normalized_clip(clip.body)
    assert manifest.name == "manifest.json"
    assert json.loads(manifest.body) == outcome.data


@needs_ffmpeg
def test_video_capability_normalises_and_pads_wan_clip_to_480x854_five_seconds() -> None:
    """A 6s 480x832 input is padded to 480x854, trimmed to 5s, and stripped of audio."""

    class _Adapter(_NoLedgerAdapter):
        def video_identity(self) -> VideoIdentity:
            return VideoIdentity("wan", "wan-video/wan-2.2-5b-fast", 5, "9:16", "480p", False)

        def submit_video(self, request: VideoRequest) -> str:
            return "wan-task-1"

        def await_video(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
            return VideoArtifact(_decodable_mp4(size="480x832", duration=6), task_id)

    context = dataclasses.replace(_empty_context(), abort=_Abort())
    outcome = execute(_video_job(), _Adapter(), context)
    clip, _ = outcome.files
    duration = _assert_normalized_clip(clip.body)
    assert 4.9 <= duration <= 5.1


def _ten_second_job() -> ProviderJob:
    raw = _video_job_dict()
    raw["params"]["profile"] = "vertical_ad_clip_v2"
    raw["params"]["payload"]["durationSeconds"] = 10
    return ProviderJob.model_validate(raw)


def test_video_capability_passes_the_ten_second_request_to_seedance() -> None:
    submitted: list[VideoRequest] = []

    class _Adapter(_NoLedgerAdapter):
        def video_identity(self) -> VideoIdentity:
            return VideoIdentity(
                "seedance", "ByteDance-Seedance-1.5-pro", 5, "9:16", "480p", False
            )

        def submit_video(self, request: VideoRequest) -> str:
            submitted.append(request)
            raise PermanentError("provider_request_failed", "stop after submit")

        def await_video(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
            raise AssertionError("not reached")

    with pytest.raises(PermanentError, match="stop after submit"):
        execute(_ten_second_job(), _Adapter(), _empty_context())
    assert [request.duration_seconds for request in submitted] == [10]


def test_video_capability_refuses_a_ten_second_request_on_veo() -> None:
    class _Adapter(_NoLedgerAdapter):
        def video_identity(self) -> VideoIdentity:
            return VideoIdentity("veo", "veo-3.1-fast-generate-preview", 5, "9:16", "720p", False)

        def submit_video(self, request: VideoRequest) -> str:
            raise AssertionError("a refused job is never submitted")

        def await_video(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
            raise AssertionError("not reached")

    with pytest.raises(PermanentError, match="does not support vertical_ad_clip_v2 overrides"):
        execute(_ten_second_job(), _Adapter(), _empty_context())


def test_video_capability_uses_existing_checkpoint_without_resubmit(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """If the checkpoint is present, the adapter must NOT be asked to submit a new task."""
    from flowcortex_worker.provider import capabilities as capabilities_module

    monkeypatch.setattr(
        capabilities_module, "_normalize_video", _raise_no_ffmpeg, raising=True
    )

    storage = MagicMock()
    storage.head_object.return_value = {}
    storage.fetch_bytes.return_value = json.dumps(
        {
            "idempotencyKey": "a" * 64,
            "model": "ByteDance-Seedance-1.5-pro",
            "provider": "seedance",
            "providerTaskId": "seedance-task-existing",
        }
    ).encode()

    submitted: list[VideoRequest] = []

    class _Adapter(_NoLedgerAdapter):
        def video_identity(self) -> VideoIdentity:
            return VideoIdentity(
                "seedance", "ByteDance-Seedance-1.5-pro", 5, "9:16", "720p", False
            )

        def submit_video(self, request: VideoRequest) -> str:
            submitted.append(request)
            return "seedance-task-NEW"

        def await_video(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
            return VideoArtifact(_valid_mp4(1024), task_id)

    context = ExecutionContext(
        storage=storage,
        bucket=BUCKET,
        output_prefix=f"runs/{RUN_ID}/steps/4/attempts/1/",
        abort=MagicMock(),
    )
    with pytest.raises(PermanentError):
        execute(_video_job(), _Adapter(), context)
    assert submitted == []  # checkpoint was honoured; no new task was created.


def _raise_no_ffmpeg(body: bytes, context: ExecutionContext) -> bytes:
    raise PermanentError("provider_response_invalid", "ffmpeg not available in this test")


def test_video_capability_rejects_unsupported_profile() -> None:
    """The provider-job schema only allows `vertical_ad_clip_v1` — any other profile
    is rejected at the contract boundary before reaching the executor."""
    schema = json.loads(
        (Path(__file__).resolve().parents[2] / "contracts" / "provider-job.schema.json").read_text()
    )
    bad = _video_job_dict()
    bad["params"]["profile"] = "square_clip_v1"
    with pytest.raises(jsonschema.ValidationError):
        jsonschema.Draft202012Validator(schema).validate(bad)


def test_video_capability_idempotency_key_changes_with_provider_model() -> None:
    """Two video adapters with different provider or model must yield different keys."""
    from flowcortex_worker.provider.capabilities import _video_idempotency_key

    request = VideoRequest("prompt", REVISION_ID)
    identity_a = VideoIdentity("seedance", "model-A", 5, "9:16", "720p", False)
    identity_b = VideoIdentity("veo", "model-A", 5, "9:16", "720p", False)
    identity_c = VideoIdentity("seedance", "model-B", 5, "9:16", "720p", False)
    keys = {
        _video_idempotency_key(request, identity_a),
        _video_idempotency_key(request, identity_b),
        _video_idempotency_key(request, identity_c),
    }
    assert len(keys) == 3


# ---------------------------------------------------------------------------
# Reference image input (image-to-video)
# ---------------------------------------------------------------------------


def _png_header(payload: bytes = b"x") -> bytes:
    return b"\x89PNG\r\n\x1a\n" + payload


def _make_storage_with_png(png_body: bytes | None = None) -> Any:
    storage = MagicMock()
    storage.fetch_bytes.return_value = png_body if png_body is not None else _png_header()
    storage.presigned_get_url.return_value = "https://signed.example/refs/cap.png"
    return storage


def test_video_capability_rejects_non_image_reference() -> None:
    """A reference whose bytes are not a recognised image format is rejected at the boundary."""
    from flowcortex_worker.provider.capabilities import _resolve_reference_images
    from flowcortex_worker.provider.contracts.provider_job import GenerateVideoJob

    job = _video_job_dict()
    job["inputs"] = [
        {"key": "reference", "bucket": "flowcortex-uploads", "objectKey": "refs/cap.png"}
    ]
    parsed = cast(GenerateVideoJob, ProviderJob.model_validate(job).root)
    storage = _make_storage_with_png(png_body=b"definitely not an image")
    context = MagicMock()
    context.bucket = BUCKET
    context.abort = MagicMock()
    context.storage = storage
    with pytest.raises(PermanentError) as raised:
        _resolve_reference_images(parsed, context, by_url=True)
    assert raised.value.code == "input_rejected"
    storage.presigned_get_url.assert_not_called()


def test_video_capability_rejects_more_than_four_reference_images() -> None:
    """The contract pins maxItems:4 (1 optional keyframe + up to 3 product refs)."""
    job = _video_job_dict()
    job["inputs"] = [
        {"key": "first", "bucket": "flowcortex-uploads", "objectKey": "a"},
        {"key": "second", "bucket": "flowcortex-uploads", "objectKey": "b"},
        {"key": "third", "bucket": "flowcortex-uploads", "objectKey": "c"},
        {"key": "fourth", "bucket": "flowcortex-uploads", "objectKey": "d"},
    ]
    ProviderJob.model_validate(job)
    job["inputs"].append({"key": "fifth", "bucket": "flowcortex-uploads", "objectKey": "e"})
    with pytest.raises(ValidationError) as raised:
        ProviderJob.model_validate(job)
    assert "at most 4 items" in str(raised.value) or "too_long" in str(raised.value)


@pytest.mark.parametrize("by_url", [True, False])
def test_video_capability_signs_a_reference_url_only_for_a_url_provider(by_url: bool) -> None:
    """The bytes are always read (image check, idempotency); a URL is signed only on request."""
    from flowcortex_worker.provider.capabilities import _resolve_reference_images
    from flowcortex_worker.provider.contracts.provider_job import GenerateVideoJob

    png = _png_header(b"reference-bytes")
    job = _video_job_dict()
    job["inputs"] = [
        {"key": "reference", "bucket": "flowcortex-uploads", "objectKey": "refs/cap.png"}
    ]
    parsed = cast(GenerateVideoJob, ProviderJob.model_validate(job).root)
    storage = _make_storage_with_png(png)
    context = MagicMock()
    context.bucket = BUCKET
    context.abort = MagicMock()
    context.storage = storage
    images, image_urls = _resolve_reference_images(parsed, context, by_url=by_url)
    assert images == (png,)
    storage.fetch_bytes.assert_called_once_with("flowcortex-uploads", "refs/cap.png", context.abort)
    if by_url:
        assert image_urls == ("https://signed.example/refs/cap.png",)
        storage.presigned_get_url.assert_called_once_with(
            "flowcortex-uploads", "refs/cap.png", expires_seconds=600
        )
    else:
        assert image_urls == ()
        storage.presigned_get_url.assert_not_called()


def test_video_reference_url_lives_as_long_as_the_job_may_run() -> None:
    from flowcortex_worker.provider.capabilities import _resolve_reference_images
    from flowcortex_worker.provider.contracts.provider_job import GenerateVideoJob

    job = _video_job_dict()
    job["maxRuntimeSeconds"] = 1800
    job["inputs"] = [
        {"key": "reference", "bucket": "flowcortex-uploads", "objectKey": "refs/cap.png"}
    ]
    parsed = cast(GenerateVideoJob, ProviderJob.model_validate(job).root)
    storage = _make_storage_with_png(_png_header(b"reference-bytes"))
    context = MagicMock()
    context.storage = storage

    _resolve_reference_images(parsed, context, by_url=True)

    storage.presigned_get_url.assert_called_once_with(
        "flowcortex-uploads", "refs/cap.png", expires_seconds=1800
    )


@pytest.mark.parametrize(
    ("provider", "sends_url"), [("veo", False), ("seedance", True), ("wan", False)]
)
def test_video_job_with_a_product_image_sends_bytes_to_veo_and_wan_and_a_url_to_seedance(
    monkeypatch: pytest.MonkeyPatch, provider: str, sends_url: bool
) -> None:
    from flowcortex_worker.provider import capabilities as capabilities_module

    monkeypatch.setattr(capabilities_module, "_normalize_video", lambda body, context: body)
    png = _png_header(b"product")
    image_key = f"runs/{RUN_ID}/inputs/image_1"
    storage = _make_storage_with_png(png)
    storage.head_object.return_value = None
    submitted: list[VideoRequest] = []

    class _Adapter(_NoLedgerAdapter):
        def video_identity(self) -> VideoIdentity:
            return VideoIdentity(provider, "model", 5, "9:16", "480p", False)

        def submit_video(self, request: VideoRequest) -> str:
            submitted.append(request)
            return "task-1"

        def await_video(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
            return VideoArtifact(b"clip", task_id)

    job = _video_job_dict()
    job["inputs"] = [{"key": "image_1", "bucket": BUCKET, "objectKey": image_key}]
    context = ExecutionContext(
        storage=storage, bucket=BUCKET, output_prefix=job["outputPrefix"], abort=MagicMock()
    )

    execute(ProviderJob.model_validate(job), _Adapter(), context)

    (request,) = submitted
    assert request.reference_image_bytes == png
    storage.fetch_bytes.assert_any_call(BUCKET, image_key, context.abort)
    if sends_url:
        assert request.reference_image_url == "https://signed.example/refs/cap.png"
        storage.presigned_get_url.assert_called_once_with(BUCKET, image_key, expires_seconds=600)
    else:
        assert request.reference_image_url is None
        storage.presigned_get_url.assert_not_called()


def test_video_idempotency_key_changes_with_reference_image() -> None:
    """Two runs with the same prompt but different reference images must yield different keys."""
    from flowcortex_worker.provider.capabilities import _video_idempotency_key

    identity = VideoIdentity("seedance", "ByteDance-Seedance-1.5-pro", 5, "9:16", "480p", False)
    no_image = _video_idempotency_key(VideoRequest("p", REVISION_ID), identity)
    with_a = _video_idempotency_key(
        VideoRequest("p", REVISION_ID, reference_image_bytes=_png_header(b"A")), identity
    )
    with_b = _video_idempotency_key(
        VideoRequest("p", REVISION_ID, reference_image_bytes=_png_header(b"B")), identity
    )
    assert len({no_image, with_a, with_b}) == 3


def test_seedance_submit_with_reference_image_sends_image_url(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """The Alibaba body must put the signed URL into ``input.image_url``."""
    captured = _capture_urlopen(monkeypatch)
    captured["responses"].append({"output": {"task_id": "seedance-task-with-image"}})

    task_id = _seedance().submit_video(
        VideoRequest(
            "A cap rotating.",
            REVISION_ID,
            reference_image_url="https://signed.example/refs/cap.png",
        )
    )
    assert task_id == "seedance-task-with-image"
    body = captured["calls"][0]["body"]
    assert body["input"]["image_url"] == "https://signed.example/refs/cap.png"
    assert body["input"]["prompt"] == "A cap rotating."


def test_seedance_submit_without_reference_image_omits_image_url(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    captured = _capture_urlopen(monkeypatch)
    captured["responses"].append({"output": {"task_id": "seedance-task-no-image"}})
    _seedance().submit_video(VideoRequest("A cap rotating.", REVISION_ID))
    body = captured["calls"][0]["body"]
    assert "image_url" not in body["input"]


def test_veo_submit_with_reference_image_sends_inline_base64(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """Veo accepts only inline bytes; the adapter must base64-encode them under ``inlineData``."""
    import base64

    captured = _capture_urlopen(monkeypatch)
    captured["responses"].append({"name": "operations/veo-with-image"})
    png = _png_header(b"veo-image")

    _veo().submit_video(
        VideoRequest("A cap rotating.", REVISION_ID, reference_image_bytes=png)
    )
    instance = captured["calls"][0]["body"]["instances"][0]
    assert instance["image"]["inlineData"]["mimeType"] == "image/png"
    assert instance["image"]["inlineData"]["data"] == base64.b64encode(png).decode("ascii")


def test_veo_submit_without_reference_image_omits_image_field(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    captured = _capture_urlopen(monkeypatch)
    captured["responses"].append({"name": "operations/veo-no-image"})
    _veo().submit_video(VideoRequest("A cap rotating.", REVISION_ID))
    instance = captured["calls"][0]["body"]["instances"][0]
    assert "image" not in instance


def test_wan_submit_with_reference_image_sends_image_url(monkeypatch: pytest.MonkeyPatch) -> None:
    from flowcortex_worker.provider import wan_adapter

    captured = _capture_urlopen(monkeypatch)
    captured["responses"].append({"id": "wan-task-with-image"})

    adapter = wan_adapter.WanAdapter(wan_adapter.WanConfig(api_key="wan-test-key"))
    task_id = adapter.submit_video(
        VideoRequest(
            "A cap rotating.",
            REVISION_ID,
            reference_image_url="https://signed.example/refs/cap.png",
        )
    )
    assert task_id == "wan-task-with-image"
    input_body = captured["calls"][0]["body"]["input"]
    assert captured["calls"][0]["headers"]["User-agent"] == WORKER_USER_AGENT
    assert input_body["image"] == "https://signed.example/refs/cap.png"
    assert input_body["prompt"] == "A cap rotating."
    assert input_body["resolution"] == "480p"
    assert input_body["aspect_ratio"] == "9:16"
    assert input_body["frames_per_second"] == 24
    assert input_body["num_frames"] == 121


def test_wan_submit_with_reference_image_bytes_sends_data_uri(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    from flowcortex_worker.provider import wan_adapter

    captured = _capture_urlopen(monkeypatch)
    captured["responses"].append({"id": "wan-task-with-bytes"})

    adapter = wan_adapter.WanAdapter(wan_adapter.WanConfig(api_key="wan-test-key"))
    png = _png_header(b"wan-image")
    task_id = adapter.submit_video(
        VideoRequest(
            "A cap rotating.",
            REVISION_ID,
            reference_image_bytes=png,
        )
    )
    assert task_id == "wan-task-with-bytes"
    input_body = captured["calls"][0]["body"]["input"]
    assert input_body["image"].startswith("data:image/png;base64,")
    assert input_body["prompt"] == "A cap rotating."


def test_wan_failed_prediction_keeps_the_provider_error_out_of_logs_and_message(
    monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture
) -> None:
    from flowcortex_worker.provider import wan_adapter

    captured = _capture_urlopen(monkeypatch)
    raw_error = "CUDA OOM at /srv/replicate/run.py token=r8_secret prompt='Bình giữ nhiệt'"
    captured["responses"].append({"status": "failed", "error": raw_error})
    adapter = wan_adapter.WanAdapter(_fast_config(wan_adapter.WanConfig(api_key="wan-test-key")))

    with caplog.at_level("WARNING"), pytest.raises(PermanentError) as failure:
        adapter.await_video("wan-task-failed", _Abort())

    assert failure.value.code == "provider_request_failed"
    assert failure.value.message == "Wan prediction ended with status failed"
    assert any(getattr(record, "taskStatus", None) == "failed" for record in caplog.records)
    for record in caplog.records:
        assert raw_error not in record.getMessage()
        assert all(raw_error not in str(value) for value in vars(record).values())


# ---------------------------------------------------------------------------
# Vendor job probes and the wait's typed failures
# ---------------------------------------------------------------------------

Route = int | dict[str, Any] | bytes


def _route_urlopen(
    monkeypatch: pytest.MonkeyPatch, routes: dict[tuple[str, str], Route]
) -> list[tuple[str, str, dict[str, str]]]:
    """Answers each (method, url) with a status (an int), a JSON object or raw bytes."""
    calls: list[tuple[str, str, dict[str, str]]] = []

    def fake_urlopen(request: Any, timeout: float = 0) -> MagicMock:
        key = (request.get_method(), request.full_url)
        calls.append((*key, dict(request.header_items())))
        answer = routes[key]
        if isinstance(answer, int):
            raise urllib.error.HTTPError(
                request.full_url, answer, "x", cast(Any, {}), io.BytesIO(b"{}")
            )
        response = _http_response(answer)
        response.status = 200 if request.get_method() != "GET" or "Range" not in dict(
            request.header_items()
        ) else 206
        return response

    monkeypatch.setattr(urllib.request, "urlopen", fake_urlopen)
    return calls


DASH_TASK = "https://dashscope.aliyuncs.com/api/v1/tasks/t-1"
DASH_VIDEO = "https://cdn.aliyuncs.com/seedance/clip.mp4"
BYTEPLUS_BASE = "https://ark.ap-southeast.bytepluses.com/api/v3"
BYTEPLUS_TASK = f"{BYTEPLUS_BASE}/contents/generations/tasks/t-1"
BYTEPLUS_VIDEO = "https://cdn.bytepluses.com/clip.mp4"
VEO_TASK = "https://generativelanguage.googleapis.com/v1beta/operations/op-1"
VEO_VIDEO = "https://storage.googleapis.com/veo/clip.mp4"
WAN_TASK = "https://api.replicate.com/v1/predictions/w-1"
WAN_VIDEO = "https://replicate.delivery/out.mp4"


def _byteplus() -> seedance_adapter.SeedanceAdapter:
    return seedance_adapter.SeedanceAdapter(
        seedance_adapter.SeedanceConfig(api_key="sk-bp", base_url=BYTEPLUS_BASE)
    )


def _wan() -> Any:
    from flowcortex_worker.provider import wan_adapter

    return wan_adapter.WanAdapter(wan_adapter.WanConfig(api_key="wan-key"))


def _veo_done(uri: str = VEO_VIDEO) -> dict[str, Any]:
    return {
        "done": True,
        "response": {"generateVideoResponse": {"generatedSamples": [{"video": {"uri": uri}}]}},
    }


@pytest.mark.parametrize(
    ("task_status", "expected"),
    [
        ("PENDING", "running"),
        ("RUNNING", "running"),
        ("FAILED", "failed"),
        ("CANCELED", "failed"),
        ("UNKNOWN", "failed"),
    ],
)
def test_seedance_dashscope_probe_maps_status(
    monkeypatch: pytest.MonkeyPatch, task_status: str, expected: str
) -> None:
    _route_urlopen(monkeypatch, {("GET", DASH_TASK): {"output": {"task_status": task_status}}})

    assert _seedance().probe_video("t-1") == expected


def test_seedance_dashscope_probe_succeeds_when_the_clip_answers_head(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    calls = _route_urlopen(
        monkeypatch,
        {
            ("GET", DASH_TASK): {"output": {"task_status": "SUCCEEDED", "video_url": DASH_VIDEO}},
            ("HEAD", DASH_VIDEO): b"",
        },
    )

    assert _seedance().probe_video("t-1") == "succeeded"
    assert [call[0] for call in calls] == ["GET", "HEAD"]


@pytest.mark.parametrize("head", [403, 404, 410])
def test_seedance_probe_reads_gone_when_the_clip_is_refused(
    monkeypatch: pytest.MonkeyPatch, head: int
) -> None:
    _route_urlopen(
        monkeypatch,
        {
            ("GET", DASH_TASK): {"output": {"task_status": "SUCCEEDED", "video_url": DASH_VIDEO}},
            ("HEAD", DASH_VIDEO): head,
            ("GET", DASH_VIDEO): head,
        },
    )

    assert _seedance().probe_video("t-1") == "gone"


def test_a_head_refused_as_a_method_falls_back_to_a_ranged_get(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    calls = _route_urlopen(
        monkeypatch,
        {
            ("GET", DASH_TASK): {"output": {"task_status": "SUCCEEDED", "video_url": DASH_VIDEO}},
            ("HEAD", DASH_VIDEO): 405,
            ("GET", DASH_VIDEO): b"x",
        },
    )

    assert _seedance().probe_video("t-1") == "succeeded"
    assert calls[-1][2]["Range"] == "bytes=0-0"


def test_a_clip_url_outside_the_vendor_cdn_reads_gone_without_a_request(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    calls = _route_urlopen(
        monkeypatch,
        {("GET", DASH_TASK): {"output": {"task_status": "SUCCEEDED", "video_url": "https://x.io/a"}}},
    )

    assert _seedance().probe_video("t-1") == "gone"
    assert len(calls) == 1


@pytest.mark.parametrize(
    ("task_status", "expected"),
    [
        ("queued", "running"),
        ("running", "running"),
        ("expired", "expired"),
        ("failed", "failed"),
        ("cancelled", "failed"),
    ],
)
def test_seedance_byteplus_probe_maps_status(
    monkeypatch: pytest.MonkeyPatch, task_status: str, expected: str
) -> None:
    _route_urlopen(monkeypatch, {("GET", BYTEPLUS_TASK): {"status": task_status}})

    assert _byteplus().probe_video("t-1") == expected


def test_seedance_byteplus_probe_succeeds_on_a_live_clip(monkeypatch: pytest.MonkeyPatch) -> None:
    _route_urlopen(
        monkeypatch,
        {
            ("GET", BYTEPLUS_TASK): {
                "status": "succeeded",
                "content": {"video_url": BYTEPLUS_VIDEO},
            },
            ("HEAD", BYTEPLUS_VIDEO): b"",
        },
    )

    assert _byteplus().probe_video("t-1") == "succeeded"


def test_veo_probe_maps_the_operation(monkeypatch: pytest.MonkeyPatch) -> None:
    _route_urlopen(monkeypatch, {("GET", VEO_TASK): {"done": False}})
    assert _veo().probe_video("operations/op-1") == "running"

    _route_urlopen(monkeypatch, {("GET", VEO_TASK): {"done": True, "error": {"code": 3}}})
    assert _veo().probe_video("operations/op-1") == "failed"

    calls = _route_urlopen(
        monkeypatch, {("GET", VEO_TASK): _veo_done(), ("HEAD", VEO_VIDEO): b""}
    )
    assert _veo().probe_video("operations/op-1") == "succeeded"
    assert calls[-1][2]["X-goog-api-key"] == "veo-test-key"

    _route_urlopen(monkeypatch, {("GET", VEO_TASK): 404})
    assert _veo().probe_video("operations/op-1") == "gone"


def test_veo_probe_reads_a_malformed_operation_name_as_gone(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    calls = _route_urlopen(monkeypatch, {})

    assert _veo().probe_video("../evil") == "gone"
    assert calls == []


@pytest.mark.parametrize(
    ("task_status", "expected"),
    [
        ("starting", "running"),
        ("processing", "running"),
        ("failed", "failed"),
        ("canceled", "failed"),
    ],
)
def test_wan_probe_maps_status(
    monkeypatch: pytest.MonkeyPatch, task_status: str, expected: str
) -> None:
    _route_urlopen(monkeypatch, {("GET", WAN_TASK): {"status": task_status}})

    assert _wan().probe_video("w-1") == expected


def test_wan_probe_succeeds_on_a_live_clip_and_reads_a_404_as_gone(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    calls = _route_urlopen(
        monkeypatch,
        {("GET", WAN_TASK): {"status": "succeeded", "output": WAN_VIDEO}, ("HEAD", WAN_VIDEO): b""},
    )
    assert _wan().probe_video("w-1") == "succeeded"
    assert calls[0][2]["User-agent"] == WORKER_USER_AGENT
    assert calls[1][2]["User-agent"] == WORKER_USER_AGENT

    _route_urlopen(monkeypatch, {("GET", WAN_TASK): 404})
    assert _wan().probe_video("w-1") == "gone"


def test_wan_await_sends_worker_user_agent_on_poll(monkeypatch: pytest.MonkeyPatch) -> None:
    from flowcortex_worker.provider import wan_adapter

    mp4 = _valid_mp4(1024)
    calls = _route_urlopen(
        monkeypatch,
        {
            ("GET", WAN_TASK): {"status": "succeeded", "output": WAN_VIDEO},
            ("GET", WAN_VIDEO): mp4,
        },
    )
    adapter = wan_adapter.WanAdapter(_fast_config(wan_adapter.WanConfig(api_key="wan-key")))

    artifact = adapter.await_video("w-1", _Abort())

    assert artifact.body == mp4
    assert calls[0][2]["User-agent"] == WORKER_USER_AGENT
    assert calls[1][2]["User-agent"] == WORKER_USER_AGENT


def _probes() -> list[tuple[Any, str, str]]:
    return [
        (_seedance(), "t-1", DASH_TASK),
        (_byteplus(), "t-1", BYTEPLUS_TASK),
        (_veo(), "operations/op-1", VEO_TASK),
        (_wan(), "w-1", WAN_TASK),
    ]


@pytest.mark.parametrize("status", [400, 401, 403, 404, 410])
def test_every_probe_reads_a_refusing_vendor_as_gone(
    monkeypatch: pytest.MonkeyPatch, status: int
) -> None:
    for adapter, task_id, url in _probes():
        _route_urlopen(monkeypatch, {("GET", url): status})

        assert adapter.probe_video(task_id) == "gone"


@pytest.mark.parametrize("status", [408, 429, 500, 503])
def test_every_probe_raises_when_the_vendor_cannot_answer(
    monkeypatch: pytest.MonkeyPatch, status: int
) -> None:
    for adapter, task_id, url in _probes():
        _route_urlopen(monkeypatch, {("GET", url): status})

        with pytest.raises(TransientError):
            adapter.probe_video(task_id)


def test_a_probe_network_error_raises(monkeypatch: pytest.MonkeyPatch) -> None:
    def refuse(request: Any, timeout: float = 0) -> MagicMock:
        raise urllib.error.URLError("down")

    monkeypatch.setattr(urllib.request, "urlopen", refuse)

    with pytest.raises(TransientError):
        _seedance().probe_video("t-1")


def test_a_vendor_scope_names_the_host_and_hides_the_key() -> None:
    scope = _seedance().vendor_scope()

    assert scope["endpoint"] == "dashscope.aliyuncs.com"
    assert "sk-seedance-test" not in json.dumps(scope)
    assert scope != _byteplus().vendor_scope()


@pytest.mark.parametrize(
    ("adapter", "url", "task_id", "task_status", "expected"),
    [
        (_seedance(), DASH_TASK, "t-1", {"output": {"task_status": "FAILED"}}, "failed"),
        (_byteplus(), BYTEPLUS_TASK, "t-1", {"status": "expired"}, "expired"),
        (_byteplus(), BYTEPLUS_TASK, "t-1", {"status": "failed"}, "failed"),
        (_veo(), VEO_TASK, "operations/op-1", {"done": True, "error": {"code": 3}}, "failed"),
        (_wan(), WAN_TASK, "w-1", {"status": "failed"}, "failed"),
    ],
)
def test_a_vendor_ended_task_raises_with_its_status(
    monkeypatch: pytest.MonkeyPatch,
    adapter: Any,
    url: str,
    task_id: str,
    task_status: dict[str, Any],
    expected: str,
) -> None:
    _route_urlopen(monkeypatch, {("GET", url): task_status})
    adapter = dataclasses.replace(adapter, config=_fast_config(adapter.config))

    with pytest.raises(VendorJobEnded) as ended:
        adapter.await_video(task_id, _Abort())

    assert ended.value.status == expected
    assert ended.value.code == "provider_request_failed"


@pytest.mark.parametrize("status", [403, 404, 410])
def test_a_clip_download_the_vendor_refuses_raises_result_gone(
    monkeypatch: pytest.MonkeyPatch, status: int
) -> None:
    _route_urlopen(monkeypatch, {("GET", DASH_VIDEO): status, ("GET", VEO_VIDEO): status})

    with pytest.raises(VendorResultGone):
        _seedance()._download_video(DASH_VIDEO)
    with pytest.raises(VendorResultGone):
        _veo()._download_video(VEO_VIDEO)


def test_a_wan_clip_download_the_vendor_refuses_raises_result_gone(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    _route_urlopen(monkeypatch, {("GET", WAN_VIDEO): 404})

    with pytest.raises(VendorResultGone):
        _wan()._download_video(WAN_VIDEO)


def test_a_task_the_vendor_has_forgotten_raises_result_gone(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    for adapter, task_id, url in _probes():
        _route_urlopen(monkeypatch, {("GET", url): 404})

        with pytest.raises(VendorResultGone):
            adapter.await_video(task_id, _Abort())


def test_a_submit_the_vendor_refuses_stays_a_plain_permanent_error(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    submit = "https://dashscope.aliyuncs.com/api/v1/services/aigc/video-generation/video-synthesis"
    _route_urlopen(monkeypatch, {("POST", submit): 404})

    with pytest.raises(PermanentError) as refused:
        _seedance().submit_video(VideoRequest("prompt", REVISION_ID))

    assert not isinstance(refused.value, VendorResultGone)


def test_the_poll_deadline_raises_a_retryable_vendor_timeout(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    _route_urlopen(monkeypatch, {("GET", DASH_TASK): {"output": {"task_status": "RUNNING"}}})
    adapter = seedance_adapter.SeedanceAdapter(
        _fast_config(_seedance().config, poll_timeout_seconds=0.0)
    )

    with pytest.raises(VendorJobTimeout) as timeout:
        adapter.await_video("t-1", _Abort())

    assert timeout.value.vendor == "seedance"
    assert timeout.value.exhausted_code == "provider_timeout"


# ---------------------------------------------------------------------------
# Adapter wiring (VIDEO_PROVIDER env)
# ---------------------------------------------------------------------------


def _clear_env(monkeypatch: pytest.MonkeyPatch) -> None:
    for name in (
        "VIDEO_PROVIDER",
        "VIDEO_PROVIDER_API_KEY",
        "VIDEO_PROVIDER_BASE_URL",
        "VIDEO_PROVIDER_MODEL",
        "SEEDANCE_API_KEY",
        "SEEDANCE_BASE_URL",
        "SEEDANCE_MODEL",
        "VEO_API_KEY",
        "VEO_BASE_URL",
        "VEO_MODEL",
        "PROVIDER_ADAPTER",
        "SCRIPT_PROVIDER",
        "SPEECH_PROVIDER",
        "SCRIPT_PROVIDER_API_KEY",
        "SPEECH_PROVIDER_API_KEY",
        "OPENAI_API_KEY",
        "FLOWCORTEX_PROVIDER_BASE_URL",
    ):
        monkeypatch.delenv(name, raising=False)


def test_video_provider_fixture_does_not_call_internet(monkeypatch: pytest.MonkeyPatch) -> None:
    _clear_env(monkeypatch)
    monkeypatch.setenv("VIDEO_PROVIDER", "fixture")

    from flowcortex_worker.provider import __main__ as provider_main

    importlib.reload(provider_main)
    adapter = provider_main._build_adapter()

    from flowcortex_worker.provider.adapter import FixtureProviderAdapter

    assert isinstance(adapter.video_adapter, FixtureProviderAdapter)
    identity = adapter.video_identity()
    assert identity.provider == "fixture"
    assert identity.aspect_ratio == "9:16"
    assert identity.duration_seconds == 5
    assert adapter.submit_video(
        VideoRequest("Hook. Lợi ích. CTA.", REVISION_ID)
    ).startswith("fixture-")


def test_video_provider_seedance_requires_key(monkeypatch: pytest.MonkeyPatch) -> None:
    _clear_env(monkeypatch)
    monkeypatch.setenv("VIDEO_PROVIDER", "seedance")

    from flowcortex_worker.provider import __main__ as provider_main

    importlib.reload(provider_main)
    with pytest.raises(RuntimeError, match="SEEDANCE_API_KEY"):
        provider_main._build_adapter()


def test_video_provider_seedance_uses_capability_scoped_credentials(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    _clear_env(monkeypatch)
    monkeypatch.setenv("VIDEO_PROVIDER", "seedance")
    monkeypatch.setenv("SEEDANCE_API_KEY", "sk-capability-key")
    monkeypatch.setenv("SEEDANCE_BASE_URL", "https://dashscope.example.com/api/v1")
    monkeypatch.setenv("SEEDANCE_MODEL", "vendor/seedance-pro")

    from flowcortex_worker.provider import __main__ as provider_main

    importlib.reload(provider_main)
    adapter = provider_main._build_adapter("https://media.example.com")

    assert isinstance(adapter.video_adapter, seedance_adapter.SeedanceAdapter)
    assert adapter.video_adapter.config.api_key == "sk-capability-key"
    assert adapter.video_adapter.config.base_url == "https://dashscope.example.com/api/v1"
    assert adapter.video_adapter.config.model == "vendor/seedance-pro"


@pytest.mark.parametrize(
    ("provider", "credentials"),
    [
        ("seedance", {"SEEDANCE_API_KEY": "key", "SEEDANCE_BASE_URL": "https://ark.example.com"}),
    ],
)
@pytest.mark.parametrize("public_endpoint", ["", "http://localhost:9000", "https://"])
def test_a_url_video_provider_refuses_to_start_without_a_public_https_store(
    monkeypatch: pytest.MonkeyPatch,
    provider: str,
    credentials: dict[str, str],
    public_endpoint: str,
) -> None:
    _clear_env(monkeypatch)
    monkeypatch.delenv("WAN_API_KEY", raising=False)
    monkeypatch.setenv("VIDEO_PROVIDER", provider)
    for name, value in credentials.items():
        monkeypatch.setenv(name, value)

    from flowcortex_worker.provider import __main__ as provider_main

    importlib.reload(provider_main)
    with pytest.raises(RuntimeError) as refused:
        provider_main._build_adapter(public_endpoint)
    assert str(refused.value) == (
        "Seedance/Wan read the product image from a public HTTPS URL: set S3_PUBLIC_ENDPOINT "
        "to the public object-store URL (https://media.<domain>)"
    )


def test_a_bytes_video_provider_starts_without_a_public_store(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    _clear_env(monkeypatch)
    monkeypatch.setenv("VIDEO_PROVIDER", "fixture")

    from flowcortex_worker.provider import __main__ as provider_main

    importlib.reload(provider_main)
    assert provider_main._build_adapter("").video_identity().provider == "fixture"


def test_video_provider_wan_starts_with_a_public_https_store(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    from flowcortex_worker.provider import wan_adapter

    _clear_env(monkeypatch)
    monkeypatch.setenv("VIDEO_PROVIDER", "wan")
    monkeypatch.setenv("WAN_API_KEY", "key")

    from flowcortex_worker.provider import __main__ as provider_main

    importlib.reload(provider_main)
    adapter = provider_main._build_adapter("https://media.example.com")
    assert isinstance(adapter.video_adapter, wan_adapter.WanAdapter)


def test_video_provider_wan_starts_without_a_public_store(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    from flowcortex_worker.provider import wan_adapter

    _clear_env(monkeypatch)
    monkeypatch.setenv("VIDEO_PROVIDER", "wan")
    monkeypatch.setenv("WAN_API_KEY", "key")

    from flowcortex_worker.provider import __main__ as provider_main

    importlib.reload(provider_main)
    adapter = provider_main._build_adapter("")
    assert isinstance(adapter.video_adapter, wan_adapter.WanAdapter)


def test_non_video_worker_does_not_initialize_configured_video_provider(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    _clear_env(monkeypatch)
    monkeypatch.setenv("VIDEO_PROVIDER", "wan")

    from flowcortex_worker.provider import __main__ as provider_main

    importlib.reload(provider_main)
    adapter = provider_main._build_adapter("", video_enabled=False)
    assert isinstance(adapter.video_adapter, FixtureProviderAdapter)


def test_video_worker_refuses_veo_which_cannot_make_the_ten_second_clip(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    _clear_env(monkeypatch)
    monkeypatch.setenv("VIDEO_PROVIDER", "veo")
    monkeypatch.setenv("VEO_API_KEY", "veo-key")

    from flowcortex_worker.provider import __main__ as provider_main

    importlib.reload(provider_main)
    with pytest.raises(RuntimeError, match="cannot produce the 10 s Showroom clip"):
        provider_main._build_adapter()

    # The provider.jobs worker never builds the video provider, so it still starts.
    provider_main._build_adapter(video_enabled=False)


def test_video_provider_unknown_is_rejected(monkeypatch: pytest.MonkeyPatch) -> None:
    _clear_env(monkeypatch)
    monkeypatch.setenv("VIDEO_PROVIDER", "sora")

    from flowcortex_worker.provider import __main__ as provider_main

    importlib.reload(provider_main)
    with pytest.raises(RuntimeError, match="Unknown VIDEO_PROVIDER"):
        provider_main._build_adapter()
