"""Pillow layout, text rendering, UI Ken Burns frames and end card for `bot_compose`."""

from __future__ import annotations

import contextlib
import math
import re
import subprocess
import time
from collections.abc import Mapping, Sequence
from pathlib import Path
from typing import Any

from PIL import Image, ImageChops, ImageDraw, ImageFont

from ..captions.fonts import FONT_LIBRARY_DIR
from ..errors import PermanentError
from ..runtime import ProcessRunner

W, H, FPS = 1080, 1920, 30
SAFE: dict[str, int] = {"x_min": 65, "x_max": 972, "y_min": 269, "y_max": 1248}
FRAME_TOL_S = 1.5 / FPS
LOGO_BAND_Y = (780, 985)
LOGO_BOX = (640, 170, 790)
TAGLINE_Y, TAGLINE_PX = 1015, 40
MIN_LOGO_PX = 96
CARD_S, FADE_IN_S = 3.4, 0.4
FONT_ROOTS: tuple[Path, ...] = (FONT_LIBRARY_DIR, Path(__file__).resolve().parents[3] / "fonts")

_HEX_RE = re.compile(r"^#([0-9A-Fa-f]{6})$")
_SLUG_RE = re.compile(r"^[a-z0-9-]+$")
_LOGO_INK_LUT = [255 if v > 40 else 0 for v in range(256)]
_ENC = ("-c:v", "libx264", "-pix_fmt", "yuv420p", "-r", str(FPS), "-an")


def fr(t: float) -> int:
    return round(t * FPS)


def parse_hex_color(value: Any, name: str) -> tuple[int, int, int]:
    match = _HEX_RE.match(value) if isinstance(value, str) else None
    if match is None:
        raise PermanentError(
            "contract_violation", f"bot_compose: {name} must be #RRGGBB (got {value!r})"
        )
    hex_str = match.group(1)
    return (int(hex_str[0:2], 16), int(hex_str[2:4], 16), int(hex_str[4:6], 16))


def place_inside(
    x: float,
    y: float,
    w: int,
    h: int,
    what: str,
    safe: Mapping[str, int] = SAFE,
) -> tuple[int, int]:
    ix, iy = round(x), round(y)
    if (
        ix < safe["x_min"]
        or iy < safe["y_min"]
        or ix + w > safe["x_max"]
        or iy + h > safe["y_max"]
    ):
        raise PermanentError(
            "contract_violation",
            f"bot_compose: {what}: rectangle {ix},{iy} {w}x{h} is outside the safe zone "
            f"x {safe['x_min']}-{safe['x_max']}, y {safe['y_min']}-{safe['y_max']}",
        )
    return ix, iy


def font_path(slug: Any, weight: float, roots: Sequence[Path] = FONT_ROOTS) -> Path:
    if not isinstance(slug, str) or _SLUG_RE.fullmatch(slug) is None:
        raise PermanentError(
            "contract_violation",
            f"bot_compose: brand.font.slug must be a library slug (got {slug!r})",
        )
    want = 700 if weight >= 550 else 400
    for root in roots:
        for candidate_weight in (want, 700 if want == 400 else 400):
            candidate = root / slug / f"{slug}-{candidate_weight}.ttf"
            if candidate.is_file():
                return candidate
    raise PermanentError(
        "contract_violation", f"bot_compose: font {slug!r} is not in the worker font library"
    )


def _wrap(font: ImageFont.FreeTypeFont, text: str, max_w: int) -> list[str]:
    lines: list[str] = []
    cur = ""
    for word in text.split():
        trial = f"{cur} {word}".strip()
        if cur and font.getlength(trial) > max_w:
            lines.append(cur)
            cur = word
        else:
            cur = trial
    if cur:
        lines.append(cur)
    return lines


def render_text(
    ttf: Path,
    text: str,
    max_w: int,
    size: int,
    *,
    max_h: int | None = None,
    fill: tuple[int, int, int] = (255, 255, 255),
    stroke_fill: tuple[int, int, int] = (12, 27, 33),
    stroke: int = 4,
    min_size: int = 28,
    line_gap: float = 1.18,
    pad: int = 10,
) -> Image.Image:
    usable_w = max_w - 2 * pad
    if usable_w <= 0:
        raise PermanentError(
            "contract_violation", f"bot_compose: text box width {max_w} px is too narrow"
        )
    effective_min = min(min_size, size)
    for px in range(size, effective_min - 1, -2):
        font = ImageFont.truetype(str(ttf), px)
        lines = _wrap(font, text, usable_w)
        if not lines:
            break
        widest = max(font.getlength(line) for line in lines)
        lh = int(px * line_gap)
        total_h = lh * len(lines) + 2 * pad
        if widest <= usable_w and (max_h is None or total_h <= max_h):
            image = Image.new("RGBA", (int(widest) + 2 * pad, total_h), (0, 0, 0, 0))
            draw = ImageDraw.Draw(image)
            for idx, line in enumerate(lines):
                draw.text(
                    (pad + (widest - font.getlength(line)) / 2, pad + idx * lh),
                    line,
                    font=font,
                    fill=(*fill, 255),
                    stroke_width=stroke,
                    stroke_fill=(*stroke_fill, 255),
                )
            return image
    raise PermanentError(
        "contract_violation",
        f"bot_compose: text does not fit {max_w}x{max_h} px even at {effective_min} px: "
        f"{text[:60]!r}",
    )


def split_caption(text: str, max_words: int = 7) -> list[str]:
    words = text.split()
    if not words:
        return []
    count = math.ceil(len(words) / max_words)
    chunk_size = math.ceil(len(words) / count)
    return [" ".join(words[i : i + chunk_size]) for i in range(0, len(words), chunk_size)]


def caption_times(chunks: Sequence[str], t0: float, t1: float) -> list[tuple[float, float]]:
    total = sum(len(chunk) for chunk in chunks) or 1
    out: list[tuple[float, float]] = []
    cur = t0
    for chunk in chunks:
        dur = (t1 - t0) * len(chunk) / total
        out.append((round(cur, 3), round(cur + dur, 3)))
        cur += dur
    return out


def _ease(u: float) -> float:
    return u * u * (3.0 - 2.0 * u)


def ui_motion(
    src_size: tuple[int, int], highlight: str
) -> tuple[tuple[float, float, float, float], tuple[float, float, float, float]]:
    sw, sh = src_size
    full = (0.0, 0.0, float(sw), float(sh))
    if highlight == "zoom":
        z = 1.18
    elif sw / sh >= 2.0:
        ww, hh = sw / 1.5, sh / 1.5
        y0 = (sh - hh) / 2.0
        return (0.0, y0, ww, y0 + hh), (sw - ww, y0, float(sw), y0 + hh)
    else:
        z = 1.06
    ww, hh = sw / z, sh / z
    return full, ((sw - ww) / 2.0, (sh - hh) / 2.0, (sw + ww) / 2.0, (sh + hh) / 2.0)


def plan_ui_placement(image_path: Path, shot: Mapping[str, Any]) -> tuple[int, int, int, int]:
    try:
        with Image.open(image_path) as img:
            src_w, src_h = img.size
    except OSError as exc:
        raise PermanentError(
            "input_rejected", f"bot_compose: ui shot {shot['id']} is not a readable image: {exc}"
        ) from exc
    if src_w <= 0 or src_h <= 0:
        raise PermanentError("input_rejected", f"bot_compose: ui shot {shot['id']} image is empty")
    box = shot["box"]
    sc = min(box["w"] / src_w, box["h"] / src_h, 1.5)
    rw, rh = int(src_w * sc) // 2 * 2, int(src_h * sc) // 2 * 2
    if rw <= 0 or rh <= 0:
        raise PermanentError(
            "contract_violation", f"bot_compose: ui shot {shot['id']} scaled size is empty"
        )
    x, y = place_inside(
        box["x"] + (box["w"] - rw) / 2.0,
        box["y"] + (box["h"] - rh) / 2.0,
        rw,
        rh,
        f"ui shot {shot['id']}",
    )
    return x, y, rw, rh


def render_ui_segment(
    image_path: Path,
    shot: Mapping[str, Any],
    bg: tuple[int, int, int],
    out: Path,
    outline: tuple[int, int, int],
    processes: ProcessRunner,
) -> list[int]:
    x, y, rw, rh = plan_ui_placement(image_path, shot)
    with Image.open(image_path) as opened:
        src = opened.convert("RGB")
    n = fr(float(shot["end"])) - fr(float(shot["start"]))
    a, z = ui_motion(src.size, str(shot["highlight"]))

    processes.check()
    err_path = out.with_suffix(".stderr.log")
    with err_path.open("wb") as err_handle:
        proc = subprocess.Popen(
            [
                "ffmpeg", "-nostdin", "-y", "-v", "error",
                "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}", "-r", str(FPS),
                "-i", "-", "-frames:v", str(n), "-crf", "14", *_ENC, str(out),
            ],
            stdin=subprocess.PIPE,
            stdout=subprocess.DEVNULL,
            stderr=err_handle,
        )  # fmt: skip

    def _kill() -> None:
        if proc.poll() is None:
            proc.kill()

    processes.on_kill(_kill)
    if proc.stdin is None:
        _kill()
        proc.wait(timeout=10.0)
        err_path.unlink(missing_ok=True)
        raise PermanentError("compose_failed", "bot_compose: could not open ui segment pipe")
    stdin = proc.stdin

    pipe_broken = False
    aborted = False
    timeout_err: PermanentError | None = None
    code = 0
    err = ""
    try:
        for i in range(n):
            processes.check()
            u = _ease(i / max(n - 1, 1))
            win = (
                a[0] + (z[0] - a[0]) * u,
                a[1] + (z[1] - a[1]) * u,
                a[2] + (z[2] - a[2]) * u,
                a[3] + (z[3] - a[3]) * u,
            )
            canvas = Image.new("RGB", (W, H), bg)
            canvas.paste(src.resize((rw, rh), Image.Resampling.BICUBIC, box=win), (x, y))
            if shot["highlight"] == "box":
                ImageDraw.Draw(canvas).rectangle(
                    [x - 4, y - 4, x + rw + 3, y + rh + 3], outline=outline, width=4
                )
            stdin.write(canvas.tobytes())
    except OSError:
        pipe_broken = True
        aborted = True
    except BaseException:
        aborted = True
        raise
    finally:
        with contextlib.suppress(OSError):
            stdin.close()
        if (aborted or processes.killed is not None) and proc.poll() is None:
            proc.kill()
        deadline = processes.deadline_monotonic
        timeout = 600.0 if deadline is None else max(1.0, min(600.0, deadline - time.monotonic()))
        try:
            code = proc.wait(timeout=timeout)
        except subprocess.TimeoutExpired as exc:
            proc.kill()
            with contextlib.suppress(subprocess.TimeoutExpired):
                proc.wait(timeout=10.0)
            timeout_err = PermanentError(
                "run_timeout", "bot_compose: ui segment encode timed out"
            )
            timeout_err.__cause__ = exc
        try:
            err = err_path.read_bytes()[-500:].decode("utf-8", "replace").strip()
        except OSError:
            err = ""
        err_path.unlink(missing_ok=True)

    processes.check()
    if timeout_err is not None:
        raise timeout_err
    if pipe_broken or code != 0:
        raise PermanentError("compose_failed", f"bot_compose: ui segment encode failed: {err}")
    return [x, y, x + rw, y + rh]


def logo_width(card_png: Path, bg: tuple[int, int, int]) -> int:
    with Image.open(card_png) as opened:
        image = opened.convert("RGB")
    diff = (
        ImageChops.difference(image, Image.new("RGB", image.size, bg))
        .convert("L")
        .point(_LOGO_INK_LUT)
    )
    bbox = diff.crop((0, LOGO_BAND_Y[0], image.width, min(LOGO_BAND_Y[1], image.height))).getbbox()
    return (bbox[2] - bbox[0]) if bbox else 0


def render_end_card(
    logo_path: Path,
    tagline: str,
    ttf: Path,
    bg: tuple[int, int, int],
    text_color: tuple[int, int, int],
    stroke_color: tuple[int, int, int],
    out: Path,
) -> int:
    card = Image.new("RGB", (W, H), bg)
    try:
        with Image.open(logo_path) as opened:
            logo = opened.convert("RGBA")
    except OSError as exc:
        raise PermanentError(
            "input_rejected", f"bot_compose: logo is not a readable image: {exc}"
        ) from exc
    max_w, max_h, top = LOGO_BOX
    sc = min(max_w / logo.width, max_h / logo.height)
    logo = logo.resize(
        (max(1, int(logo.width * sc)), max(1, int(logo.height * sc))), Image.Resampling.LANCZOS
    )
    card.paste(logo, ((W - logo.width) // 2, top + (max_h - logo.height) // 2), logo)
    if tagline.strip():
        image = render_text(
            ttf,
            tagline,
            SAFE["x_max"] - SAFE["x_min"],
            TAGLINE_PX,
            max_h=H - TAGLINE_Y - 80,
            fill=text_color,
            stroke_fill=stroke_color,
            stroke=0,
            min_size=24,
        )
        card.paste(image, ((W - image.width) // 2, TAGLINE_Y), image)
    card.save(out)
    lw = logo_width(out, bg)
    if lw < MIN_LOGO_PX:
        raise PermanentError(
            "contract_violation",
            f"bot_compose: logo is {lw} px wide on end card, below {MIN_LOGO_PX} px minimum",
        )
    return lw
