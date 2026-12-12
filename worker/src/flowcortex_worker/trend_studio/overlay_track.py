"""Static text-overlay box tracking across sampled clip frames (standard library only)."""

from __future__ import annotations

from collections.abc import Iterable, Mapping, Sequence
from dataclasses import dataclass, field
from itertools import pairwise
from statistics import median

from ..video_analysis.scenes import FPS

STEP = 3
BAND_OVERLAP = 0.5
DRIFT = 0.02
MIN_FRAMES = FPS // 2
STEADY_SHARE = 0.75
LINE_GAP = 3
MISSED_SAMPLES = 1

ANCHORS = ("left", "centre", "right")

Box4 = tuple[int, int, int, int]


@dataclass
class Track:
    shot: int
    frames: list[int] = field(default_factory=list)
    boxes: list[Box4] = field(default_factory=list)
    static: bool = False
    fixed: tuple[str, ...] = ()
    overlay: bool = False


def shots(total: int, cuts: Iterable[int] | None) -> list[tuple[int, int]]:
    """Return [(start, end)] half-open shot spans from cut points, ignoring 0 and out-of-range."""
    edges = [0, *sorted(c for c in set(cuts or ()) if 0 < c < total), total]
    return [(a, z) for a, z in pairwise(edges) if z > a]


def sample_frames(total: int, cuts: Iterable[int] | None, step: int = STEP) -> list[int]:
    return [f for a, z in shots(total, cuts) for f in range(a, z, step)]


def _vertical_share(a: Sequence[float], b: Sequence[float]) -> float:
    smaller = min(a[3] - a[2], b[3] - b[2])
    return (min(a[3], b[3]) - max(a[2], b[2])) / smaller if smaller > 0 else 0.0


def same_band(a: Sequence[float], b: Sequence[float]) -> bool:
    return _vertical_share(a, b) >= BAND_OVERLAP and min(a[1], b[1]) > max(a[0], b[0])


def merge_lines(boxes: Iterable[Sequence[int]]) -> list[Box4]:
    """Merge horizontal fragments on the same line separated by at most LINE_GAP line heights."""
    lines: list[Box4] = [(int(b[0]), int(b[1]), int(b[2]), int(b[3])) for b in boxes]
    merged = True
    while merged:
        merged = False
        for i in range(len(lines)):
            for j in range(i + 1, len(lines)):
                a, b = lines[i], lines[j]
                gap = max(a[0], b[0]) - min(a[1], b[1])
                if _vertical_share(a, b) >= BAND_OVERLAP and gap <= LINE_GAP * min(
                    a[3] - a[2], b[3] - b[2]
                ):
                    lines[i] = (
                        min(a[0], b[0]),
                        max(a[1], b[1]),
                        min(a[2], b[2]),
                        max(a[3], b[3]),
                    )
                    del lines[j]
                    merged = True
                    break
            if merged:
                break
    return lines


def _anchor(box: Sequence[float], name: str) -> float:
    x0, x1 = box[0], box[1]
    if name == "left":
        return float(x0)
    if name == "right":
        return float(x1)
    return (x0 + x1) / 2.0


def _steady(values: Sequence[float], tolerance: float) -> bool:
    mid = median(values)
    return sum(abs(v - mid) <= tolerance for v in values) >= STEADY_SHARE * len(values)


def _median_box(boxes: Sequence[Box4]) -> tuple[float, float, float, float]:
    return (
        float(median(b[0] for b in boxes)),
        float(median(b[1] for b in boxes)),
        float(median(b[2] for b in boxes)),
        float(median(b[3] for b in boxes)),
    )


def _shot_of(frame: int, bounds: Sequence[tuple[int, int]]) -> int:
    return next(i for i, (a, z) in enumerate(bounds) if a <= frame < z)


def build_tracks(
    boxes_by_frame: Mapping[int, Sequence[Sequence[int]] | None],
    cuts: Iterable[int] | None,
    width: int,
    height: int,
    step: int = STEP,
) -> list[Track]:
    """Link sampled text boxes within each shot into tracks and classify static overlays."""
    frames = sorted(boxes_by_frame)
    total = (frames[-1] + 1) if frames else 0
    bounds = shots(total, cuts)
    tracks: list[Track] = []
    for f in frames:
        shot = _shot_of(f, bounds)
        open_ = [
            t
            for t in tracks
            if t.shot == shot and 0 < f - t.frames[-1] <= (MISSED_SAMPLES + 1) * step
        ]
        boxes = merge_lines(boxes_by_frame[f] or ())
        pairs = sorted(
            (_vertical_share(b, t.boxes[-1]), -t.frames[-1], i, j)
            for i, b in enumerate(boxes)
            for j, t in enumerate(open_)
            if same_band(b, t.boxes[-1])
        )
        took_box: set[int] = set()
        took_track: set[int] = set()
        for _, _, i, j in reversed(pairs):
            if i in took_box or j in took_track:
                continue
            took_box.add(i)
            took_track.add(j)
            open_[j].frames.append(f)
            open_[j].boxes.append(boxes[i])
        for i, b in enumerate(boxes):
            if i not in took_box:
                tracks.append(Track(shot=shot, frames=[f], boxes=[b]))
    for t in tracks:
        centre_y = [(b[2] + b[3]) / 2.0 for b in t.boxes]
        t.fixed = tuple(
            a for a in ANCHORS if _steady([_anchor(b, a) for b in t.boxes], DRIFT * width)
        )
        t.static = _steady(centre_y, DRIFT * height) and bool(t.fixed)
        t.overlay = t.static and t.frames[-1] - t.frames[0] + step >= MIN_FRAMES
    still = [(t, _median_box(t.boxes)) for t in tracks if t.static]
    for t, box in still:
        if t.overlay:
            continue
        t.overlay = any(
            u.shot != t.shot
            and same_band(box, other)
            and any(
                a in u.fixed and abs(_anchor(box, a) - _anchor(other, a)) <= DRIFT * width
                for a in t.fixed
            )
            for u, other in still
        )
    return tracks


def overlay_count(tracks: Sequence[Track], width: int) -> int:
    """Count distinct static overlays, merging tracks sharing a band and fixed horizontal anchor."""
    marks = [(t, _median_box(t.boxes)) for t in tracks if t.overlay]
    parent = list(range(len(marks)))

    def root(i: int) -> int:
        while parent[i] != i:
            parent[i] = parent[parent[i]]
            i = parent[i]
        return i

    for i, (t, a) in enumerate(marks):
        for j, (u, b) in enumerate(marks[:i]):
            if same_band(a, b) and any(
                k in u.fixed and abs(_anchor(a, k) - _anchor(b, k)) <= DRIFT * width
                for k in t.fixed
            ):
                parent[root(i)] = root(j)
    return len({root(i) for i in range(len(marks))})


def overlay_boxes_by_frame(
    tracks: Sequence[Track], total: int, cuts: Iterable[int] | None, step: int = STEP
) -> list[list[Box4]]:
    """Expand sampled overlay tracks to per-frame boxes without crossing shot boundaries."""
    bounds = shots(total, cuts)
    out: list[list[Box4]] = [[] for _ in range(total)]
    for t in tracks:
        if not t.overlay:
            continue
        end = bounds[_shot_of(t.frames[0], bounds)][1]
        for k, (f, box) in enumerate(zip(t.frames, t.boxes, strict=True)):
            after = t.boxes[k + 1] if k + 1 < len(t.boxes) else None
            stop = t.frames[k + 1] if after is not None else min(f + step, end)
            for g in range(f, min(stop, total)):
                out[g].append(box)
                if g > f and after is not None and after != box:
                    out[g].append(after)
    return out
