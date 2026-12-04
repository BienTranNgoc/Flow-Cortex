"""Bit-packed mask stacks and the short-gap fill, used by the tracker child only.

A packed stack is `[frame, height, ceil(width / 8)]` uint8, bit-packed along the width: 8 times
smaller than bool, and slicing or joining along the frame axis stays valid. Needs numpy, so the
standard-library side (handler, plan rules) must not import this module.
"""

from __future__ import annotations

from collections.abc import Sequence

import numpy as np
from numpy.typing import NDArray

from .tracking import MAX_GAP, find_gaps

# Below this a mask is tracker speckle, not an object.
MIN_MASK_PIXELS = 16

_POPCOUNT = np.array([bin(i).count("1") for i in range(256)], dtype=np.int64)

Packed = NDArray[np.uint8]


def pack(masks: NDArray[np.bool_]) -> Packed:
    return np.packbits(masks, axis=-1)


def unpack_frame(packed_frame: Packed, width: int) -> NDArray[np.bool_]:
    return np.unpackbits(packed_frame, axis=-1, count=width).astype(bool)


def packed_width(width: int) -> int:
    return (width + 7) // 8


def present_flags(packed: Packed) -> NDArray[np.bool_]:
    """Whether each frame holds at least `MIN_MASK_PIXELS` set pixels."""
    if len(packed) == 0:
        return np.zeros(0, dtype=bool)
    counts = _POPCOUNT[packed].reshape(len(packed), -1).sum(axis=1)
    flags: NDArray[np.bool_] = counts >= MIN_MASK_PIXELS
    return flags


def fill_short_gaps(
    packed: Packed, flags: Sequence[bool] | NDArray[np.bool_], max_run: int = MAX_GAP
) -> Packed:
    """Fill, in place, each run of at most `max_run` absent frames with the previous frame's mask,
    or the next frame's when the run starts the stack. Longer runs and a stack with no mask are
    left as they are."""
    # `max_run=0` reports every run of absent frames, whatever its length.
    for start, end in find_gaps([bool(flag) for flag in flags], 0, 0):
        if end - start + 1 > max_run:
            continue
        if start > 0:
            packed[start : end + 1] = packed[start - 1]
        elif end + 1 < len(packed):
            packed[start : end + 1] = packed[end + 1]
    return packed
