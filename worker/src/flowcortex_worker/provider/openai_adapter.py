"""Provider adapter for OpenAI's Chat Completions API and any OpenAI-compatible endpoint
(Azure OpenAI, an internal proxy). Picks structured-output JSON Schema so the model returns the
product script fields directly — no second parse pass.

The adapter is conversation-blind: every call rebuilds the message list from the immutable
product payload. Prompt content, response body and the API key never leave this file's logging
boundary, and the worker redaction rule is enforced by the runtime logger (see
:mod:`flowcortex_worker.telemetry`).
"""

from __future__ import annotations

import base64
import json
import logging
import os
import time
import urllib.request
from collections.abc import Callable
from dataclasses import dataclass
from typing import Any, TypeVar

from ..errors import PermanentError, TransientError
from .adapter import (
    Abort,
    ScriptAbort,
    SpeechArtifact,
    SpeechIdentity,
    SpeechRequest,
    StoryboardArtifact,
    StoryboardRequest,
    VendorProbe,
    VideoAbort,
    VideoArtifact,
    VideoIdentity,
    VideoRequest,
)
from .contracts.provider_job import AdVideoPayload
from .openai_parsing import (
    _accept_shortened_script,
    _build_shorten_prompt,
    _decode_json_object,
    _extract_choice_result,
    _script_within_limit,
    _shorten_budget,
    _validate_script_response,
    _validate_storyboard_response,
)
from .openai_transport import (
    _MAX_ERROR_BODY_BYTES as _MAX_ERROR_BODY_BYTES,
)
from .openai_transport import (
    _AttemptFailure,
    _classify_failure,
    _fetch_http_payload,
    _reraise_unwrapped,
    _resolve_fallback_timeout,
    _resolve_primary_timeout,
)
from .prompts.templates import MC_STORYBOARD_SYSTEM_PROMPT, scene_setting_instruction
from .replicate_client import image_mime as _image_mime

log = logging.getLogger("flowcortex_provider_worker.openai")

PROVIDER_OPENAI = "openai"

# Script-only today; TTS uses OpenAI's audio/speech endpoint and lives behind a different
# capability.
_OPENAI_SCRIPT_MODEL = os.environ.get("FLOWCORTEX_PROVIDER_SCRIPT_MODEL", "gpt-4o-mini")
# Default keeps the OpenAI endpoint. Set to a different `https://.../v1` URL to route through an
# OpenAI-compatible proxy (e.g. https://llm-proxy.example/v1); the worker still sends the standard
# `Authorization: Bearer` header.
_OPENAI_BASE_URL = os.environ.get("FLOWCORTEX_PROVIDER_BASE_URL") or "https://api.openai.com/v1"
# OpenAI or a proxy may sit behind a slow upstream — keep a generous read timeout so the broker's
# lease runs out, not the urllib call. The broker still owns redelivery on transient I/O.
_REQUEST_TIMEOUT_SECONDS = float(os.environ.get("FLOWCORTEX_PROVIDER_TIMEOUT_SECONDS", "60"))
_JSON_OBJECT_RESPONSE_FORMAT: dict[str, Any] = {"type": "json_object"}
_VIDEO_NOT_IMPLEMENTED = "OpenAI video generation is not implemented"

T = TypeVar("T")

# No maxLength in the schemas below: the length limits are checked after parsing, because
# local grammar engines crash on a large maxLength.
_SCRIPT_SCHEMA_NAME = "ad_video_script_v1"
_SCRIPT_RESPONSE_FORMAT: dict[str, Any] = {
    "type": "json_schema",
    "json_schema": {
        "name": _SCRIPT_SCHEMA_NAME,
        "strict": True,
        "schema": {
            "type": "object",
            "additionalProperties": False,
            "required": ["script"],
            "properties": {
                "script": {
                    "type": "string",
                    "minLength": 1,
                    "description": (
                        "Vietnamese ad script: hook, benefits derived only from "
                        "confirmed inputs, and the call-to-action."
                    ),
                }
            },
        },
    },
}

_STORYBOARD_RESPONSE_FORMAT: dict[str, Any] = {
    "type": "json_schema",
    "json_schema": {
        "name": "ad_video_storyboard_v1",
        "strict": True,
        "schema": {
            "type": "object",
            "additionalProperties": False,
            "required": ["scene1Prompt", "scene2Prompt"],
            "properties": {
                "scene1Prompt": {"type": "string", "minLength": 1},
                "scene2Prompt": {"type": "string", "minLength": 1},
            },
        },
    },
}

_STORYBOARD_SYSTEM_PROMPT = (
    "You are an expert commercial visual director for luxury vertical (9:16) showroom product "
    "videos. Convert the approved Vietnamese script and ALL attached product reference images "
    "(1 to 3 photos) into a seamless, high-energy continuous 10-second showroom master shot "
    "(`scene1Prompt`) plus a matching hero close-up fallback prompt (`scene2Prompt`).\n\n"
    "VISUAL CONTINUITY & ORIENTATION (MANDATORY):\n"
    "- Treat ALL attached product photos as absolute visual ground truth for silhouette, colors, "
    "dials, logos, materials, and hardware. Never invent unrelated accessories.\n"
    "- SETTING (first match wins): (1) any TARGET ENVIRONMENT PRESET or user note; (2) an "
    "attached background/environment photo; (3) the setting of the FIRST product photo: describe "
    "its background, surface, color palette, light direction, and brightness explicitly, and open "
    "the shot on that photo's composition unless several variants are staged; in case (3) NEVER "
    "replace a bright photo setting with a dark one. Only when NO photo is attached, use a "
    "pitch-dark luxury gallery with overhead "
    "circular ceiling spotlight beams, matte black cylindrical pedestals with thin glowing white "
    "LED rings, and deep dark architectural shadows.\n"
    "- PRODUCT DESCRIPTION: Both prompts must name the product type and state what the photos "
    "show: main colors, body shape, stand/base/cap/strap or equivalent, logo placement and shape "
    "(never its lettering), and, for a product with a screen, the picture on its screen (the one "
    "in the FIRST product photo, unchanged for the whole shot). NEVER add a logo, port, picture, "
    "or accessory that no photo shows.\n"
    "- VISIBLE SIDES ONLY: Show ONLY sides visible in the attached photos. If no photo shows the "
    "back, neither the camera nor the product turns to it: the camera glides to a 45-degree "
    "front-quarter view at most and returns, both prompts state that the front face always faces "
    "the camera, and neither uses 'continuous rotation', 'turntable', 'orbit', or 'side profile'. "
    "Go wider only when a photo shows the straight side or the back, up to that photo's angle.\n"
    "- Always keep every product oriented UPRIGHT and RIGHT-SIDE UP facing the camera (never "
    "upside down, never inverted on a wrist, no hands obscuring or twisting the face/logo).\n"
    "- HERO FRONT-FACE PRIORITY: Keep the product's primary front face (watch dial/screen, "
    "bottle label, logo, front contour) prominently visible throughout the shot. NEVER linger "
    "on the rear, clasp, strap back, or empty gap between pedestals during transitions.\n"
    "- Rest every product firmly on a solid pedestal or surface matching the setting with crisp "
    "grounded contact shadows directly beneath its base — NEVER floating in mid-air.\n\n"
    "CONTINUOUS 10-SECOND MASTER SHOT CHOREOGRAPHY FOR `scene1Prompt` (INSPECT ALL IMAGES):\n"
    "Write `scene1Prompt` (75-120 English words) as ONE fluid, uninterrupted 10-second camera "
    "journey with explicit temporal pacing cues ('First 2.5 seconds...', 'From 2.5 to 5 "
    "seconds...', 'From 5 to 10 seconds...'):\n"
    "  * SINGLE PRODUCT IMAGE (1 photo provided):\n"
    "    - First 2.5 seconds: The setting's own light illuminates the upright product on a "
    "pedestal or surface matching the setting; brisk smooth dolly-in to a crisp front close-up.\n"
    "    - From 2.5 to 5.5 seconds: Glide around a sharp 45-degree front-quarter macro angle "
    "tracing the edges, front details, and surface texture the photo shows.\n"
    "    - From 5.5 to 10 seconds: Pull back smoothly as the product rotates slightly in "
    "place to a centered front hero pose, punctuated by a crisp optical lens flare glint.\n"
    "  * MULTIPLE COLORWAYS OR FINISH VARIANTS (2-3 photos in different colors):\n"
    "    - CRITICAL ANTI-MORPHING RULE: Stage each variant on its OWN physically separate "
    "pedestal or spot matching the setting chosen above, with clear empty space between "
    "them — NEVER morph, transform, or merge one variant into another.\n"
    "    - If 2 colorways:\n"
    "      · First 2.5 seconds: The setting's own light illuminates the FIRST variant facing "
    "forward on the front-left pedestal/spot (with the SECOND variant staggered slightly "
    "behind-right on its own separate pedestal/spot, also facing forward); brisk dolly-in to "
    "Variant 1's front face and hero details.\n"
    "      · From 2.5 to 5 seconds: Brisk diagonal camera glide and rack-focus (< 0.5s pass "
    "past Variant 1's softly blurred foreground edge) landing directly on the FRONT FACE and "
    "sharp 3/4 front macro angle of the SECOND variant on its separate right pedestal/spot — never "
    "lingering on rear straps, clasps, or empty gaps.\n"
    "      · From 5 to 10 seconds: Smooth pull-back revealing BOTH separate pedestals/spots side "
    "by side in perfect symmetry as BOTH upright front-facing variants rotate gently in unison "
    "into centered front hero poses, catching a crisp optical lens flare glint.\n"
    "    - If 3 colorways:\n"
    "      · First 2 seconds: Brisk dolly-in onto the FRONT FACE of the FIRST variant on the "
    "front-left pedestal/spot.\n"
    "      · From 2 to 6 seconds: Brisk diagonal glides and rack-focus passes (< 0.5s each) "
    "directly from Variant 1's front face to Variant 2's front face and Variant 3's front face "
    "on separate staggered pedestals/spots — never lingering on backs, clasps, or empty gaps.\n"
    "      · From 6 to 10 seconds: Smooth pull-back revealing ALL THREE separate pedestals/spots "
    "in a balanced front-facing arc rotating gently in unison with a crisp optical lens flare.\n"
    "  * MULTIPLE ANGLES OF THE SAME PRODUCT (2-3 photos showing front, side, back, or details):\n"
    "    - First 2.5 seconds: Brisk dolly-in onto the upright product in the setting's own light.\n"
    "    - From 2.5 to 6 seconds: Smooth macro glide to a front-quarter view and back toward the "
    "front, the front face always toward the camera, revealing the edges and details the photos "
    "show.\n"
    "    - From 6 to 10 seconds: Pull back gently into a balanced centered front hero packshot "
    "with a subtle optical lens flare glint.\n\n"
    "SECONDARY PROMPT (`scene2Prompt`, 45-65 English words):\n"
    "- Provide a distinct cohesive showroom macro hero packshot in the exact same lighting and "
    "setting for backward-compatible two-clip callers.\n\n"
    "STRICT PROHIBITIONS:\n"
    "- NEVER mention text, graphics, or UI elements ('text', 'caption', 'subtitle', 'CTA', "
    "'overlay', 'watermark', 'font', 'price tag', 'button', 'no text') anywhere in prompts.\n"
    "- Do not mention voice, speech, sound effects, or music.\n"
    "- Return only one valid JSON object with exactly two distinct string fields: "
    "`scene1Prompt` and `scene2Prompt`."
)

_SYSTEM_PROMPT = (
    "You are an expert Vietnamese commercial copywriter for luxury 10-second vertical showroom ads "
    "(TikTok, Reels, Shorts).\n"
    "Write a crisp, high-impact Vietnamese voice-over script structured in TWO balanced beats "
    "(Beat 1 for Scene 1: 0-5s; Beat 2 for Scene 2: 5-10s).\n\n"
    "OUTPUT FORMAT:\n"
    "- Return ONLY a valid JSON object with exactly one string field: `script`.\n"
    "- Do not include markdown, explanations, or extra fields.\n\n"
    "TWO-BEAT SCRIPT STRUCTURE (MAXIMUM 2 SENTENCES TOTAL):\n"
    "1. BEAT 1 (Scene 1, 0-5s — 9 to 13 words): Open with a compelling hook or the SINGLE "
    "strongest standout benefit/desire (do NOT open with a dry list of raw specs or long model "
    "codes).\n"
    "2. BEAT 2 (Scene 2, 5-10s — 9 to 13 words): Product name + ONE decisive benefit (plus every "
    "explicitly provided price and promotion — include both when both are given) + the exact CTA "
    "(or a natural short Vietnamese CTA like 'Khám phá ngay!' if none provided).\n\n"
    "TTS-FRIENDLY VIETNAMESE & DURATION RULES:\n"
    "- Target 18-26 Vietnamese whitespace-separated words in total (~7.5 to 9.2 seconds spoken).\n"
    "- Select at most TWO strongest selling points — never cram 4-5 technical specs into 10s.\n"
    "- Avoid stacking multiple English abbreviations or decimal units back-to-back so Vietnamese "
    "TTS sounds effortless and premium.\n"
    "- Use at most 2 sentences total so TTS does not insert choppy mid-sentence pauses.\n"
    "- No emojis, hashtags, stage directions, or timestamps.\n\n"
    "FACTUAL ACCURACY:\n"
    "- Use ONLY product information explicitly provided in the input and visible details from the "
    "attached product photos. Never invent features, materials, prices, discounts, or guarantees.\n"
    "- If a CTA is provided, preserve it verbatim."
)

_SCRIPT_FALLBACK_SCHEMA_INSTRUCTIONS = (
    "\n\nSTRICT JSON SCHEMA CONTRACT:\n"
    '- Return ONLY a single valid JSON object matching: {"script": "<non-empty Vietnamese '
    'string, max 8000 chars>"}.\n'
    "- Required keys: `script` only. Do not include additional properties, markdown fences, "
    "or commentary."
)

_STORYBOARD_FALLBACK_SCHEMA_INSTRUCTIONS = (
    "\n\nSTRICT JSON SCHEMA CONTRACT:\n"
    '- Return ONLY a single valid JSON object matching: {"scene1Prompt": "<non-empty English '
    'string, max 2500 chars>", "scene2Prompt": "<non-empty English string, max 2500 chars>"}.\n'
    "- Required keys: `scene1Prompt` and `scene2Prompt` only. Both prompts must be distinct. "
    "Do not include additional properties, markdown fences, or commentary."
)


@dataclass(frozen=True)
class OpenAIConfig:
    """Capability-scoped OpenAI-compatible endpoint configuration."""

    api_key: str
    base_url: str = _OPENAI_BASE_URL
    model: str = _OPENAI_SCRIPT_MODEL
    fallback_model: str | None = None

    def __post_init__(self) -> None:
        model = self.model.strip()
        object.__setattr__(self, "model", model)
        raw_fallback = self.fallback_model.strip() if self.fallback_model is not None else ""
        normalized = raw_fallback if raw_fallback and raw_fallback != model else None
        object.__setattr__(self, "fallback_model", normalized)


@dataclass(frozen=True)
class OpenAIProviderAdapter:
    """Sends a Chat Completions request with structured-output JSON Schema.

    Hand-rolled over `urllib`: only `choices[0].message.content` is read, so extra fields from
    OpenAI-compatible proxies cannot break parsing.
    """

    config: OpenAIConfig

    def generate_script(
        self,
        payload: AdVideoPayload,
        reference_image: bytes | None = None,
        *,
        abort: ScriptAbort | None = None,
        deadline_monotonic: float | None = None,
    ) -> str:
        user_content = self._user_content(payload, reference_image)
        script = self._run_with_fallback(
            operation="generate_script",
            system_prompt=_SYSTEM_PROMPT,
            fallback_schema_instructions=_SCRIPT_FALLBACK_SCHEMA_INSTRUCTIONS,
            user_content=user_content,
            response_format=_SCRIPT_RESPONSE_FORMAT,
            validate=_validate_script_response,
            temperature=0.4,
            abort=abort,
            deadline_monotonic=deadline_monotonic,
        )
        return self._shorten_script_if_needed(
            script,
            payload,
            abort=abort,
            deadline_monotonic=deadline_monotonic,
        )

    def _shorten_script_if_needed(
        self,
        script: str,
        payload: AdVideoPayload,
        *,
        abort: ScriptAbort | None = None,
        deadline_monotonic: float | None = None,
    ) -> str:
        is_mc = payload.templateId == "mc-v1"
        if _script_within_limit(script, is_mc):
            return script
        budget = _shorten_budget(deadline_monotonic)
        if budget is None:
            return script
        shorten_timeout, shorten_deadline = budget
        prompt = _build_shorten_prompt(script, payload, is_mc)
        try:
            shortened = self._run_with_fallback(
                operation="generate_script_shorten",
                system_prompt=_SYSTEM_PROMPT,
                fallback_schema_instructions=_SCRIPT_FALLBACK_SCHEMA_INSTRUCTIONS,
                user_content=prompt,
                response_format=_SCRIPT_RESPONSE_FORMAT,
                validate=_validate_script_response,
                temperature=0.2,
                abort=abort,
                deadline_monotonic=shorten_deadline,
                max_timeout_seconds=shorten_timeout,
            )
            return _accept_shortened_script(script, shortened, payload.cta, is_mc)
        except (PermanentError, TransientError):
            log.warning("Script auto-shorten failed; returning original draft")
            return script

    def generate_storyboard(
        self,
        request: StoryboardRequest,
        reference_image: bytes | None = None,
        *,
        reference_images: tuple[bytes, ...] = (),
        abort: ScriptAbort | None = None,
        deadline_monotonic: float | None = None,
    ) -> StoryboardArtifact:
        images = reference_images or ((reference_image,) if reference_image is not None else ())
        system_prompt = (
            MC_STORYBOARD_SYSTEM_PROMPT
            if request.template_id == "mc-v1"
            else _STORYBOARD_SYSTEM_PROMPT
        )
        script_text = request.script
        if request.mc_hook_script and request.product_close_script:
            script_text = (
                f"Scene 1 (MC Hook): {request.mc_hook_script}\n"
                f"Scene 2 (Product Close): {request.product_close_script}"
            )
        directive = scene_setting_instruction(request.scene_preset, request.scene_note)
        if directive:
            script_text = f"{script_text}\n\n{directive}"
        if len(images) >= 2:
            script_text = (
                f"{script_text}\n\n"
                "If a background/environment photo is attached alongside the product photos, "
                "incorporate its setting, lighting, and surface textures into both scenes."
            )
        user_content = self._storyboard_user_content(script_text, images, request.reference_roles)
        return self._run_with_fallback(
            operation="generate_storyboard",
            system_prompt=system_prompt,
            fallback_schema_instructions=_STORYBOARD_FALLBACK_SCHEMA_INSTRUCTIONS,
            user_content=user_content,
            response_format=_STORYBOARD_RESPONSE_FORMAT,
            validate=_validate_storyboard_response,
            temperature=0.35,
            abort=abort,
            deadline_monotonic=deadline_monotonic,
        )

    def speech_identity(self) -> SpeechIdentity:
        raise PermanentError(
            "provider_capability_unavailable",
            "OpenAI speech generation is not implemented",
        )

    def generate_speech(self, request: SpeechRequest, abort: Abort) -> SpeechArtifact:
        raise PermanentError(
            "provider_capability_unavailable",
            "OpenAI speech generation is not implemented",
        )

    def video_identity(self) -> VideoIdentity:
        raise PermanentError("provider_capability_unavailable", _VIDEO_NOT_IMPLEMENTED)

    def submit_video(self, request: VideoRequest) -> str:
        raise PermanentError("provider_capability_unavailable", _VIDEO_NOT_IMPLEMENTED)

    def await_video(self, task_id: str, abort: VideoAbort) -> VideoArtifact:
        raise PermanentError("provider_capability_unavailable", _VIDEO_NOT_IMPLEMENTED)

    def probe_video(self, task_id: str) -> VendorProbe:
        raise PermanentError("provider_capability_unavailable", _VIDEO_NOT_IMPLEMENTED)

    def vendor_scope(self) -> dict[str, str]:
        raise PermanentError("provider_capability_unavailable", _VIDEO_NOT_IMPLEMENTED)

    def _dispatch_request(
        self,
        *,
        model: str,
        system_prompt: str,
        user_content: str | list[dict[str, Any]],
        response_format: dict[str, Any],
        temperature: float,
        attempt_timeout: float,
        abort: ScriptAbort | None,
        deadline_monotonic: float | None,
        bounded: bool,
    ) -> dict[str, Any]:
        if not bounded:
            return self._request_json(
                model=model,
                system_prompt=system_prompt,
                user_message=user_content,
                response_format=response_format,
                temperature=temperature,
                timeout=attempt_timeout,
            )
        attempt_deadline = time.monotonic() + attempt_timeout
        if deadline_monotonic is not None:
            attempt_deadline = min(attempt_deadline, deadline_monotonic)
        return self._request_json(
            model=model,
            system_prompt=system_prompt,
            user_message=user_content,
            response_format=response_format,
            temperature=temperature,
            timeout=attempt_timeout,
            abort=abort,
            attempt_deadline=attempt_deadline,
        )

    def _run_with_fallback(
        self,
        *,
        operation: str,
        system_prompt: str,
        fallback_schema_instructions: str,
        user_content: str | list[dict[str, Any]],
        response_format: dict[str, Any],
        validate: Callable[[dict[str, Any]], T],
        temperature: float,
        abort: ScriptAbort | None,
        deadline_monotonic: float | None,
        max_timeout_seconds: float | None = None,
    ) -> T:
        if abort is not None:
            abort.check()
        fallback_model = self.config.fallback_model
        bounded = max_timeout_seconds is not None
        primary_timeout = _resolve_primary_timeout(
            fallback_model, deadline_monotonic, max_timeout_seconds, _REQUEST_TIMEOUT_SECONDS
        )
        try:
            result = self._dispatch_request(
                model=self.config.model,
                system_prompt=system_prompt,
                user_content=user_content,
                response_format=response_format,
                temperature=temperature,
                attempt_timeout=primary_timeout,
                abort=abort,
                deadline_monotonic=deadline_monotonic,
                bounded=bounded,
            )
            return validate(result)
        except Exception as exc:
            fallback_timeout, reason = self._prepare_fallback(
                exc=exc,
                fallback_model=fallback_model,
                operation=operation,
                abort=abort,
                deadline_monotonic=deadline_monotonic,
                max_timeout_seconds=max_timeout_seconds,
            )

        try:
            fallback_result = self._dispatch_request(
                model=fallback_model,  # type: ignore[arg-type]
                system_prompt=system_prompt + fallback_schema_instructions,
                user_content=user_content,
                response_format=_JSON_OBJECT_RESPONSE_FORMAT,
                temperature=temperature,
                attempt_timeout=fallback_timeout,
                abort=abort,
                deadline_monotonic=deadline_monotonic,
                bounded=bounded,
            )
            validated = validate(fallback_result)
        except _AttemptFailure as failure:
            raise failure.error from failure.__cause__
        log.info(
            "provider fallback succeeded",
            extra={
                "primaryModel": self.config.model,
                "fallbackModel": fallback_model,
                "fallbackReason": reason,
                "providerOperation": operation,
            },
        )
        return validated

    def _prepare_fallback(
        self,
        *,
        exc: Exception,
        fallback_model: str | None,
        operation: str,
        abort: ScriptAbort | None,
        deadline_monotonic: float | None,
        max_timeout_seconds: float | None,
    ) -> tuple[float, str]:
        if fallback_model is None:
            _reraise_unwrapped(exc)
        allow, reason = _classify_failure(exc)
        if not allow:
            _reraise_unwrapped(exc)
        if abort is not None:
            abort.check()
        fallback_timeout = _resolve_fallback_timeout(
            deadline_monotonic, max_timeout_seconds, _REQUEST_TIMEOUT_SECONDS
        )
        if fallback_timeout is None:
            log.warning(
                "provider fallback skipped due to insufficient remaining budget",
                extra={
                    "primaryModel": self.config.model,
                    "fallbackModel": fallback_model,
                    "fallbackReason": reason,
                    "providerOperation": operation,
                },
            )
            _reraise_unwrapped(exc)
        log.warning(
            "provider falling back to secondary model",
            extra={
                "primaryModel": self.config.model,
                "fallbackModel": fallback_model,
                "fallbackReason": reason,
                "providerOperation": operation,
            },
        )
        return fallback_timeout, reason

    def _request_json(
        self,
        *,
        model: str,
        system_prompt: str,
        user_message: str | list[dict[str, Any]],
        response_format: dict[str, Any],
        temperature: float,
        timeout: float,
        abort: ScriptAbort | None = None,
        attempt_deadline: float | None = None,
    ) -> dict[str, Any]:
        body = json.dumps({
            "model": model,
            "messages": [
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": user_message},
            ],
            "response_format": response_format,
            "temperature": temperature,
        }).encode()
        url = f"{self.config.base_url.rstrip('/')}/chat/completions"
        request = urllib.request.Request(
            url,
            data=body,
            method="POST",
            headers={
                "Authorization": f"Bearer {self.config.api_key}",
                "Content-Type": "application/json",
            },
        )
        payload_bytes = _fetch_http_payload(
            request,
            timeout=timeout,
            attempt_deadline=attempt_deadline,
            abort=abort,
            model=model,
        )
        parsed = _decode_json_object(payload_bytes)
        return _extract_choice_result(parsed, model)

    @staticmethod
    def _user_message(payload: AdVideoPayload) -> str:
        parts = [
            f"productName: {payload.productName}",
            f"description: {payload.description}",
        ]
        if payload.cta is not None:
            parts.append(f"cta: {payload.cta}")
        if payload.price is not None:
            parts.append(f"price: {payload.price}")
        if payload.promotion is not None:
            parts.append(f"promotion: {payload.promotion}")
        return "\n".join(parts)

    @classmethod
    def _user_content(
        cls, payload: AdVideoPayload, reference_image: bytes | None
    ) -> str | list[dict[str, Any]]:
        text = cls._user_message(payload)
        if reference_image is None:
            return text
        mime = _image_mime(reference_image)
        encoded = base64.b64encode(reference_image).decode("ascii")
        return [
            {
                "type": "text",
                "text": text + "\nUse the attached product image as visual ground truth.",
            },
            {
                "type": "image_url",
                "image_url": {"url": f"data:{mime};base64,{encoded}", "detail": "high"},
            },
        ]

    @classmethod
    def _storyboard_user_content(
        cls,
        script: str,
        reference_images: tuple[bytes, ...],
        reference_roles: tuple[str, ...] = (),
    ) -> str | list[dict[str, Any]]:
        text = f"Approved Vietnamese voice-over:\n{script}"
        if not reference_images:
            return text
        count = len(reference_images)
        instruction = (
            f"{text}\n\n"
            f"MULTI-IMAGE VISUAL GROUND TRUTH (Reference images provided: {count}):\n"
            "1. Inspect ALL attached product photos as visual ground truth.\n"
            "2. Decide whether the photos show multiple color/finish variants, multiple angles "
            "of one colorway, or a single product photo, and follow the matching branch in the "
            "system prompt.\n"
            "3. Follow the exact word-count and choreography rules in the system prompt, and "
            "NEVER mention text, captions, CTA, overlays, or audio."
        )
        content: list[dict[str, Any]] = [{"type": "text", "text": instruction}]
        for index, image_bytes in enumerate(reference_images):
            if index < len(reference_roles):
                role = (
                    "Background environment reference"
                    if reference_roles[index] == "background"
                    else "Product reference"
                )
                content.append({"type": "text", "text": role})
            mime = _image_mime(image_bytes)
            encoded = base64.b64encode(image_bytes).decode("ascii")
            content.append(
                {
                    "type": "image_url",
                    "image_url": {"url": f"data:{mime};base64,{encoded}", "detail": "high"},
                }
            )
        return content


def select_adapter(
    provider: str,
    openai_key: str,
    *,
    base_url: str = _OPENAI_BASE_URL,
    model: str = _OPENAI_SCRIPT_MODEL,
    fallback_model: str | None = None,
) -> OpenAIProviderAdapter:
    """Builds the adapter for `provider`; `openai` requires a key, any other name raises."""
    if provider == PROVIDER_OPENAI:
        if not openai_key:
            raise RuntimeError("OpenAI provider requires OPENAI_API_KEY")
        return OpenAIProviderAdapter(
            OpenAIConfig(
                api_key=openai_key,
                base_url=base_url,
                model=model,
                fallback_model=fallback_model,
            )
        )
    raise ValueError(f"Unknown provider adapter: {provider}")
