"""Speech adapter for the self-hosted VieNeu-TTS service (`infra/tts`, POST /v1/audio/speech).

The service answers 24 kHz mono 16-bit WAV, so this adapter only applies the same length rules as
the Edge voice (the limits live in `speech_wav`): one script is soft-fitted to the speech limit, and
MC mode joins two segments under the MC segment limit. It never logs the script.
"""

from __future__ import annotations

import json
import os
import urllib.error
import urllib.request
from collections.abc import Collection
from dataclasses import dataclass, field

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
    concat_aligned_wav,
    to_wav,
    validate_wav,
)

__all__ = [
    "DEFAULT_VIENEU_FEMALE_VOICE",
    "DEFAULT_VIENEU_MALE_VOICE",
    "PROVIDER_VIENEU",
    "VieneuConfig",
    "VieneuSpeechAdapter",
    "config_from_env",
    "resolve_vieneu_voice",
]

PROVIDER_VIENEU = "vieneu"
DEFAULT_VIENEU_FEMALE_VOICE = "Trúc Ly"
DEFAULT_VIENEU_MALE_VOICE = "Hải Đăng"
DEFAULT_VIENEU_TIMEOUT_SECONDS = 60.0
_MODEL = "vieneu-v3-turbo"
_SPEED = "+0%"
_SOURCE = "VieNeu TTS"
# The service is internal; never route it through an egress proxy from the environment.
_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


@dataclass(frozen=True)
class VieneuConfig:
    base_url: str
    female_voice: str = DEFAULT_VIENEU_FEMALE_VOICE
    male_voice: str = DEFAULT_VIENEU_MALE_VOICE
    timeout_seconds: float = DEFAULT_VIENEU_TIMEOUT_SECONDS


def resolve_vieneu_voice(
    request: SpeechRequest, config: VieneuConfig, known: Collection[str]
) -> str:
    """The requested voice when the service lists it, else the gender default (female if unset)."""
    requested = (request.voice or "").strip()
    if requested in known:
        return requested
    return config.male_voice if request.voice_gender == "male" else config.female_voice


@dataclass(frozen=True)
class VieneuSpeechAdapter:
    config: VieneuConfig
    # The service's voice list, fetched on first use and kept for the life of the adapter (one per
    # worker process). A failed fetch caches nothing, so the next job asks again.
    _voices: list[str] = field(default_factory=list, init=False, repr=False, compare=False)

    def generate_script(
        self, payload: AdVideoPayload, reference_image: bytes | None = None
    ) -> str:
        raise PermanentError(
            "provider_capability_unavailable", "VieNeu TTS does not generate scripts"
        )

    def speech_identity(self) -> SpeechIdentity:
        return SpeechIdentity(PROVIDER_VIENEU, self.config.female_voice, _SPEED, 24_000)

    def speech_identity_for(self, request: SpeechRequest, abort: Abort) -> SpeechIdentity:
        """The identity `generate_speech` answers with for this request (may fetch the voices)."""
        voice = resolve_vieneu_voice(request, self.config, self._known_voices(abort))
        return SpeechIdentity(PROVIDER_VIENEU, voice, _SPEED, 24_000)

    def generate_speech(self, request: SpeechRequest, abort: Abort) -> SpeechArtifact:
        if not request.script.strip():
            raise PermanentError("provider_request_failed", "speech script is blank")
        voice = self.speech_identity_for(request, abort).voice
        abort.check()
        if request.mc_hook_script and request.product_close_script:
            mc_wav = self._segment(request.mc_hook_script.strip(), voice, abort, "MC hook")
            sp_wav = self._segment(
                request.product_close_script.strip(), voice, abort, "Product close"
            )
            wav = concat_aligned_wav(mc_wav, sp_wav, abort)
        else:
            wav = self._synthesize(request.script, voice, abort)
            duration_ms = validate_wav(wav)
            if MAX_SPEECH_MS < duration_ms <= SOFT_FIT_CEILING_MS:
                abort.check()
                wav = to_wav(
                    wav, abort, atempo=min(2.0, duration_ms / TARGET_FIT_MS), source=_SOURCE
                )
        return SpeechArtifact(
            body=wav,
            duration_ms=validate_wav(wav),
            provider=PROVIDER_VIENEU,
            voice=voice,
            speed=_SPEED,
        )

    def _known_voices(self, abort: Abort) -> list[str]:
        if not self._voices:
            self._voices.extend(self._fetch_voices(abort))
        return self._voices

    def _fetch_voices(self, abort: Abort) -> list[str]:
        try:
            with _OPENER.open(
                f"{self.config.base_url}/v1/voices", timeout=self.config.timeout_seconds
            ) as response:
                listed = json.loads(response.read())["voices"]
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            # HTTPError is a URLError: a 4xx here is a service/config fault, still worth a retry.
            raise TransientError(f"VieNeu TTS voice list failed: {type(exc).__name__}") from exc
        except (ValueError, KeyError, TypeError) as exc:
            raise TransientError("VieNeu TTS voice list was not a valid listing") from exc
        if (
            not isinstance(listed, list)
            or not listed
            or not all(isinstance(v, str) for v in listed)
        ):
            raise TransientError("VieNeu TTS voice list was empty or malformed")
        abort.check()
        return listed

    def _segment(self, script: str, voice: str, abort: Abort, label: str) -> bytes:
        wav = self._synthesize(script, voice, abort)
        duration_ms = validate_wav(wav)
        if MC_SEGMENT_MS < duration_ms <= MC_SOFT_FIT_CEILING_MS:
            wav = to_wav(
                wav, abort, atempo=min(2.0, duration_ms / MC_TARGET_FIT_MS), source=_SOURCE
            )
            duration_ms = validate_wav(wav)
        if duration_ms > MC_SEGMENT_MS:
            raise PermanentError(
                "speech_too_long",
                f"{label} speech is {duration_ms} ms, exceeding the {MC_SEGMENT_MS} ms limit",
            )
        return wav

    def _synthesize(self, script: str, voice: str, abort: Abort) -> bytes:
        body = json.dumps(
            {"model": _MODEL, "input": script.strip(), "voice": voice, "response_format": "wav"}
        ).encode()
        http_request = urllib.request.Request(
            f"{self.config.base_url}/v1/audio/speech",
            data=body,
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        try:
            with _OPENER.open(http_request, timeout=self.config.timeout_seconds) as response:
                wav: bytes = response.read()
        except urllib.error.HTTPError as exc:
            if exc.code >= 500:
                raise TransientError(f"VieNeu TTS failed with HTTP {exc.code}") from exc
            raise PermanentError(
                "provider_request_failed", f"VieNeu TTS rejected the request with HTTP {exc.code}"
            ) from exc
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            # URLError and socket timeouts are OSErrors: the service is down, slow or unreachable.
            raise TransientError(f"VieNeu TTS connection failed: {type(exc).__name__}") from exc
        abort.check()
        return wav


def config_from_env() -> VieneuConfig:
    base_url = os.environ.get("VIENEU_TTS_BASE_URL", "").strip().rstrip("/")
    if not base_url:
        raise RuntimeError("SPEECH_PROVIDER=vieneu requires VIENEU_TTS_BASE_URL")
    female = (
        os.environ.get("VIENEU_TTS_FEMALE_VOICE", DEFAULT_VIENEU_FEMALE_VOICE).strip()
        or DEFAULT_VIENEU_FEMALE_VOICE
    )
    male = (
        os.environ.get("VIENEU_TTS_MALE_VOICE", DEFAULT_VIENEU_MALE_VOICE).strip()
        or DEFAULT_VIENEU_MALE_VOICE
    )
    try:
        timeout = float(
            os.environ.get("VIENEU_TTS_TIMEOUT_SECONDS", "").strip()
            or DEFAULT_VIENEU_TIMEOUT_SECONDS
        )
    except ValueError as exc:
        raise RuntimeError("VIENEU_TTS_TIMEOUT_SECONDS must be a number") from exc
    if timeout <= 0:
        raise RuntimeError("VIENEU_TTS_TIMEOUT_SECONDS must be positive")
    return VieneuConfig(base_url, female, male, timeout)
