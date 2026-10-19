"""Composes a generated vertical clip with approved speech for Product Video."""

from __future__ import annotations

import json
import logging
import os
from collections.abc import Mapping, Sequence
from pathlib import Path
from typing import Any, NamedTuple, TypeGuard

from ..contracts.media_job import MediaJob
from ..errors import PermanentError
from ..runtime import ProcessRunner
from . import HandlerOutcome, OutputFile

log = logging.getLogger(__name__)

PROFILE = "vertical_ad_v1"
VIDEO_NAME = "video.mp4"
MANIFEST_NAME = "manifest.json"
VIDEO_MIME = "video/mp4"
WORDS_KEY = "speech_words"
SUBTITLES_NAME = "subtitles.ass"
# Mirrors contracts/limits.json. Speech above MAX_SPEECH_SECONDS is refused by the backend before
# any clip is made; should a longer one still arrive, the clips stop at MAX_CLIP_STRETCH and the
# last frame is held so the speech is never cut.
MIN_DURATION_SECONDS = 10
MAX_SPEECH_SECONDS = 15
MAX_CLIP_STRETCH = 1.5
CLIP_DURATION_SECONDS = 5
WIDTH = 720
HEIGHT = 1280
FPS = 30
SAMPLE_RATE = 48000
CHANNELS = 2
MAX_IMAGES = 10
MAX_WORDS_PER_LINE = 5
LINE_END_PUNCTUATION = (".", "!", "?", ",")
FONTS_DIR = "/usr/share/fonts/truetype/dejavu"
SUBTITLE_STYLE = "Karaoke"


def _subtitles_enabled(environ: Mapping[str, str]) -> bool:
    return environ.get("PRODUCT_VIDEO_SUBTITLES_ENABLED", "true").strip().lower() != "false"


SUBTITLES_ENABLED = _subtitles_enabled(os.environ)


class _Word(NamedTuple):
    text: str
    start_ms: int
    end_ms: int


def handle(
    job: MediaJob,
    inputs: Mapping[str, Path],
    processes: ProcessRunner,
) -> HandlerOutcome:
    image_count, speech, generated_video_1, generated_video_2, words_input = _validate_inputs(
        job, inputs
    )
    if not speech.is_file() or speech.stat().st_size == 0:
        raise PermanentError("contract_violation", "render_video requires a non-empty speech input")
    for generated_video in (generated_video_1, generated_video_2):
        if not generated_video.is_file() or generated_video.stat().st_size == 0:
            raise PermanentError(
                "contract_violation", "render_video requires two non-empty generated videos"
            )

    speech_ms = _speech_ms(speech, processes)
    target_ms = max(MIN_DURATION_SECONDS * 1000, speech_ms)
    stretch = min(MAX_CLIP_STRETCH, max(1.0, speech_ms / (2 * CLIP_DURATION_SECONDS * 1000)))
    target = f"{target_ms / 1000:.3f}"
    # Frame quantisation of the stretched clips, or speech beyond the stretch cap, leaves the
    # concatenated clips a little short of the target: clone the last frame, then cut exactly.
    hold = target_ms / 1000 - 2 * CLIP_DURATION_SECONDS * stretch + 1

    subtitles = speech.parent / SUBTITLES_NAME
    words, skipped = _subtitle_words(words_input)
    subtitle_words = 0
    if words is not None:
        document, subtitle_words = _karaoke(words, target_ms)
        if subtitle_words == 0:
            skipped = "invalid word timings"
        else:
            subtitles.write_text(document, encoding="utf-8")
    video = speech.parent / VIDEO_NAME

    def compose(burn: str) -> bool:
        completed = processes.run(
            [
                "ffmpeg",
                "-nostdin",
                "-hide_banner",
                "-loglevel",
                "error",
                "-y",
                "-i",
                str(generated_video_1),
                "-i",
                str(generated_video_2),
                "-i",
                str(speech),
                "-filter_complex",
                f"{_clip_chain(0, stretch)};"
                f"{_clip_chain(1, stretch)};"
                f"[v0][v1]concat=n=2:v=1:a=0,fps={FPS},"
                f"tpad=stop_mode=clone:stop_duration={hold:.3f},"
                f"trim=duration={target},setpts=PTS-STARTPTS{burn}[v];"
                f"[2:a]aresample={SAMPLE_RATE},"
                f"aformat=sample_rates={SAMPLE_RATE}:channel_layouts=stereo,"
                f"apad=whole_dur={target},atrim=duration={target},asetpts=PTS-STARTPTS[a]",
                "-map",
                "[v]",
                "-map",
                "[a]",
                "-t",
                target,
                "-c:v",
                "libx264",
                "-preset",
                "fast",
                "-pix_fmt",
                "yuv420p",
                "-r",
                str(FPS),
                "-c:a",
                "aac",
                "-b:a",
                "128k",
                "-ar",
                str(SAMPLE_RATE),
                "-ac",
                str(CHANNELS),
                "-map_metadata",
                "-1",
                "-movflags",
                "+faststart",
                str(video),
            ]
        )
        if completed.returncode != 0 or not video.is_file() or video.stat().st_size == 0:
            video.unlink(missing_ok=True)
            return False
        return True

    composed = False
    if skipped is None:
        burn = f",ass=filename={_filter_value(str(subtitles))}:fontsdir={_filter_value(FONTS_DIR)}"
        try:
            composed = compose(burn)
        finally:
            subtitles.unlink(missing_ok=True)
        # The subtitles must never cost the video: a file libass or ffmpeg refuses is treated
        # like any other unusable timing file and the video is composed again without it.
        if not composed:
            skipped = "invalid word timings"
    if skipped is not None:
        log.warning("subtitles skipped: %s", skipped)
        composed = compose("")
    if not composed:
        raise PermanentError(
            "contract_violation",
            "the generated Product Video could not be composed",
        )

    duration_seconds = _verify_video(video, processes, target_ms)

    clip_stretch = round(stretch, 4)
    manifest = {
        "aspectRatio": "9:16",
        "clipStretch": clip_stretch,
        "durationSeconds": duration_seconds,
        "height": HEIGHT,
        "imageCount": image_count,
        "profile": PROFILE,
        "renderer": "generated_clip",
        "subtitles": skipped is None,
        "width": WIDTH,
    }
    outcome: dict[str, Any] = {
        "speechMs": speech_ms,
        "targetMs": target_ms,
        "clipStretch": clip_stretch,
    }
    if skipped is None:
        outcome["subtitleWords"] = subtitle_words
    else:
        outcome["subtitlesSkipped"] = skipped
    log.info("product video rendered", extra=outcome)
    encoded_manifest = json.dumps(
        manifest,
        ensure_ascii=True,
        separators=(",", ":"),
        sort_keys=True,
    ).encode()
    return HandlerOutcome(
        data=manifest,
        files=[
            OutputFile(VIDEO_NAME, VIDEO_MIME, video),
            OutputFile(MANIFEST_NAME, "application/json", encoded_manifest),
        ],
    )


def _clip_chain(index: int, stretch: float) -> str:
    return (
        f"[{index}:v]scale={WIDTH}:{HEIGHT}:force_original_aspect_ratio=decrease,"
        f"pad={WIDTH}:{HEIGHT}:(ow-iw)/2:(oh-ih)/2:black,setsar=1,"
        f"fps={FPS},tpad=stop_mode=clone:stop_duration={CLIP_DURATION_SECONDS},"
        f"trim=duration={CLIP_DURATION_SECONDS},setpts=(PTS-STARTPTS)*{stretch}[v{index}]"
    )


def _filter_value(value: str) -> str:
    """Escapes a filter option value, then the filtergraph around it (two ffmpeg quoting levels)."""
    for special in ("\\", "'", ":"):
        value = value.replace(special, "\\" + special)
    for special in ("\\", "'", "[", "]", ",", ";"):
        value = value.replace(special, "\\" + special)
    return value


def _speech_ms(speech: Path, processes: ProcessRunner) -> int:
    completed = processes.run(
        [
            "ffprobe",
            "-v",
            "error",
            "-show_entries",
            "format=duration",
            "-of",
            "json",
            str(speech),
        ]
    )
    try:
        if completed.returncode != 0:
            raise ValueError
        speech_ms = round(float(json.loads(completed.stdout)["format"]["duration"]) * 1000)
        if speech_ms <= 0:
            raise ValueError
    except (KeyError, TypeError, ValueError) as exc:
        raise PermanentError(
            "contract_violation", "the speech input could not be measured"
        ) from exc
    return speech_ms


def _subtitle_words(words_input: Path | None) -> tuple[list[_Word] | None, str | None]:
    """The words to burn in, or why the video goes without subtitles."""
    if not SUBTITLES_ENABLED:
        return None, "disabled"
    if words_input is None:
        return None, "no word timings"
    try:
        words = _parse_words(words_input.read_bytes())
    except (ValueError, RecursionError):
        return None, "invalid word timings"
    if not words:
        return None, "no word timings"
    return words, None


def _parse_words(raw: bytes) -> list[_Word]:
    """Reads `[{"text","startMs","endMs"}, ...]`; raises ValueError without quoting any word."""
    loaded = json.loads(raw)
    if not isinstance(loaded, list):
        raise ValueError("word timings are not an array")
    words: list[_Word] = []
    for item in loaded:
        if not isinstance(item, dict):
            raise ValueError("a word timing is not an object")
        text = item.get("text")
        start = item.get("startMs")
        end = item.get("endMs")
        if not isinstance(text, str) or not text.strip():
            raise ValueError("a word has no text")
        if not _is_int(start) or not _is_int(end) or not 0 <= start < end:
            raise ValueError("a word has an invalid interval")
        if words and start <= words[-1].start_ms:
            raise ValueError("word starts are not ascending")
        words.append(_Word(" ".join(text.split()), start, end))
    return words


def _is_int(value: object) -> TypeGuard[int]:
    return isinstance(value, int) and not isinstance(value, bool)


def _karaoke(words: Sequence[_Word], target_ms: int) -> tuple[str, int]:
    """An ASS document with one karaoke line per group of words, and how many words it shows."""
    visible: list[_Word] = []
    for word in words:
        if word.start_ms >= target_ms:
            break
        visible.append(word._replace(end_ms=min(word.end_ms, target_ms)))

    lines: list[list[_Word]] = []
    current: list[_Word] = []
    for word in visible:
        current.append(word)
        if len(current) == MAX_WORDS_PER_LINE or word.text.endswith(LINE_END_PUNCTUATION):
            lines.append(current)
            current = []
    if current:
        lines.append(current)

    events = []
    for line in lines:
        parts = []
        for position, word in enumerate(line):
            until = line[position + 1].start_ms if position + 1 < len(line) else word.end_ms
            parts.append(f"{{\\kf{_cs(until) - _cs(word.start_ms)}}}{_ass_text(word.text)}")
        events.append(
            f"Dialogue: 0,{_timestamp(line[0].start_ms)},{_timestamp(line[-1].end_ms)},"
            f"{SUBTITLE_STYLE},{' '.join(parts)}"
        )

    # PrimaryColour is the spoken (filled) part, SecondaryColour the part not yet spoken.
    document = (
        "[Script Info]\n"
        "ScriptType: v4.00+\n"
        f"PlayResX: {WIDTH}\n"
        f"PlayResY: {HEIGHT}\n"
        "ScaledBorderAndShadow: yes\n"
        "\n"
        "[V4+ Styles]\n"
        "Format: Name,Fontname,Fontsize,PrimaryColour,SecondaryColour,OutlineColour,BackColour,"
        "Bold,Outline,Shadow,Alignment,MarginV\n"
        f"Style: {SUBTITLE_STYLE},DejaVu Sans,52,&H00FFFFFF,&H80FFFFFF,&H00000000,&H00000000,"
        "-1,3,0,2,200\n"
        "\n"
        "[Events]\n"
        "Format: Layer,Start,End,Style,Text\n" + "".join(f"{event}\n" for event in events)
    )
    return document, len(visible)


def _cs(ms: int) -> int:
    return (ms + 5) // 10


def _timestamp(ms: int) -> str:
    cs = _cs(ms)
    return f"{cs // 360000}:{cs // 6000 % 60:02d}:{cs // 100 % 60:02d}.{cs % 100:02d}"


def _ass_text(text: str) -> str:
    # libass has no escape for a backslash ("\\" shows two); a word joiner after it keeps it
    # literal so "\N", "\h" or "\{" in a word never act as override codes.
    return text.replace("\\", "\\⁠").replace("{", "\\{").replace("}", "\\}")


def _validate_inputs(
    job: MediaJob, inputs: Mapping[str, Path]
) -> tuple[int, Path, Path, Path, Path | None]:
    if job.params.get("profile") != PROFILE:
        raise PermanentError(
            "contract_violation",
            f"render_video requires profile {PROFILE!r}",
        )

    keys = [ref.key for ref in job.inputs]
    if len(keys) != len(set(keys)):
        raise PermanentError("contract_violation", "render_video input keys must be unique")

    image_keys = [key for key in keys if key.startswith("image_")]
    expected_images = [f"image_{position}" for position in range(1, len(image_keys) + 1)]
    required_keys = {
        *expected_images,
        "speech",
        "generated_video_1",
        "generated_video_2",
    }
    if not 1 <= len(image_keys) <= MAX_IMAGES:
        raise PermanentError(
            "contract_violation",
            f"render_video requires 1-{MAX_IMAGES} ordered images",
        )
    declared = set(keys)
    if image_keys != expected_images or not required_keys <= declared <= {
        *required_keys,
        WORDS_KEY,
    }:
        raise PermanentError(
            "contract_violation",
            "render_video requires contiguous images, speech and two generated videos",
        )
    if set(inputs) != declared:
        raise PermanentError(
            "contract_violation",
            "render_video resolved inputs do not match the declared inputs",
        )
    return (
        len(image_keys),
        inputs["speech"],
        inputs["generated_video_1"],
        inputs["generated_video_2"],
        inputs.get(WORDS_KEY),
    )


def _verify_video(video: Path, processes: ProcessRunner, target_ms: int) -> float:
    completed = processes.run(
        [
            "ffprobe",
            "-v",
            "error",
            "-show_entries",
            "stream=codec_type,codec_name,width,height,pix_fmt,r_frame_rate,sample_rate,channels"
            ":format=duration",
            "-of",
            "json",
            str(video),
        ]
    )
    if completed.returncode != 0:
        raise PermanentError("contract_violation", "the rendered video failed media verification")
    try:
        probe = json.loads(completed.stdout)
        streams = probe["streams"]
        duration = float(probe["format"]["duration"])
        video_streams = [stream for stream in streams if stream.get("codec_type") == "video"]
        audio_streams = [stream for stream in streams if stream.get("codec_type") == "audio"]
        valid_video = len(video_streams) == 1 and (
            video_streams[0].get("codec_name"),
            video_streams[0].get("width"),
            video_streams[0].get("height"),
            video_streams[0].get("pix_fmt"),
            video_streams[0].get("r_frame_rate"),
        ) == ("h264", WIDTH, HEIGHT, "yuv420p", f"{FPS}/1")
        valid_audio = len(audio_streams) == 1 and (
            audio_streams[0].get("codec_name"),
            audio_streams[0].get("sample_rate"),
            audio_streams[0].get("channels"),
        ) == ("aac", str(SAMPLE_RATE), CHANNELS)
        valid_duration = abs(duration - target_ms / 1000) <= 0.1
        if not valid_video or not valid_audio or not valid_duration:
            raise ValueError
    except (KeyError, TypeError, ValueError, json.JSONDecodeError) as exc:
        raise PermanentError(
            "contract_violation", "the rendered video does not meet the Product Video contract"
        ) from exc
    return round(duration, 3)
