"""Post-production composer for vertical 1080x1920@30fps bot videos."""

from __future__ import annotations

import json
import logging
import math
from collections.abc import Mapping
from pathlib import Path
from typing import Any

from ..bot_compose.audio import (
    DEFAULT_LUFS,
    DEFAULT_TP,
    LUFS_TOL,
    NORM_TP,
    duck,
    loudnorm_two_pass,
    measure_loudness,
    mix,
    music_from_file,
    music_pad,
    mux_av,
    probe_media,
    run_ff,
    voice_stem,
)
from ..bot_compose.layout import (
    CARD_S,
    FADE_IN_S,
    FPS,
    FRAME_TOL_S,
    LOGO_BAND_Y,
    MIN_LOGO_PX,
    SAFE,
    H,
    W,
    caption_times,
    font_path,
    fr,
    parse_hex_color,
    place_inside,
    plan_ui_placement,
    render_end_card,
    render_text,
    render_ui_segment,
    split_caption,
)
from ..contracts.media_job import MediaJob
from ..errors import PermanentError
from ..runtime import ProcessRunner
from . import HandlerOutcome, OutputFile

log = logging.getLogger(__name__)

VIDEO_NAME = "video.mp4"
PLACED_TEXTS_NAME = "placed_texts.json"
END_CARD_NAME = "end_card.png"
_ENC = ("-c:v", "libx264", "-pix_fmt", "yuv420p", "-r", str(FPS), "-an")


def _need(cond: object, message: str) -> None:
    if not cond:
        raise PermanentError("contract_violation", f"bot_compose: {message}")


def _num(value: Any, name: str, minimum: float | None = None) -> float:
    ok = (
        isinstance(value, int | float)
        and not isinstance(value, bool)
        and math.isfinite(value)
    )
    _need(
        ok and (minimum is None or value >= minimum),
        f"{name} must be a number{'' if minimum is None else f' >= {minimum}'} (got {value!r})",
    )
    return float(value)


def _box(raw: Any, name: str) -> dict[str, float]:
    _need(isinstance(raw, dict), f"{name}.box must be {{x,y,w,h}}")
    box = {k: _num(raw.get(k), f"{name}.box.{k}", 0.0) for k in ("x", "y", "w", "h")}
    _need(box["w"] > 0 and box["h"] > 0, f"{name}.box width and height must be > 0")
    return box


def _parse_shots(raw: Any) -> list[dict[str, Any]]:
    _need(isinstance(raw, list) and bool(raw), "shots must be a non-empty list")
    shots: list[dict[str, Any]] = []
    cursor = 0.0
    for idx, entry in enumerate(raw):
        _need(isinstance(entry, dict), f"shots[{idx}] must be an object")
        kind = entry.get("kind")
        _need(kind in ("clip", "ui"), f"shots[{idx}].kind must be clip or ui (got {kind!r})")
        start = _num(entry.get("start"), f"shots[{idx}].start", 0.0)
        end = _num(entry.get("end"), f"shots[{idx}].end", 0.0)
        _need(
            abs(start - cursor) <= FRAME_TOL_S,
            f"shots[{idx}] starts at {start}, the previous shot ended at {cursor}",
        )
        _need(fr(end) > fr(start), f"shots[{idx}] is shorter than one frame")
        item: dict[str, Any] = {
            "id": str(entry.get("id") or f"S{idx + 1}"),
            "kind": kind,
            "start": start,
            "end": end,
        }
        if kind == "clip":
            item["sourceStart"] = _num(
                entry.get("sourceStart", 0.0), f"shots[{idx}].sourceStart", 0.0
            )
        else:
            item["box"] = _box(entry.get("box"), f"shots[{idx}]")
            highlight = entry.get("highlight", "none")
            _need(
                highlight in ("none", "zoom", "box"),
                f"shots[{idx}].highlight must be none, zoom or box",
            )
            item["highlight"] = highlight
        shots.append(item)
        cursor = end
    return shots


def _parse_timed(raw: Any, name: str, required_strings: tuple[str, ...]) -> list[dict[str, Any]]:
    if raw is None:
        return []
    _need(isinstance(raw, list), f"{name} must be a list")
    out: list[dict[str, Any]] = []
    for idx, entry in enumerate(raw):
        _need(isinstance(entry, dict), f"{name}[{idx}] must be an object")
        start = _num(entry.get("start"), f"{name}[{idx}].start", 0.0)
        end = _num(entry.get("end"), f"{name}[{idx}].end", 0.0)
        _need(end > start, f"{name}[{idx}] ends before it starts")
        item: dict[str, Any] = {
            "id": str(entry.get("id") or f"{name}{idx + 1}"),
            "start": start,
            "end": end,
        }
        for key in required_strings:
            val = entry.get(key)
            _need(
                isinstance(val, str) and bool(val.strip()),
                f"{name}[{idx}].{key} must be a non-empty string",
            )
            item[key] = val
        out.append(item)
    return out


def _validate_inputs(
    inputs: Mapping[str, Path],
    shot_count: int,
    vo_count: int,
) -> tuple[Path, list[Path], list[Path], Path | None]:
    shot_keys = [f"shot_{i}" for i in range(1, shot_count + 1)]
    vo_keys = [f"vo_{i}" for i in range(1, vo_count + 1)]
    required = {"logo", *shot_keys, *vo_keys}
    allowed = required | {"music"}

    missing = sorted(required - set(inputs))
    if missing:
        raise PermanentError(
            "contract_violation",
            f"bot_compose: missing required input(s): {', '.join(missing)}",
        )
    unexpected = sorted(set(inputs) - allowed)
    if unexpected:
        raise PermanentError(
            "contract_violation",
            f"bot_compose: unexpected input(s): {', '.join(unexpected)}",
        )
    return (
        inputs["logo"],
        [inputs[key] for key in shot_keys],
        [inputs[key] for key in vo_keys],
        inputs.get("music"),
    )


def _quoted_concat_path(path: Path) -> str:
    return str(path.resolve()).replace("'", "'\\''")


def _clip_segment(src: Path, shot: Mapping[str, Any], out: Path, processes: ProcessRunner) -> None:
    n = fr(float(shot["end"])) - fr(float(shot["start"]))
    vf = (
        f"scale={W}:{H}:force_original_aspect_ratio=increase,crop={W}:{H},"
        f"setsar=1,fps={FPS},tpad=stop_mode=clone:stop_duration=30"
    )
    run_ff(
        [
            "-ss", f"{float(shot['sourceStart']):.3f}",
            "-protocol_whitelist", "file", "-i", str(src),
            "-vf", vf, "-frames:v", str(n), "-crf", "14", *_ENC, str(out),
        ],
        processes,
        f"clip segment {shot['id']}",
    )  # fmt: skip


def handle(
    job: MediaJob,
    inputs: Mapping[str, Path],
    processes: ProcessRunner,
) -> HandlerOutcome:
    params = job.params
    shots = _parse_shots(params.get("shots"))
    voice_over = _parse_timed(params.get("voiceOver"), "voiceOver", ("text",))
    raw_texts = params.get("texts") or []
    texts = _parse_timed(raw_texts, "texts", ("content",))
    for idx, raw in enumerate(raw_texts):
        texts[idx]["box"] = _box(raw.get("box"), f"texts[{idx}]")

    end_spec = params.get("endCard")
    if end_spec is None:
        end_spec = {}
    _need(isinstance(end_spec, dict), "endCard must be an object")
    words_raw = end_spec.get("words") or []
    _need(isinstance(words_raw, list), "endCard.words must be a list")

    brand = params.get("brand") or {}
    _need(isinstance(brand, dict), "brand must be an object")
    font_spec = brand.get("font") or {}
    _need(isinstance(font_spec, dict), "brand.font must be an object")
    ttf = font_path(
        font_spec.get("slug", "be-vietnam-pro"),
        _num(font_spec.get("weight", 700), "brand.font.weight", 100.0),
    )
    bg = parse_hex_color(brand.get("backgroundColor", "#0C1B21"), "brand.backgroundColor")
    text_color = parse_hex_color(brand.get("textColor", "#FFFFFF"), "brand.textColor")
    stroke_color = parse_hex_color(brand.get("strokeColor", "#0C1B21"), "brand.strokeColor")
    accent = parse_hex_color(brand.get("accentColor", "#105AFF"), "brand.accentColor")

    cap = params.get("captions") or {}
    _need(isinstance(cap, dict), "captions must be an object")
    cap_px = int(_num(cap.get("sizePx", 58), "captions.sizePx", 16.0))
    zone_raw = cap.get("zoneY", [1060, 1248])
    _need(isinstance(zone_raw, list) and len(zone_raw) == 2, "captions.zoneY must be [top, bottom]")
    zone_top = _num(zone_raw[0], "captions.zoneY[0]", 0.0)
    zone_bot = _num(zone_raw[1], "captions.zoneY[1]", 0.0)
    _need(zone_bot > zone_top, "captions.zoneY must be [top, bottom]")

    loud = params.get("loudness") or {}
    _need(isinstance(loud, dict), "loudness must be an object")
    target = _num(loud.get("targetLufs", DEFAULT_LUFS), "loudness.targetLufs")
    tp_limit = _num(loud.get("truePeakDb", DEFAULT_TP), "loudness.truePeakDb")

    main_s = fr(float(shots[-1]["end"])) / FPS
    _need(main_s >= FADE_IN_S, f"main timeline ({main_s} s) must be at least {FADE_IN_S} s")
    total_s = round(main_s + CARD_S - FADE_IN_S, 3)
    for kind_name, items in (("voiceOver", voice_over), ("texts", texts)):
        for item in items:
            _need(
                float(item["end"]) <= main_s + FRAME_TOL_S,
                f"{kind_name} {item['id']} ends at {item['end']} s, past main ({main_s} s)",
            )

    logo_path, shot_paths, vo_paths, music_path = _validate_inputs(
        inputs, len(shots), len(voice_over)
    )
    scratch = processes.scratch_dir()

    # Validate UI safe-zone placements and render Pillow overlays/end card before spawning ffmpeg.
    for shot, path in zip(shots, shot_paths, strict=True):
        if shot["kind"] == "ui":
            plan_ui_placement(path, shot)

    overlays: list[dict[str, Any]] = []
    cx = (SAFE["x_min"] + SAFE["x_max"]) / 2.0
    for vo_idx, vo in enumerate(voice_over):
        chunks = split_caption(str(vo["text"]))
        times = caption_times(chunks, float(vo["start"]), float(vo["end"]))
        for idx, (chunk, (t_start, t_end)) in enumerate(zip(chunks, times, strict=True)):
            image = render_text(
                ttf,
                chunk,
                SAFE["x_max"] - SAFE["x_min"],
                cap_px,
                max_h=int(zone_bot - zone_top),
                fill=text_color,
                stroke_fill=stroke_color,
            )
            ox, oy = place_inside(
                cx - image.width / 2.0,
                zone_bot - image.height,
                image.width,
                image.height,
                f"caption {vo['id']}",
            )
            overlays.append(
                {
                    "png": scratch / f"cap_{vo_idx:03d}_{idx:03d}.png",
                    "image": image,
                    "id": f"{vo['id']}.{idx}",
                    "kind": "caption",
                    "text": chunk,
                    "start": t_start,
                    "end": t_end,
                    "bbox": [ox, oy, ox + image.width, oy + image.height],
                }
            )

    for txt_idx, txt in enumerate(texts):
        box = txt["box"]
        image = render_text(
            ttf,
            str(txt["content"]),
            int(box["w"]),
            92,
            max_h=int(box["h"]),
            fill=text_color,
            stroke_fill=stroke_color,
            min_size=32,
        )
        ox, oy = place_inside(
            box["x"] + (box["w"] - image.width) / 2.0,
            box["y"] + (box["h"] - image.height) / 2.0,
            image.width,
            image.height,
            f"text {txt['id']}",
        )
        overlays.append(
            {
                "png": scratch / f"txt_{txt_idx:03d}.png",
                "image": image,
                "id": txt["id"],
                "kind": "text",
                "text": txt["content"],
                "start": txt["start"],
                "end": txt["end"],
                "bbox": [ox, oy, ox + image.width, oy + image.height],
            }
        )

    card_png = scratch / END_CARD_NAME
    logo_px = render_end_card(
        logo_path, str(end_spec.get("tagline") or ""), ttf, bg, text_color, stroke_color, card_png
    )

    placed: list[dict[str, Any]] = []
    for overlay in overlays:
        overlay["image"].save(overlay["png"])
        placed.append({k: overlay[k] for k in ("id", "kind", "text", "start", "end", "bbox")})

    segs: list[Path] = []
    ui_boxes: dict[int, list[int]] = {}
    for idx, (shot, path) in enumerate(zip(shots, shot_paths, strict=True)):
        seg = scratch / f"seg_{idx:03d}.mp4"
        if shot["kind"] == "clip":
            _clip_segment(path, shot, seg, processes)
        else:
            ui_boxes[idx] = render_ui_segment(path, shot, bg, seg, accent, processes)
        segs.append(seg)

    for idx, shot in enumerate(shots):
        if shot["kind"] == "ui":
            placed.append(
                {
                    "id": shot["id"],
                    "kind": "ui",
                    "text": "",
                    "start": shot["start"],
                    "end": shot["end"],
                    "bbox": ui_boxes[idx],
                }
            )

    card_start = round(main_s - FADE_IN_S, 3)
    placed.append(
        {
            "id": "END",
            "kind": "end_card",
            "text": " ".join(str(w) for w in words_raw),
            "start": card_start,
            "end": total_s,
            "bbox": [0, 0, W, H],
        }
    )

    concat_list = scratch / "concat.txt"
    concat_list.write_text(
        "".join(f"file '{_quoted_concat_path(seg)}'\n" for seg in segs), encoding="utf-8"
    )
    main_mp4 = scratch / "main.mp4"
    run_ff(
        [
            "-f", "concat", "-safe", "0",
            "-protocol_whitelist", "file", "-i", str(concat_list),
            "-c", "copy", str(main_mp4),
        ],
        processes,
        "segment concat",
    )  # fmt: skip

    comp_args: list[str] = ["-protocol_whitelist", "file", "-i", str(main_mp4)]
    for overlay in overlays:
        comp_args += ["-protocol_whitelist", "file", "-i", str(overlay["png"])]
    comp_args += [
        "-loop", "1", "-t", str(CARD_S), "-framerate", str(FPS),
        "-protocol_whitelist", "file", "-i", str(card_png),
    ]  # fmt: skip
    chain: list[str] = []
    last = "0:v"
    for idx, overlay in enumerate(overlays, start=1):
        ox, oy = overlay["bbox"][0], overlay["bbox"][1]
        chain.append(
            f"[{last}][{idx}:v]overlay={ox}:{oy}:format=auto:"
            f"enable='between(t,{float(overlay['start']):.3f},{float(overlay['end']):.3f})'[o{idx}]"
        )
        last = f"o{idx}"
    card_idx = len(overlays) + 1
    chain.append(f"[{last}]fps={FPS},format=yuv420p,setsar=1[v0]")
    chain.append(f"[{card_idx}:v]format=yuv420p,fps={FPS},setsar=1[c]")
    chain.append(f"[v0][c]xfade=transition=fade:duration={FADE_IN_S}:offset={card_start:.3f}[v]")

    silent_mp4 = scratch / "picture.mp4"
    run_ff(
        [
            *comp_args, "-filter_complex", ";".join(chain),
            "-map", "[v]", "-t", f"{total_s:.3f}",
            "-c:v", "libx264", "-crf", "17", "-pix_fmt", "yuv420p", "-r", str(FPS), "-an",
            str(silent_mp4),
        ],
        processes,
        "picture composite",
    )  # fmt: skip

    voice_wav = scratch / "voice.wav"
    bed_wav = scratch / "bed.wav"
    ducked_wav = scratch / "ducked.wav"
    mixed_wav = scratch / "mixed.wav"
    normed_wav = scratch / "normed.wav"
    video_out = scratch / VIDEO_NAME

    vo_lines = [
        {"id": vo["id"], "wav": wav_path, "start": vo["start"], "end": vo["end"]}
        for vo, wav_path in zip(voice_over, vo_paths, strict=True)
    ]
    voice_over_facts = voice_stem(vo_lines, total_s, voice_wav, processes)
    if music_path is not None:
        music_from_file(music_path, total_s, bed_wav, processes)
    else:
        music_pad(total_s, bed_wav, processes)
    duck(bed_wav, voice_wav, ducked_wav, processes)
    mix(voice_wav, ducked_wav, mixed_wav, processes)
    loudnorm_two_pass(mixed_wav, normed_wav, target, NORM_TP, processes)
    mux_av(silent_mp4, normed_wav, video_out, processes)
    lufs, peak = measure_loudness(video_out, processes)

    corrected = False
    over_lufs = lufs is not None and abs(lufs - target) > LUFS_TOL
    over_peak = peak is not None and peak > tp_limit
    if lufs is not None and (over_lufs or over_peak):
        corrected = True
        aim = max(min(target - (lufs - target), -5.0), -30.0)
        loudnorm_two_pass(mixed_wav, normed_wav, aim, min(NORM_TP, tp_limit - 0.5), processes)
        mux_av(silent_mp4, normed_wav, video_out, processes)
        lufs, peak = measure_loudness(video_out, processes)
    log.info(
        "bot_compose loudness",
        extra={"lufs": lufs, "peak": peak, "target": target, "corrected": corrected},
    )

    info = probe_media(video_out, processes)
    placed.sort(key=lambda item: (float(item["start"]), str(item["id"])))
    placed_json = scratch / PLACED_TEXTS_NAME
    placed_json.write_text(json.dumps(placed, ensure_ascii=False, indent=2), encoding="utf-8")
    cuts = [round(float(s["start"]), 3) for s in shots[1:]] + [card_start]

    data: dict[str, Any] = {
        "durationSec": round(float(info["durationSec"]), 3),
        "mainDurationSec": round(main_s, 3),
        "cutTimes": cuts,
        "shots": [{"id": s["id"], "start": s["start"], "end": s["end"]} for s in shots],
        "format": {
            k: info.get(k) for k in ("width", "height", "fps", "vcodec", "acodec", "pixFmt")
        },
        "loudness": {
            "integratedLufs": lufs,
            "truePeakDbtp": peak,
            "targetLufs": target,
            "truePeakLimitDbtp": tp_limit,
            "correctionPass": corrected,
        },
        "voiceOver": voice_over_facts,
        "endCard": {
            "startSec": card_start,
            "endSec": total_s,
            "holdFromSec": round(card_start + FADE_IN_S, 3),
            "logoWidthPx": logo_px,
            "logoBandY": list(LOGO_BAND_Y),
            "minLogoPx": MIN_LOGO_PX,
        },
        "safeZone": dict(SAFE),
        "placedTexts": placed,
    }
    return HandlerOutcome(
        data=data,
        files=[
            OutputFile(VIDEO_NAME, "video/mp4", video_out),
            OutputFile(PLACED_TEXTS_NAME, "application/json", placed_json),
            OutputFile(END_CARD_NAME, "image/png", card_png),
        ],
    )
