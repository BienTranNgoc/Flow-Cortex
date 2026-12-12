"""Clay-mode frame compositing: embossed/colour blocks, mask cleanup, depth shading."""

from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass

import cv2
import numpy as np
from numpy.typing import NDArray

from .clay_plan import PRODUCT

EXTRA_FAR = 150
EXTRA_NEAR = 240
RIM_LEVEL = 0.55
RIM_WIDTH = 0.45
ANCHOR_SMOOTHING = 0.9
MASK_SMOOTHING = 0.0
CLOSE_KERNEL = 9
MIN_COMPONENT_SHARE = 0.002
EXTRA_OVERLAP = 0.3


@dataclass(frozen=True)
class ClayLook:
    background: tuple[int, int] = (25, 80)
    crowd_level: int | None = 160
    role_rim: float = 0.85
    outline: int = 2


DEFAULT_LOOK = ClayLook()
LEGACY_LOOK = ClayLook(background=(45, 120), crowd_level=None, role_rim=RIM_LEVEL, outline=0)


class ClayState:
    """Temporal depth anchors and mask accumulators; reset on every shot cut."""

    def __init__(self, role_count: int) -> None:
        self.role_count = role_count
        self.anchors: NDArray[np.float64] | None = None
        self.accumulators: list[NDArray[np.float32] | None] = [None] * role_count

    def reset(self) -> None:
        self.anchors = None
        self.accumulators = [None] * self.role_count


def paint_embossed_block(
    canvas: NDArray[np.float32], mask: NDArray[np.bool_], centre_level: float
) -> None:
    if not mask.any():
        return
    distance = cv2.distanceTransform(mask.astype(np.uint8), cv2.DIST_L2, 3)
    peak = float(distance.max())
    if peak < 4:
        canvas[mask] = centre_level * 0.8
        return
    shade = RIM_LEVEL + (1.0 - RIM_LEVEL) * np.clip(distance / (RIM_WIDTH * peak), 0.0, 1.0)
    canvas[mask] = (centre_level * shade)[mask]


def paint_colour_block(
    canvas: NDArray[np.float32],
    mask: NDArray[np.bool_],
    colour: Sequence[int],
    rim: float = RIM_LEVEL,
) -> None:
    if not mask.any():
        return
    padded = cv2.copyMakeBorder(mask.astype(np.uint8), 1, 1, 1, 1, cv2.BORDER_CONSTANT, value=(0,))
    distance = cv2.distanceTransform(padded, cv2.DIST_L2, 3)[1:-1, 1:-1]
    peak = float(distance.max())
    rgb = np.asarray(colour, dtype=np.float32)
    if peak < 4:
        canvas[mask] = rgb * max(rim, 0.8)
        return
    shade = rim + (1.0 - rim) * np.clip(distance / (RIM_WIDTH * peak), 0.0, 1.0)
    canvas[mask] = rgb * shade[mask][:, None]


def paint_outline(
    canvas: NDArray[np.float32], mask: NDArray[np.bool_], width: int, level: float
) -> None:
    if width <= 0 or not mask.any():
        return
    size = 2 * width + 1
    kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (size, size))
    grown = cv2.dilate(mask.astype(np.uint8), kernel)
    canvas[grown.astype(bool) & ~mask] = level


def clean_role_mask(mask: NDArray[np.bool_]) -> NDArray[np.bool_]:
    """Close small gaps, drop speckle components, and fill interior holes."""
    kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (CLOSE_KERNEL, CLOSE_KERNEL))
    closed = cv2.morphologyEx(mask.astype(np.uint8), cv2.MORPH_CLOSE, kernel)
    count, labels, stats, _ = cv2.connectedComponentsWithStats(closed, connectivity=8)
    largest = int(stats[1:, cv2.CC_STAT_AREA].max()) if count > 1 else 0
    floor = min(MIN_COMPONENT_SHARE * closed.size, 0.25 * largest)
    keep = [i for i in range(1, count) if stats[i, cv2.CC_STAT_AREA] >= floor]
    filtered = np.isin(labels, keep).astype(np.uint8)
    padded = np.asarray(
        cv2.copyMakeBorder(filtered, 1, 1, 1, 1, cv2.BORDER_CONSTANT, value=(0,)),
        dtype=np.uint8,
    )
    flooded: NDArray[np.uint8] = padded.copy()
    cv2.floodFill(
        flooded, np.zeros((padded.shape[0] + 2, padded.shape[1] + 2), np.uint8), (0, 0), (1,)
    )
    cleaned: NDArray[np.bool_] = (padded.astype(bool) | (flooded == 0))[1:-1, 1:-1]
    return cleaned


def fill_occlusion(lower: NDArray[np.bool_], upper: NDArray[np.bool_]) -> NDArray[np.bool_]:
    """Extend `lower` into parts of `upper` that lie inside `lower`'s convex hull."""
    if not lower.any() or not upper.any():
        return lower
    contours, _ = cv2.findContours(
        lower.astype(np.uint8), cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE
    )
    hull = np.zeros(lower.shape, np.uint8)
    cv2.fillPoly(hull, [cv2.convexHull(np.concatenate(contours))], (1,))
    return clean_role_mask(lower | (upper & hull.astype(bool)))


def draw_order(kinds: Sequence[str]) -> list[int]:
    """Painter's order: subjects before products, lowest index painted last (on top)."""
    subjects = [i for i, k in enumerate(kinds) if k != PRODUCT]
    products = [i for i, k in enumerate(kinds) if k == PRODUCT]
    return subjects[::-1] + products[::-1]


def unmarked_extras(
    person_masks: Sequence[NDArray[np.bool_]],
    role_masks: Sequence[NDArray[np.bool_] | None],
) -> list[NDArray[np.bool_]]:
    """Keep person masks not already covered above EXTRA_OVERLAP by marked roles."""
    marked: NDArray[np.bool_] | None = None
    for m in role_masks:
        if m is not None:
            marked = m if marked is None else marked | m
    if marked is None:
        return list(person_masks)
    kept: list[NDArray[np.bool_]] = []
    for m in person_masks:
        area = int(m.sum())
        if area and int((m & marked).sum()) / area <= EXTRA_OVERLAP:
            kept.append(m)
    return kept


def shade_background(
    near: NDArray[np.float32], state: ClayState, look: ClayLook = DEFAULT_LOOK
) -> tuple[NDArray[np.float32], NDArray[np.float32]]:
    frame_anchors: NDArray[np.float64] = np.asarray(np.percentile(near, [2, 98]), dtype=np.float64)
    state.anchors = (
        frame_anchors
        if state.anchors is None
        else ANCHOR_SMOOTHING * state.anchors + (1.0 - ANCHOR_SMOOTHING) * frame_anchors
    )
    span = max(1e-6, float(state.anchors[1] - state.anchors[0]))
    scaled: NDArray[np.float32] = np.clip((near - state.anchors[0]) / span, 0.0, 1.0).astype(
        np.float32
    )
    far, close = look.background
    blurred = cv2.GaussianBlur(scaled, (0, 0), 3)
    gray: NDArray[np.float32] = (far + (close - far) * blurred).astype(np.float32)
    return gray, scaled


def render_frame(
    near: NDArray[np.float32],
    role_masks: Sequence[NDArray[np.bool_] | None],
    colours: Sequence[Sequence[int]],
    order: Sequence[int],
    state: ClayState,
    extras: Sequence[NDArray[np.bool_]] | None = None,
    smoothing: float = MASK_SMOOTHING,
    look: ClayLook = DEFAULT_LOOK,
) -> NDArray[np.uint8]:
    gray, scaled = shade_background(near, state, look)
    dark = float(look.background[0])
    if extras:
        levels = [float(np.median(scaled[m])) if m.any() else 0.0 for m in extras]
        for idx in np.argsort(levels):
            i = int(idx)
            paint_outline(gray, extras[i], look.outline, dark)
            if look.crowd_level is None:
                paint_embossed_block(
                    gray, extras[i], EXTRA_FAR + (EXTRA_NEAR - EXTRA_FAR) * levels[i]
                )
            else:
                gray[extras[i]] = look.crowd_level
    canvas: NDArray[np.float32] = np.repeat(gray[:, :, None], 3, axis=2)
    cleaned: dict[int, NDArray[np.bool_] | None] = {}
    for r in order:
        raw = role_masks[r]
        cleaned[r] = clean_role_mask(raw) if raw is not None else None
    for pos, r in enumerate(order):
        lower = cleaned[r]
        if lower is None:
            continue
        for upper_idx in order[pos + 1 :]:
            upper = cleaned[upper_idx]
            if upper is not None:
                lower = fill_occlusion(lower, upper)
        cleaned[r] = lower
    for pos, r in enumerate(order):
        role_mask = cleaned[r]
        if role_mask is None:
            continue
        current: NDArray[np.float32] = role_mask.astype(np.float32)
        prev = state.accumulators[r]
        acc: NDArray[np.float32] = (
            current if prev is None else smoothing * prev + (1.0 - smoothing) * current
        )
        state.accumulators[r] = acc
        mask: NDArray[np.bool_] = acc > 0.5
        for upper_idx in order[pos + 1 :]:
            upper = cleaned[upper_idx]
            if upper is not None:
                mask &= ~upper
        if mask.any():
            paint_outline(canvas, mask, look.outline, dark)
            paint_colour_block(canvas, mask, colours[r], look.role_rim)
    rgb: NDArray[np.uint8] = np.clip(canvas, 0, 255).astype(np.uint8)
    return rgb
