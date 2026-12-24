"""The generated contract models accept reference messages and reject what the schemas forbid."""

import json
from typing import Any, get_args

import jsonschema
import pytest
from conftest import CONTRACTS, assert_valid
from pydantic import ValidationError

from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.contracts.media_progress import MediaProgress
from flowcortex_worker.contracts.media_result import MediaError, MediaResult
from flowcortex_worker.errors import ErrorCode
from flowcortex_worker.provider.contracts.provider_job import GenerateVideoJob, ProviderJob
from flowcortex_worker.provider.contracts.provider_script_result import ProviderScriptData
from flowcortex_worker.provider.contracts.provider_speech_result import ProviderSpeechData
from flowcortex_worker.provider.contracts.provider_video_result import ProviderVideoData

JOB_ID = "5f0c7c1e-8f7e-4a53-9a38-2f6d6f3f9c11"
RUN_ID = "0b7e1d2c-3a4b-4c5d-8e6f-7a8b9c0d1e2f"
REVISION_ID = "a71ea3ba-d72a-4c2c-985c-3a7fd98853c4"
IDEMPOTENCY_KEY = "a" * 64
AT = "2026-09-30T12:00:00Z"
ATTEMPT_PREFIX = f"runs/{RUN_ID}/steps/1/attempts/1/"


def job() -> dict[str, Any]:
    return {
        "schemaVersion": "1",
        "jobId": JOB_ID,
        "runId": RUN_ID,
        "correlationId": RUN_ID,
        "stepOrder": 1,
        "capability": "probe",
        "inputs": [{"key": "source", "bucket": "flowcortex-uploads", "objectKey": "u-1/up-1"}],
        "params": {},
        "outputPrefix": f"runs/{RUN_ID}/steps/1/",
        "attempt": 1,
        "maxRuntimeSeconds": 300,
        "maxInputBytes": 524288000,
        "issuedAt": AT,
    }


def result() -> dict[str, Any]:
    return {
        "schemaVersion": "1",
        "jobId": JOB_ID,
        "runId": RUN_ID,
        "attempt": 1,
        "deliveryCount": 0,
        "status": "completed",
        "outputs": [
            {
                "name": "video-details.json",
                "bucket": "flowcortex-media",
                "objectKey": f"runs/{RUN_ID}/steps/1/video-details.json",
                "mime": "application/json",
                "bytes": 812,
            }
        ],
        "data": {"durationSeconds": 1.0},
        "finishedAt": AT,
        "workerId": "worker-1",
    }


def progress() -> dict[str, Any]:
    return {
        "schemaVersion": "1",
        "jobId": JOB_ID,
        "runId": RUN_ID,
        "attempt": 1,
        "deliveryCount": 0,
        "kind": "started",
        "at": AT,
    }


def provider_job(capability: str) -> dict[str, Any]:
    params = (
        {
            "profile": "product_ad_v1",
            "payload": {
                "productName": "Máy lọc nước",
                "description": "Lọc sạch nước đầu",
                "cta": "Mua ngay",
            },
        }
        if capability == "generate_script"
        else {
            "profile": "vi_voice_v1",
            "payload": {"script": "Mua máy lọc nước ngay", "sourceRevisionId": REVISION_ID},
        }
    )
    return {
        "schemaVersion": "1",
        "jobId": JOB_ID,
        "runId": RUN_ID,
        "correlationId": RUN_ID,
        "stepOrder": 1,
        "capability": capability,
        "params": params,
        "outputPrefix": ATTEMPT_PREFIX,
        "attempt": 1,
        "maxRuntimeSeconds": 120,
        "issuedAt": AT,
    }


def provider_result_data() -> dict[str, Any]:
    return {"profile": "product_ad_v1", "language": "vi", "script": "Mua máy lọc nước ngay"}


def provider_speech_data() -> dict[str, Any]:
    return {
        "profile": "vi_voice_v1",
        "durationMs": 4200,
        "provider": "edge",
        "voice": "vi-VN-HoaiMyNeural",
        "speed": "+0%",
        "sourceRevisionId": REVISION_ID,
        "idempotencyKey": IDEMPOTENCY_KEY,
        "format": "wav",
    }


def test_reference_messages_validate() -> None:
    MediaJob.model_validate(job())
    MediaResult.model_validate(result())
    MediaProgress.model_validate(progress())


def test_provider_jobs_and_result_data_validate() -> None:
    ProviderJob.model_validate(provider_job("generate_script"))
    ProviderJob.model_validate(provider_job("generate_speech"))
    ProviderScriptData.model_validate(provider_result_data())
    ProviderSpeechData.model_validate(provider_speech_data())


@pytest.mark.parametrize(
    ("capability", "change"),
    [
        ("generate_script", {"params": {"profile": "product_ad_v1"}}),
        (
            "generate_speech",
            {"params": {"profile": "product_ad_v1", "payload": {"script": "x"}}},
        ),
        (
            "generate_speech",
            {"params": {"profile": "vi_voice_v1", "payload": {"script": "x"}}},
        ),
        (
            "generate_script",
            {"params": {"profile": "product_ad_v1", "payload": {"cta": "Mua ngay"}}},
        ),
        ("generate_script", {"capability": "generate_speech"}),
        (
            "generate_script",
            {
                "params": {
                    "profile": "product_ad_v1",
                    "payload": {"productName": "x" * 201, "description": "d", "cta": "c"},
                    "extra": 1,
                }
            },
        ),
        ("generate_script", {"outputPrefix": f"runs/{RUN_ID}/steps/1/"}),
        ("generate_script", {"outputPrefix": "/etc/"}),
        ("generate_script", {"attempt": 0}),
    ],
    ids=[
        "script-params-missing-payload",
        "speech-params-wrong-profile",
        "speech-payload-missing-revision",
        "script-payload-missing-required",
        "capability-does-not-match-params",
        "unknown-key-in-params",
        "output-prefix-without-attempts",
        "output-prefix-outside-runs",
        "attempt-below-1",
    ],
)
def test_provider_job_values_outside_the_schema_fail(
    capability: str, change: dict[str, Any]
) -> None:
    with pytest.raises(ValidationError):
        ProviderJob.model_validate(provider_job(capability) | change)


@pytest.mark.parametrize(
    ("change", "model"),
    [
        ({"language": "fr"}, ProviderScriptData),
        ({"profile": "other"}, ProviderScriptData),
        ({"script": "x" * 9000}, ProviderScriptData),
        ({"unexpected": "value"}, ProviderScriptData),
        (provider_speech_data() | {"durationMs": 0}, ProviderSpeechData),
        (provider_speech_data() | {"profile": "other"}, ProviderSpeechData),
    ],
    ids=[
        "language-not-vi",
        "script-profile-wrong",
        "script-over-8000",
        "unknown-property",
        "speech-duration-below-1",
        "speech-profile-wrong",
    ],
)
def test_provider_result_data_outside_the_schema_fails(
    change: dict[str, Any], model: type[ProviderScriptData | ProviderSpeechData]
) -> None:
    with pytest.raises(ValidationError):
        model.model_validate(provider_result_data() | change)


def test_error_result_validates() -> None:
    message = result() | {
        "status": "error",
        "outputs": [],
        "error": {"code": "input_rejected", "message": "object missing", "retryable": False},
    }
    MediaResult.model_validate(message)


def test_job_without_capability_fails() -> None:
    message = job()
    del message["capability"]
    with pytest.raises(ValidationError):
        MediaJob.model_validate(message)


def test_extract_audio_contract_values_validate() -> None:
    MediaJob.model_validate(job() | {"capability": "extract_audio"})
    MediaResult.model_validate(
        result()
        | {
            "status": "error",
            "outputs": [],
            "error": {
                "code": "audio_extraction_failed",
                "message": "no audio",
                "retryable": False,
            },
        }
    )


def test_separate_audio_capability_validates() -> None:
    MediaJob.model_validate(job() | {"capability": "separate_audio"})


def test_compose_dub_capability_validates() -> None:
    MediaJob.model_validate(job() | {"capability": "compose_dub"})


@pytest.mark.parametrize(
    "capability",
    [
        "inspect",
        "contact_sheet",
        "detect_shots",
        "still",
        "flip",
        "reframe",
        "derive",
        "grade_match",
        "concat_video",
        "caption_burn",
        "clean_overlay",
        "transcribe",
        "compose_sales_dub",
    ],
)
def test_later_capabilities_validate(capability: str) -> None:
    MediaJob.model_validate(job() | {"capability": capability})


@pytest.mark.parametrize("capability", ["video.inspect", "image.clean_overlay"])
def test_removed_capabilities_are_rejected(capability: str) -> None:
    with pytest.raises(ValidationError):
        MediaJob.model_validate(job() | {"capability": capability})


def test_an_unlisted_error_code_is_rejected() -> None:
    with pytest.raises(ValidationError):
        MediaResult.model_validate(
            result()
            | {
                "status": "error",
                "outputs": [],
                "error": {"code": "transcription_failed", "message": "x", "retryable": False},
            }
        )


def test_the_worker_error_codes_are_exactly_the_schemas() -> None:
    assert set(get_args(ErrorCode)) == set(get_args(MediaError.model_fields["code"].annotation))


@pytest.mark.parametrize(
    "code",
    [
        "duration_exceeded",
        "no_audio_stream",
        "separation_failed",
        "diarization_failed",
        "beat_detection_failed",
        "no_beats_detected",
        "compose_failed",
        "audio_mix_failed",
        "video_concat_failed",
        "too_many_segments_dropped",
        "no_speech_detected",
        "voice_alignment_failed",
    ],
)
def test_dub_error_codes_validate(code: str) -> None:
    MediaResult.model_validate(
        result()
        | {
            "status": "error",
            "outputs": [],
            "error": {"code": code, "message": "limit", "retryable": False},
        }
    )


@pytest.mark.parametrize(
    ("model", "message"),
    [
        (MediaJob, job() | {"capability": "transcode"}),
        (MediaResult, result() | {"status": "done"}),
        (
            MediaResult,
            result()
            | {"status": "error", "error": {"code": "boom", "message": "x", "retryable": False}},
        ),
    ],
    ids=["capability", "result-status", "error-code"],
)
def test_unknown_enum_value_fails(
    model: type[MediaJob | MediaResult], message: dict[str, Any]
) -> None:
    with pytest.raises(ValidationError):
        model.model_validate(message)


@pytest.mark.parametrize(
    "message",
    [
        result() | {"error": {"code": "probe_failed", "message": "x", "retryable": False}},
        result() | {"status": "error"},
    ],
    ids=["completed-with-error-block", "error-without-error-block"],
)
def test_status_and_error_block_mismatch_fails(message: dict[str, Any]) -> None:
    with pytest.raises(ValidationError):
        MediaResult.model_validate(message)


def test_url_input_fails() -> None:
    message = job() | {"inputs": [{"key": "source", "url": "https://example.com/clip.mp4"}]}
    with pytest.raises(ValidationError):
        MediaJob.model_validate(message)


def test_progress_kind_outside_started_or_heartbeat_fails() -> None:
    message = progress() | {"kind": "finished"}
    with pytest.raises(ValidationError):
        MediaProgress.model_validate(message)


@pytest.mark.parametrize(
    "change",
    [
        {"stepOrder": "1"},
        {"attempt": 0},
        {"schemaVersion": "2"},
        {"issuedAt": "2026-09-30T12:00:00"},
        {"outputPrefix": "/etc/"},
        {"outputPrefix": f"runs/{RUN_ID}/steps/0/"},
    ],
    ids=[
        "string-for-integer",
        "attempt-below-1",
        "schema-version",
        "naive-timestamp",
        "output-prefix-outside-runs",
        "output-prefix-step-0",
    ],
)
def test_job_values_outside_the_schema_fail(change: dict[str, Any]) -> None:
    payload = job() | change

    with pytest.raises(ValidationError):
        MediaJob.model_validate(payload)


FINGERPRINT = "b" * 64
REQUEST_KEY = "c" * 64


def video_job(candidates: int | None) -> dict[str, Any]:
    message = provider_job("generate_script") | {
        "capability": "generate_video",
        "params": {
            "profile": "vertical_ad_clip_v1",
            "payload": {"prompt": "Cinematic water pour", "sourceRevisionId": REVISION_ID},
        },
    }
    if candidates is not None:
        message["vendorLedger"] = {
            "requestKey": REQUEST_KEY,
            "candidates": [
                {
                    "vendorTaskId": JOB_ID,
                    "vendor": "seedance",
                    "model": "seedance-1",
                    "fingerprint": FINGERPRINT,
                    "vendorJobId": f"job-{n}",
                    "handle": {},
                }
                for n in range(candidates)
            ],
        }
    return message


def vendor_task_progress() -> dict[str, Any]:
    return progress() | {
        "kind": "vendor_task",
        "vendorTask": {
            "vendor": "seedance",
            "model": "seedance-1",
            "fingerprint": FINGERPRINT,
            "requestKey": REQUEST_KEY,
            "vendorJobId": "job-1",
            "handle": {},
            "status": "running",
            "vendorCreatedAt": AT,
        },
    }


def video_data() -> dict[str, Any]:
    return {
        "profile": "vertical_ad_clip_v1",
        "durationSeconds": 5,
        "provider": "seedance",
        "model": "seedance-1",
        "aspectRatio": "9:16",
        "resolution": "720p",
        "sourceRevisionId": REVISION_ID,
        "idempotencyKey": IDEMPOTENCY_KEY,
        "providerTaskId": "task-1",
        "format": "mp4",
    }


def test_video_job_validates_with_a_five_candidate_ledger_and_without_one() -> None:
    with_ledger = ProviderJob.model_validate(video_job(5)).root
    without_ledger = ProviderJob.model_validate(video_job(None)).root

    assert isinstance(with_ledger, GenerateVideoJob)
    assert with_ledger.vendorLedger is not None
    assert len(with_ledger.vendorLedger.candidates) == 5
    assert isinstance(without_ledger, GenerateVideoJob)
    assert without_ledger.vendorLedger is None


def test_video_job_with_six_candidates_fails() -> None:
    with pytest.raises(ValidationError):
        ProviderJob.model_validate(video_job(6))


def test_a_clip_takes_landscape_and_reference_pictures_and_no_other_value() -> None:
    def with_options(**options: str) -> dict[str, Any]:
        message = video_job(None)
        message["params"]["payload"] |= options
        return message

    ProviderJob.model_validate(with_options(aspectRatio="16:9", imageUse="reference"))
    for bad in ({"aspectRatio": "1:1"}, {"imageUse": "first_frame"}):
        with pytest.raises(ValidationError):
            ProviderJob.model_validate(with_options(**bad))
    ProviderVideoData.model_validate(video_data() | {"aspectRatio": "16:9"})


def test_vendor_task_progress_validates_and_a_report_with_a_bad_status_fails() -> None:
    MediaProgress.model_validate(vendor_task_progress())
    bad = vendor_task_progress()
    bad["vendorTask"]["status"] = "succeeded"
    with pytest.raises(ValidationError):
        MediaProgress.model_validate(bad)


def test_video_result_validates_with_and_without_the_ledger_fields() -> None:
    ProviderVideoData.model_validate(video_data())
    ProviderVideoData.model_validate(
        video_data() | {"fingerprint": FINGERPRINT, "requestKey": REQUEST_KEY}
    )
    with pytest.raises(ValidationError):
        ProviderVideoData.model_validate(video_data() | {"fingerprint": "short"})


def test_provider_timeout_error_code_validates() -> None:
    MediaResult.model_validate(
        result()
        | {
            "status": "error",
            "outputs": [],
            "error": {"code": "provider_timeout", "message": "slow", "retryable": True},
        }
    )


def heartbeat_with_wait(**wait: Any) -> dict[str, Any]:
    return progress() | {
        "kind": "heartbeat",
        "vendorWait": {"phase": "starting_machine", "etaMinSeconds": 420, "etaMaxSeconds": 660}
        | wait,
    }


def schema_check(message: dict[str, Any], schema: str) -> None:
    assert_valid(json.dumps(message).encode(), schema)


def test_heartbeat_validates_with_and_without_a_vendor_wait() -> None:
    plain = progress() | {"kind": "heartbeat"}
    for message in (plain, heartbeat_with_wait()):
        schema_check(message, "media-progress")
        MediaProgress.model_validate(message)
    parsed = MediaProgress.model_validate(heartbeat_with_wait(queuePosition=0))
    assert parsed.vendorWait is not None and parsed.vendorWait.phase == "starting_machine"


def test_vendor_wait_on_a_started_message_is_rejected_by_the_schema() -> None:
    message = heartbeat_with_wait() | {"kind": "started"}
    with pytest.raises(jsonschema.ValidationError):
        schema_check(message, "media-progress")


@pytest.mark.parametrize(
    "wait",
    [{"phase": "paused"}, {"queuePosition": -1}, {"etaMinSeconds": -1}, {"extra": 1}],
)
def test_a_malformed_vendor_wait_is_rejected(wait: dict[str, Any]) -> None:
    message = heartbeat_with_wait(**wait)
    with pytest.raises(ValidationError):
        MediaProgress.model_validate(message)
    with pytest.raises(jsonschema.ValidationError):
        schema_check(message, "media-progress")


def test_provider_no_capacity_error_code_validates() -> None:
    message = result() | {
        "status": "error",
        "outputs": [],
        "error": {"code": "provider_no_capacity", "message": "none", "retryable": False},
    }
    MediaResult.model_validate(message)
    schema_check(message, "media-result")
    assert "provider_no_capacity" in get_args(ErrorCode)


def test_sibling_failed_and_control_contracts_validate() -> None:
    from flowcortex_worker.contracts.media_control_request import MediaControlRequest
    from flowcortex_worker.contracts.media_control_response import MediaControlResponse

    MediaResult.model_validate(
        result()
        | {
            "status": "error",
            "outputs": [],
            "error": {"code": "sibling_failed", "message": "sibling failed", "retryable": False},
        }
    )

    req = {"schemaVersion": "1", "runId": RUN_ID, "jobId": JOB_ID, "attempt": 1}
    MediaControlRequest.model_validate(req)
    with pytest.raises(ValidationError):
        MediaControlRequest.model_validate(req | {"attempt": 0})
    with pytest.raises(ValidationError):
        MediaControlRequest.model_validate(req | {"extra": True})

    for decision in ("continue", "cancel_sibling_failed", "discard_stale"):
        MediaControlResponse.model_validate(req | {"decision": decision})
    with pytest.raises(ValidationError):
        MediaControlResponse.model_validate(req | {"decision": "unknown"})
    with pytest.raises(ValidationError):
        MediaControlResponse.model_validate(req | {"decision": "continue", "extra": 1})


def test_transient_budget_matches_the_broker_delivery_limit() -> None:
    from flowcortex_worker.provider import __main__ as provider_main

    limits = json.loads((CONTRACTS / "limits.json").read_text())

    assert limits["providerJobDeliveryLimit"] == provider_main.MAX_TRANSIENT_REDELIVERIES


def test_render_target_matches_the_shared_video_duration() -> None:
    from flowcortex_worker.handlers import render_video

    limits = json.loads((CONTRACTS / "limits.json").read_text())

    assert limits["adVideoDurationSeconds"] == render_video.TARGET_DURATION_SECONDS


def test_fixture_speech_fits_the_video_for_the_longest_script() -> None:
    from unittest.mock import MagicMock
    from uuid import uuid4

    from flowcortex_worker.provider.adapter import FixtureProviderAdapter, SpeechRequest

    limits = json.loads((CONTRACTS / "limits.json").read_text())
    speech = FixtureProviderAdapter().generate_speech(
        SpeechRequest("a" * 8000, uuid4()), MagicMock()
    )

    assert speech.duration_ms <= limits["adVideoDurationSeconds"] * 1000
