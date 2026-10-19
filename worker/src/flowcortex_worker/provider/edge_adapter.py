"""Edge Read Aloud speech adapter used by the demo provider runtime.

Demo use only: Edge TTS calls Microsoft's undocumented Read Aloud endpoint, which has no SLA, has
broken before and receives the approved script. Production speech needs a contracted provider.

The upstream service returns MP3. This boundary converts it to the stable WAV contract consumed by
media capabilities and never logs the script or generated audio.
"""

from __future__ import annotations

import asyncio
import io
import os
import string
import tempfile
import unicodedata
import wave
from collections.abc import Mapping
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import edge_tts
from aiohttp import ClientError, WSServerHandshakeError
from edge_tts.exceptions import (
    NoAudioReceived,
    SkewAdjustmentError,
    UnexpectedResponse,
    UnknownResponse,
    WebSocketError,
)

from ..errors import PermanentError, TransientError
from ..storage import TEMP_PREFIX
from .adapter import Abort, SpeechArtifact, SpeechIdentity, SpeechRequest, SpeechWord
from .contracts.provider_job import ProductAdPayload

PROVIDER_EDGE = "edge"
_TICKS_PER_MS = 10_000
_ALIGN_LOOKAHEAD = 4
_SURROUNDING_PUNCTUATION = string.punctuation + "".join(
    map(chr, (0x201C, 0x201D, 0x2018, 0x2019, 0x2026, 0x2013, 0x2014, 0xAB, 0xBB))
)
DEFAULT_EDGE_VOICE = "vi-VN-NamMinhNeural"
DEFAULT_EDGE_RATE = "+0%"
DEFAULT_EDGE_TIMEOUT_SECONDS = 60.0


@dataclass(frozen=True)
class EdgeConfig:
    voice: str = DEFAULT_EDGE_VOICE
    rate: str = DEFAULT_EDGE_RATE
    timeout_seconds: float = DEFAULT_EDGE_TIMEOUT_SECONDS


@dataclass(frozen=True)
class EdgeSpeechAdapter:
    config: EdgeConfig

    def generate_script(
        self, payload: ProductAdPayload, reference_image: bytes | None = None
    ) -> str:
        raise PermanentError(
            "provider_capability_unavailable",
            "Edge TTS does not generate scripts",
        )

    def speech_identity(self) -> SpeechIdentity:
        return SpeechIdentity(PROVIDER_EDGE, self.config.voice, self.config.rate, 24_000)

    def generate_speech(self, request: SpeechRequest, abort: Abort) -> SpeechArtifact:
        if not request.script.strip():
            raise PermanentError("provider_request_failed", "speech script is blank")
        abort.check()
        try:
            mp3, words = _run_download(request.script, self.config, abort)
        except asyncio.CancelledError as exc:
            # Only a kill cancels the download; check() turns it into the kill's reason.
            abort.check()
            raise TransientError("Edge TTS download was cancelled") from exc
        except WSServerHandshakeError as exc:
            raise TransientError(
                f"Edge TTS handshake failed with HTTP {exc.status}"
            ) from exc
        except (
            WebSocketError,
            SkewAdjustmentError,
            TimeoutError,
            ConnectionError,
            OSError,
            ClientError,
        ) as exc:
            raise TransientError(f"Edge TTS connection failed: {type(exc).__name__}") from exc
        except NoAudioReceived as exc:
            raise TransientError("Edge TTS returned no audio") from exc
        except UnexpectedResponse as exc:
            raise PermanentError(
                "provider_response_invalid", "Edge TTS returned an unexpected response"
            ) from exc
        except UnknownResponse as exc:
            raise PermanentError(
                "provider_response_invalid", "Edge TTS returned an unknown response"
            ) from exc
        except ValueError as exc:
            raise PermanentError(
                "provider_request_failed", "Edge TTS rejected the request"
            ) from exc
        except Exception as exc:
            # An unclassified failure keeps the retry budget instead of failing the run outright.
            raise TransientError(f"Edge TTS failed: {type(exc).__name__}") from exc
        abort.check()

        wav = _to_wav(mp3, abort)
        duration_ms = _validate_wav(wav)
        return SpeechArtifact(
            body=wav,
            duration_ms=duration_ms,
            provider=PROVIDER_EDGE,
            voice=self.config.voice,
            speed=self.config.rate,
            words=_with_script_punctuation(request.script, words),
        )


def _run_download(
    script: str, config: EdgeConfig, abort: Abort
) -> tuple[bytes, tuple[SpeechWord, ...]]:
    # ProactorEventLoop needs named-pipe access that restricted Windows runners may deny.
    loop_factory = asyncio.SelectorEventLoop if os.name == "nt" else None
    with asyncio.Runner(loop_factory=loop_factory) as runner:
        return runner.run(_cancellable_download(script, config, abort))


async def _cancellable_download(
    script: str, config: EdgeConfig, abort: Abort
) -> tuple[bytes, tuple[SpeechWord, ...]]:
    loop = asyncio.get_running_loop()
    task = asyncio.current_task()
    assert task is not None

    def cancel() -> None:
        # The runner keeps callbacks after the download ends; a closed loop has nothing to stop.
        if not loop.is_closed():
            loop.call_soon_threadsafe(task.cancel)

    abort.on_kill(cancel)
    return await asyncio.wait_for(_download_mp3(script, config), config.timeout_seconds)


async def _download_mp3(
    script: str, config: EdgeConfig
) -> tuple[bytes, tuple[SpeechWord, ...]]:
    chunks = bytearray()
    words: list[SpeechWord] = []
    communicate = edge_tts.Communicate(
        script, voice=config.voice, rate=config.rate, boundary="WordBoundary"
    )
    async for chunk in communicate.stream():
        if chunk.get("type") == "audio":
            chunks.extend(chunk["data"])
        elif chunk.get("type") == "WordBoundary" and (word := _boundary_word(chunk)):
            words.append(word)
    if not chunks:
        raise NoAudioReceived("Edge TTS produced no audio")
    return bytes(chunks), tuple(words)


def _boundary_word(chunk: Mapping[str, Any]) -> SpeechWord | None:
    # Timings only feed subtitles, so a boundary missing a field is dropped rather than failing
    # the speech. Edge reports offsets and durations in 100 ns ticks.
    text, offset, duration = chunk.get("text"), chunk.get("offset"), chunk.get("duration")
    if not isinstance(text, str) or not text.strip():
        return None
    if not isinstance(offset, int | float) or not isinstance(duration, int | float):
        return None
    return SpeechWord(
        text, round(offset / _TICKS_PER_MS), round((offset + duration) / _TICKS_PER_MS)
    )


def _with_script_punctuation(
    script: str, words: tuple[SpeechWord, ...]
) -> tuple[SpeechWord, ...]:
    # Edge reports bare words; subtitle lines break on the punctuation the script puts after
    # them, so each word takes back its script token. A word the next few tokens do not match
    # keeps Edge's text and the alignment does not move.
    tokens = script.split()
    position = 0
    aligned: list[SpeechWord] = []
    for word in words:
        text, start_ms, end_ms = word
        bare = unicodedata.normalize("NFC", text)
        for index in range(position, min(position + _ALIGN_LOOKAHEAD, len(tokens))):
            token = tokens[index]
            if unicodedata.normalize("NFC", token.strip(_SURROUNDING_PUNCTUATION)) == bare:
                aligned.append(SpeechWord(token, start_ms, end_ms))
                position = index + 1
                break
        else:
            aligned.append(SpeechWord(text, start_ms, end_ms))
    return tuple(aligned)


def _to_wav(mp3: bytes, abort: Abort) -> bytes:
    if not mp3:
        raise PermanentError("provider_response_invalid", "Edge TTS produced empty audio")
    with tempfile.TemporaryDirectory(prefix=TEMP_PREFIX) as directory:
        root = Path(directory)
        source = root / "speech.mp3"
        output = root / "speech.wav"
        source.write_bytes(mp3)
        try:
            completed = abort.run(
                [
                    "ffmpeg",
                    "-v",
                    "error",
                    "-nostdin",
                    "-y",
                    "-i",
                    str(source),
                    "-ac",
                    "1",
                    "-ar",
                    "24000",
                    "-c:a",
                    "pcm_s16le",
                    str(output),
                ]
            )
        except OSError as exc:
            raise PermanentError(
                "provider_response_invalid", "Edge TTS audio could not be normalized"
            ) from exc
        if completed.returncode != 0:
            raise PermanentError(
                "provider_response_invalid", "Edge TTS audio could not be normalized"
            )
        return output.read_bytes()


def _validate_wav(body: bytes) -> int:
    try:
        with wave.open(io.BytesIO(body), "rb") as audio:
            channels = audio.getnchannels()
            sample_width = audio.getsampwidth()
            sample_rate = audio.getframerate()
            frames = audio.getnframes()
    except (EOFError, wave.Error) as exc:
        raise PermanentError("provider_response_invalid", "normalized speech is not WAV") from exc
    if channels != 1 or sample_width != 2 or sample_rate != 24_000 or frames <= 0:
        raise PermanentError("provider_response_invalid", "normalized speech has an invalid format")
    return max(1, round(frames * 1000 / sample_rate))


def config_from_env() -> EdgeConfig:
    voice = os.environ.get("EDGE_TTS_VOICE", DEFAULT_EDGE_VOICE).strip()
    rate = os.environ.get("EDGE_TTS_RATE", DEFAULT_EDGE_RATE).strip()
    try:
        timeout_seconds = float(
            os.environ.get("FLOWCORTEX_PROVIDER_TIMEOUT_SECONDS", DEFAULT_EDGE_TIMEOUT_SECONDS)
        )
    except ValueError as exc:
        raise RuntimeError("FLOWCORTEX_PROVIDER_TIMEOUT_SECONDS must be a number") from exc
    if not voice:
        raise RuntimeError("EDGE_TTS_VOICE must not be blank")
    if not _valid_rate(rate):
        raise RuntimeError("EDGE_TTS_RATE must match +N% or -N%")
    if timeout_seconds <= 0:
        raise RuntimeError("FLOWCORTEX_PROVIDER_TIMEOUT_SECONDS must be positive")
    return EdgeConfig(voice=voice, rate=rate, timeout_seconds=timeout_seconds)


def _valid_rate(rate: str) -> bool:
    return (
        len(rate) >= 3
        and rate[0] in "+-"
        and rate[-1] == "%"
        and rate[1:-1].isdigit()
        and int(rate[1:-1]) <= 100
    )
