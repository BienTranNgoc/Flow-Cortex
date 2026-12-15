"""Keep-source-background compositing, occlusion cutout, leak checks, and face gate logic."""

from __future__ import annotations

import math
from collections.abc import Iterable, Sequence
from typing import Literal, TypedDict

import cv2
import numpy as np
from numpy.typing import NDArray

from ..video_analysis.scenes import FPS
from . import clay
from .clay_plan import FaceWaiver

UNION_WINDOW = 12
GROW_PX = 9
OCCLUDER_NEAR_PCT = 0.65
MISSED_SHARE = 0.6
ASSIGN_OVERLAP = clay.EXTRA_OVERLAP
ASSIGN_TRACKED_SHARE = 0.5
LEAK_SHARE = 0.5
SHOT_SCORE = 0.12
PERSON_UNDER_KEPT_SHARE = LEAK_SHARE
EXTRA_GREY: tuple[int, int, int] = (150, 150, 150)
KEPT_GROW_PX = 3

FACE_TRACK_GAP = 2
FACE_TRACK_IOU = 0.3
FACE_CROP_PAD = 0.2
FACE_CROP_MAX = 256

_GROW_KERNEL = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (2 * GROW_PX + 1, 2 * GROW_PX + 1))
_KEPT_KERNEL = cv2.getStructuringElement(
    cv2.MORPH_ELLIPSE, (2 * KEPT_GROW_PX + 1, 2 * KEPT_GROW_PX + 1)
)


class BodyLeakValues(TypedDict):
    kind: Literal["body"]
    frameSec: float


class FaceLeakValues(TypedDict):
    kind: Literal["face"]
    frameSec: float
    faceTracks: int
    keptRoleName: str | None


class FaceHit(TypedDict):
    box: tuple[float, float, float, float]
    score: float
    centre: tuple[float, float]
    owner: int | None


class FaceTrack(TypedDict):
    id: int
    fromFrame: int
    toFrame: int
    box: tuple[float, float, float, float]
    score: float
    best: tuple[int, FaceHit]


def union_window(i: int, total: int, cuts: Iterable[int], window: int = UNION_WINDOW) -> range:
    cut_list = list(cuts)
    lo = max([0, i - window, *(c for c in cut_list if c <= i)])
    hi = min([total, i + window + 1, *(c for c in cut_list if c > i)])
    return range(lo, hi)


def _grown_union(masks: Iterable[NDArray[np.bool_] | None]) -> NDArray[np.bool_] | None:
    union: NDArray[np.bool_] | None = None
    for m in masks:
        if m is not None:
            union = m.copy() if union is None else union | m
    if union is None or not union.any():
        return union
    grown: NDArray[np.bool_] = cv2.dilate(union.astype(np.uint8), _GROW_KERNEL).astype(bool)
    return grown


def role_block(masks: Iterable[NDArray[np.bool_] | None]) -> NDArray[np.bool_] | None:
    grown = _grown_union(masks)
    if grown is None or not grown.any():
        return grown
    return clay.clean_role_mask(grown)


def _nearest_mask(
    masks: Sequence[NDArray[np.bool_] | None], centre: int
) -> NDArray[np.bool_] | None:
    for d in range(len(masks)):
        for j in (centre - d, centre + d):
            if 0 <= j < len(masks):
                candidate = masks[j]
                if candidate is not None and candidate.any():
                    return candidate
    return None


def product_block(
    masks: Sequence[NDArray[np.bool_] | None], centre: int
) -> NDArray[np.bool_] | None:
    mask = _nearest_mask(masks, centre)
    return None if mask is None else role_block([mask])


def kept_region(
    masks: Sequence[NDArray[np.bool_] | None], centre: int
) -> NDArray[np.bool_] | None:
    mask = _nearest_mask(masks, centre)
    if mask is None:
        return None
    region: NDArray[np.bool_] = cv2.dilate(mask.astype(np.uint8), _KEPT_KERNEL).astype(bool)
    return region


def shot_cuts(
    scores: Sequence[float], cuts: Iterable[int], threshold: float = SHOT_SCORE
) -> set[int]:
    found = {i for i, s in enumerate(scores) if i > 0 and s >= threshold}
    return {int(c) for c in cuts if c > 0} | found


def shot_index(i: int, cuts: Iterable[int]) -> int:
    return sum(1 for c in cuts if 0 < c <= i)


def allowed_shots(seeds: Iterable[int] | None, cuts: Iterable[int], total: int) -> set[int]:
    cut_list = list(cuts)
    if seeds is None:
        return set(range(shot_index(total - 1, cut_list) + 1)) if total > 0 else set()
    return {shot_index(s, cut_list) for s in seeds}


def drop_people_under_kept(
    kept: NDArray[np.bool_] | None, people: Iterable[NDArray[np.bool_] | None]
) -> tuple[NDArray[np.bool_] | None, bool]:
    if kept is None:
        return None, False
    dropped = False
    for person in people:
        if person is None:
            continue
        area = int(person.sum())
        if area == 0:
            continue
        if int((kept & person).sum()) >= PERSON_UNDER_KEPT_SHARE * area:
            kept = kept & ~person
            dropped = True
    return kept, dropped


def extra_block(masks: Iterable[NDArray[np.bool_] | None]) -> NDArray[np.bool_] | None:
    return _grown_union(masks)


def median_area(areas: Iterable[int]) -> float:
    present = [a for a in areas if a > 0]
    return float(np.median(present)) if present else 0.0


def missed_frame(area: int, median: float) -> bool:
    return median > 0 and area < MISSED_SHARE * median


def occluder_cutout(
    block: NDArray[np.bool_],
    near: NDArray[np.float32],
    visible: NDArray[np.bool_],
    missed: bool,
) -> NDArray[np.bool_]:
    if missed:
        return block.copy()
    occluder = near > float(np.quantile(near, OCCLUDER_NEAR_PCT))
    cutout: NDArray[np.bool_] = block & (~occluder | visible)
    return cutout


def assign_people(
    people: Iterable[NDArray[np.bool_]],
    tracked: Sequence[NDArray[np.bool_] | None],
) -> tuple[list[list[NDArray[np.bool_]]], list[NDArray[np.bool_]]]:
    assigned: list[list[NDArray[np.bool_]]] = [[] for _ in tracked]
    rest: list[NDArray[np.bool_]] = []
    for m in people:
        area = int(m.sum())
        if not area:
            continue
        best: int | None = None
        best_overlap = 0
        for r, t in enumerate(tracked):
            if t is None:
                continue
            overlap = int((m & t).sum())
            t_area = int(t.sum())
            if not overlap or not (
                overlap / area > ASSIGN_OVERLAP
                or (t_area and overlap / t_area >= ASSIGN_TRACKED_SHARE)
            ):
                continue
            if overlap > best_overlap:
                best, best_overlap = r, overlap
        (rest if best is None else assigned[best]).append(m)
    return assigned, rest


def one_piece(block: NDArray[np.bool_] | None) -> bool:
    if block is None or not block.any():
        return False
    count, _ = cv2.connectedComponents(block.astype(np.uint8), connectivity=8)
    return bool(count == 2)


def paint_frame(
    frame_rgb: NDArray[np.uint8],
    role_blocks: Sequence[NDArray[np.bool_] | None],
    colours: Sequence[Sequence[int]],
    order: Sequence[int],
    extra_blocks: Iterable[NDArray[np.bool_] | None],
    kept: NDArray[np.bool_] | None = None,
) -> tuple[NDArray[np.uint8], NDArray[np.bool_]]:
    canvas: NDArray[np.float32] = frame_rgb.astype(np.float32)
    painted: NDArray[np.bool_] = np.zeros(frame_rgb.shape[:2], dtype=bool)
    layers: list[tuple[NDArray[np.bool_] | None, Sequence[int]]] = [
        (b, EXTRA_GREY) for b in extra_blocks
    ]
    layers.extend((role_blocks[r], colours[r]) for r in order)
    for block, colour in layers:
        if block is not None and kept is not None:
            block = block & ~kept
        if block is not None and block.any():
            clay.paint_colour_block(canvas, block, colour)
            painted |= block
    rgb: NDArray[np.uint8] = np.clip(canvas, 0, 255).astype(np.uint8)
    return rgb, painted


def mask_outside_share(mask: NDArray[np.bool_], painted: NDArray[np.bool_]) -> float:
    area = int(mask.sum())
    if not area:
        return 0.0
    return int((mask & ~painted).sum()) / area


def scan_cover(
    painted: NDArray[np.bool_],
    amodal: Iterable[NDArray[np.bool_] | None],
    kept: NDArray[np.bool_] | None = None,
) -> NDArray[np.bool_]:
    cover: NDArray[np.bool_] = painted.copy()
    for block in (*amodal, kept):
        if block is not None:
            cover |= block
    return cover


def leak_verdict(scans: Iterable[tuple[int, Sequence[float]]]) -> tuple[int, int | None]:
    leaked = [frame for frame, shares in scans if any(s >= LEAK_SHARE for s in shares)]
    return len(leaked), (min(leaked) if leaked else None)


def leak_message(frame: int) -> str:
    return f"A real person's body is visible in the kept source background at {frame / FPS:.1f} s."


def leak_values(frame: int) -> BodyLeakValues:
    return {"kind": "body", "frameSec": round(frame / FPS, 1)}


def frame_faces(
    faces: Iterable[tuple[float, float, float, float, float]],
    painted: NDArray[np.bool_],
    kept: Sequence[tuple[int, NDArray[np.bool_] | None]] = (),
) -> list[FaceHit]:
    h, w = painted.shape
    out: list[FaceHit] = []
    for x, y, fw, fh, score in faces:
        cx, cy = x + fw / 2.0, y + fh / 2.0
        if fw <= 0 or fh <= 0 or not (0 <= cx < w and 0 <= cy < h):
            continue
        px, py = int(cx), int(cy)
        if painted[py, px]:
            continue
        owner = next((r for r, region in kept if region is not None and region[py, px]), None)
        out.append(
            {
                "box": (float(x), float(y), float(fw), float(fh)),
                "score": float(score),
                "centre": (cx / w, cy / h),
                "owner": owner,
            }
        )
    return out


def waived(face: FaceHit, frame: int, waivers: Sequence[FaceWaiver]) -> bool:
    cx, cy = face["centre"]
    return any(
        w.from_frame <= frame <= w.to_frame
        and w.box[0] <= cx <= w.box[2]
        and w.box[1] <= cy <= w.box[3]
        for w in waivers
    )


def _corners(box: tuple[float, float, float, float]) -> tuple[float, float, float, float]:
    x, y, w, h = box
    return x, y, x + w, y + h


def _iou(a: tuple[float, float, float, float], b: tuple[float, float, float, float]) -> float:
    ax0, ay0, ax1, ay1 = a
    bx0, by0, bx1, by1 = b
    iw, ih = min(ax1, bx1) - max(ax0, bx0), min(ay1, by1) - max(ay0, by0)
    if iw <= 0 or ih <= 0:
        return 0.0
    inter = iw * ih
    return inter / ((ax1 - ax0) * (ay1 - ay0) + (bx1 - bx0) * (by1 - by0) - inter)


def face_tracks(detections: Iterable[tuple[int, FaceHit]]) -> list[FaceTrack]:
    tracks: list[FaceTrack] = []
    last_boxes: list[tuple[float, float, float, float]] = []
    for frame, face in sorted(detections, key=lambda d: d[0]):
        corners = _corners(face["box"])
        best_idx: int | None = None
        best_iou = FACE_TRACK_IOU
        for idx, track in enumerate(tracks):
            if track["toFrame"] == frame or frame - track["toFrame"] > FACE_TRACK_GAP:
                continue
            iou = _iou(last_boxes[idx], corners)
            if iou >= best_iou:
                best_idx, best_iou = idx, iou
        if best_idx is None:
            tracks.append(
                {
                    "id": len(tracks) + 1,
                    "fromFrame": frame,
                    "toFrame": frame,
                    "box": corners,
                    "score": face["score"],
                    "best": (frame, face),
                }
            )
            last_boxes.append(corners)
            continue
        best = tracks[best_idx]
        x0, y0, x1, y1 = best["box"]
        best["box"] = (
            min(x0, corners[0]),
            min(y0, corners[1]),
            max(x1, corners[2]),
            max(y1, corners[3]),
        )
        best["toFrame"] = frame
        last_boxes[best_idx] = corners
        if face["score"] > best["score"]:
            best["score"] = face["score"]
            best["best"] = (frame, face)
    return tracks


def face_verdict(
    face_scans: Iterable[tuple[int, Sequence[FaceHit]]],
    waivers: Sequence[FaceWaiver],
) -> tuple[int, int | None, list[FaceTrack], int, int | None]:
    leaking: list[tuple[int, FaceHit]] = []
    waived_frames: set[int] = set()
    for frame, faces in face_scans:
        for face in faces:
            if waived(face, frame, waivers):
                waived_frames.add(frame)
            else:
                leaking.append((frame, face))
    if not leaking:
        return 0, None, [], len(waived_frames), None
    first = min(frame for frame, _ in leaking)
    lead = max((face for frame, face in leaking if frame == first), key=lambda f: f["score"])
    frames = len({frame for frame, _ in leaking})
    return frames, first, face_tracks(leaking), len(waived_frames), lead["owner"]


def face_crop(
    rgb: NDArray[np.uint8], box: tuple[float, float, float, float]
) -> NDArray[np.uint8]:
    h, w = rgb.shape[:2]
    x, y, fw, fh = box
    x0 = max(0, int(x - FACE_CROP_PAD * fw))
    y0 = max(0, int(y - FACE_CROP_PAD * fh))
    x1 = min(w, math.ceil(x + fw + FACE_CROP_PAD * fw))
    y1 = min(h, math.ceil(y + fh + FACE_CROP_PAD * fh))
    crop: NDArray[np.uint8] = rgb[y0 : max(y0 + 1, y1), x0 : max(x0 + 1, x1)]
    side = max(crop.shape[:2])
    if side > FACE_CROP_MAX:
        scale = FACE_CROP_MAX / side
        size = (max(1, round(crop.shape[1] * scale)), max(1, round(crop.shape[0] * scale)))
        crop = np.asarray(cv2.resize(crop, size, interpolation=cv2.INTER_AREA), dtype=np.uint8)
    out: NDArray[np.uint8] = np.ascontiguousarray(crop)
    return out


def face_leak_message(frame: int, tracks: int, kept_label: str | None = None) -> str:
    where = (
        f"A real person's face is visible in the kept source background at "
        f"{frame / FPS:.1f} s ({tracks} face tracks)"
    )
    if kept_label:
        return f'{where}, inside the keep-as-filmed region of "{kept_label}".'
    return f"{where}."


def face_leak_values(
    frame: int, tracks: int, kept_label: str | None = None
) -> FaceLeakValues:
    return {
        "kind": "face",
        "frameSec": round(frame / FPS, 1),
        "faceTracks": tracks,
        "keptRoleName": kept_label,
    }
