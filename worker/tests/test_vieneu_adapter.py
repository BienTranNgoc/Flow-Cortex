from __future__ import annotations

import io
import json
import threading
import time
import wave
from collections.abc import Iterator
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any
from unittest.mock import MagicMock
from uuid import UUID

import pytest

from flowcortex_worker.errors import PermanentError, TransientError
from flowcortex_worker.provider import vieneu_adapter
from flowcortex_worker.provider.__main__ import _build_speech_adapter
from flowcortex_worker.provider.adapter import (
    CapabilityProviderAdapter,
    FixtureProviderAdapter,
    SpeechArtifact,
    SpeechRequest,
)
from flowcortex_worker.provider.capabilities import ExecutionContext, ProviderOutcome, execute
from flowcortex_worker.provider.contracts.provider_job import ProviderJob
from flowcortex_worker.provider.contracts.provider_speech_result import ProviderSpeechData
from flowcortex_worker.provider.speech_wav import validate_wav
from flowcortex_worker.runtime import ProcessRunner

REVISION_ID = UUID("a71ea3ba-d72a-4c2c-985c-3a7fd98853c4")
PRESETS = {
    "voices": ["Trúc Ly", "Hải Đăng", "Thái Sơn", "Thiện Minh", "Mai Anh", "Minh Quân"],
    "default": "Hải Đăng",
}


def _wav(duration_ms: int, rate: int = 24_000) -> bytes:
    out = io.BytesIO()
    with wave.open(out, "wb") as audio:
        audio.setnchannels(1)
        audio.setsampwidth(2)
        audio.setframerate(rate)
        audio.writeframes(b"\x01\x00" * (duration_ms * rate // 1000))
    return out.getvalue()


class Stub:
    """Local TTS service: answers each POST from `replies` in order and records the bodies."""

    def __init__(self) -> None:
        self.requests: list[dict[str, Any]] = []
        self.replies: list[tuple[int, bytes] | float] = []
        self.voice_lookups = 0
        self.voices_reply: tuple[int, bytes] = (200, json.dumps(PRESETS).encode())
        stub = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args: Any) -> None:
                pass

            def do_GET(self) -> None:
                assert self.path == "/v1/voices"
                stub.voice_lookups += 1
                status, body = stub.voices_reply
                self.send_response(status)
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def do_POST(self) -> None:
                length = int(self.headers["Content-Length"])
                stub.requests.append({"path": self.path, **json.loads(self.rfile.read(length))})
                reply = stub.replies.pop(0)
                if isinstance(reply, float):
                    time.sleep(reply)
                    return
                status, body = reply
                self.send_response(status)
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

        self.httpd = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.httpd.daemon_threads = True
        threading.Thread(target=self.httpd.serve_forever, daemon=True).start()

    @property
    def url(self) -> str:
        return f"http://127.0.0.1:{self.httpd.server_address[1]}"


@pytest.fixture()
def stub() -> Iterator[Stub]:
    service = Stub()
    yield service
    service.httpd.shutdown()
    service.httpd.server_close()


def _adapter(stub: Stub, **overrides: Any) -> vieneu_adapter.VieneuSpeechAdapter:
    return vieneu_adapter.VieneuSpeechAdapter(
        vieneu_adapter.VieneuConfig(base_url=stub.url, **overrides)
    )


def _speak(adapter: vieneu_adapter.VieneuSpeechAdapter, **fields: Any) -> SpeechArtifact:
    script = fields.pop("script", "Giảm 30% hôm nay")
    return adapter.generate_speech(SpeechRequest(script, REVISION_ID, **fields), ProcessRunner())


def _execute(
    adapter: vieneu_adapter.VieneuSpeechAdapter,
    payload: dict[str, Any],
    stored: dict[str, bytes] | None = None,
) -> ProviderOutcome:
    """Runs a generate_speech job as the worker does; `stored` holds earlier output files."""
    prefix = f"runs/{REVISION_ID}/steps/3/attempts/1/"
    objects = {f"{prefix}{name}": body for name, body in (stored or {}).items()}
    storage = MagicMock()
    storage.head_object.side_effect = lambda _bucket, key: {} if key in objects else None
    storage.fetch_bytes.side_effect = lambda _bucket, key, _abort: objects[key]
    job = ProviderJob.model_validate(
        {
            "schemaVersion": "1",
            "jobId": str(REVISION_ID),
            "runId": str(REVISION_ID),
            "correlationId": str(REVISION_ID),
            "stepOrder": 3,
            "capability": "generate_speech",
            "params": {
                "profile": "vi_voice_v1",
                "payload": {
                    "script": "Giảm 30% hôm nay",
                    "sourceRevisionId": str(REVISION_ID),
                    **payload,
                },
            },
            "outputPrefix": prefix,
            "attempt": 1,
            "maxRuntimeSeconds": 60,
            "issuedAt": "2026-10-10T00:00:00Z",
        }
    )
    fixture = FixtureProviderAdapter()
    return execute(
        job,
        CapabilityProviderAdapter(fixture, adapter, fixture),
        ExecutionContext(
            storage=storage, bucket="media", output_prefix=prefix, abort=ProcessRunner()
        ),
    )


@pytest.mark.parametrize(
    ("payload", "expected"),
    [
        ({}, "Trúc Ly"),
        ({"voiceGender": "male"}, "Hải Đăng"),
        ({"voice": "Mai Anh", "voiceGender": "male"}, "Mai Anh"),
    ],
)
def test_speech_job_result_matches_the_contract_and_is_reused(
    stub: Stub, payload: dict[str, Any], expected: str
) -> None:
    stub.replies = [(200, _wav(2_000))]
    outcome = _execute(_adapter(stub), payload)
    data = ProviderSpeechData.model_validate(outcome.data)
    assert (data.provider, data.voice, data.speed) == ("vieneu", expected, "+0%")
    assert [r["voice"] for r in stub.requests] == [expected]

    # A redelivered job on a fresh worker process takes the stored files and does not synthesize.
    stored = {file.name: file.body for file in outcome.files}
    reused = _execute(_adapter(stub), payload, stored)
    assert reused.data == outcome.data
    assert all(file.stored for file in reused.files)
    assert len(stub.requests) == 1


def test_speech_job_voice_list_failure_is_transient(stub: Stub) -> None:
    stub.voices_reply = (503, b"{}")
    with pytest.raises(TransientError, match="voice list"):
        _execute(_adapter(stub), {"voiceGender": "male"})
    assert stub.requests == []


def test_single_script_returns_valid_wav_and_vieneu_identity(stub: Stub) -> None:
    stub.replies = [(200, _wav(4_000))]
    artifact = _speak(_adapter(stub))
    assert validate_wav(artifact.body) == artifact.duration_ms
    assert artifact.provider == "vieneu"
    assert artifact.voice == "Trúc Ly"
    request = stub.requests[0]
    assert request["path"] == "/v1/audio/speech"
    assert request["input"] == "Giảm 30% hôm nay"
    assert request["voice"] == "Trúc Ly"
    assert request["response_format"] == "wav"
    assert request["model"]
    identity = _adapter(stub).speech_identity()
    assert (identity.provider, identity.voice, identity.sample_rate) == (
        "vieneu",
        "Trúc Ly",
        24_000,
    )


@pytest.mark.parametrize(
    ("voice", "gender", "expected"),
    [
        (None, None, "Trúc Ly"),
        (None, "female", "Trúc Ly"),
        (None, "male", "Hải Đăng"),
        ("Thiện Minh", "male", "Thiện Minh"),
        ("  Mai Anh ", None, "Mai Anh"),
        ("vi-VN-NamMinhNeural", "male", "Hải Đăng"),
        ("vi-VN-HoaiMyNeural", "female", "Trúc Ly"),
        ("vi-VN-HoaiMyNeural", None, "Trúc Ly"),
        ("Kore", "female", "Trúc Ly"),
        ("Charon", "male", "Hải Đăng"),
        ("Kore", None, "Trúc Ly"),
        ("Thái Sơn", "male", "Thái Sơn"),
        ("Minh Quân", "male", "Minh Quân"),
    ],
)
def test_voice_resolution(stub: Stub, voice: str | None, gender: str | None, expected: str) -> None:
    stub.replies = [(200, _wav(2_000))]
    artifact = _speak(_adapter(stub), voice=voice, voice_gender=gender)
    assert stub.requests[0]["voice"] == expected
    assert artifact.voice == expected


def test_unknown_name_on_male_job_uses_configured_male_voice_and_records_it(stub: Stub) -> None:
    stub.replies = [(200, _wav(2_000))]
    artifact = _speak(_adapter(stub, male_voice="Thiện Minh"), voice="Charon", voice_gender="male")
    assert stub.requests[0]["voice"] == "Thiện Minh"
    assert artifact.voice == "Thiện Minh"


def test_voice_list_is_fetched_once_per_adapter(stub: Stub) -> None:
    stub.replies = [(200, _wav(2_000)), (200, _wav(2_000))]
    adapter = _adapter(stub)
    _speak(adapter, voice="Mai Anh")
    _speak(adapter, voice="Kore")
    assert stub.voice_lookups == 1


@pytest.mark.parametrize("reply", [(503, b"{}"), (404, b"{}"), (200, b"not json"), (200, b"{}")])
def test_voice_list_failure_is_transient_and_retried_next_time(
    stub: Stub, reply: tuple[int, bytes]
) -> None:
    adapter = _adapter(stub)
    stub.voices_reply = reply
    with pytest.raises(TransientError):
        _speak(adapter, voice="Mai Anh")
    assert stub.requests == []
    stub.voices_reply = (200, json.dumps(PRESETS).encode())
    stub.replies = [(200, _wav(2_000))]
    assert _speak(adapter, voice="Mai Anh").voice == "Mai Anh"
    assert stub.voice_lookups == 2


def test_voice_list_connection_refused_is_transient() -> None:
    adapter = vieneu_adapter.VieneuSpeechAdapter(
        vieneu_adapter.VieneuConfig(base_url="http://127.0.0.1:9")
    )
    with pytest.raises(TransientError):
        _speak(adapter)


def test_length_rules_are_shared_from_speech_wav_not_repeated() -> None:
    import inspect
    import re

    from flowcortex_worker.provider import edge_adapter, speech_wav

    assert (speech_wav.MAX_SPEECH_MS, speech_wav.SOFT_FIT_CEILING_MS, speech_wav.TARGET_FIT_MS) == (
        10_000,
        11_500,
        9_850,
    )
    assert (
        speech_wav.MC_SEGMENT_MS,
        speech_wav.MC_SOFT_FIT_CEILING_MS,
        speech_wav.MC_TARGET_FIT_MS,
    ) == (5_000, 5_750, 4_850)
    assert callable(speech_wav.to_wav)
    source = inspect.getsource(vieneu_adapter)
    assert not re.search(r"\b(5_?000|5_?750|4_?850|10_?000|11_?500|9_?850)\b", source)
    assert "edge_adapter" not in source
    assert edge_adapter._MAX_SPEECH_MS == speech_wav.MAX_SPEECH_MS


def test_voice_defaults_come_from_config(stub: Stub) -> None:
    stub.replies = [(200, _wav(2_000))]
    _speak(_adapter(stub, male_voice="Quốc Tuấn"), voice_gender="male")
    assert stub.requests[0]["voice"] == "Quốc Tuấn"


def test_slightly_long_script_is_sped_up_to_fit(stub: Stub) -> None:
    stub.replies = [(200, _wav(10_800))]
    artifact = _speak(_adapter(stub))
    assert 9_000 <= artifact.duration_ms <= 10_000
    assert validate_wav(artifact.body) == artifact.duration_ms
    assert len(stub.requests) == 1


def test_short_script_is_not_touched(stub: Stub) -> None:
    stub.replies = [(200, _wav(9_900))]
    assert _speak(_adapter(stub)).duration_ms == 9_900


def test_mc_mode_joins_two_segments(stub: Stub) -> None:
    stub.replies = [(200, _wav(4_000)), (200, _wav(3_000))]
    artifact = _speak(
        _adapter(stub),
        script="hook\n\nclose",
        mc_hook_script="Chào cả nhà",
        product_close_script="Đặt mua ngay",
    )
    assert [r["input"] for r in stub.requests] == ["Chào cả nhà", "Đặt mua ngay"]
    # 4 s hook padded to 4.3 s + 3 s close
    assert 7_000 <= artifact.duration_ms <= 7_500
    assert validate_wav(artifact.body) == artifact.duration_ms


def test_mc_segment_slightly_over_five_seconds_is_sped_up(stub: Stub) -> None:
    stub.replies = [(200, _wav(5_400)), (200, _wav(2_000))]
    artifact = _speak(
        _adapter(stub), script="x\n\ny", mc_hook_script="hook", product_close_script="close"
    )
    assert artifact.duration_ms <= 5_000 + 300 + 2_000 + 50


def test_mc_segment_far_over_limit_is_permanent(stub: Stub) -> None:
    stub.replies = [(200, _wav(6_500)), (200, _wav(2_000))]
    with pytest.raises(PermanentError) as err:
        _speak(_adapter(stub), script="x\n\ny", mc_hook_script="hook", product_close_script="close")
    assert err.value.code == "speech_too_long"


def test_blank_script_is_permanent(stub: Stub) -> None:
    with pytest.raises(PermanentError):
        _speak(_adapter(stub), script="   ")
    assert stub.requests == []


@pytest.mark.parametrize("status", [500, 502, 503])
def test_5xx_is_transient(stub: Stub, status: int) -> None:
    stub.replies = [(status, b"{}")]
    with pytest.raises(TransientError):
        _speak(_adapter(stub))


@pytest.mark.parametrize("status", [400, 404, 422])
def test_4xx_is_permanent_request_failed(stub: Stub, status: int) -> None:
    stub.replies = [(status, b"{}")]
    with pytest.raises(PermanentError) as err:
        _speak(_adapter(stub))
    assert err.value.code == "provider_request_failed"


def test_non_wav_answer_is_permanent_response_invalid(stub: Stub) -> None:
    stub.replies = [(200, b"this is not a wav")]
    with pytest.raises(PermanentError) as err:
        _speak(_adapter(stub))
    assert err.value.code == "provider_response_invalid"


def test_wrong_format_wav_is_permanent_response_invalid(stub: Stub) -> None:
    stub.replies = [(200, _wav(1_000, rate=16_000))]
    with pytest.raises(PermanentError) as err:
        _speak(_adapter(stub))
    assert err.value.code == "provider_response_invalid"


def test_connection_refused_is_transient() -> None:
    adapter = vieneu_adapter.VieneuSpeechAdapter(
        vieneu_adapter.VieneuConfig(base_url="http://127.0.0.1:9")
    )
    with pytest.raises(TransientError):
        _speak(adapter)


def test_timeout_is_transient(stub: Stub) -> None:
    stub.replies = [1.5]
    with pytest.raises(TransientError):
        _speak(_adapter(stub, timeout_seconds=0.3))


def test_config_from_env_requires_base_url(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("VIENEU_TTS_BASE_URL", raising=False)
    with pytest.raises(RuntimeError, match="VIENEU_TTS_BASE_URL"):
        vieneu_adapter.config_from_env()


def test_config_from_env_reads_voices_and_timeout(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("VIENEU_TTS_BASE_URL", "http://tts:8000/")
    monkeypatch.setenv("VIENEU_TTS_FEMALE_VOICE", "Mai Anh")
    monkeypatch.setenv("VIENEU_TTS_MALE_VOICE", "Quốc Tuấn")
    monkeypatch.setenv("VIENEU_TTS_TIMEOUT_SECONDS", "120")
    config = vieneu_adapter.config_from_env()
    assert config.base_url == "http://tts:8000"
    assert (config.female_voice, config.male_voice, config.timeout_seconds) == (
        "Mai Anh",
        "Quốc Tuấn",
        120.0,
    )


def test_config_from_env_defaults(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("VIENEU_TTS_BASE_URL", "http://tts:8000")
    for name in ("FEMALE_VOICE", "MALE_VOICE", "TIMEOUT_SECONDS"):
        monkeypatch.delenv(f"VIENEU_TTS_{name}", raising=False)
    config = vieneu_adapter.config_from_env()
    assert (config.female_voice, config.male_voice, config.timeout_seconds) == (
        "Trúc Ly",
        "Hải Đăng",
        60.0,
    )


def test_config_from_env_treats_blank_optional_values_as_unset(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    # docker-compose passes unset optional variables as empty strings.
    monkeypatch.setenv("VIENEU_TTS_BASE_URL", "http://tts:8000")
    for name in ("FEMALE_VOICE", "MALE_VOICE", "TIMEOUT_SECONDS"):
        monkeypatch.setenv(f"VIENEU_TTS_{name}", "")
    config = vieneu_adapter.config_from_env()
    assert (config.female_voice, config.male_voice, config.timeout_seconds) == (
        "Trúc Ly",
        "Hải Đăng",
        60.0,
    )


def test_build_speech_adapter_selects_vieneu(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("VIENEU_TTS_BASE_URL", "http://tts:8000")
    adapter = _build_speech_adapter("vieneu", "", "", "")
    assert isinstance(adapter, vieneu_adapter.VieneuSpeechAdapter)


def test_build_speech_adapter_vieneu_without_base_url_fails_at_startup(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.delenv("VIENEU_TTS_BASE_URL", raising=False)
    with pytest.raises(RuntimeError, match="VIENEU_TTS_BASE_URL"):
        _build_speech_adapter("vieneu", "", "", "")


def test_build_speech_adapter_other_providers_unchanged(monkeypatch: pytest.MonkeyPatch) -> None:
    from flowcortex_worker.provider.edge_adapter import EdgeSpeechAdapter

    assert isinstance(_build_speech_adapter("edge", "", "", ""), EdgeSpeechAdapter)
    with pytest.raises(RuntimeError, match="vieneu"):
        _build_speech_adapter("nope", "", "", "")
