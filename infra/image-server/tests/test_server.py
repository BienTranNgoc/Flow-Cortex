"""Image service tests: fake engines stand in for FLUX, so no GPU and no model are needed."""

from __future__ import annotations

import base64
import http.client
import json
import sys
import threading
import urllib.error
import urllib.request
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import server

PNG_MAGIC = b"\x89PNG\r\n\x1a\n"


class FakeEngine:
    def __init__(self, fail: bool = False, empty: bool = False) -> None:
        self.calls: list[tuple[str, int, int, int, int]] = []
        self.fail = fail
        self.empty = empty

    def generate(self, prompt: str, n: int, width: int, height: int, seed: int) -> list[bytes]:
        self.calls.append((prompt, n, width, height, seed))
        if self.fail:
            raise RuntimeError("engine exploded")
        if self.empty:
            return []
        return [PNG_MAGIC + bytes([i]) for i in range(n)]


@pytest.fixture
def service():
    engine = FakeEngine()
    httpd = server.create_server(("127.0.0.1", 0), engine=engine)
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{httpd.server_address[1]}", engine, httpd
    httpd.shutdown()
    httpd.server_close()


def post(base: str, payload: object, path: str = "/v1/images/generations") -> tuple[int, dict]:
    body = payload if isinstance(payload, bytes) else json.dumps(payload).encode()
    request = urllib.request.Request(
        base + path, data=body, headers={"Content-Type": "application/json"}, method="POST"
    )
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            return response.status, json.loads(response.read())
    except urllib.error.HTTPError as error:
        return error.code, json.loads(error.read())


def get(base: str, path: str) -> tuple[int, bytes]:
    try:
        with urllib.request.urlopen(base + path, timeout=10) as response:
            return response.status, response.read()
    except urllib.error.HTTPError as error:
        return error.code, error.read()


def test_health_is_ok(service) -> None:
    base, _, _ = service
    assert get(base, "/health") == (200, b'{"status":"ok"}')


def test_health_is_503_while_the_engine_loads() -> None:
    httpd = server.create_server(("127.0.0.1", 0), engine=None)
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    try:
        status, _ = get(f"http://127.0.0.1:{httpd.server_address[1]}", "/health")
        assert status == 503
    finally:
        httpd.shutdown()
        httpd.server_close()


def test_unknown_paths_are_404(service) -> None:
    base, _, _ = service
    assert get(base, "/nope")[0] == 404
    assert post(base, {"prompt": "x"}, "/v1/other")[0] == 404


def test_generates_n_images_in_the_requested_size(service) -> None:
    base, engine, _ = service
    status, body = post(
        base,
        {"model": "flux-schnell", "prompt": "a cat", "n": 2, "size": "1344x768",
         "seed": 7, "response_format": "b64_json"},
    )
    assert status == 200
    assert len(body["data"]) == 2
    assert all(base64.b64decode(item["b64_json"]).startswith(PNG_MAGIC) for item in body["data"])
    assert engine.calls == [("a cat", 2, 1344, 768, 7)]


def test_defaults_are_one_square_image(service) -> None:
    base, engine, _ = service
    status, body = post(base, {"prompt": "a cat"})
    assert status == 200
    assert len(body["data"]) == 1
    assert engine.calls[0][1:4] == (1, 1024, 1024)


@pytest.mark.parametrize("size", server.ALLOWED_SIZES)
def test_every_listed_size_is_accepted(service, size) -> None:
    base, engine, _ = service
    assert post(base, {"prompt": "x", "size": size})[0] == 200
    width, height = (int(v) for v in size.split("x"))
    assert engine.calls[-1][2:4] == (width, height)


@pytest.mark.parametrize(
    "payload",
    [
        {},
        {"prompt": ""},
        {"prompt": "   "},
        {"prompt": 5},
        {"prompt": "x" * (server.MAX_PROMPT_CHARS + 1)},
        {"prompt": "x", "n": 0},
        {"prompt": "x", "n": 5},
        {"prompt": "x", "n": "2"},
        {"prompt": "x", "n": True},
        {"prompt": "x", "size": "100x100"},
        {"prompt": "x", "size": 1024},
        {"prompt": "x", "seed": "7"},
        {"prompt": "x", "seed": True},
        {"prompt": "x", "response_format": "url"},
    ],
)
def test_invalid_requests_are_400(service, payload) -> None:
    base, engine, _ = service
    status, body = post(base, payload)
    assert status == 400
    assert "error" in body
    assert engine.calls == []


def test_body_that_is_not_json_is_400(service) -> None:
    base, _, _ = service
    assert post(base, b"not json")[0] == 400


def test_body_that_is_not_an_object_is_400(service) -> None:
    base, _, _ = service
    assert post(base, [1, 2])[0] == 400


def test_missing_negative_and_oversized_content_length(service) -> None:
    _, _, httpd = service
    port = httpd.server_address[1]
    for header, expected in ((None, 400), ("-5", 400), (str(server.MAX_BODY_BYTES + 1), 413)):
        conn = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
        conn.putrequest("POST", "/v1/images/generations", skip_accept_encoding=True)
        if header is not None:
            conn.putheader("Content-Length", header)
        conn.endheaders()
        assert conn.getresponse().status == expected
        conn.close()


def test_engine_error_is_500(service) -> None:
    _, _, httpd = service
    httpd.engine = FakeEngine(fail=True)
    base = f"http://127.0.0.1:{httpd.server_address[1]}"
    status, body = post(base, {"prompt": "x"})
    assert status == 500
    assert "engine exploded" not in json.dumps(body)


def test_engine_that_returns_nothing_is_500(service) -> None:
    _, _, httpd = service
    httpd.engine = FakeEngine(empty=True)
    base = f"http://127.0.0.1:{httpd.server_address[1]}"
    assert post(base, {"prompt": "x"})[0] == 500


def test_missing_seed_is_filled_in_for_the_engine(service) -> None:
    base, engine, _ = service
    post(base, {"prompt": "x"})
    assert isinstance(engine.calls[0][4], int)


def test_engine_calls_are_serialized(service) -> None:
    base, _, httpd = service
    running = 0
    peak = 0
    guard = threading.Lock()

    class Slow(FakeEngine):
        def generate(self, prompt: str, n: int, width: int, height: int, seed: int) -> list[bytes]:
            nonlocal running, peak
            with guard:
                running += 1
                peak = max(peak, running)
            threading.Event().wait(0.05)
            with guard:
                running -= 1
            return super().generate(prompt, n, width, height, seed)

    httpd.engine = Slow()
    threads = [threading.Thread(target=post, args=(base, {"prompt": "x"})) for _ in range(4)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    assert peak == 1
