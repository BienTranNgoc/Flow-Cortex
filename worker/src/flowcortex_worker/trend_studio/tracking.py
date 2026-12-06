"""Window, work and gap rules of role tracking, and the plan and report the two processes share.

Standard library only: the handler applies these rules before the tracker child starts and after
it returns, and the child parses the plan with the same code the handler wrote it with.
"""

from __future__ import annotations

import json
import math
from collections.abc import Sequence
from dataclasses import dataclass
from typing import Any, Literal, NoReturn

from ..errors import PermanentError
from ..video_analysis.scenes import FPS
from .marks import MAX_INSTANCES, Box, Marks, Point
from .scenes import Scene

# SAM 2 holds about 12.6 MB per frame of a window, so a 145-frame window is about 1.8 GB.
WINDOW_FRAMES = 6 * FPS
MAX_GAP = 6
# Xood's cap of 60 minutes at 17 s of tracker time per clip second per pass; the backend pre-check
# counts the same way.
MAX_PASS_FRAMES = 3600 * FPS // 17

PLAN_VERSION = 1
FRAME_PATTERN = "track_frame_%05d.jpg"


def frame_name(index: int) -> str:
    """The file name of decoded frame `index` (`FRAME_PATTERN` filled in)."""
    return FRAME_PATTERN % (index,)  # a tuple operand: a string format, never a modulo by `index`


@dataclass(frozen=True)
class Window:
    """Frames `[start, end)` of a scene. `key` windows hold `seeds` (local frames); `fwd` and
    `back` follow the nearest key window from their first and last frame."""

    start: int
    end: int
    kind: Literal["key", "fwd", "back"]
    seeds: tuple[int, ...]


def _nearest_key(key_ids: Sequence[int], chunk: int) -> int:
    """The key chunk nearest to `chunk`, the earlier on a tie."""
    return min(key_ids, key=lambda k: (abs(k - chunk), k))


def plan_windows(frame_count: int, seeds: Sequence[int], size: int = WINDOW_FRAMES) -> list[Window]:
    """Windows of at most `size + 1` frames over a scene of `frame_count`, each sharing its last
    frame with the next one so the mask there seeds it.

    Every window holding a seed is a key window; an unmarked one follows the nearest key window,
    the earlier on a tie, and is `fwd` when that window lies before it, `back` otherwise. Order:
    key windows, `fwd` ascending, `back` descending, so every window's source is tracked first.
    """
    marked = sorted(set(seeds))
    if frame_count < 1 or size < 1:
        raise ValueError("frame_count and size must be positive")
    if not marked or marked[0] < 0 or marked[-1] >= frame_count:
        raise ValueError(f"seeds must be non-empty frames inside [0, {frame_count})")
    chunks = [(a, min(a + size, frame_count)) for a in range(0, frame_count, size)]
    spans = [(a, b + 1 if i < len(chunks) - 1 else b) for i, (a, b) in enumerate(chunks)]
    in_chunk: dict[int, list[int]] = {}
    for frame in marked:
        in_chunk.setdefault(frame // size, []).append(frame)
    key_ids = sorted(in_chunk)
    keys = [Window(*spans[i], "key", tuple(in_chunk[i])) for i in key_ids]
    forward: list[Window] = []
    backward: list[Window] = []
    for i, (start, end) in enumerate(spans):
        if i in in_chunk:
            continue
        nearest = _nearest_key(key_ids, i)
        if nearest < i:
            forward.append(Window(start, end, "fwd", ()))
        else:
            backward.append(Window(start, end, "back", ()))
    return keys + forward + backward[::-1]


def pass_frames(scenes: list[Scene], marks: Marks, size: int = WINDOW_FRAMES) -> int:
    """Frame·passes of the job: per marked object and window, its frames times max(1, its marks)."""
    by_index = {scene.index: scene for scene in scenes}
    total = 0
    for (_, scene_index, _), object_marks in marks.items():
        scene = by_index[scene_index]
        count = scene.end_frame - scene.start_frame
        local = [mark.frame - scene.start_frame for mark in object_marks]
        for window in plan_windows(count, local, size):
            total += max(1, len(window.seeds)) * (window.end - window.start)
    return total


def check_work(frame_passes: int) -> None:
    if frame_passes > MAX_PASS_FRAMES:
        raise PermanentError(
            "duration_exceeded",
            f"tracking needs {frame_passes} frame passes, at most {MAX_PASS_FRAMES} allowed; "
            "mark fewer roles or use a shorter clip",
        )


def find_gaps(
    flags: Sequence[bool], first_frame: int, max_run: int = MAX_GAP
) -> list[tuple[int, int]]:
    """Runs of absent frames longer than `max_run` as absolute `(from, to)`, both inclusive."""
    gaps: list[tuple[int, int]] = []
    start: int | None = None
    for i, present in enumerate([*flags, True]):
        if not present and start is None:
            start = i
        elif present and start is not None:
            if i - start > max_run:
                gaps.append((first_frame + start, first_frame + i - 1))
            start = None
    return gaps


@dataclass(frozen=True)
class PlanMark:
    """A mark in pixels; `frame` is local to the object's scene."""

    frame: int
    points: tuple[Point, ...] | None
    box: Box | None
    negative: tuple[Point, ...]


@dataclass(frozen=True)
class PlanObject:
    """One marked (role, scene, instance) over the scene's absolute frames `[start, end)`."""

    role: str
    scene: int
    instance: int
    start: int
    end: int
    marks: tuple[PlanMark, ...]


@dataclass(frozen=True)
class TrackPlan:
    width: int
    height: int
    frame_count: int
    decoded_frames: int
    roles: tuple[str, ...]
    seeds: tuple[tuple[int, ...], ...]
    objects: tuple[PlanObject, ...]

    def to_json(self) -> str:
        return json.dumps(
            {
                "version": PLAN_VERSION,
                "width": self.width,
                "height": self.height,
                "frameCount": self.frame_count,
                "decodedFrames": self.decoded_frames,
                "framePattern": FRAME_PATTERN,
                "roles": list(self.roles),
                "seeds": [list(frames) for frames in self.seeds],
                "objects": [
                    {
                        "role": obj.role,
                        "scene": obj.scene,
                        "instance": obj.instance,
                        "start": obj.start,
                        "end": obj.end,
                        "marks": [_mark_json(mark) for mark in obj.marks],
                    }
                    for obj in self.objects
                ],
            }
        )

    @classmethod
    def from_json(cls, text: str) -> TrackPlan:
        """Parse a plan; `ValueError` on a missing or extra key, wrong type or bad value."""
        data = _exact(_loads(text), _PLAN_KEYS, "plan")
        if data["version"] != PLAN_VERSION or type(data["version"]) is not int:
            raise ValueError(f"plan version must be {PLAN_VERSION}")
        width, height = _int(data["width"], "width", 1), _int(data["height"], "height", 1)
        frame_count = _int(data["frameCount"], "frameCount", 1)
        decoded = _int(data["decodedFrames"], "decodedFrames", 1)
        if decoded > frame_count:
            raise ValueError("decodedFrames must not exceed frameCount")
        if data["framePattern"] != FRAME_PATTERN:
            raise ValueError(f"framePattern must be {FRAME_PATTERN}")
        roles = _roles(data["roles"])
        seeds = _seeds(data["seeds"], len(roles), frame_count)
        objects = _list(data["objects"], "objects", 1)
        parsed = tuple(
            _plan_object(item, i, roles, width, height, frame_count, decoded)
            for i, item in enumerate(objects)
        )
        return cls(width, height, frame_count, decoded, roles, seeds, parsed)


def parse_report(text: str, plan: TrackPlan) -> list[list[bool]]:
    """The child's report as one presence list per plan object, in plan order.

    The report must list exactly the planned objects in plan order, each `present` list holding
    one 0 or 1 per frame of its scene, and 0 on frames the decode did not write.
    """
    data = _exact(_loads(text), {"objects"}, "report")
    items = _list(data["objects"], "objects")
    if len(items) != len(plan.objects):
        raise ValueError(f"report lists {len(items)} objects, the plan holds {len(plan.objects)}")
    presence: list[list[bool]] = []
    for i, (item, planned) in enumerate(zip(items, plan.objects, strict=True)):
        entry = _exact(item, {"role", "scene", "instance", "present"}, f"report object {i}")
        if (entry["role"], entry["scene"], entry["instance"]) != (
            planned.role,
            planned.scene,
            planned.instance,
        ) or type(entry["scene"]) is not int or type(entry["instance"]) is not int:
            raise ValueError(f"report object {i} is not the planned role, scene and instance")
        values = _list(entry["present"], f"report object {i} present")
        if len(values) != planned.end - planned.start:
            raise ValueError(
                f"report object {i} holds {len(values)} frames, the scene has "
                f"{planned.end - planned.start}"
            )
        flags: list[bool] = []
        for offset, value in enumerate(values):
            if type(value) is not int or value not in (0, 1):
                raise ValueError(f"report object {i} frame {offset} must be 0 or 1")
            if value and planned.start + offset >= plan.decoded_frames:
                raise ValueError(
                    f"report object {i} marks frame {planned.start + offset} present "
                    "past the decoded frames"
                )
            flags.append(bool(value))
        presence.append(flags)
    return presence


_PLAN_KEYS = {
    "version",
    "width",
    "height",
    "frameCount",
    "decodedFrames",
    "framePattern",
    "roles",
    "seeds",
    "objects",
}
_OBJECT_KEYS = {"role", "scene", "instance", "start", "end", "marks"}
_MARK_KEYS = {"frame", "points", "box", "negative"}


def _mark_json(mark: PlanMark) -> dict[str, Any]:
    return {
        "frame": mark.frame,
        "points": None if mark.points is None else [list(p) for p in mark.points],
        "box": None if mark.box is None else list(mark.box),
        "negative": [list(p) for p in mark.negative],
    }


def _reject_constant(name: str) -> NoReturn:
    raise ValueError(f"{name} is not a JSON number")


def _loads(text: str) -> Any:
    try:
        return json.loads(text, parse_constant=_reject_constant)
    except RecursionError:
        raise ValueError("nested too deeply") from None


def _exact(value: Any, keys: set[str], what: str) -> dict[str, Any]:
    if not isinstance(value, dict):
        raise ValueError(f"{what} must be an object")
    missing, extra = keys - set(value), set(value) - keys
    if missing or extra:
        raise ValueError(f"{what} keys: missing {sorted(missing)}, unexpected {sorted(extra)}")
    return value


def _list(value: Any, what: str, minimum: int = 0) -> list[Any]:
    if not isinstance(value, list) or len(value) < minimum:
        raise ValueError(f"{what} must be a list of at least {minimum} items")
    return value


def _int(value: Any, what: str, minimum: int = 0) -> int:
    if type(value) is not int or value < minimum:
        raise ValueError(f"{what} must be a whole number of at least {minimum}")
    return value


def _number(value: Any, what: str, upper: float) -> float:
    if type(value) not in (int, float) or not math.isfinite(value) or not 0 <= value <= upper:
        raise ValueError(f"{what} must be a number from 0 to {upper}")
    return float(value)


def _roles(raw: Any) -> tuple[str, ...]:
    keys = _list(raw, "roles", 1)
    if any(not isinstance(key, str) or not key for key in keys) or len(set(keys)) != len(keys):
        raise ValueError("roles must be unique non-empty strings")
    return tuple(keys)


def _seeds(raw: Any, role_count: int, frame_count: int) -> tuple[tuple[int, ...], ...]:
    per_role = _list(raw, "seeds")
    if len(per_role) != role_count:
        raise ValueError(f"seeds holds {len(per_role)} lists for {role_count} roles")
    parsed: list[tuple[int, ...]] = []
    for i, frames in enumerate(per_role):
        values = [_int(frame, f"seeds {i} frame") for frame in _list(frames, f"seeds {i}")]
        if values != sorted(set(values)) or any(frame >= frame_count for frame in values):
            raise ValueError(f"seeds {i} must be ascending distinct frames below {frame_count}")
        parsed.append(tuple(values))
    return tuple(parsed)


def _point(raw: Any, what: str, width: int, height: int) -> Point:
    pair = _list(raw, what)
    if len(pair) != 2:
        raise ValueError(f"{what} must be [x, y]")
    return (_number(pair[0], what, width), _number(pair[1], what, height))


def _plan_mark(
    raw: Any, where: str, length: int, start: int, width: int, height: int, decoded: int
) -> PlanMark:
    data = _exact(raw, _MARK_KEYS, where)
    frame = _int(data["frame"], f"{where} frame")
    if frame >= length or start + frame >= decoded:
        raise ValueError(f"{where} frame {frame} is outside the scene or the decoded frames")
    if (data["points"] is None) == (data["box"] is None):
        raise ValueError(f"{where} needs exactly one of points or box")
    points = box = None
    if data["points"] is not None:
        listed = _list(data["points"], f"{where} points", 1)
        points = tuple(_point(p, f"{where} point", width, height) for p in listed)
    else:
        corners = _list(data["box"], f"{where} box")
        if len(corners) != 4:
            raise ValueError(f"{where} box must be [x0, y0, x1, y1]")
        x0, x1 = (_number(corners[i], f"{where} box", width) for i in (0, 2))
        y0, y1 = (_number(corners[i], f"{where} box", height) for i in (1, 3))
        if x1 <= x0 or y1 <= y0:
            raise ValueError(f"{where} box needs x0 < x1 and y0 < y1")
        box = (x0, y0, x1, y1)
    negative = tuple(
        _point(p, f"{where} negative point", width, height)
        for p in _list(data["negative"], f"{where} negative")
    )
    return PlanMark(frame, points, box, negative)


def _plan_object(
    raw: Any,
    position: int,
    roles: tuple[str, ...],
    width: int,
    height: int,
    frame_count: int,
    decoded: int,
) -> PlanObject:
    where = f"object {position}"
    data = _exact(raw, _OBJECT_KEYS, where)
    role = data["role"]
    if not isinstance(role, str) or role not in roles:
        raise ValueError(f"{where} role is not one of the plan's roles")
    scene = _int(data["scene"], f"{where} scene")
    instance = _int(data["instance"], f"{where} instance")
    if instance >= MAX_INSTANCES:
        raise ValueError(f"{where} instance must be below {MAX_INSTANCES}")
    start, end = _int(data["start"], f"{where} start"), _int(data["end"], f"{where} end", 1)
    if not start < end <= frame_count:
        raise ValueError(f"{where} range [{start}, {end}) must lie inside frameCount")
    items = _list(data["marks"], f"{where} marks", 1)
    marks = tuple(
        _plan_mark(item, f"{where} mark {i}", end - start, start, width, height, decoded)
        for i, item in enumerate(items)
    )
    frames = [mark.frame for mark in marks]
    if frames != sorted(set(frames)):
        raise ValueError(f"{where} marks must be ascending distinct frames")
    return PlanObject(role, scene, instance, start, end, marks)

