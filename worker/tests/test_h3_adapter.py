"""Unit tests for the H3 (ModelArk-style) video adapter, with the HTTP layer faked."""

from __future__ import annotations

import io
import json
import urllib.error
import urllib.request
from typing import Any
from unittest.mock import MagicMock
from uuid import UUID

import pytest

from flowcortex_worker.errors import PermanentError
from flowcortex_worker.provider import h3_adapter
from flowcortex_worker.provider.__main__ import (
    _build_adapter,
    _build_video_adapter,
    _resolve_video_credentials,
)
from flowcortex_worker.provider.adapter import VideoRequest
from flowcortex_worker.provider.vendor_jobs import (
    VendorJobEnded,
    VendorJobTimeout,
    VendorResultGone,
)

REVISION_ID = UUID("a71ea3ba-d72a-4c2c-985c-3a7fd98853c4")
API_KEY = "sk-h3-secret-key-123"
BASE_URL = "https://h3abc.lambda-url.ap-south-1.on.aws/api/v3"
VIDEO_URL = "https://media.h3-files.example.com/out/clip.mp4?sig=secret-signature"
IMAGE_URL = "https://media.example.com/product.jpg"


class _Abort:
    def check(self) -> None:
        return


class _CancelledAbort:
    def check(self) -> None:
        raise PermanentError("run_cancelled", "run cancelled")


def _mp4() -> bytes:
    return b"\0\0\0\x20ftypisom" + b"\0" * 2048


def _response(body: dict[str, Any] | bytes, status: int = 200) -> MagicMock:
    response = MagicMock()
    payload = body if isinstance(body, bytes) else json.dumps(body).encode()
    response.read = MagicMock(return_value=payload)
    response.status = status
    response.headers.get_content_type = MagicMock(return_value="application/json")
    response.__enter__ = MagicMock(return_value=response)
    response.__exit__ = MagicMock(return_value=False)
    return response


def _fake_http(monkeypatch: pytest.MonkeyPatch, steps: list[Any]) -> list[dict[str, Any]]:
    """Each step is a dict/bytes (HTTP 200 body) or an int (HTTPError with that status)."""
    calls: list[dict[str, Any]] = []

    def fake_urlopen(request: Any, timeout: float = 0) -> MagicMock:
        calls.append(
            {
                "url": request.full_url,
                "method": request.method,
                "headers": {k.lower(): v for k, v in request.headers.items()},
                "body": json.loads(request.data) if request.data else None,
            }
        )
        step = steps.pop(0)
        if isinstance(step, int):
            raise urllib.error.HTTPError(
                request.full_url,
                step,
                "err",
                {},
                io.BytesIO(b'{"code":"x"}'),  # type: ignore[arg-type]
            )
        return _response(step)

    monkeypatch.setattr(urllib.request, "urlopen", fake_urlopen)
    return calls


def _h3(**overrides: Any) -> h3_adapter.H3Adapter:
    config = h3_adapter.H3Config(
        api_key=API_KEY,
        base_url=BASE_URL,
        allowed_video_host_suffixes=("h3-files.example.com",),
        poll_interval_seconds=0.0,
        **overrides,
    )
    return h3_adapter.H3Adapter(config)


def test_submit_sends_one_first_frame_job(monkeypatch: pytest.MonkeyPatch) -> None:
    calls = _fake_http(monkeypatch, [{"id": "task-1"}])

    task_id = _h3().submit_video(
        VideoRequest("Hook. CTA.", REVISION_ID, reference_image_url=IMAGE_URL, duration_seconds=10)
    )

    assert task_id == "task-1"
    assert len(calls) == 1
    call = calls[0]
    assert call["method"] == "POST"
    assert call["url"] == f"{BASE_URL}/contents/generations/tasks"
    assert call["headers"]["authorization"] == f"Bearer {API_KEY}"
    body = call["body"]
    assert body["model"] == "minimax-h3"
    assert body["resolution"] == "480p"
    assert body["ratio"] == "9:16"
    assert body["duration"] == 10
    assert body["generate_audio"] is False
    assert "watermark" not in body
    assert body["content"] == [
        {"type": "text", "text": "Hook. CTA."},
        {"type": "image_url", "image_url": {"url": IMAGE_URL}, "role": "first_frame"},
    ]


def test_submit_without_image_sends_text_only(monkeypatch: pytest.MonkeyPatch) -> None:
    calls = _fake_http(monkeypatch, [{"id": "task-2"}])
    _h3().submit_video(VideoRequest("prompt", REVISION_ID, duration_seconds=10))
    assert calls[0]["body"]["content"] == [{"type": "text", "text": "prompt"}]


@pytest.mark.parametrize("duration", [1, 16])
def test_submit_rejects_duration_outside_h3_range(
    monkeypatch: pytest.MonkeyPatch, duration: int
) -> None:
    calls = _fake_http(monkeypatch, [])
    with pytest.raises(PermanentError) as info:
        _h3().submit_video(VideoRequest("p", REVISION_ID, duration_seconds=duration))
    assert info.value.code == "contract_violation"
    assert calls == []


def test_submit_without_task_id_is_invalid(monkeypatch: pytest.MonkeyPatch) -> None:
    _fake_http(monkeypatch, [{}])
    with pytest.raises(PermanentError) as info:
        _h3().submit_video(VideoRequest("p", REVISION_ID, duration_seconds=10))
    assert info.value.code == "provider_response_invalid"


def test_await_polls_until_succeeded_and_downloads(monkeypatch: pytest.MonkeyPatch) -> None:
    calls = _fake_http(
        monkeypatch,
        [
            {"status": "queued"},
            {"status": "running"},
            {"status": "succeeded", "content": {"video_url": VIDEO_URL}},
            _mp4(),
        ],
    )

    artifact = _h3().await_video("task-1", _Abort())

    assert artifact.provider_task_id == "task-1"
    assert artifact.body[4:8] == b"ftyp"
    assert [c["method"] for c in calls] == ["GET"] * 4
    assert calls[0]["url"] == f"{BASE_URL}/contents/generations/tasks/task-1"
    assert calls[3]["url"] == VIDEO_URL
    assert "authorization" not in calls[3]["headers"]


@pytest.mark.parametrize(
    ("status", "ended"), [("failed", "failed"), ("cancelled", "failed"), ("expired", "expired")]
)
def test_await_terminal_statuses(monkeypatch: pytest.MonkeyPatch, status: str, ended: str) -> None:
    _fake_http(monkeypatch, [{"status": status, "error": {"code": "rejected"}}])
    with pytest.raises(VendorJobEnded) as info:
        _h3().await_video("task-1", _Abort())
    assert info.value.status == ended


def test_await_unknown_status_is_invalid(monkeypatch: pytest.MonkeyPatch) -> None:
    _fake_http(monkeypatch, [{"status": "teleporting"}])
    with pytest.raises(PermanentError) as info:
        _h3().await_video("task-1", _Abort())
    assert info.value.code == "provider_response_invalid"


def test_await_rejects_video_host_outside_allowlist(monkeypatch: pytest.MonkeyPatch) -> None:
    calls = _fake_http(
        monkeypatch,
        [{"status": "succeeded", "content": {"video_url": "https://evil.example.net/c.mp4"}}],
    )
    with pytest.raises(PermanentError) as info:
        _h3().await_video("task-1", _Abort())
    assert info.value.code == "provider_response_invalid"
    assert len(calls) == 1


def test_allowlist_is_a_dotted_suffix_not_a_substring() -> None:
    adapter = _h3()
    assert adapter.allows_video_url("https://a.h3-files.example.com/x.mp4")
    assert adapter.allows_video_url("https://h3-files.example.com/x.mp4")
    assert not adapter.allows_video_url("https://evilh3-files.example.com/x.mp4")
    assert not adapter.allows_video_url("http://a.h3-files.example.com/x.mp4")


def test_await_times_out_with_vendor_job_kept(monkeypatch: pytest.MonkeyPatch) -> None:
    _fake_http(monkeypatch, [{"status": "queued"}])
    with pytest.raises(VendorJobTimeout):
        _h3(poll_timeout_seconds=0.0).await_video("task-1", _Abort())


def test_await_honours_abort(monkeypatch: pytest.MonkeyPatch) -> None:
    calls = _fake_http(monkeypatch, [])
    with pytest.raises(PermanentError) as info:
        _h3().await_video("task-1", _CancelledAbort())
    assert info.value.code == "run_cancelled"
    assert calls == []


def test_cancel_2xx_is_confirmed(monkeypatch: pytest.MonkeyPatch) -> None:
    calls = _fake_http(monkeypatch, [{}])
    result = _h3().cancel_video("task-1")
    assert result.confirmed is True
    assert calls[0]["method"] == "DELETE"
    assert calls[0]["url"] == f"{BASE_URL}/contents/generations/tasks/task-1"


def test_cancel_409_means_already_rendering(monkeypatch: pytest.MonkeyPatch) -> None:
    _fake_http(monkeypatch, [409])
    result = _h3().cancel_video("task-1")
    assert result.confirmed is False
    assert result.reason == "already rendering"


def test_cancel_other_error_is_unconfirmed_with_reason(monkeypatch: pytest.MonkeyPatch) -> None:
    _fake_http(monkeypatch, [500])
    result = _h3().cancel_video("task-1")
    assert result.confirmed is False
    assert result.reason == "HTTP 500"


@pytest.mark.parametrize(
    ("body", "expected"),
    [
        ({"status": "queued"}, "running"),
        ({"status": "running"}, "running"),
        ({"status": "failed"}, "failed"),
        ({"status": "cancelled"}, "failed"),
        ({"status": "expired"}, "expired"),
        ({"status": "succeeded", "content": {"video_url": VIDEO_URL}}, "succeeded"),
        ({"status": "succeeded", "content": {"video_url": "https://evil.example.net/a"}}, "gone"),
        ({"status": "succeeded"}, "gone"),
    ],
)
def test_probe_mapping(
    monkeypatch: pytest.MonkeyPatch, body: dict[str, Any], expected: str
) -> None:
    steps: list[Any] = [body]
    if expected == "succeeded":
        steps.append(b"")  # HEAD on the result URL answers 200
    _fake_http(monkeypatch, steps)
    assert _h3().probe_video("task-1") == expected


def test_probe_404_is_gone(monkeypatch: pytest.MonkeyPatch) -> None:
    _fake_http(monkeypatch, [404])
    assert _h3().probe_video("task-1") == "gone"


def test_video_identity() -> None:
    identity = _h3().video_identity()
    assert (identity.provider, identity.model) == ("h3", "minimax-h3")
    assert (identity.aspect_ratio, identity.resolution, identity.generate_audio) == (
        "9:16",
        "480p",
        False,
    )


@pytest.mark.parametrize("status", [401, 403])
def test_rejected_key_is_permanent_and_never_echoed(
    monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture, status: int
) -> None:
    calls = _fake_http(monkeypatch, [status])
    with pytest.raises(h3_adapter.H3KeyRejected) as info:
        _h3().submit_video(VideoRequest("p", REVISION_ID, duration_seconds=10))
    assert API_KEY not in str(info.value)
    assert API_KEY not in caplog.text
    assert len(calls) == 1


def test_scope_hides_the_key() -> None:
    scope = _h3().vendor_scope()
    assert scope["endpoint"] == "h3abc.lambda-url.ap-south-1.on.aws"
    assert API_KEY not in json.dumps(scope)


def test_config_requires_https() -> None:
    with pytest.raises(ValueError, match="https"):
        h3_adapter.H3Config(api_key=API_KEY, base_url="http://h3.example.com/api/v3")


# --- boot wiring -----------------------------------------------------------------------------


def test_boot_requires_key() -> None:
    with pytest.raises(RuntimeError, match="H3 video provider requires H3_API_KEY"):
        _build_video_adapter("h3", "", BASE_URL, "", "https://media.example.com")


def test_boot_requires_base_url() -> None:
    with pytest.raises(RuntimeError, match="H3 video provider requires H3_BASE_URL"):
        _build_video_adapter("h3", API_KEY, "", "", "https://media.example.com")


def test_boot_requires_public_endpoint() -> None:
    with pytest.raises(RuntimeError, match="S3_PUBLIC_ENDPOINT"):
        _build_video_adapter("h3", API_KEY, BASE_URL, "", "http://localhost:9000")


def test_boot_builds_adapter_with_defaults(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("H3_VIDEO_HOST_SUFFIXES", raising=False)
    monkeypatch.delenv("VIDEO_PROVIDER_POLL_TIMEOUT_SECONDS", raising=False)
    adapter = _build_video_adapter("h3", API_KEY, BASE_URL, "", "https://media.example.com")
    assert isinstance(adapter, h3_adapter.H3Adapter)
    assert adapter.config.model == "minimax-h3"
    assert adapter.config.poll_timeout_seconds == 1800.0
    assert adapter.config.allowed_video_host_suffixes == (
        "h3abc.lambda-url.ap-south-1.on.aws",
        ".s3.ap-south-1.amazonaws.com",
    )
    assert adapter.allows_video_url("https://xood-h3-test.s3.ap-south-1.amazonaws.com/v.mp4")
    assert adapter.allows_video_url("https://h3abc.lambda-url.ap-south-1.on.aws/v.mp4")
    assert not adapter.allows_video_url("https://s3.ap-south-1.amazonaws.com/v.mp4")
    assert not adapter.allows_video_url("https://evil.s3.us-east-1.amazonaws.com/v.mp4")
    assert not adapter.allows_video_url("https://evil.example.net/v.mp4")


def test_boot_reads_host_suffixes(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("H3_VIDEO_HOST_SUFFIXES", " a.example.com, .b.example.com ,")
    adapter = _build_video_adapter("h3", API_KEY, BASE_URL, "", "https://media.example.com")
    assert isinstance(adapter, h3_adapter.H3Adapter)
    assert adapter.config.allowed_video_host_suffixes == ("a.example.com", ".b.example.com")
    assert not adapter.allows_video_url("https://xood-h3-test.s3.ap-south-1.amazonaws.com/v.mp4")


def test_expired_download_url_is_gone_not_key_rejected(monkeypatch: pytest.MonkeyPatch) -> None:
    _fake_http(
        monkeypatch,
        [{"status": "succeeded", "content": {"video_url": VIDEO_URL}}, 403],
    )
    with pytest.raises(VendorResultGone):
        _h3().await_video("task-1", _Abort())


def test_credentials_prefer_h3_vars_then_generic(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("H3_API_KEY", "k-h3")
    monkeypatch.delenv("H3_BASE_URL", raising=False)
    monkeypatch.setenv("H3_MODEL", "")
    assert _resolve_video_credentials("h3", "k-gen", "https://gen.example.com", "m-gen") == (
        "k-h3",
        "https://gen.example.com",
        "m-gen",
    )


def test_parallel_clips_accepts_h3(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("VIDEO_PROVIDER", "h3")
    monkeypatch.setenv("H3_API_KEY", API_KEY)
    monkeypatch.setenv("H3_BASE_URL", BASE_URL)
    monkeypatch.setenv("SPEECH_PROVIDER", "fixture")
    monkeypatch.setenv("SCRIPT_PROVIDER", "fixture")
    _build_adapter("https://media.example.com", video_enabled=True, parallel_clips_enabled=True)
