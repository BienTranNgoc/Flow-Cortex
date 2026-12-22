"""Self-hosted image service: OpenAI-style POST /v1/images/generations answering base64 PNGs.

Two engines share one protocol: `fixture` (CPU, dependency-free, deterministic stripes, for dev
and compose) and `flux` (FLUX.1-schnell through diffusers on a GPU host, see flux_engine.py).
Requests are serialized by one engine lock so a single pipeline never runs two generations at once.
"""

from __future__ import annotations

import base64
import hashlib
import json
import logging
import os
import random
import struct
import threading
import time
import zlib
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Protocol

log = logging.getLogger("image-server")

ALLOWED_SIZES = ("1024x1024", "1344x768", "768x1344", "1152x896", "896x1152")
DEFAULT_SIZE = "1024x1024"
MAX_COUNT = 4
MAX_PROMPT_CHARS = 4000
MAX_BODY_BYTES = 1 << 20
_BAND_ROWS = 32
_MAX_SEED = 2**32 - 1


class Engine(Protocol):
    def generate(self, prompt: str, n: int, width: int, height: int, seed: int) -> list[bytes]:
        """`n` PNG files of exactly width x height; image i uses seed + i."""


def _chunk(kind: bytes, payload: bytes) -> bytes:
    return (
        struct.pack(">I", len(payload))
        + kind
        + payload
        + struct.pack(">I", zlib.crc32(kind + payload))
    )


class FixtureEngine:
    """Colour stripes derived from sha256(prompt|size|seed|index): exact size, no image library."""

    def generate(self, prompt: str, n: int, width: int, height: int, seed: int) -> list[bytes]:
        return [self._png(prompt, width, height, seed, i) for i in range(n)]

    @staticmethod
    def _png(prompt: str, width: int, height: int, seed: int, index: int) -> bytes:
        digest = hashlib.sha256(f"{prompt}|{width}x{height}|{seed}|{index}".encode()).digest()
        rows = (b"\x00" + digest[0:3] * width, b"\x00" + digest[3:6] * width)
        raw = b"".join(rows[(y // _BAND_ROWS) % 2] for y in range(height))
        return (
            b"\x89PNG\r\n\x1a\n"
            + _chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
            + _chunk(b"IDAT", zlib.compress(raw, 6))
            + _chunk(b"IEND", b"")
        )


class _BadRequest(Exception):
    pass


def _parse(request: dict[str, Any]) -> tuple[str, int, int, int, int | None]:
    prompt = request.get("prompt")
    if not isinstance(prompt, str) or not prompt.strip():
        raise _BadRequest("prompt must be non-empty text")
    if len(prompt) > MAX_PROMPT_CHARS:
        raise _BadRequest(f"prompt exceeds {MAX_PROMPT_CHARS} characters")
    n = request.get("n", 1)
    if isinstance(n, bool) or not isinstance(n, int) or not 1 <= n <= MAX_COUNT:
        raise _BadRequest(f"n must be an integer from 1 to {MAX_COUNT}")
    size = request.get("size", DEFAULT_SIZE)
    if not isinstance(size, str) or size not in ALLOWED_SIZES:
        raise _BadRequest("size must be one of " + ", ".join(ALLOWED_SIZES))
    seed = request.get("seed")
    if seed is not None and (
        isinstance(seed, bool) or not isinstance(seed, int) or not 0 <= seed <= _MAX_SEED
    ):
        raise _BadRequest("seed must be an integer from 0 to 2^32-1")
    if request.get("response_format", "b64_json") != "b64_json":
        raise _BadRequest("only response_format b64_json is supported")
    width, height = (int(part) for part in size.split("x"))
    return prompt, n, width, height, seed


class _Handler(BaseHTTPRequestHandler):
    server: ImageServer

    def log_message(self, format: str, *args: Any) -> None:
        log.debug(format, *args)

    def _reply(self, status: int, body: bytes) -> None:
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _error(self, status: int, message: str) -> None:
        self._reply(status, json.dumps({"error": message}).encode())

    def do_GET(self) -> None:
        if self.path != "/health":
            self._error(HTTPStatus.NOT_FOUND, "not found")
        elif self.server.engine is None:
            self._error(HTTPStatus.SERVICE_UNAVAILABLE, "model is loading")
        else:
            self._reply(HTTPStatus.OK, b'{"status":"ok"}')

    def do_POST(self) -> None:
        if self.path != "/v1/images/generations":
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
            if length > MAX_BODY_BYTES:
                self._error(HTTPStatus.REQUEST_ENTITY_TOO_LARGE, "body too large")
                return
            request = json.loads(self.rfile.read(length))
        except (ValueError, UnicodeDecodeError):
            self._error(HTTPStatus.BAD_REQUEST, "body must be JSON")
            return
        if not isinstance(request, dict):
            self._error(HTTPStatus.BAD_REQUEST, "body must be a JSON object")
            return
        try:
            prompt, n, width, height, seed = _parse(request)
        except _BadRequest as error:
            self._error(HTTPStatus.BAD_REQUEST, str(error))
            return
        if seed is None:
            seed = random.randrange(_MAX_SEED + 1 - MAX_COUNT)
        try:
            with self.server.engine_lock:
                images = engine.generate(prompt, n, width, height, seed)
            if len(images) != n:
                raise RuntimeError(f"engine returned {len(images)} images for n={n}")
        except Exception:
            log.exception("image generation failed")
            self._error(HTTPStatus.INTERNAL_SERVER_ERROR, "image generation failed")
            return
        data = [{"b64_json": base64.b64encode(image).decode("ascii")} for image in images]
        self._reply(HTTPStatus.OK, json.dumps({"created": int(time.time()), "data": data}).encode())


class ImageServer(ThreadingHTTPServer):
    daemon_threads = True

    engine: Engine | None
    engine_lock: threading.Lock


def create_server(address: tuple[str, int], *, engine: Engine | None) -> ImageServer:
    httpd = ImageServer(address, _Handler)
    httpd.engine = engine
    httpd.engine_lock = threading.Lock()
    return httpd


def build_engine(mode: str) -> Engine:
    if mode == "fixture":
        return FixtureEngine()
    if mode == "flux":
        # Imported here: torch and diffusers load only in flux mode.
        from flux_engine import load_flux_engine

        return load_flux_engine()
    raise SystemExit(f"IMAGE_SERVER_MODE must be fixture or flux, got {mode!r}")


def main() -> None:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
    mode = os.environ.get("IMAGE_SERVER_MODE", "fixture").strip().lower()
    host = os.environ.get("IMAGE_SERVER_HOST", "0.0.0.0")
    port = int(os.environ.get("IMAGE_SERVER_PORT", "8000"))
    httpd = create_server((host, port), engine=None)
    # Listen first so the healthcheck answers 503 while a model loads, then 200 once it is ready.
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    httpd.engine = build_engine(mode)
    log.info("image-server ready on %s:%s (mode %s)", host, port, mode)
    threading.Event().wait()


if __name__ == "__main__":
    main()
