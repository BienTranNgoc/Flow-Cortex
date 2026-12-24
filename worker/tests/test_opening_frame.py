"""The opening-frame check of H3 clips, and the one replacement a broken clip gets."""

from __future__ import annotations

import base64
import io
import json
import subprocess
from typing import Any
from unittest.mock import MagicMock
from uuid import UUID

import pytest
from PIL import Image

from flowcortex_worker.contracts.media_progress import VendorTaskReport
from flowcortex_worker.errors import PermanentError
from flowcortex_worker.provider import capabilities
from flowcortex_worker.provider.adapter import (
    CancelResult,
    VendorProbe,
    VideoArtifact,
    VideoIdentity,
    VideoRequest,
)
from flowcortex_worker.provider.capabilities import (
    ExecutionContext,
    ProviderOutcome,
    _video_idempotency_key,
    execute,
)
from flowcortex_worker.provider.capabilities.opening_frame import (
    GRID_HEIGHT,
    GRID_WIDTH,
    OpeningFrameCheck,
    check_opening_frame,
    compare_grids,
)
from flowcortex_worker.provider.contracts.provider_job import ProviderJob
from flowcortex_worker.provider.control import ControlClient, JobControlSession, RunCancelledSignal
from flowcortex_worker.provider.h3_adapter import _image_content
from flowcortex_worker.provider.vendor_jobs import (
    VendorJobEnded,
    VendorResultGone,
    vendor_fingerprint,
)

ID = "a71ea3ba-d72a-4c2c-985c-3a7fd98853c4"
LEDGER_ROW = "d6a5f6f0-6b3c-4f43-9c0e-1b2a3c4d5e6f"
PREFIX = f"runs/{ID}/steps/6/attempts/1/"
CELLS = GRID_WIDTH * GRID_HEIGHT
WHITE = b"\xff" * CELLS
HALF_BLACK = b"\0" * (CELLS // 2) + b"\xff" * (CELLS - CELLS // 2)
CLIP = b"\0\0\0\x20ftypisom" + b"\0" * 32


def _picture(mode: str = "RGB", color: Any = "white") -> bytes:
    output = io.BytesIO()
    Image.new(mode, (90, 160), color).save(output, "PNG")
    return output.getvalue()


def _ffmpeg(*frames: bytes | None) -> MagicMock:
    """An abort whose ffmpeg answers these opening grids in order; None is a failed run."""
    abort = MagicMock()
    abort.run.side_effect = [
        subprocess.CompletedProcess([], 1 if frame is None else 0, frame or b"", b"")
        for frame in frames
    ]
    return abort


@pytest.mark.parametrize(
    ("moved_cells", "grey", "verdict"),
    [
        (0, 0, "ok"),
        (259, 0, "ok"),
        (260, 0, "broken"),
        (CELLS, 255 - 96, "ok"),
        (CELLS, 255 - 97, "broken"),
    ],
)
def test_a_grid_is_broken_from_a_fifth_of_strongly_moved_cells(
    moved_cells: int, grey: int, verdict: str
) -> None:
    opened = bytes([grey]) * moved_cells + b"\xff" * (CELLS - moved_cells)
    assert compare_grids(WHITE, opened).verdict == verdict


@pytest.mark.parametrize(
    ("sent", "opened"), [(None, WHITE), (WHITE, None), (WHITE, b""), (b"", WHITE)]
)
def test_a_missing_or_short_grid_is_unread(sent: bytes | None, opened: bytes | None) -> None:
    check = compare_grids(sent, opened)
    assert (check.verdict, check.share) == ("unread", None)


def test_the_first_frame_is_read_from_a_local_file_with_a_time_limit() -> None:
    abort = _ffmpeg(HALF_BLACK)

    check = check_opening_frame(_picture(), CLIP, abort)

    assert (check.verdict, check.share) == ("broken", 0.5)
    argv = abort.run.call_args.args[0]
    assert argv[argv.index("-protocol_whitelist") + 1] == "file"
    assert "-timelimit" in argv
    assert argv[argv.index("-frames:v") + 1] == "1"


def test_the_exif_rotation_of_the_picture_is_applied() -> None:
    image = Image.new("L", (160, 90), 255)
    image.paste(0, (0, 0, 80, 90))
    exif = Image.Exif()
    exif[0x0112] = 6
    output = io.BytesIO()
    image.save(output, "JPEG", exif=exif)
    top_black = b"\0" * (13 * GRID_WIDTH) + b"\xff" * (14 * GRID_WIDTH)

    assert check_opening_frame(output.getvalue(), CLIP, _ffmpeg(top_black)).verdict == "ok"


@pytest.mark.parametrize(
    "picture", [b"not a picture", _picture("RGBA", (255, 255, 255, 0))], ids=["bad", "transparent"]
)
def test_a_picture_that_cannot_be_compared_is_unread(picture: bytes) -> None:
    abort = _ffmpeg()
    assert check_opening_frame(picture, CLIP, abort).verdict == "unread"
    abort.run.assert_not_called()


def test_a_missing_ffmpeg_is_unread() -> None:
    abort = MagicMock()
    abort.run.side_effect = FileNotFoundError("ffmpeg")
    assert check_opening_frame(_picture(), CLIP, abort).verdict == "unread"


class _Adapter:
    def __init__(self, provider: str = "h3", resolution: str = "480p") -> None:
        self.events: list[str] = []
        self.provider = provider
        self.resolution = resolution
        self.submitted: list[VideoRequest] = []
        self.failures: dict[str, Exception] = {}

    def video_identity(self) -> VideoIdentity:
        return VideoIdentity(self.provider, "model", 5, "9:16", self.resolution, False)

    def vendor_scope(self) -> dict[str, str]:
        return {}

    def submit_video(self, request: VideoRequest) -> str:
        self.submitted.append(request)
        task_id = f"new-{len(self.submitted)}"
        self.events.append(f"submit:{task_id}")
        return task_id

    def probe_video(self, task_id: str) -> VendorProbe:
        raise AssertionError("probes come from the context registry")

    def cancel_video(self, task_id: str) -> CancelResult:
        self.events.append(f"cancel:{task_id}")
        return CancelResult(confirmed=True)

    def await_video(self, task_id: str, abort: Any) -> VideoArtifact:
        self.events.append(f"await:{task_id}")
        if task_id in self.failures:
            raise self.failures[task_id]
        return VideoArtifact(CLIP + task_id.encode(), task_id)


class _Store:
    def __init__(self, pictures: dict[str, bytes] | None = None) -> None:
        self.pictures = pictures or {}
        self.checkpoint: bytes | None = None

    def head_object(self, bucket: str, key: str) -> dict[str, Any] | None:
        return None if self.checkpoint is None else {}

    def fetch_bytes(self, bucket: str, key: str, abort: Any) -> bytes:
        if key.endswith("manifest.json"):
            assert self.checkpoint is not None
            return self.checkpoint
        return self.pictures.get(key) or _picture()

    def put(self, key: str, body: bytes, mime: str, abort: Any) -> int:
        self.checkpoint = body
        return len(body)

    def presigned_get_url(self, bucket: str, key: str, *, expires_seconds: int = 0) -> str:
        return f"https://media.example.com/{key}"

    def task_id(self) -> str:
        assert self.checkpoint is not None
        return str(json.loads(self.checkpoint)["providerTaskId"])


def _run(
    monkeypatch: pytest.MonkeyPatch,
    adapter: Any,
    abort: MagicMock,
    *,
    store: _Store | None = None,
    inputs: tuple[str, ...] = ("product",),
    first_frame_key: str | None = "product",
    candidates: list[dict[str, Any]] | None = None,
    control: ControlClient | None = None,
) -> ProviderOutcome:
    monkeypatch.setattr(capabilities, "_normalize_video", lambda body, context: body)

    def report(item: VendorTaskReport) -> None:
        adapter.events.append(f"report:{item.status}:{item.vendorTaskId or item.vendorJobId}")

    payload = {"prompt": "p", "sourceRevisionId": ID}
    if first_frame_key is not None:
        payload["firstFrameKey"] = first_frame_key
    job = {
        "schemaVersion": "1",
        "jobId": ID,
        "runId": ID,
        "correlationId": ID,
        "stepOrder": 6,
        "capability": "generate_video",
        "params": {"profile": "vertical_ad_clip_v2", "payload": payload},
        "outputPrefix": PREFIX,
        "attempt": 1,
        "maxRuntimeSeconds": 480,
        "issuedAt": "2026-11-23T00:00:00Z",
        "vendorLedger": {"requestKey": "c" * 64, "candidates": candidates or []},
    }
    if inputs:
        job["inputs"] = [{"key": k, "bucket": "b", "objectKey": f"{k}.png"} for k in inputs]
    context = ExecutionContext(
        store or _Store(),
        "b",
        PREFIX,
        abort,
        report=report,
        probes={"h3": lambda task_id, handle: "succeeded"},
        control=control,
    )
    return execute(ProviderJob.model_validate(job), adapter, context)


def test_a_clip_that_opens_on_the_picture_is_submitted_once(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    adapter = _Adapter()

    outcome = _run(monkeypatch, adapter, _ffmpeg(WHITE))

    assert adapter.events == ["submit:new-1", "report:running:new-1", "await:new-1"]
    assert outcome.data["providerTaskId"] == "new-1"


def test_a_broken_clip_is_reported_failed_and_replaced_once(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    adapter = _Adapter()
    store = _Store()

    outcome = _run(monkeypatch, adapter, _ffmpeg(HALF_BLACK, WHITE), store=store)

    assert adapter.events == [
        "submit:new-1",
        "report:running:new-1",
        "await:new-1",
        "report:failed:new-1",
        "submit:new-2",
        "report:running:new-2",
        "await:new-2",
    ]
    assert outcome.data["providerTaskId"] == "new-2"
    assert outcome.files[0].body == CLIP + b"new-2"
    assert store.task_id() == "new-2"


def test_a_second_broken_clip_fails_the_step_without_a_third_render(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    adapter = _Adapter()

    with pytest.raises(PermanentError) as failure:
        _run(monkeypatch, adapter, _ffmpeg(HALF_BLACK, HALF_BLACK))

    assert failure.value.code == "provider_response_invalid"
    assert "did not match the sent picture twice" in failure.value.message
    assert len(adapter.submitted) == 2
    assert [e for e in adapter.events if e.startswith("report:failed")] == [
        "report:failed:new-1",
        "report:failed:new-2",
    ]


def test_a_replacement_the_vendor_ended_is_reported_failed(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    adapter = _Adapter()
    adapter.failures["new-2"] = VendorJobEnded("failed", "ended")

    with pytest.raises(VendorJobEnded):
        _run(monkeypatch, adapter, _ffmpeg(HALF_BLACK))

    assert adapter.events[-2:] == ["await:new-2", "report:failed:new-2"]


def test_a_cancelled_run_stops_the_replacement_too(monkeypatch: pytest.MonkeyPatch) -> None:
    adapter = _Adapter()
    adapter.failures["new-2"] = RunCancelledSignal("cancelled")
    session = MagicMock(spec=JobControlSession)
    session.await_initial.return_value = "continue"
    session.is_stale.return_value = False
    session.is_run_cancelled.return_value = False
    session.is_sibling_failed.return_value = False
    control = MagicMock(spec=ControlClient)
    control.open_session.return_value = session

    with pytest.raises(PermanentError) as failure:
        _run(monkeypatch, adapter, _ffmpeg(HALF_BLACK), control=control)

    assert failure.value.code == "run_cancelled"
    assert adapter.events[-3:] == ["await:new-2", "cancel:new-2", "report:failed:new-2"]
    session.close.assert_called_once()


def test_a_redelivery_checks_the_checkpointed_clip_again(monkeypatch: pytest.MonkeyPatch) -> None:
    store = _Store()
    first = _Adapter()
    monkeypatch.setattr(first, "submit_video", MagicMock(side_effect=["old-1", OSError("died")]))
    with pytest.raises(OSError, match="died"):
        _run(monkeypatch, first, _ffmpeg(HALF_BLACK), store=store)
    assert store.task_id() == "old-1"

    second = _Adapter()
    outcome = _run(monkeypatch, second, _ffmpeg(HALF_BLACK, WHITE), store=store)

    assert second.events[:3] == ["await:old-1", "report:failed:old-1", "submit:new-1"]
    assert len(second.submitted) == 1
    assert outcome.data["providerTaskId"] == "new-1"


def _attachable(monkeypatch: pytest.MonkeyPatch) -> list[dict[str, Any]]:
    monkeypatch.setattr(
        "flowcortex_worker.provider.capabilities.video.vendor_fingerprint", lambda *_: "f" * 64
    )
    return [
        {
            "vendorTaskId": LEDGER_ROW,
            "vendor": "h3",
            "model": "model",
            "fingerprint": "f" * 64,
            "vendorJobId": "cgt-1",
            "handle": {},
        }
    ]


def test_a_broken_attached_clip_is_reported_by_its_ledger_row(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    adapter = _Adapter()
    candidates = _attachable(monkeypatch)

    _run(monkeypatch, adapter, _ffmpeg(HALF_BLACK, WHITE), candidates=candidates)

    assert adapter.events[:3] == ["await:cgt-1", f"report:failed:{LEDGER_ROW}", "submit:new-1"]


def test_a_broken_replacement_of_a_gone_clip_is_not_replaced_again(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    adapter = _Adapter()
    adapter.failures["cgt-1"] = VendorResultGone("gone")
    candidates = _attachable(monkeypatch)

    with pytest.raises(PermanentError) as failure:
        _run(monkeypatch, adapter, _ffmpeg(HALF_BLACK), candidates=candidates)

    assert failure.value.code == "provider_response_invalid"
    assert "twice" not in failure.value.message
    assert len(adapter.submitted) == 1
    assert adapter.events[-1] == "report:failed:new-1"


def test_an_unread_opening_frame_delivers_the_clip(monkeypatch: pytest.MonkeyPatch) -> None:
    adapter = _Adapter()
    assert _run(monkeypatch, adapter, _ffmpeg(None)).data["providerTaskId"] == "new-1"
    assert len(adapter.submitted) == 1


@pytest.mark.parametrize(
    ("first_frame_key", "verdict", "facts"),
    [
        ("keyframe", "ok", "brokenShare=0.000 render=1 enforced=true"),
        (None, "broken", "brokenShare=1.000 render=1 enforced=false"),
    ],
)
def test_a_promoted_product_picture_is_checked_and_logged_but_the_clip_is_delivered(
    monkeypatch: pytest.MonkeyPatch,
    caplog: pytest.LogCaptureFixture,
    first_frame_key: str | None,
    verdict: str,
    facts: str,
) -> None:
    adapter = _Adapter()

    with caplog.at_level("INFO", logger="flowcortex_provider_worker.vendor_jobs"):
        outcome = _run(
            monkeypatch,
            adapter,
            _ffmpeg(WHITE),
            store=_Store({"product.png": _picture(color="black"), "keyframe.png": _picture()}),
            inputs=("product", "keyframe"),
            first_frame_key=first_frame_key,
        )

    assert adapter.events == ["submit:new-1", "report:running:new-1", "await:new-1"]
    assert outcome.data["providerTaskId"] == "new-1"
    [line] = [m for m in caplog.messages if "opening_frame" in m]
    assert line == (
        f"vendor_job outcome=opening_frame_{verdict} vendor=h3 vendorTaskId=new-1 {facts}"
    )


@pytest.mark.parametrize(("provider", "inputs"), [("minimax", ("product",)), ("h3", ())])
def test_another_provider_or_a_job_without_a_picture_is_not_checked(
    monkeypatch: pytest.MonkeyPatch, provider: str, inputs: tuple[str, ...]
) -> None:
    adapter = _Adapter(provider)
    abort = _ffmpeg()

    _run(monkeypatch, adapter, abort, inputs=inputs, first_frame_key=None)

    abort.run.assert_not_called()
    assert len(adapter.submitted) == 1


def _sized(width: int, height: int) -> bytes:
    output = io.BytesIO()
    Image.new("RGB", (width, height), "white").save(output, "PNG")
    return output.getvalue()


def _data_url_image(url: str | None) -> tuple[str | None, tuple[int, int]]:
    assert url is not None
    prefix, _, body = url.partition(",")
    assert prefix == "data:image/jpeg;base64"
    with Image.open(io.BytesIO(base64.b64decode(body))) as image:
        return image.format, image.size


@pytest.mark.parametrize(("resolution", "size"), [("480p", (480, 832)), ("720p", (768, 1344))])
def test_the_named_first_frame_goes_out_inline_at_the_output_size(
    monkeypatch: pytest.MonkeyPatch, resolution: str, size: tuple[int, int]
) -> None:
    adapter = _Adapter(resolution=resolution)

    outcome = _run(
        monkeypatch,
        adapter,
        _ffmpeg(WHITE),
        store=_Store({"keyframe.png": _sized(720, 1280)}),
        inputs=("product", "keyframe"),
        first_frame_key="keyframe",
    )

    [sent] = adapter.submitted
    assert _data_url_image(sent.first_frame_image_url) == ("JPEG", size)
    assert sent.reference_image_urls == ("https://media.example.com/product.png",)
    original = VideoRequest(
        "p",
        UUID(ID),
        profile="vertical_ad_clip_v2",
        reference_images=(_picture(),),
        reference_image_bytes=_picture(),
        first_frame_image_bytes=_sized(720, 1280),
    )
    assert outcome.data["idempotencyKey"] == _video_idempotency_key(
        original, adapter.video_identity()
    )
    assert outcome.data["fingerprint"] == vendor_fingerprint(adapter.video_identity(), {}, original)


@pytest.mark.parametrize("inputs", [("product",), ("product", "side")])
def test_the_promoted_first_reference_is_fitted_and_sent_once(
    monkeypatch: pytest.MonkeyPatch, inputs: tuple[str, ...]
) -> None:
    adapter = _Adapter()
    store = _Store({"product.png": _sized(720, 1280)})

    _run(monkeypatch, adapter, _ffmpeg(WHITE), store=store, inputs=inputs, first_frame_key=None)

    [*references, first_frame] = _image_content(adapter.submitted[0])
    assert first_frame["role"] == "first_frame"
    assert _data_url_image(first_frame["image_url"]["url"]) == ("JPEG", (480, 832))
    assert [item["image_url"]["url"] for item in references] == [
        f"https://media.example.com/{key}.png" for key in inputs[1:]
    ]


@pytest.mark.parametrize(
    ("provider", "resolution", "picture"),
    [
        ("h3", "480p", _sized(800, 800)),
        ("h3", "480p", _sized(1280, 720)),
        ("h3", "1080p", _sized(720, 1280)),
        ("h3", "480p", b"\xff\xd8\xff\xe0" + b"\0" * 16),
        ("seedance", "480p", _sized(720, 1280)),
    ],
    ids=["square", "landscape", "unknown-size", "unreadable", "other-provider"],
)
def test_any_other_picture_keeps_its_signed_url(
    monkeypatch: pytest.MonkeyPatch, provider: str, resolution: str, picture: bytes
) -> None:
    adapter = _Adapter(provider, resolution)

    store = _Store({"product.png": picture})
    _run(monkeypatch, adapter, _ffmpeg(WHITE), store=store, first_frame_key=None)

    [sent] = adapter.submitted
    assert sent.first_frame_image_url is None
    assert sent.reference_image_urls == ("https://media.example.com/product.png",)


def test_the_check_reads_the_picture_that_was_sent(monkeypatch: pytest.MonkeyPatch) -> None:
    pictures: list[bytes] = []

    def check(picture: bytes, clip: bytes, abort: Any) -> OpeningFrameCheck:
        pictures.append(picture)
        return OpeningFrameCheck("ok", 0.0)

    monkeypatch.setattr("flowcortex_worker.provider.capabilities.video.check_opening_frame", check)
    adapter = _Adapter()

    _run(monkeypatch, adapter, _ffmpeg(), store=_Store({"product.png": _sized(720, 1280)}))

    assert pictures == [adapter.submitted[0].first_frame_image_bytes]
