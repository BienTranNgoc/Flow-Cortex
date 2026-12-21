"""Self-hosted Vietnamese TTS service: OpenAI-style POST /v1/audio/speech on VieNeu-TTS v3 Turbo.

Answers 24 kHz mono 16-bit PCM WAV so neither caller converts formats; GET /v1/voices lists the
voice names a caller may send. Requests are serialized by one engine lock: a single ONNX session
per container keeps memory bounded on a small host.
"""

from __future__ import annotations

import io
import json
import logging
import os
import threading
import wave
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Protocol

import numpy as np

log = logging.getLogger("tts")

OUTPUT_RATE = 24_000
DEFAULT_VOICE = "Hải Đăng"
DEFAULT_MAX_INPUT_CHARS = 5000
_MAX_BODY_BYTES = 1 << 20


class Engine(Protocol):
    def resolve_voice(self, name: str | None) -> str | None:
        """Canonical preset name for a preset or alias, None when unknown."""

    def voices(self) -> list[str]:
        """Every name `resolve_voice` accepts: the presets, then their aliases."""

    def infer(self, text: str, voice: str) -> tuple[np.ndarray, int]:
        """Float samples in [-1, 1] and their sample rate."""


class VieneuEngine:
    def __init__(self) -> None:
        from vieneu import (
            Vieneu,  # imported here: the model load is slow and tests use a fake
        )

        self._tts = Vieneu()

    def resolve_voice(self, name: str | None) -> str | None:
        return self._tts.resolve_voice_name(name) if name else None

    def voices(self) -> list[str]:
        # shortcut: reads VieNeu's private alias map (no public list exists in 3.8.7); the pinned
        # version and the container smoke test catch a rename, re-check on a vieneu upgrade.
        presets = [voice_id for _, voice_id in self._tts.list_preset_voices()]
        return presets + sorted(set(self._tts._voice_aliases) - set(presets))

    def infer(self, text: str, voice: str) -> tuple[np.ndarray, int]:
        audio = self._tts.infer(text, voice=voice)
        return np.asarray(audio, dtype=np.float32), int(self._tts.sample_rate)


def to_wav_24k(samples: np.ndarray, rate: int) -> bytes:
    """Mono 16-bit 24 kHz WAV; soxr (a pinned VieNeu dependency) resamples the 48 kHz output."""
    samples = np.asarray(samples, dtype=np.float32).reshape(-1)
    if rate != OUTPUT_RATE:
        import soxr

        samples = soxr.resample(samples, rate, OUTPUT_RATE)
    pcm = (np.clip(samples, -1.0, 1.0) * 32767.0).astype("<i2")
    buf = io.BytesIO()
    with wave.open(buf, "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(OUTPUT_RATE)
        out.writeframes(pcm.tobytes())
    return buf.getvalue()


class _Handler(BaseHTTPRequestHandler):
    server: TtsServer

    def log_message(self, format: str, *args: Any) -> None:
        log.debug(format, *args)

    def _reply(self, status: int, body: bytes, content_type: str) -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _error(self, status: int, message: str) -> None:
        self._reply(status, json.dumps({"error": message}).encode(), "application/json")

    def do_GET(self) -> None:
        if self.path not in ("/health", "/v1/voices"):
            self._error(HTTPStatus.NOT_FOUND, "not found")
        elif self.server.engine is None:
            self._error(HTTPStatus.SERVICE_UNAVAILABLE, "model is loading")
        elif self.path == "/health":
            self._reply(HTTPStatus.OK, b'{"status":"ok"}', "application/json")
        else:
            listing = {"voices": self.server.engine.voices(), "default": self.server.default_voice}
            self._reply(HTTPStatus.OK, json.dumps(listing).encode(), "application/json")

    def do_POST(self) -> None:
        if self.path != "/v1/audio/speech":
            self._error(HTTPStatus.NOT_FOUND, "not found")
            return
        engine = self.server.engine
        if engine is None:
            self._error(HTTPStatus.SERVICE_UNAVAILABLE, "model is loading")
            return
        try:
            length = int(self.headers.get("Content-Length", ""))
            if length < 0:
                raise ValueError("negative Content-Length")
            if length > _MAX_BODY_BYTES:
                self._error(HTTPStatus.REQUEST_ENTITY_TOO_LARGE, "body too large")
                return
            request = json.loads(self.rfile.read(length))
        except (ValueError, UnicodeDecodeError):
            self._error(HTTPStatus.BAD_REQUEST, "body must be JSON")
            return
        if not isinstance(request, dict):
            self._error(HTTPStatus.BAD_REQUEST, "body must be a JSON object")
            return
        text = request.get("input")
        if not isinstance(text, str) or not text.strip():
            self._error(HTTPStatus.BAD_REQUEST, "input must be non-empty text")
            return
        if len(text) > self.server.max_input_chars:
            self._error(
                HTTPStatus.BAD_REQUEST,
                f"input exceeds {self.server.max_input_chars} characters",
            )
            return
        if request.get("response_format", "wav") != "wav":
            self._error(HTTPStatus.BAD_REQUEST, "only response_format wav is supported")
            return
        requested = request.get("voice")
        voice = engine.resolve_voice(requested if isinstance(requested, str) else None)
        if voice is None:
            voice = engine.resolve_voice(self.server.default_voice) or self.server.default_voice
            if requested:
                log.info("unknown voice %r, using default %r", requested, voice)
        try:
            with self.server.engine_lock:
                samples, rate = engine.infer(text, voice)
            if samples.size == 0:
                raise RuntimeError("engine produced no audio")
            body = to_wav_24k(samples, rate)
        except Exception:
            log.exception("speech synthesis failed")
            self._error(HTTPStatus.INTERNAL_SERVER_ERROR, "speech synthesis failed")
            return
        self._reply(HTTPStatus.OK, body, "audio/wav")


class TtsServer(ThreadingHTTPServer):
    daemon_threads = True

    engine: Engine | None
    default_voice: str
    max_input_chars: int
    engine_lock: threading.Lock


def create_server(
    address: tuple[str, int],
    *,
    engine: Engine | None,
    default_voice: str = DEFAULT_VOICE,
    max_input_chars: int = DEFAULT_MAX_INPUT_CHARS,
) -> TtsServer:
    httpd = TtsServer(address, _Handler)
    httpd.engine = engine
    httpd.default_voice = default_voice
    httpd.max_input_chars = max_input_chars
    httpd.engine_lock = threading.Lock()
    return httpd


def main() -> None:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
    host = os.environ.get("TTS_HOST", "0.0.0.0")
    port = int(os.environ.get("TTS_PORT", "8000"))
    httpd = create_server(
        (host, port),
        engine=None,
        default_voice=os.environ.get("TTS_DEFAULT_VOICE", DEFAULT_VOICE).strip() or DEFAULT_VOICE,
        max_input_chars=int(os.environ.get("TTS_MAX_INPUT_CHARS", str(DEFAULT_MAX_INPUT_CHARS))),
    )
    # Listen first so the healthcheck answers 503 while the model loads, then 200 once it is ready.
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    httpd.engine = VieneuEngine()
    log.info("tts ready on %s:%s", host, port)
    threading.Event().wait()


if __name__ == "__main__":
    main()
