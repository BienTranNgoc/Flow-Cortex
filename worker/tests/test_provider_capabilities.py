from __future__ import annotations

import io
import json
import wave
from typing import Any
from unittest.mock import MagicMock
from uuid import UUID

import pytest
from conftest import captured_logs
from pydantic import ValidationError

from flowcortex_worker.provider.adapter import (
    FixtureProviderAdapter,
    SpeechArtifact,
    SpeechIdentity,
    SpeechRequest,
)
from flowcortex_worker.provider.capabilities import (
    ExecutionContext,
    _speech_idempotency_key,
    execute,
)
from flowcortex_worker.provider.contracts.provider_job import GenerateSpeechJob, ProviderJob
from flowcortex_worker.provider.contracts.provider_script_result import ProviderScriptData
from flowcortex_worker.provider.contracts.provider_speech_result import ProviderSpeechData
from flowcortex_worker.provider.contracts.provider_storyboard_result import ProviderStoryboardData

JOB_ID = "5f0c7c1e-8f7e-4a53-9a38-2f6d6f3f9c11"
RUN_ID = "0b7e1d2c-3a4b-4c5d-8e6f-7a8b9c0d1e2f"
REVISION_ID = "a71ea3ba-d72a-4c2c-985c-3a7fd98853c4"
BUCKET = "flowcortex-media"


def _storage() -> Any:
    return MagicMock()


def _empty_context() -> ExecutionContext:
    storage = MagicMock()
    storage.head_object.return_value = None
    storage.fetch_bytes.return_value = b""
    return ExecutionContext(
        storage=storage,
        bucket=BUCKET,
        output_prefix=f"runs/{RUN_ID}/steps/3/attempts/1/",
        abort=MagicMock(),
    )


def _wav(duration_ms: int) -> bytes:
    output = io.BytesIO()
    with wave.open(output, "wb") as audio:
        audio.setnchannels(1)
        audio.setsampwidth(2)
        audio.setframerate(16_000)
        audio.writeframes(b"\0\0" * (duration_ms * 16))
    return output.getvalue()


def job(capability: str, profile: str, payload: dict[str, Any]) -> dict[str, Any]:
    return {
        "schemaVersion": "1",
        "jobId": JOB_ID,
        "runId": RUN_ID,
        "correlationId": RUN_ID,
        "stepOrder": 1,
        "capability": capability,
        "params": {"profile": profile, "payload": payload},
        "outputPrefix": f"runs/{RUN_ID}/steps/1/attempts/1/",
        "attempt": 1,
        "maxRuntimeSeconds": 30,
        "issuedAt": "2026-10-10T00:00:00Z",
    }


def test_product_script_uses_only_confirmed_optional_claims() -> None:
    payload = {
        "productName": "Bình giữ nhiệt",
        "description": "Giữ đồ uống tiện lợi",
        "cta": "Đặt mua ngay",
    }
    outcome = execute(
        ProviderJob.model_validate(job("generate_script", "product_ad_v1", payload)),
        FixtureProviderAdapter(),
        _empty_context(),
    )

    ProviderScriptData.model_validate(outcome.data)
    assert "Bình giữ nhiệt" in outcome.data["script"]
    assert "Giá:" not in outcome.data["script"]
    assert "Ưu đãi:" not in outcome.data["script"]


def test_product_script_includes_confirmed_price_and_promotion() -> None:
    payload = {
        "productName": "Bình giữ nhiệt",
        "description": "Giữ đồ uống tiện lợi",
        "cta": "Đặt mua ngay",
        "price": "299.000đ",
        "promotion": "Giảm 10% hôm nay",
    }
    outcome = execute(
        ProviderJob.model_validate(job("generate_script", "product_ad_v1", payload)),
        FixtureProviderAdapter(),
        _empty_context(),
    )

    assert "Giá: 299.000đ" in outcome.data["script"]
    assert "Ưu đãi: Giảm 10% hôm nay" in outcome.data["script"]


def test_product_script_fetches_and_passes_reference_image() -> None:
    request = job(
        "generate_script",
        "product_ad_v1",
        {"productName": "Bình giữ nhiệt", "description": "Giữ đồ uống tiện lợi"},
    )
    request["inputs"] = [
        {"key": "image_1", "bucket": "flowcortex-media", "objectKey": "runs/r/inputs/image_1"}
    ]
    storage = MagicMock()
    image = b"\x89PNG\r\n\x1a\nproduct"
    storage.fetch_bytes.return_value = image
    adapter = MagicMock()
    adapter.generate_script.return_value = "Kịch bản có hình ảnh"

    execute(
        ProviderJob.model_validate(request),
        adapter,
        ExecutionContext(storage, BUCKET, f"runs/{RUN_ID}/steps/1/attempts/1/", MagicMock()),
    )

    adapter.generate_script.assert_called_once()
    assert adapter.generate_script.call_args.args[1] == image


def test_storyboard_creates_two_typed_scenes_from_approved_revision() -> None:
    outcome = execute(
        ProviderJob.model_validate(
            job(
                "generate_storyboard",
                "product_ad_storyboard_v1",
                {"script": "Approved script", "sourceRevisionId": REVISION_ID},
            )
        ),
        FixtureProviderAdapter(),
        _empty_context(),
    )

    ProviderStoryboardData.model_validate(outcome.data)
    assert outcome.data["sourceRevisionId"] == REVISION_ID
    assert outcome.data["scene1Prompt"] != outcome.data["scene2Prompt"]


def test_storyboard_fetches_and_passes_reference_image() -> None:
    request = job(
        "generate_storyboard",
        "product_ad_storyboard_v1",
        {"script": "Approved script", "sourceRevisionId": REVISION_ID},
    )
    request["inputs"] = [
        {"key": "image_1", "bucket": "flowcortex-media", "objectKey": "runs/r/inputs/image_1"}
    ]
    storage = MagicMock()
    image = b"\x89PNG\r\n\x1a\nproduct"
    storage.fetch_bytes.return_value = image
    adapter = MagicMock()
    adapter.generate_storyboard.return_value = MagicMock(
        scene_1_prompt="Scene 1", scene_2_prompt="Scene 2"
    )

    execute(
        ProviderJob.model_validate(request),
        adapter,
        ExecutionContext(storage, BUCKET, f"runs/{RUN_ID}/steps/3/attempts/1/", MagicMock()),
    )

    adapter.generate_storyboard.assert_called_once()
    assert adapter.generate_storyboard.call_args.kwargs.get("reference_image") == image


def test_speech_is_typed_wav_that_fits_the_ten_second_video() -> None:
    outcome = execute(
        ProviderJob.model_validate(
            job(
                "generate_speech",
                "vi_voice_v1",
                {"script": "Mua ngay hôm nay", "sourceRevisionId": REVISION_ID},
            )
        ),
        FixtureProviderAdapter(),
        _empty_context(),
    )

    ProviderSpeechData.model_validate(outcome.data)
    assert 4_000 <= outcome.data["durationMs"] <= 10_000
    assert [file.name for file in outcome.files] == ["speech.wav", "manifest.json", "words.json"]
    assert outcome.data["sourceRevisionId"] == REVISION_ID
    assert outcome.data["provider"] == "fixture"
    assert len(outcome.data["idempotencyKey"]) == 64
    with wave.open(io.BytesIO(outcome.files[0].body), "rb") as wav:
        assert wav.getnchannels() == 1
        assert wav.getframerate() == 16_000


def test_speech_generation_receives_the_job_kill_switch() -> None:
    adapter = MagicMock(wraps=FixtureProviderAdapter())
    context = _empty_context()

    execute(
        ProviderJob.model_validate(
            job(
                "generate_speech",
                "vi_voice_v1",
                {"script": "Mua ngay hôm nay", "sourceRevisionId": REVISION_ID},
            )
        ),
        adapter,
        context,
    )

    [(_, abort)] = [call.args for call in adapter.generate_speech.call_args_list]
    assert abort is context.abort


def _speech_job(script: str = "Mua ngay hôm nay") -> ProviderJob:
    return ProviderJob.model_validate(
        job("generate_speech", "vi_voice_v1", {"script": script, "sourceRevisionId": REVISION_ID})
    )


def test_speech_writes_word_timings_beside_the_audio() -> None:
    with captured_logs() as lines:
        outcome = execute(_speech_job(), FixtureProviderAdapter(), _empty_context())

    [words] = [file for file in outcome.files if file.name == "words.json"]
    assert words.mime == "application/json"
    assert json.loads(words.body) == [
        {"text": "Mua", "startMs": 0, "endMs": 1000},
        {"text": "ngay", "startMs": 1000, "endMs": 2000},
        {"text": "hôm", "startMs": 2000, "endMs": 3000},
        {"text": "nay", "startMs": 3000, "endMs": 4000},
    ]
    assert "hôm" in words.body.decode("utf-8")
    [logged] = [line for line in lines if "wordCount" in line]
    assert logged["wordCount"] == 4
    assert "hôm" not in json.dumps(lines, ensure_ascii=False)


def test_speech_writes_empty_word_timings_when_the_provider_reports_none() -> None:
    adapter = MagicMock()
    adapter.speech_identity.return_value = SpeechIdentity("edge", "voice", "+0%", 24_000)
    adapter.generate_speech.return_value = SpeechArtifact(b"wav", 9_000, "edge", "voice", "+0%")

    outcome = execute(_speech_job(), adapter, _empty_context())

    assert [file.name for file in outcome.files] == ["speech.wav", "manifest.json", "words.json"]
    assert json.loads(outcome.files[2].body) == []


def _stored_speech(identity: SpeechIdentity, duration_ms: int) -> tuple[bytes, bytes]:
    manifest = {
        "profile": "vi_voice_v1",
        "durationMs": duration_ms,
        "provider": identity.provider,
        "voice": identity.voice,
        "speed": identity.speed,
        "sourceRevisionId": REVISION_ID,
        "idempotencyKey": _speech_idempotency_key(
            SpeechRequest("Mua ngay hôm nay", UUID(REVISION_ID)), identity
        ),
        "format": "wav",
    }
    return (
        json.dumps(manifest, ensure_ascii=False, sort_keys=True).encode("utf-8"),
        _wav(duration_ms),
    )


def _storage_holding(objects: dict[str, bytes]) -> Any:
    storage = MagicMock()
    storage.head_object.side_effect = lambda bucket, key: (
        {} if key.rsplit("/", 1)[-1] in objects else None
    )
    storage.fetch_bytes.side_effect = lambda bucket, key, abort: objects[key.rsplit("/", 1)[-1]]
    return storage


def test_speech_regenerates_a_stored_artifact_without_word_timings() -> None:
    identity = SpeechIdentity("fixture", "silence", "+0%", 16_000)
    manifest, wav = _stored_speech(identity, 17_500)
    storage = _storage_holding({"speech.wav": wav, "manifest.json": manifest})
    adapter = MagicMock(wraps=FixtureProviderAdapter())
    adapter.speech_identity.return_value = identity

    outcome = execute(
        _speech_job(),
        adapter,
        ExecutionContext(
            storage=storage,
            bucket=BUCKET,
            output_prefix=f"runs/{RUN_ID}/steps/3/attempts/1/",
            abort=MagicMock(),
        ),
    )

    adapter.generate_speech.assert_called_once()
    assert not any(file.stored for file in outcome.files)
    assert [file.name for file in outcome.files] == ["speech.wav", "manifest.json", "words.json"]


def test_speech_reuses_existing_artifact_when_manifest_matches() -> None:
    request = _speech_job()
    assert isinstance(request.root, GenerateSpeechJob)
    identity = SpeechIdentity("fixture", "silence", "+0%", 16_000)
    raw_manifest, stored_wav = _stored_speech(identity, 17_500)
    stored_manifest = json.loads(raw_manifest)
    stored_words = json.dumps(
        [{"text": "Mua", "startMs": 0, "endMs": 400}], ensure_ascii=False
    ).encode("utf-8")
    storage = _storage_holding(
        {"speech.wav": stored_wav, "manifest.json": raw_manifest, "words.json": stored_words}
    )

    adapter = MagicMock()
    adapter.speech_identity.return_value = identity

    outcome = execute(
        request,
        adapter,
        ExecutionContext(
            storage=storage,
            bucket=BUCKET,
            output_prefix=f"runs/{RUN_ID}/steps/3/attempts/1/",
            abort=MagicMock(),
        ),
    )

    ProviderSpeechData.model_validate(outcome.data)
    assert outcome.data == stored_manifest
    assert outcome.files[0].body == stored_wav
    assert all(file.stored for file in outcome.files)
    assert outcome.files[1].body.decode() == json.dumps(
        stored_manifest, ensure_ascii=False, sort_keys=True
    )
    assert [file.name for file in outcome.files] == ["speech.wav", "manifest.json", "words.json"]
    assert outcome.files[2].body == stored_words
    adapter.generate_speech.assert_not_called()


def test_speech_regenerates_when_manifest_revision_mismatches() -> None:
    storage = MagicMock()
    storage.head_object.side_effect = [{}, {}]
    storage.fetch_bytes.side_effect = [
        json.dumps(
            {
                "profile": "vi_voice_v1",
                "durationMs": 17_500,
                "provider": "edge",
                "voice": "vi-VN-HoaiMyNeural",
                "speed": "+0%",
                "sourceRevisionId": "11111111-1111-1111-1111-111111111111",
                "idempotencyKey": "b" * 64,
                "format": "wav",
            }
        ).encode("utf-8"),
        b"stale",
    ]

    adapter = FixtureProviderAdapter()
    outcome = execute(
        ProviderJob.model_validate(
            job(
                "generate_speech",
                "vi_voice_v1",
                {"script": "Mua ngay hôm nay", "sourceRevisionId": REVISION_ID},
            )
        ),
        adapter,
        ExecutionContext(
            storage=storage,
            bucket=BUCKET,
            output_prefix=f"runs/{RUN_ID}/steps/3/attempts/1/",
            abort=MagicMock(),
        ),
    )

    ProviderSpeechData.model_validate(outcome.data)
    assert outcome.data["sourceRevisionId"] == REVISION_ID
    assert storage.fetch_bytes.call_count == 1


def test_speech_regenerates_when_manifest_missing() -> None:
    storage = MagicMock()
    storage.head_object.side_effect = [None]

    outcome = execute(
        ProviderJob.model_validate(
            job(
                "generate_speech",
                "vi_voice_v1",
                {"script": "Mua ngay hôm nay", "sourceRevisionId": REVISION_ID},
            )
        ),
        FixtureProviderAdapter(),
        ExecutionContext(
            storage=storage,
            bucket=BUCKET,
            output_prefix=f"runs/{RUN_ID}/steps/3/attempts/1/",
            abort=MagicMock(),
        ),
    )

    ProviderSpeechData.model_validate(outcome.data)
    assert outcome.data["sourceRevisionId"] == REVISION_ID
    storage.fetch_bytes.assert_not_called()


def test_speech_regenerates_when_idempotency_key_mismatches() -> None:
    storage = MagicMock()
    storage.head_object.side_effect = [{}, {}]
    storage.fetch_bytes.return_value = json.dumps({
        "profile": "vi_voice_v1",
        "durationMs": 17_500,
        "provider": "edge",
        "voice": "vi-VN-OldVoice",
        "speed": "+0%",
        "sourceRevisionId": REVISION_ID,
        "idempotencyKey": "b" * 64,
        "format": "wav",
    }).encode()

    outcome = execute(
        ProviderJob.model_validate(
            job(
                "generate_speech",
                "vi_voice_v1",
                {"script": "Mua ngay hôm nay", "sourceRevisionId": REVISION_ID},
            )
        ),
        FixtureProviderAdapter(),
        ExecutionContext(
            storage=storage,
            bucket=BUCKET,
            output_prefix=f"runs/{RUN_ID}/steps/3/attempts/1/",
            abort=MagicMock(),
        ),
    )

    assert outcome.data["provider"] == "fixture"
    assert storage.fetch_bytes.call_count == 1


def test_speech_regenerates_when_stored_manifest_is_invalid() -> None:
    storage = MagicMock()
    storage.head_object.side_effect = [{}, {}]
    storage.fetch_bytes.return_value = b"not-json"

    outcome = execute(
        ProviderJob.model_validate(
            job(
                "generate_speech",
                "vi_voice_v1",
                {"script": "Mua ngay hôm nay", "sourceRevisionId": REVISION_ID},
            )
        ),
        FixtureProviderAdapter(),
        ExecutionContext(
            storage=storage,
            bucket=BUCKET,
            output_prefix=f"runs/{RUN_ID}/steps/3/attempts/1/",
            abort=MagicMock(),
        ),
    )

    assert outcome.data["provider"] == "fixture"


@pytest.mark.parametrize(
    "message",
    [
        job(
            "generate_script",
            "product_ad_v2",
            {"productName": "A", "description": "B", "cta": "C"},
        ),
        job(
            "generate_speech",
            "vi_voice_v1",
            {"script": "", "sourceRevisionId": REVISION_ID},
        ),
        job(
            "generate_script",
            "product_ad_v1",
            {"productName": "A", "description": "B", "cta": "C", "claim": "X"},
        ),
    ],
)
def test_contract_rejects_invalid_provider_payload(message: dict[str, Any]) -> None:
    with pytest.raises(ValidationError):
        ProviderJob.model_validate(message)
