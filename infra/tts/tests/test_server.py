"""TTS service tests: a fake engine stands in for VieNeu, so no model and no network are needed."""

from __future__ import annotations

import io
import json
import sys
import threading
import urllib.error
import urllib.request
import wave
from pathlib import Path

import numpy as np
import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import server


class FakeEngine:
    """48 kHz engine like VieNeu: 0.5 s of a sine per call, records what it was asked."""

    rate = 48_000

    def __init__(self, fail: bool = False, silent: bool = False) -> None:
        self.calls: list[tuple[str, str]] = []
        self.fail = fail
        self.silent = silent

    def resolve_voice(self, name: str | None) -> str | None:
        known = {"Trúc Ly": "Trúc Ly", "Hải Đăng": "Hải Đăng", "Minh Quân": "Hải Đăng"}
        return known.get(name or "")

    def voices(self) -> list[str]:
        return ["Trúc Ly", "Hải Đăng", "Minh Quân"]

    def infer(self, text: str, voice: str) -> tuple[np.ndarray, int]:
        self.calls.append((text, voice))
        if self.fail:
            raise RuntimeError("engine exploded")
        if self.silent:
            return np.zeros(0, dtype=np.float32), self.rate
        t = np.arange(self.rate // 2) / self.rate
        return (0.3 * np.sin(2 * np.pi * 220 * t)).astype(np.float32), self.rate


@pytest.fixture()
def service():
    engine = FakeEngine()
    httpd = server.create_server(("127.0.0.1", 0), engine=engine, default_voice="Hải Đăng")
    thread = threading.Thread(target=httpd.serve_forever, daemon=True)
    thread.start()
    base = f"http://127.0.0.1:{httpd.server_address[1]}"
    yield base, engine, httpd
    httpd.shutdown()
    httpd.server_close()


def post(base: str, body: dict | bytes) -> tuple[int, bytes, str]:
    data = body if isinstance(body, bytes) else json.dumps(body).encode()
    request = urllib.request.Request(
        base + "/v1/audio/speech", data=data, headers={"Content-Type": "application/json"}
    )
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            return response.status, response.read(), response.headers.get("Content-Type", "")
    except urllib.error.HTTPError as err:
        return err.code, err.read(), err.headers.get("Content-Type", "")


def wav_info(body: bytes) -> tuple[int, int, int, int]:
    with wave.open(io.BytesIO(body), "rb") as w:
        return w.getnchannels(), w.getsampwidth(), w.getframerate(), w.getnframes()


def test_speech_returns_24k_mono_16bit_wav(service) -> None:
    base, engine, _ = service
    status, body, ctype = post(
        base,
        {"model": "vieneu-v3-turbo", "input": "Giảm 30% hôm nay", "voice": "Trúc Ly",
         "response_format": "wav"},
    )
    assert status == 200
    assert ctype == "audio/wav"
    channels, width, rate, frames = wav_info(body)
    assert (channels, width, rate) == (1, 2, 24_000)
    assert abs(frames - 12_000) <= 2  # 0.5 s resampled from 48 kHz
    assert engine.calls == [("Giảm 30% hôm nay", "Trúc Ly")]


def test_alias_resolves_to_preset(service) -> None:
    base, engine, _ = service
    status, _, _ = post(base, {"input": "xin chào", "voice": "Minh Quân"})
    assert status == 200
    assert engine.calls == [("xin chào", "Hải Đăng")]


@pytest.mark.parametrize("voice", ["Kore", "vi-VN-NamMinhNeural", "", None])
def test_unknown_or_missing_voice_uses_default(service, voice, caplog) -> None:
    base, engine, _ = service
    body: dict = {"input": "xin chào"}
    if voice is not None:
        body["voice"] = voice
    with caplog.at_level("INFO", logger="tts"):
        status, audio, _ = post(base, body)
    assert status == 200
    assert wav_info(audio)[3] > 0
    assert engine.calls == [("xin chào", "Hải Đăng")]
    if voice:
        assert voice in caplog.text


@pytest.mark.parametrize("text", ["", "   ", "\n\t"])
def test_blank_input_is_400(service, text) -> None:
    base, engine, _ = service
    status, body, _ = post(base, {"input": text})
    assert status == 400
    assert not body.startswith(b"RIFF")
    assert engine.calls == []


def test_missing_or_non_string_input_is_400(service) -> None:
    base, _, _ = service
    assert post(base, {"voice": "Trúc Ly"})[0] == 400
    assert post(base, {"input": 5})[0] == 400
    assert post(base, b"not json")[0] == 400


def test_too_long_input_is_400(service) -> None:
    base, engine, httpd = service
    limit = httpd.max_input_chars
    assert post(base, {"input": "a" * (limit + 1)})[0] == 400
    assert engine.calls == []
    assert post(base, {"input": "a" * limit})[0] == 200


def test_unsupported_response_format_is_400(service) -> None:
    base, _, _ = service
    assert post(base, {"input": "xin chào", "response_format": "mp3"})[0] == 400


@pytest.mark.parametrize("engine", [FakeEngine(fail=True), FakeEngine(silent=True)])
def test_engine_failure_or_empty_audio_is_500(engine) -> None:
    httpd = server.create_server(("127.0.0.1", 0), engine=engine, default_voice="Hải Đăng")
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    try:
        status, body, _ = post(f"http://127.0.0.1:{httpd.server_address[1]}", {"input": "xin chào"})
    finally:
        httpd.shutdown()
        httpd.server_close()
    assert status == 500
    assert not body.startswith(b"RIFF")


def test_health_is_200_when_loaded_and_503_before(service) -> None:
    base, _, httpd = service
    with urllib.request.urlopen(base + "/health", timeout=10) as response:
        assert response.status == 200
    httpd.engine = None
    with pytest.raises(urllib.error.HTTPError) as err:
        urllib.request.urlopen(base + "/health", timeout=10)
    assert err.value.code == 503
    assert post(base, {"input": "xin chào"})[0] == 503


def test_voices_lists_presets_aliases_and_default(service) -> None:
    base, _, httpd = service
    with urllib.request.urlopen(base + "/v1/voices", timeout=10) as response:
        assert response.status == 200
        assert response.headers.get("Content-Type", "").startswith("application/json")
        listed = json.loads(response.read())
    assert listed == {"voices": ["Trúc Ly", "Hải Đăng", "Minh Quân"], "default": "Hải Đăng"}
    httpd.engine = None
    with pytest.raises(urllib.error.HTTPError) as err:
        urllib.request.urlopen(base + "/v1/voices", timeout=10)
    assert err.value.code == 503


@pytest.mark.parametrize("length", [None, "-1", "abc"])
def test_missing_or_negative_content_length_is_400(service, length) -> None:
    import http.client

    base, _, _ = service
    conn = http.client.HTTPConnection(base.removeprefix("http://"), timeout=10)
    conn.putrequest("POST", "/v1/audio/speech")
    if length is not None:
        conn.putheader("Content-Length", length)
    conn.endheaders()
    response = conn.getresponse()
    assert response.status == 400
    conn.close()


def test_unknown_route_is_404(service) -> None:
    base, _, _ = service
    with pytest.raises(urllib.error.HTTPError) as err:
        urllib.request.urlopen(base + "/nope", timeout=10)
    assert err.value.code == 404
