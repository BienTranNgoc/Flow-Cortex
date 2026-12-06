"""Roles and operator marks of a tracking job: validated before any process runs.

Standard library only, so a worker image without numpy imports it. Coordinates and frame
numbers follow strict JSON types: a string or a boolean is refused where a number is expected.
"""

from __future__ import annotations

import math
from dataclasses import dataclass
from typing import Any, TypeGuard

from ..errors import PermanentError
from ..video_analysis.scenes import middle_frame
from .scenes import Scene

MAX_ROLES = 30
MAX_KEY_LENGTH = 64
# Highest object count of one product role (instances 0..7).
MAX_INSTANCES = 8

Point = tuple[float, float]
Box = tuple[float, float, float, float]
Marks = dict[tuple[str, int, int], list["Mark"]]


@dataclass(frozen=True)
class Role:
    key: str
    product: bool


@dataclass(frozen=True)
class Mark:
    """One seed on `frame`: exactly one of `points` or `box`, plus optional exclusion points."""

    frame: int
    points: tuple[Point, ...] | None = None
    box: Box | None = None
    negative: tuple[Point, ...] = ()


def _shown(value: object) -> str:
    """A caller-supplied value as it may appear in a message: bounded, never the whole payload."""
    text = repr(value)
    return text if len(text) <= 70 else f"{text[:67]}..."


def _role_violation(position: int, detail: str) -> PermanentError:
    return PermanentError("contract_violation", f"role {position}: {detail}")


def _mark_violation(position: int, role: object, detail: str) -> PermanentError:
    return PermanentError("contract_violation", f"mark {position} (role {_shown(role)}): {detail}")


def validate_roles(raw: Any) -> list[Role]:
    """`roles` param: 1 to 30 objects with unique keys of 1 to 64 characters; other keys ignored."""
    if not isinstance(raw, list) or not raw:
        raise PermanentError("contract_violation", "roles must be a non-empty list")
    if len(raw) > MAX_ROLES:
        raise PermanentError(
            "contract_violation", f"roles holds {len(raw)} items, at most {MAX_ROLES} allowed"
        )
    roles: list[Role] = []
    seen: set[str] = set()
    for position, item in enumerate(raw):
        if not isinstance(item, dict):
            raise _role_violation(position, "must be an object")
        key = item.get("key")
        if not isinstance(key, str) or not 1 <= len(key) <= MAX_KEY_LENGTH:
            raise _role_violation(
                position, f"key must be a string of 1 to {MAX_KEY_LENGTH} characters"
            )
        if key in seen:
            raise _role_violation(position, f"key {_shown(key)} repeats an earlier role")
        kind = item.get("kind")
        if kind is not None and kind not in ("subject", "product"):
            raise _role_violation(
                position, f'kind must be "subject" or "product", got {_shown(kind)}'
            )
        seen.add(key)
        roles.append(Role(key, kind == "product"))
    return roles


def _whole(value: Any) -> TypeGuard[int]:
    return type(value) is int


def _coordinate(position: int, role: str, value: Any) -> float:
    if type(value) not in (int, float) or not math.isfinite(value) or not 0 <= value <= 1:
        raise _mark_violation(
            position, role, f"coordinates must be numbers between 0 and 1, got {_shown(value)}"
        )
    return float(value)


def _point(position: int, role: str, raw: Any) -> Point:
    if not isinstance(raw, list) or len(raw) != 2:
        raise _mark_violation(position, role, f"a point must be [x, y], got {_shown(raw)}")
    return (_coordinate(position, role, raw[0]), _coordinate(position, role, raw[1]))


def _points(position: int, role: str, raw: Any, what: str) -> tuple[Point, ...]:
    if not isinstance(raw, list):
        raise _mark_violation(position, role, f"{what} must be a list")
    return tuple(_point(position, role, item) for item in raw)


def _box(position: int, role: str, raw: Any) -> Box:
    if not isinstance(raw, list) or len(raw) != 4:
        raise _mark_violation(position, role, "box must be [x0, y0, x1, y1]")
    x0, y0, x1, y1 = (_coordinate(position, role, value) for value in raw)
    if x1 <= x0 or y1 <= y0:
        raise _mark_violation(position, role, "box needs x0 < x1 and y0 < y1")
    return (x0, y0, x1, y1)


def _seed(position: int, role: str, item: dict[str, Any]) -> tuple[Any, Any, tuple[Point, ...]]:
    """Points or box, and the exclusion points, of one mark as parsed values."""
    points, box, negative = item.get("points"), item.get("box"), item.get("negative")
    if (points is None) == (box is None):
        if points is None and negative:
            raise _mark_violation(position, role, "negative points need points or a box")
        raise _mark_violation(position, role, "give either points or a box, not both or neither")
    parsed_negative = () if negative is None else _points(position, role, negative, "negative")
    if box is not None:
        return None, _box(position, role, box), parsed_negative
    parsed = _points(position, role, points, "points")
    if not parsed:
        raise _mark_violation(position, role, "points must not be empty")
    return parsed, None, parsed_negative


def validate_marks(roles: list[Role], raw: Any, scenes: list[Scene]) -> Marks:
    """`marks` param as `{(role, scene, instance): [Mark, …]}`, each list ordered by frame.

    `frame` is absolute in the clip and defaults to the scene's middle frame; `instance`
    defaults to 0 and is above 0 only for a product role. Every role must be marked.
    """
    if not isinstance(raw, list):
        raise PermanentError("contract_violation", "marks must be a list")
    products = {role.key: role.product for role in roles}
    marks: Marks = {}
    taken: set[tuple[str, int, int, int]] = set()
    for position, item in enumerate(raw):
        if not isinstance(item, dict):
            raise PermanentError("contract_violation", f"mark {position}: must be an object")
        role = item.get("roleKey")
        if not isinstance(role, str) or role not in products:
            raise PermanentError(
                "contract_violation", f"mark {position}: roleKey {_shown(role)} is not a role"
            )
        scene_index = item.get("scene")
        if not _whole(scene_index) or not 0 <= scene_index < len(scenes):
            raise _mark_violation(
                position, role, f"scene {_shown(scene_index)} is not one of {len(scenes)} scenes"
            )
        scene = scenes[scene_index]
        frame = item.get("frame")
        if frame is None:
            frame = middle_frame(scene.start_frame, scene.end_frame)
        elif not _whole(frame) or not scene.start_frame <= frame < scene.end_frame:
            raise _mark_violation(
                position,
                role,
                f"frame {_shown(frame)} is not a whole number in scene {scene_index} "
                f"[{scene.start_frame}, {scene.end_frame})",
            )
        instance = item.get("instance")
        if instance is None:
            instance = 0
        if not _whole(instance) or not 0 <= instance < MAX_INSTANCES:
            raise _mark_violation(
                position, role, f"instance must be a whole number from 0 to {MAX_INSTANCES - 1}"
            )
        if instance > 0 and not products[role]:
            raise _mark_violation(position, role, "only a product role has more than one object")
        if (role, scene_index, instance, frame) in taken:
            raise _mark_violation(
                position,
                role,
                f"scene {scene_index} instance {instance} is already marked on frame {frame}",
            )
        taken.add((role, scene_index, instance, frame))
        points, box, negative = _seed(position, role, item)
        marks.setdefault((role, scene_index, instance), []).append(
            Mark(frame, points, box, negative)
        )
    for object_marks in marks.values():
        object_marks.sort(key=lambda mark: mark.frame)
    marked = {role for role, _, _ in marks}
    for position, role_def in enumerate(roles):
        if role_def.key not in marked:
            raise PermanentError(
                "contract_violation",
                f"role {_shown(role_def.key)} (position {position}) is not marked in any scene",
            )
    return marks


def to_pixels(marks: list[Mark], width: int, height: int, scene_start: int) -> list[Mark]:
    """Marks of one object in pixels, with frames local to the scene starting at `scene_start`."""

    def pixels(point: Point) -> Point:
        return (point[0] * width, point[1] * height)

    scaled: list[Mark] = []
    for mark in marks:
        box = None
        if mark.box is not None:
            x0, y0, x1, y1 = mark.box
            box = (x0 * width, y0 * height, x1 * width, y1 * height)
        points = None if mark.points is None else tuple(pixels(p) for p in mark.points)
        negative = tuple(pixels(p) for p in mark.negative)
        scaled.append(Mark(mark.frame - scene_start, points, box, negative))
    return scaled


def object_count(marks: Marks) -> dict[str, int]:
    """Objects per marked role: its highest marked instance plus one, at least 1."""
    counts: dict[str, int] = {}
    for role, _, instance in marks:
        counts[role] = max(counts.get(role, 1), instance + 1)
    return counts


def mark_frames(marks: Marks, key: str) -> list[int]:
    """Absolute frames of a role's marks over every scene and instance, ascending, distinct."""
    frames = {
        mark.frame
        for (role, _, _), object_marks in marks.items()
        if role == key
        for mark in object_marks
    }
    return sorted(frames)
