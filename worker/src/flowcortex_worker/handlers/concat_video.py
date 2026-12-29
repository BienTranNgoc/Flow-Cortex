"""`concat_video`: normalises `clip_1 … clip_N` to one frame format and joins them into an MP4.
A clip named by `cards` is a still picture, shown with a slow zoom under its text."""

from __future__ import annotations

import logging
import math
from collections.abc import Mapping, Sequence
from pathlib import Path
from typing import Any

from ..assembly.duration import plan, resolve_policy
from ..assembly.inputs import numbered
from ..captions.card import FONT, build_card, font_dir
from ..captions.fonts import audit_libass
from ..contracts.media_job import MediaJob
from ..errors import PermanentError
from ..render.graph import escape_filter_path
from ..runtime import ProcessRunner
from ..video_ops.media import probe_image
from ..video_ops.still import static_filter, zoom_filter
from . import HandlerOutcome, OutputFile
from ._assembly_io import (
    ceil_ms,
    duration_seconds,
    flag_param,
    has_stream,
    input_args,
    input_seconds,
    mask_dir,
    require_audio,
    require_video,
    run_ffmpeg,
)

log = logging.getLogger(__name__)

PREFIX = "clip"
NARRATION_KEY = "narration"
MIN_CLIPS = 1
MAX_CLIPS = 21
LIMIT_SECONDS = 600
ASPECT_DIMS = {"16:9": (1280, 720), "9:16": (720, 1280), "1:1": (1080, 1080)}
DEFAULT_ASPECT = "16:9"
# "pad" keeps the whole picture inside black bars; "cover" fills the frame and cuts the overflow.
FITS = ("pad", "cover")
MIN_CLIP_SECONDS = 0.1
OUTPUT_NAME = "video.mp4"
OUTPUT_MIME = "video/mp4"
JOINED_NAME = "joined.mp4"
LIST_NAME = "list.txt"
SILENCE = "anullsrc=r=48000:cl=stereo"
FPS = 30


def handle(
    job: MediaJob,
    inputs: Mapping[str, Path],
    processes: ProcessRunner,
) -> HandlerOutcome:
    ordered, roles = numbered(inputs, PREFIX, MIN_CLIPS, MAX_CLIPS, extra=(NARRATION_KEY,))
    frame = _frame(job.params)
    fit = _fit(job.params)
    clip_seconds = _clip_seconds(job.params, len(ordered))
    cards = _cards(job.params, len(ordered), clip_seconds, frame)
    drop_audio = flag_param(job.params, "dropAudio")
    policy = resolve_policy(job.params.get("durationPolicy"))
    # A muted join wins over a narration: the narration is neither read nor probed.
    narration = None if drop_audio else roles.get(NARRATION_KEY)

    total_seconds = 0.0
    with_audio: list[bool] = []
    image_formats: dict[int, str] = {}
    for number, path in enumerate(ordered, start=1):
        key = f"{PREFIX}_{number}"
        if number in cards:
            image_formats[number] = _image_format(key, path, processes)
            with_audio.append(False)
            continue
        # A picture that is no card has no duration and is refused here.
        require_video(key, path, processes)
        total_seconds += input_seconds(key, path, processes, "input_rejected")
        with_audio.append(not drop_audio and _has_audio(key, path, processes))
    if clip_seconds is not None:
        total_seconds = sum(clip_seconds)
    if ceil_ms(total_seconds) > LIMIT_SECONDS * 1000:
        raise PermanentError(
            "duration_exceeded", f"the clips are longer than the limit of {LIMIT_SECONDS} seconds"
        )
    narration_seconds = 0.0
    if narration is not None:
        require_audio(NARRATION_KEY, narration, processes)
        narration_seconds = input_seconds(
            NARRATION_KEY, narration, processes, "audio_extraction_failed"
        )
        planned = plan(total_seconds, narration_seconds, policy, keep_longer=True)
        if ceil_ms(planned.target) > LIMIT_SECONDS * 1000:
            raise PermanentError(
                "duration_exceeded",
                f"input '{NARRATION_KEY}' would make the film longer than the limit of "
                f"{LIMIT_SECONDS} seconds",
            )

    scratch = processes.scratch_dir()
    hide = mask_dir([*ordered, *([narration] if narration is not None else [])], scratch)
    normalised: list[Path] = []
    for number, (path, audible) in enumerate(zip(ordered, with_audio, strict=True), start=1):
        key = f"{PREFIX}_{number}"
        target = scratch / f"norm_{number}.mp4"
        if number in cards and clip_seconds is not None:
            script = scratch / f"card_{number}.ass"
            script.write_text(cards[number], encoding="utf-8")
            _encode_card(
                key,
                [*_picture_args(path, image_formats[number]), *_silence_args(drop_audio)],
                script,
                drop_audio,
                frame,
                clip_seconds[number - 1],
                target,
                processes,
                hide,
            )
            normalised.append(target)
            continue
        run_ffmpeg(
            _normalise_argv(
                path,
                audible,
                drop_audio,
                frame,
                target,
                cover=fit == "cover",
                seconds=None if clip_seconds is None else clip_seconds[number - 1],
            ),
            processes,
            "video_concat_failed",
            f"normalising {key}",
            hide,
            output=target,
        )
        normalised.append(target)

    listing = scratch / LIST_NAME
    listing.write_text("".join(f"file '{_quoted(path)}'\n" for path in normalised))
    final = scratch / OUTPUT_NAME
    joined = scratch / JOINED_NAME if narration is not None else final
    run_ffmpeg(
        _join_argv(listing, drop_audio, joined),
        processes,
        "video_concat_failed",
        "the join",
        hide,
        output=joined,
    )

    if narration is not None:
        film_seconds = duration_seconds(joined, processes, "video_concat_failed")
        chosen = plan(film_seconds, narration_seconds, policy, keep_longer=True)
        run_ffmpeg(
            _overlay_argv(joined, narration, chosen.tpad, chosen.target, final),
            processes,
            "video_concat_failed",
            "the narration overlay",
            hide,
            output=final,
        )
    length = duration_seconds(final, processes, "video_concat_failed")
    return HandlerOutcome(
        data={"clipCount": len(ordered), "durationMs": round(length * 1000)},
        files=[OutputFile(OUTPUT_NAME, OUTPUT_MIME, final)],
    )


def _frame(params: Mapping[str, Any]) -> tuple[int, int]:
    value = params.get("aspectRatio")
    if value is None:
        return ASPECT_DIMS[DEFAULT_ASPECT]
    if not isinstance(value, str) or value not in ASPECT_DIMS:
        raise PermanentError(
            "contract_violation",
            f"param 'aspectRatio' must be one of {', '.join(ASPECT_DIMS)} (got {value!r})",
        )
    return ASPECT_DIMS[value]


def _fit(params: Mapping[str, Any]) -> str:
    value = params.get("fit")
    if value is None:
        return FITS[0]
    if not isinstance(value, str) or value not in FITS:
        raise PermanentError(
            "contract_violation",
            f"param 'fit' must be one of {', '.join(FITS)} (got {value!r})",
        )
    return value


def _clip_seconds(params: Mapping[str, Any], count: int) -> list[float] | None:
    """The wanted length of each clip in input-number order; None keeps the clips' own lengths."""
    value = params.get("clipSeconds")
    if value is None:
        return None
    if (
        not isinstance(value, list)
        or len(value) != count
        or not all(
            isinstance(item, int | float)
            and not isinstance(item, bool)
            and MIN_CLIP_SECONDS <= item < math.inf
            for item in value
        )
    ):
        raise PermanentError(
            "contract_violation",
            f"param 'clipSeconds' must list one length of at least {MIN_CLIP_SECONDS} seconds "
            f"for each of the {count} clips (got {value!r})",
        )
    # An int beyond the float range is over the film limit anyway.
    return [float(min(item, LIMIT_SECONDS + 1)) for item in value]


def _cards(
    params: Mapping[str, Any],
    count: int,
    clip_seconds: list[float] | None,
    frame: tuple[int, int],
) -> dict[int, str]:
    """The ASS script of each clip that is a card, by clip number."""
    value = params.get("cards")
    if value is None:
        return {}
    numbers = (
        [item.get("clip") if isinstance(item, Mapping) else None for item in value]
        if isinstance(value, list)
        else [None]
    )
    if (
        not all(
            isinstance(number, int) and not isinstance(number, bool) and 1 <= number <= count
            for number in numbers
        )
        or len(set(numbers)) != len(numbers)
        or not all(set(item) == {"clip", "text"} for item in value)
        or not all(isinstance(item["text"], str) for item in value)
    ):
        raise PermanentError(
            "contract_violation",
            "param 'cards' must list a different clip number, "
            f"1 to {count}, and a text for each card",
        )
    if value and clip_seconds is None:
        raise PermanentError(
            "contract_violation", "param 'cards' needs 'clipSeconds': a picture has no length"
        )
    try:
        return {item["clip"]: build_card(item["text"], *frame) for item in value}
    except ValueError as failed:
        raise PermanentError("contract_violation", f"param 'cards': {failed}") from failed


def _image_format(key: str, path: Path, processes: ProcessRunner) -> str:
    try:
        return probe_image(path, processes)[0]
    except PermanentError as failed:
        raise PermanentError(failed.code, f"input '{key}': {failed.message}") from failed


def _has_audio(key: str, path: Path, processes: ProcessRunner) -> bool:
    try:
        return has_stream(path, "audio", processes, "input_rejected")
    except PermanentError as failed:
        raise PermanentError(failed.code, f"input '{key}': {failed.message}") from failed


def _quoted(path: Path) -> str:
    """A path inside the concat list's single quotes."""
    return str(path).replace("'", "'\\''")


def _normalise_argv(
    source: Path,
    has_audio: bool,
    drop_audio: bool,
    frame: tuple[int, int],
    target: Path,
    *,
    cover: bool = False,
    seconds: float | None = None,
) -> list[str]:
    width, height = frame
    size = f"{width}:{height}"
    shape = "increase" if cover else "decrease"
    place = f"crop={size}" if cover else f"pad={size}:(ow-iw)/2:(oh-ih)/2:black"
    # The colour tags are forced because a clip made from a still image (pc range, no matrix) next
    # to one from a video model changes frame properties at the join; ffmpeg 7.x then rebuilds the
    # filter graph and the audio after the seam is lost.
    video_filter = (
        f"scale={size}:force_original_aspect_ratio={shape}"
        ":out_color_matrix=bt709:out_range=tv,"
        f"{place},setsar=1,format=yuv420p"
    )
    if seconds is not None:
        # A clip that ends early holds its last frame; `-t` below cuts both cases to length.
        video_filter += f",tpad=stop_mode=clone:stop_duration={seconds:.3f}"
    silent = not drop_audio and not has_audio
    argv = ["ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y", *input_args(source)]
    if silent:
        argv += _silence_args(drop_audio)
    argv += ["-map", "0:v:0"]
    if not drop_audio:
        argv += ["-map", "1:a:0" if silent else "0:a:0"]
    argv += ["-vf", video_filter, *_codec_args(drop_audio)]
    if seconds is not None:
        if not drop_audio:
            argv += ["-af", "apad"]
        argv += ["-t", f"{seconds:.3f}"]
    elif silent:
        argv.append("-shortest")
    argv.append(str(target))
    return argv


def _silence_args(drop_audio: bool) -> list[str]:
    return [] if drop_audio else ["-protocol_whitelist", "file", "-f", "lavfi", "-i", SILENCE]


def _codec_args(drop_audio: bool) -> list[str]:
    """How every part is encoded, so that the join can copy the streams."""
    argv = [
        "-c:v", "libx264", "-preset", "fast", "-crf", "23",
        "-colorspace", "bt709", "-color_range", "tv",
    ]  # fmt: skip
    # A fixed rate and channel layout: clips from different models arrive at 24 or 32 kHz, and a
    # stream-copy join of mixed rates yields audio the players cannot decode.
    argv += ["-an"] if drop_audio else ["-c:a", "aac", "-b:a", "128k", "-ar", "48000", "-ac", "2"]
    return [*argv, "-r", str(FPS)]


def _picture_args(source: Path, image_format: str) -> list[str]:
    return ["-loop", "1", "-f", image_format, *input_args(source)]


def _encode_card(
    key: str,
    sources: Sequence[str],
    script: Path,
    drop_audio: bool,
    frame: tuple[int, int],
    seconds: float,
    target: Path,
    processes: ProcessRunner,
    hide: Path,
) -> None:
    """Encodes a card like a clip of `seconds`: the picture cut to the frame, a slow zoom in, the
    text over it. The text is part of this clip alone, so no frame of a neighbour shows it."""
    width, height = frame
    cut = (
        f"crop=w='min(iw,ih*{width}/{height})':h='min(ih,iw*{height}/{width})',"
        "scale=out_color_matrix=bt709:out_range=tv,format=yuv444p"
    )
    # A picture may carry colour tags the clips do not have, and the join copies the parts as they
    # are, so the tags are cleared.
    words = (
        f"ass=filename='{escape_filter_path(str(script))}'"
        f":fontsdir='{escape_filter_path(str(font_dir()))}',setsar=1,"
        "setparams=color_primaries=unknown:color_trc=unknown,format=yuv420p"
    )

    def encode(motion: str) -> bytes:
        return run_ffmpeg(
            [
                # Verbose is the only level at which libass logs which font it drew with.
                "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "verbose", "-nostats", "-y",
                *sources,
                "-map", "0:v:0", *([] if drop_audio else ["-map", "1:a:0"]),
                "-vf", f"{cut},{motion},{words}",
                *_codec_args(drop_audio),
                "-t", f"{seconds:.3f}",
                str(target),
            ],
            processes,
            "video_concat_failed",
            f"drawing the card {key}",
            hide,
            output=target,
        ).stderr  # fmt: skip

    try:
        # A second more than is kept: past its last frame the zoom would start again.
        written = encode(zoom_filter(width, height, seconds + 1, FPS, "zoom_in"))
    except PermanentError as failed:
        # zoompan is the fragile filter; a standing picture is better than no film.
        log.warning("the zoom of a card failed, drawing it still", extra={"error": failed.message})
        target.unlink(missing_ok=True)
        written = encode(static_filter(width, height, FPS))

    def family_of(path: str) -> str:
        # A font read from `fontsdir` is logged by its name, not as a file.
        if not Path(path).is_file():
            return ""
        queried = processes.run(["fc-query", "-f", "%{family[0]}", path])
        return queried.stdout.decode(errors="replace") if queried.returncode == 0 else ""

    try:
        # Emoji are gone by now, so any character reported as missing is one the viewer would miss.
        missing = audit_libass(written.decode(errors="replace"), FONT, family_of)
    except ValueError as failed:
        missing = [str(failed)]
    if missing:
        raise PermanentError("contract_violation", f"the text of the card {key}: {missing[0]}")


def _join_argv(listing: Path, drop_audio: bool, target: Path) -> list[str]:
    argv = [
        "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
        "-f", "concat", "-safe", "0", *input_args(listing),
        "-c:v", "copy",
    ]  # fmt: skip
    argv += ["-an"] if drop_audio else ["-c:a", "copy"]
    argv += ["-movflags", "+faststart", str(target)]
    return argv


def _overlay_argv(
    film: Path, narration: Path, tpad: str | None, length: float, target: Path
) -> list[str]:
    argv = ["ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y"]
    for source in (film, narration):
        argv += input_args(source)
    # A stream copy cannot go through a filter, so the picture is re-encoded only when the
    # narration outlasts it and its last frame must be held.
    picture: Sequence[str] = (
        ["-vf", tpad, "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p"]
        if tpad
        else ["-c:v", "copy"]
    )
    argv += [
        *picture,
        "-c:a", "aac", "-b:a", "128k",
        "-map", "0:v:0", "-map", "1:a:0",
        "-movflags", "+faststart",
        "-t", f"{length:.3f}",
        str(target),
    ]  # fmt: skip
    return argv
