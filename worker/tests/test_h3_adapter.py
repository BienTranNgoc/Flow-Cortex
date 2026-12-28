"""Unit tests for the H3 (ModelArk-style) video adapter, with the HTTP layer faked."""

from __future__ import annotations

import base64
import io
import json
import urllib.error
import urllib.request
from email.message import Message
from typing import Any
from unittest.mock import MagicMock
from uuid import UUID

import pytest
from PIL import Image

from flowcortex_worker.contracts.media_progress import VendorWait
from flowcortex_worker.errors import PermanentError
from flowcortex_worker.provider import capabilities, h3_adapter
from flowcortex_worker.provider.__main__ import (
    _build_adapter,
    _build_video_adapter,
    _resolve_video_credentials,
)
from flowcortex_worker.provider.adapter import VideoRequest, WaitReportingAbort
from flowcortex_worker.provider.capabilities import ExecutionContext, execute
from flowcortex_worker.provider.capabilities.types import ProviderOutcome
from flowcortex_worker.provider.contracts.provider_job import ProviderJob
from flowcortex_worker.provider.contracts.provider_video_result import ProviderVideoData
from flowcortex_worker.provider.vendor_jobs import (
    VendorJobEnded,
    VendorJobTimeout,
    VendorNoCapacity,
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
                Message(),
                io.BytesIO(b'{"code":"x"}'),
            )
        return _response(step)

    monkeypatch.setattr(urllib.request, "urlopen", fake_urlopen)
    return calls


def _h3(**overrides: Any) -> h3_adapter.H3Adapter:
    config = h3_adapter.H3Config(
        api_key=API_KEY,
        base_url=BASE_URL,
        allowed_video_host_suffixes=("h3-files.example.com",),
        **({"poll_interval_seconds": 0.0} | overrides),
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


def _image(url: str, role: str) -> dict[str, Any]:
    return {"type": "image_url", "image_url": {"url": url}, "role": role}


def _urls(count: int) -> tuple[str, ...]:
    return tuple(f"https://media.example.com/{index}.jpg" for index in range(1, count + 1))


def test_submit_sends_every_image_with_the_first_as_first_frame(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    calls = _fake_http(monkeypatch, [{"id": "task-3"}])
    one, two, three = _urls(3)

    _h3().submit_video(
        VideoRequest(
            "p", REVISION_ID, reference_image_url=one, reference_image_urls=(one, two, three)
        )
    )

    assert calls[0]["body"]["content"] == [
        {"type": "text", "text": "p"},
        _image(two, "reference_image"),
        _image(three, "reference_image"),
        _image(one, "first_frame"),
    ]


def test_submit_sends_an_explicit_first_frame_beside_every_reference(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    calls = _fake_http(monkeypatch, [{"id": "task-4"}])
    one, two = _urls(2)
    keyframe = "https://media.example.com/keyframe.jpg"

    _h3().submit_video(
        VideoRequest(
            "p",
            REVISION_ID,
            reference_image_url=one,
            reference_image_urls=(one, two),
            first_frame_image_url=keyframe,
        )
    )

    assert calls[0]["body"]["content"] == [
        {"type": "text", "text": "p"},
        _image(one, "reference_image"),
        _image(two, "reference_image"),
        _image(keyframe, "first_frame"),
    ]


def test_submit_accepts_nine_references(monkeypatch: pytest.MonkeyPatch) -> None:
    calls = _fake_http(monkeypatch, [{"id": "task-5"}])
    _h3().submit_video(VideoRequest("p", REVISION_ID, reference_image_urls=_urls(10)))
    roles = [entry.get("role") for entry in calls[0]["body"]["content"]]
    assert roles == [None, *["reference_image"] * 9, "first_frame"]


@pytest.mark.parametrize(("count", "first_frame"), [(11, None), (10, IMAGE_URL)])
def test_submit_refuses_a_tenth_reference(
    monkeypatch: pytest.MonkeyPatch, count: int, first_frame: str | None
) -> None:
    calls = _fake_http(monkeypatch, [])
    with pytest.raises(PermanentError) as info:
        _h3().submit_video(
            VideoRequest(
                "p",
                REVISION_ID,
                reference_image_urls=_urls(count),
                first_frame_image_url=first_frame,
            )
        )
    assert info.value.code == "contract_violation"
    assert calls == []


@pytest.mark.parametrize(
    ("configured", "requested", "duration"),
    [("480p", "720p", 8), ("480p", "1080p", 8), ("720p", "480p", 15)],
)
def test_submit_uses_the_requested_resolution_and_its_duration_cap(
    monkeypatch: pytest.MonkeyPatch, configured: str, requested: str, duration: int
) -> None:
    calls = _fake_http(monkeypatch, [{"id": "task-6"}])
    _h3(resolution=configured).submit_video(
        VideoRequest("p", REVISION_ID, duration_seconds=duration, resolution=requested)
    )
    assert calls[0]["body"]["resolution"] == requested
    assert calls[0]["body"]["duration"] == duration


@pytest.mark.parametrize(("resolution", "duration"), [("768p", 5), ("720p", 9), ("1080p", 9)])
def test_submit_refuses_what_the_requested_resolution_does_not_allow(
    monkeypatch: pytest.MonkeyPatch, resolution: str, duration: int
) -> None:
    calls = _fake_http(monkeypatch, [])
    with pytest.raises(PermanentError) as info:
        _h3().submit_video(
            VideoRequest("p", REVISION_ID, duration_seconds=duration, resolution=resolution)
        )
    assert info.value.code == "contract_violation"
    assert calls == []


def _execute_clip(
    monkeypatch: pytest.MonkeyPatch,
    *,
    picture: bytes | None = None,
    normalised: list[dict[str, Any]] | None = None,
    **payload: Any,
) -> ProviderOutcome:
    def normalise(body: bytes, context: ExecutionContext, **options: Any) -> bytes:
        if normalised is not None:
            normalised.append(options)
        return body

    monkeypatch.setattr(capabilities, "_normalize_video", normalise)
    storage = MagicMock()
    storage.head_object.return_value = None
    storage.fetch_bytes.side_effect = lambda bucket, key, abort: (
        picture or b"\xff\xd8\xff\xe0" + key.encode() + b"\0" * 16
    )
    storage.presigned_get_url.side_effect = lambda bucket, key, **_: (
        f"https://media.example.com/{key}"
    )
    prefix = f"runs/{REVISION_ID}/steps/6/attempts/1/"
    job = ProviderJob.model_validate(
        {
            "schemaVersion": "1",
            "jobId": str(REVISION_ID),
            "runId": str(REVISION_ID),
            "correlationId": str(REVISION_ID),
            "stepOrder": 6,
            "capability": "generate_video",
            "params": {
                "profile": "vertical_ad_clip_v2",
                "payload": {"prompt": "p", "sourceRevisionId": str(REVISION_ID)} | payload,
            },
            "inputs": [
                {"key": key, "bucket": "b", "objectKey": f"{key}.jpg"}
                for key in ("product_1", "keyframe", "product_2")
            ],
            "outputPrefix": prefix,
            "attempt": 1,
            "maxRuntimeSeconds": 480,
            "issuedAt": "2026-11-23T00:00:00Z",
        }
    )
    return execute(job, _h3(), ExecutionContext(storage, "b", prefix, MagicMock()))


@pytest.mark.parametrize(
    ("payload", "references", "first_frame"),
    [
        ({"firstFrameKey": "keyframe"}, ["product_1", "product_2"], "keyframe"),
        ({}, ["keyframe", "product_2"], "product_1"),
    ],
)
def test_a_clip_job_sends_signed_links_of_every_input(
    monkeypatch: pytest.MonkeyPatch,
    payload: dict[str, Any],
    references: list[str],
    first_frame: str,
) -> None:
    calls = _fake_http(monkeypatch, [{"id": "task-7"}, *_DONE, _mp4()])

    outcome = _execute_clip(monkeypatch, resolution="720p", durationSeconds=8, **payload)

    body = calls[0]["body"]
    assert body["content"] == [
        {"type": "text", "text": "p"},
        *[_image(f"https://media.example.com/{key}.jpg", "reference_image") for key in references],
        _image(f"https://media.example.com/{first_frame}.jpg", "first_frame"),
    ]
    assert (body["resolution"], body["duration"]) == ("720p", 8)
    data = ProviderVideoData.model_validate(outcome.data)
    assert (data.provider, data.resolution, data.durationSeconds) == ("h3", "720p", 8)


def _picture(width: int, height: int) -> bytes:
    output = io.BytesIO()
    Image.new("RGB", (width, height), "teal").save(output, "PNG")
    return output.getvalue()


@pytest.mark.parametrize(
    ("aspect_ratio", "resolution", "drawn", "size"),
    [
        ("16:9", "720p", (1536, 864), (1344, 768)),
        ("9:16", "720p", (864, 1536), (768, 1344)),
        ("16:9", "480p", (1536, 864), (832, 480)),
        ("9:16", "480p", (864, 1536), (480, 832)),
    ],
)
def test_a_fitted_first_frame_is_the_only_picture_and_has_the_delivered_size(
    monkeypatch: pytest.MonkeyPatch,
    aspect_ratio: str,
    resolution: str,
    drawn: tuple[int, int],
    size: tuple[int, int],
) -> None:
    calls = _fake_http(monkeypatch, [{"id": "task-9"}, *_DONE, _mp4()])
    normalised: list[dict[str, Any]] = []

    outcome = _execute_clip(
        monkeypatch,
        picture=_picture(*drawn),
        normalised=normalised,
        aspectRatio=aspect_ratio,
        resolution=resolution,
        firstFrameKey="keyframe",
        fitFirstFrame=True,
    )

    body = calls[0]["body"]
    assert body["ratio"] == aspect_ratio
    text, image = body["content"]
    assert (text["type"], image["role"]) == ("text", "first_frame")
    header, encoded = image["image_url"]["url"].split(",", 1)
    assert header == "data:image/jpeg;base64"
    with Image.open(io.BytesIO(base64.b64decode(encoded))) as sent:
        assert sent.size == size
    # The stored clip keeps the delivered size, so the join can fill its frame without bars.
    assert [options["size"] for options in normalised] == [size]
    assert ProviderVideoData.model_validate(outcome.data).aspectRatio == aspect_ratio


@pytest.mark.parametrize(
    ("picture", "payload", "code"),
    [
        (None, {}, "input_rejected"),
        (_picture(1024, 1024), {}, "input_rejected"),
        (_picture(1536, 864), {"firstFrameKey": "absent"}, "contract_violation"),
    ],
    ids=["unreadable", "another shape", "unknown key"],
)
def test_a_first_frame_that_cannot_be_fitted_is_refused_before_any_http_call(
    monkeypatch: pytest.MonkeyPatch,
    picture: bytes | None,
    payload: dict[str, Any],
    code: str,
) -> None:
    calls = _fake_http(monkeypatch, [])

    with pytest.raises(PermanentError) as info:
        _execute_clip(
            monkeypatch, picture=picture, aspectRatio="16:9", fitFirstFrame=True, **payload
        )

    assert info.value.code == code
    assert calls == []


def test_a_clip_without_the_film_options_is_sent_and_normalised_as_before(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    calls = _fake_http(monkeypatch, [{"id": "task-10"}, *_DONE, _mp4()])
    normalised: list[dict[str, Any]] = []

    _execute_clip(monkeypatch, normalised=normalised, fitFirstFrame=False)

    assert calls[0]["body"]["ratio"] == "9:16"
    assert len(calls[0]["body"]["content"]) == 4
    assert normalised == [{}]


def test_a_clip_job_at_768p_is_refused_before_any_http_call(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    calls = _fake_http(monkeypatch, [])
    with pytest.raises(PermanentError) as info:
        _execute_clip(monkeypatch, resolution="768p", firstFrameKey="keyframe")
    assert info.value.code == "contract_violation"
    assert calls == []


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


class _Clock:
    """Stands in for the `time` module of the adapter: sleeping only moves the clock."""

    def __init__(self) -> None:
        self.now = 1000.0

    def monotonic(self) -> float:
        return self.now

    def sleep(self, seconds: float) -> None:
        self.now += seconds


def _waiting(h3: dict[str, Any] | None, status: str = "queued") -> dict[str, Any]:
    return {"status": status} | ({} if h3 is None else {"h3": h3})


_DONE = [{"status": "succeeded", "content": {"video_url": VIDEO_URL}}]


def _await_with_waits(
    monkeypatch: pytest.MonkeyPatch,
    steps: list[Any],
    **config: Any,
) -> tuple[list[VendorWait], list[dict[str, Any]]]:
    clock = _Clock()
    monkeypatch.setattr(h3_adapter, "time", clock)
    calls = _fake_http(monkeypatch, steps)
    waits: list[VendorWait] = []
    adapter = _h3(poll_interval_seconds=12.0, poll_timeout_seconds=3600.0, **config)
    adapter.await_video("task-1", WaitReportingAbort(_Abort(), waits.append))
    return waits, calls


@pytest.mark.parametrize(
    ("h3", "expected"),
    [
        (
            {"phase": "in_queue", "queue_position": 2, "eta_seconds": {"min": 60, "max": 120}},
            VendorWait(phase="in_queue", queuePosition=2, etaMinSeconds=60, etaMaxSeconds=120),
        ),
        (
            {"phase": "starting_machine", "eta_seconds": {"min": 420, "max": 660}},
            VendorWait(phase="starting_machine", etaMinSeconds=420, etaMaxSeconds=660),
        ),
        ({"phase": "no_capacity"}, VendorWait(phase="no_capacity")),
        (
            {"phase": "rendering", "eta_seconds": {"min": 0, "max": 0}},
            VendorWait(phase="rendering", etaMinSeconds=0, etaMaxSeconds=0),
        ),
    ],
)
def test_await_reports_each_phase_with_its_position_and_estimate(
    monkeypatch: pytest.MonkeyPatch, h3: dict[str, Any], expected: VendorWait
) -> None:
    waits, _ = _await_with_waits(monkeypatch, [_waiting(h3), *_DONE, _mp4()])

    assert waits == [expected]


def test_await_reports_only_when_the_wait_state_changes(monkeypatch: pytest.MonkeyPatch) -> None:
    queue = {"phase": "in_queue", "queue_position": 2}
    steps = [
        _waiting(queue),
        _waiting(queue),
        _waiting({"phase": "starting_machine"}),
        _waiting({"phase": "rendering"}, "running"),
        *_DONE,
        _mp4(),
    ]

    waits, _ = _await_with_waits(monkeypatch, steps)

    assert [w.phase for w in waits] == ["in_queue", "starting_machine", "rendering"]


def _poll(phase: str, low: int, high: int, position: int | None = None) -> dict[str, Any]:
    h3: dict[str, Any] = {"phase": phase, "eta_seconds": {"min": low, "max": high}}
    if position is not None:
        h3["queue_position"] = position
    return _waiting(h3, "running" if phase == "rendering" else "queued")


def test_await_reports_a_live_countdown_once_per_shown_minutes(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    cold = [
        (364, 537), (354, 522), (343, 505), (333, 490), (322, 474), (311, 459), (300, 443),
        (290, 428), (279, 412), (243, 358), (232, 342), (221, 327), (210, 310), (200, 295),
        (198, 292), (187, 277), (176, 260), (166, 245), (155, 229), (145, 214),
    ]  # fmt: skip
    render = [(83, 123), (73, 108), (62, 92), (51, 77), (40, 60), (30, 45), (19, 29), (9, 14)]
    steps = [
        *(_poll("starting_machine", lo, hi, 0) for lo, hi in cold),
        *(_poll("rendering", lo, hi) for lo, hi in render),
        *_DONE,
        _mp4(),
    ]

    waits, _ = _await_with_waits(monkeypatch, steps)

    keys = [(w.phase, w.queuePosition, _minutes(w)) for w in waits]
    assert keys == [
        ("starting_machine", 0, (7, 9)),
        ("starting_machine", 0, (6, 9)),
        ("starting_machine", 0, (6, 8)),
        ("starting_machine", 0, (5, 8)),
        ("starting_machine", 0, (5, 7)),
        ("starting_machine", 0, (5, 6)),
        ("starting_machine", 0, (4, 6)),
        ("starting_machine", 0, (4, 5)),
        ("starting_machine", 0, (3, 5)),
        ("starting_machine", 0, (3, 4)),
        ("rendering", None, (2, 3)),
        ("rendering", None, (2, 2)),
        ("rendering", None, (1, 2)),
        ("rendering", None, (1, 1)),
    ]
    assert len(waits) == 14  # not 28: one report per distinct consecutive key
    assert (waits[0].etaMinSeconds, waits[0].etaMaxSeconds) == (364, 537)


def _minutes(wait: VendorWait) -> tuple[int, int] | None:
    if not wait.etaMaxSeconds:
        return None
    high = max(1, -(-wait.etaMaxSeconds // 60))
    low = min(high, max(1, -(-(wait.etaMinSeconds or wait.etaMaxSeconds) // 60)))
    return low, high


def test_await_countdown_within_the_same_minutes_reports_once(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    steps = [
        _poll("in_queue", 70, 120, 2),
        _poll("in_queue", 62, 110, 2),
        _poll("in_queue", 61, 101, 2),
        *_DONE,
        _mp4(),
    ]

    waits, _ = _await_with_waits(monkeypatch, steps)

    assert len(waits) == 1
    assert (waits[0].etaMinSeconds, waits[0].etaMaxSeconds) == (70, 120)


def test_await_phase_change_with_the_same_minutes_reports(monkeypatch: pytest.MonkeyPatch) -> None:
    steps = [
        _poll("in_queue", 100, 110),
        _poll("starting_machine", 90, 100),
        *_DONE,
        _mp4(),
    ]

    waits, _ = _await_with_waits(monkeypatch, steps)

    assert [w.phase for w in waits] == ["in_queue", "starting_machine"]


def test_await_queue_position_change_reports(monkeypatch: pytest.MonkeyPatch) -> None:
    steps = [
        _poll("in_queue", 100, 110, 3),
        _poll("in_queue", 100, 110, 2),
        *_DONE,
        _mp4(),
    ]

    waits, _ = _await_with_waits(monkeypatch, steps)

    assert [w.queuePosition for w in waits] == [3, 2]


def test_await_ignores_an_unknown_phase_and_a_missing_h3_object(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    steps = [
        _waiting({"phase": "warming_up", "queue_position": 1}),
        _waiting(None, "running"),
        _waiting({"queue_position": "x", "eta_seconds": "soon"}),
        *_DONE,
        _mp4(),
    ]

    waits, calls = _await_with_waits(monkeypatch, steps)

    assert waits == []
    assert len(calls) == 5


def test_await_without_a_wait_reporting_abort_still_polls(monkeypatch: pytest.MonkeyPatch) -> None:
    _fake_http(monkeypatch, [_waiting({"phase": "in_queue"}), *_DONE, _mp4()])

    assert _h3().await_video("task-1", _Abort()).provider_task_id == "task-1"


def test_no_capacity_for_the_give_up_period_signals_without_cancelling_itself(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    clock = _Clock()
    monkeypatch.setattr(h3_adapter, "time", clock)
    stuck = _waiting({"phase": "no_capacity"})
    calls = _fake_http(monkeypatch, [stuck] * 51 + [{}])
    adapter = _h3(poll_interval_seconds=12.0, poll_timeout_seconds=3600.0)

    with pytest.raises(VendorNoCapacity) as info:
        adapter.await_video("task-1", _Abort())

    assert info.value.code == "provider_no_capacity"
    assert info.value.give_up_seconds == 600.0
    assert info.value.message == "Vendor had no free machine for 600 s"
    methods = [c["method"] for c in calls]
    # the capability layer cancels through the shared helper, not the adapter
    assert "DELETE" not in methods
    assert methods.count("GET") == 51  # first poll at 0 s, the 51st at 600 s
    assert clock.now - 1000.0 == 600.0


def test_the_give_up_period_is_configurable(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(h3_adapter, "time", _Clock())
    _fake_http(monkeypatch, [_waiting({"phase": "no_capacity"})] * 3 + [{}])
    adapter = _h3(poll_interval_seconds=12.0, no_capacity_give_up_seconds=24.0)

    with pytest.raises(VendorNoCapacity) as info:
        adapter.await_video("task-1", _Abort())

    assert info.value.code == "provider_no_capacity"


def test_a_cold_start_is_never_cut_however_long_it_takes(monkeypatch: pytest.MonkeyPatch) -> None:
    steps = [_waiting({"phase": "starting_machine"})] * 76 + [*_DONE, _mp4()]

    waits, calls = _await_with_waits(monkeypatch, steps)

    assert [w.phase for w in waits] == ["starting_machine"]
    assert "DELETE" not in [c["method"] for c in calls]


def test_another_phase_restarts_the_no_capacity_period(monkeypatch: pytest.MonkeyPatch) -> None:
    no_capacity = _waiting({"phase": "no_capacity"})
    steps = [
        *[no_capacity] * 42,  # 0..492 s
        _waiting({"phase": "in_queue"}),
        *[no_capacity] * 42,  # another 492 s from the restart
        _waiting({"phase": "rendering"}, "running"),
        *_DONE,
        _mp4(),
    ]

    waits, calls = _await_with_waits(monkeypatch, steps)

    assert [w.phase for w in waits] == ["no_capacity", "in_queue", "no_capacity", "rendering"]
    assert "DELETE" not in [c["method"] for c in calls]


def test_a_poll_without_a_phase_restarts_the_no_capacity_period(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    no_capacity = _waiting({"phase": "no_capacity"})
    steps = [*[no_capacity] * 42, _waiting(None), *[no_capacity] * 42, *_DONE, _mp4()]

    _, calls = _await_with_waits(monkeypatch, steps)

    assert "DELETE" not in [c["method"] for c in calls]


def test_boot_reads_the_no_capacity_give_up_period(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("H3_NO_CAPACITY_GIVE_UP_SECONDS", raising=False)
    adapter = _build_video_adapter("h3", API_KEY, BASE_URL, "", "https://media.example.com")
    assert isinstance(adapter, h3_adapter.H3Adapter)
    assert adapter.config.no_capacity_give_up_seconds == 600.0

    monkeypatch.setenv("H3_NO_CAPACITY_GIVE_UP_SECONDS", "300")
    adapter = _build_video_adapter("h3", API_KEY, BASE_URL, "", "https://media.example.com")
    assert isinstance(adapter, h3_adapter.H3Adapter)
    assert adapter.config.no_capacity_give_up_seconds == 300.0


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
