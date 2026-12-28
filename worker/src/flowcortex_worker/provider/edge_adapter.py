"""Edge Read Aloud speech adapter used by the demo provider runtime.

Demo use only: Edge TTS calls Microsoft's undocumented Read Aloud endpoint, which has no SLA, has
broken before and receives the approved script. Production speech needs a contracted provider.

The upstream service returns MP3. This boundary converts it to the stable WAV contract consumed by
media capabilities and never logs the script or generated audio.
"""

from __future__ import annotations

import asyncio
import logging
import os
import random
import re
from dataclasses import dataclass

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
from .adapter import Abort, SpeechArtifact, SpeechIdentity, SpeechRequest
from .contracts.provider_job import AdVideoPayload
from .speech_wav import (
    MAX_SPEECH_MS,
    MC_SEGMENT_MS,
    MC_SOFT_FIT_CEILING_MS,
    MC_TARGET_FIT_MS,
    SOFT_FIT_CEILING_MS,
    TARGET_FIT_MS,
    extract_audio_mode,
    extract_mc_end_ms,
    make_music_only_wav,
    split_mc_script_segments,
    to_wav,
    trim_wav,
)
from .speech_wav import (
    concat_aligned_wav as _concat_aligned_wav,
)
from .speech_wav import (
    validate_wav as _validate_wav,
)

__all__ = [
    "DEFAULT_EDGE_RATE",
    "DEFAULT_EDGE_TIMEOUT_SECONDS",
    "DEFAULT_EDGE_VOICE",
    "FEMALE_EDGE_VOICE",
    "MALE_EDGE_VOICE",
    "PROVIDER_EDGE",
    "EdgeConfig",
    "EdgeSpeechAdapter",
    "config_from_env",
    "extract_audio_mode",
    "extract_mc_end_ms",
    "make_music_only_wav",
    "resolve_edge_voice",
    "split_mc_script_segments",
    "trim_wav",
]

log = logging.getLogger("flowcortex_provider_worker.edge")

PROVIDER_EDGE = "edge"
DEFAULT_EDGE_VOICE = "vi-VN-NamMinhNeural"
FEMALE_EDGE_VOICE = "vi-VN-HoaiMyNeural"
MALE_EDGE_VOICE = "vi-VN-NamMinhNeural"
DEFAULT_EDGE_RATE = "+10%"
DEFAULT_EDGE_TIMEOUT_SECONDS = 60.0
# Such as vi-VN-HoaiMyNeural or zh-CN-liaoning-XiaobeiNeural.
_EDGE_VOICE_NAME = re.compile(r"[a-z]{2,3}(?:-[A-Za-z]+)+-[A-Za-z:]+Neural")


def resolve_edge_voice(request: SpeechRequest, default_voice: str) -> str:
    gendered = {"female": FEMALE_EDGE_VOICE, "male": MALE_EDGE_VOICE}.get(
        request.voice_gender or ""
    )
    voice = (request.voice or "").strip()
    # Another provider's voice name means nothing to Edge; the gender still does.
    if voice and (gendered is None or _EDGE_VOICE_NAME.fullmatch(voice)):
        return voice
    return gendered or default_voice
_MAX_SPEECH_MS = MAX_SPEECH_MS
_SOFT_FIT_CEILING_MS = SOFT_FIT_CEILING_MS
_TARGET_FIT_MS = TARGET_FIT_MS
_MAX_DOWNLOAD_ATTEMPTS = 4
_RETRY_DELAYS_SECONDS: tuple[float, ...] = (0.5, 1.0, 1.5)
_TRANSPORT_ERRORS = (
    WebSocketError,
    SkewAdjustmentError,
    TimeoutError,
    ConnectionError,
    OSError,
    ClientError,
)


@dataclass(frozen=True)
class EdgeConfig:
    voice: str = DEFAULT_EDGE_VOICE
    rate: str = DEFAULT_EDGE_RATE
    timeout_seconds: float = DEFAULT_EDGE_TIMEOUT_SECONDS


@dataclass(frozen=True)
class EdgeSpeechAdapter:
    config: EdgeConfig

    def generate_script(
        self, payload: AdVideoPayload, reference_image: bytes | None = None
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
        effective_voice = resolve_edge_voice(request, self.config.voice)
        effective_config = EdgeConfig(
            voice=effective_voice,
            rate=self.config.rate,
            timeout_seconds=self.config.timeout_seconds,
        )
        abort.check()
        base_tempo = _rate_factor(self.config.rate)
        if request.mc_hook_script and request.product_close_script:
            mc_mp3 = self._download_segment(
                request.mc_hook_script.strip(), effective_config, abort
            )
            sp_mp3 = self._download_segment(
                request.product_close_script.strip(), effective_config, abort
            )
            atempo = None if abs(base_tempo - 1.0) < 1e-6 else base_tempo
            mc_wav = _to_wav(mc_mp3, abort, atempo=atempo)
            sp_wav = _to_wav(sp_mp3, abort, atempo=atempo)
            mc_ms = _validate_wav(mc_wav)
            sp_ms = _validate_wav(sp_wav)
            if MC_SEGMENT_MS < mc_ms <= MC_SOFT_FIT_CEILING_MS:
                mc_wav = _to_wav(
                    mc_mp3, abort, atempo=min(2.0, base_tempo * (mc_ms / MC_TARGET_FIT_MS))
                )
                mc_ms = _validate_wav(mc_wav)
            if mc_ms > MC_SEGMENT_MS:
                raise PermanentError(
                    "speech_too_long",
                    f"MC hook speech is {mc_ms} ms, exceeding the {MC_SEGMENT_MS} ms scene limit",
                )
            if MC_SEGMENT_MS < sp_ms <= MC_SOFT_FIT_CEILING_MS:
                sp_wav = _to_wav(
                    sp_mp3, abort, atempo=min(2.0, base_tempo * (sp_ms / MC_TARGET_FIT_MS))
                )
                sp_ms = _validate_wav(sp_wav)
            if sp_ms > MC_SEGMENT_MS:
                raise PermanentError(
                    "speech_too_long",
                    f"Product close speech is {sp_ms} ms, "
                    f"exceeding the {MC_SEGMENT_MS} ms scene limit",
                )
            wav = _concat_aligned_wav(mc_wav, sp_wav, abort)
            duration_ms = _validate_wav(wav)
            return SpeechArtifact(
                body=wav,
                duration_ms=duration_ms,
                provider=PROVIDER_EDGE,
                voice=effective_voice,
                speed=self.config.rate,
            )

        mp3 = self._download_segment(request.script, effective_config, abort)
        wav = (
            _to_wav(mp3, abort)
            if abs(base_tempo - 1.0) < 1e-6
            else _to_wav(mp3, abort, atempo=base_tempo)
        )
        duration_ms = _validate_wav(wav)
        if _MAX_SPEECH_MS < duration_ms <= _SOFT_FIT_CEILING_MS:
            abort.check()
            combined_tempo = min(2.0, base_tempo * (duration_ms / _TARGET_FIT_MS))
            wav = _to_wav(mp3, abort, atempo=combined_tempo)
            duration_ms = _validate_wav(wav)
        return SpeechArtifact(
            body=wav,
            duration_ms=duration_ms,
            provider=PROVIDER_EDGE,
            voice=effective_voice,
            speed=self.config.rate,
        )

    def _download_segment(self, script: str, config: EdgeConfig, abort: Abort) -> bytes:
        try:
            mp3 = _run_download(script, config, abort)
        except asyncio.CancelledError as exc:
            # Only a kill cancels the download; check() turns it into the kill's reason.
            abort.check()
            raise TransientError("Edge TTS download was cancelled") from exc
        except WSServerHandshakeError as exc:
            raise TransientError(
                f"Edge TTS handshake failed with HTTP {exc.status}"
            ) from exc
        except _TRANSPORT_ERRORS as exc:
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
        return mp3


def _run_download(script: str, config: EdgeConfig, abort: Abort) -> bytes:
    # ProactorEventLoop needs named-pipe access that restricted Windows runners may deny.
    loop_factory = asyncio.SelectorEventLoop if os.name == "nt" else None
    with asyncio.Runner(loop_factory=loop_factory) as runner:
        return runner.run(_cancellable_download(script, config, abort))


async def _cancellable_download(script: str, config: EdgeConfig, abort: Abort) -> bytes:
    loop = asyncio.get_running_loop()
    task = asyncio.current_task()
    assert task is not None

    def cancel() -> None:
        # The runner keeps callbacks after the download ends; a closed loop has nothing to stop.
        if not loop.is_closed():
            loop.call_soon_threadsafe(task.cancel)

    abort.on_kill(cancel)
    return await asyncio.wait_for(_download_with_retries(script, config), config.timeout_seconds)


async def _download_with_retries(script: str, config: EdgeConfig) -> bytes:
    # Edge Read Aloud frequently drops WebSocket turns with 1006/NoAudioReceived in short bursts;
    # absorb transient drops in-process before burning a broker redelivery and its 5-20 s backoff.
    for attempt in range(1, _MAX_DOWNLOAD_ATTEMPTS):
        try:
            return await _download_mp3(script, config)
        except (NoAudioReceived, *_TRANSPORT_ERRORS) as exc:
            delay = _retry_delay_seconds(attempt)
            log.warning(
                "Edge TTS transient failure; retrying in-process",
                extra={
                    "downloadAttempt": attempt,
                    "maxDownloadAttempts": _MAX_DOWNLOAD_ATTEMPTS,
                    "voice": config.voice,
                    "errorType": type(exc).__name__,
                    "delaySeconds": round(delay, 3),
                },
            )
            if delay > 0:
                await asyncio.sleep(delay)
    return await _download_mp3(script, config)


def _retry_delay_seconds(attempt: int) -> float:
    index = min(attempt - 1, len(_RETRY_DELAYS_SECONDS) - 1)
    base = _RETRY_DELAYS_SECONDS[index]
    return 0.0 if base <= 0 else base * random.uniform(0.8, 1.2)


async def _download_mp3(script: str, config: EdgeConfig) -> bytes:
    chunks = bytearray()
    # Edge rejects non-zero SSML prosody rates on vi-VN voices with NoAudioReceived, so tempo
    # adjustments run locally via ffmpeg while preserving the declared speed in speech metadata.
    communicate = edge_tts.Communicate(script, voice=config.voice, rate="+0%")
    async for chunk in communicate.stream():
        if chunk.get("type") == "audio":
            chunks.extend(chunk["data"])
    if not chunks:
        raise NoAudioReceived("Edge TTS produced no audio")
    return bytes(chunks)


def _to_wav(mp3: bytes, abort: Abort, *, atempo: float | None = None) -> bytes:
    # Kept under this name: azure_adapter imports it and tests patch it here.
    return to_wav(mp3, abort, atempo=atempo, source="Edge TTS")


def _rate_factor(rate: str) -> float:
    if not _valid_rate(rate):
        raise PermanentError("provider_request_failed", "EDGE_TTS_RATE must match +N% or -N%")
    return max(0.5, min(2.0, 1.0 + int(rate[:-1]) / 100.0))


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
