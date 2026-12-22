"""Clay-render parameter validation, plan/report JSON contracts, and stdlib npz inspection."""

from __future__ import annotations

import ast
import json
import math
import struct
import zipfile
import zlib
from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Literal, NoReturn, TypeGuard

from ..errors import PermanentError
from ..video_analysis.scenes import FPS
from .palette import MAX_ROLES, PALETTE, SOURCE_TINTS

CLAY: Literal["clay"] = "clay"
SOURCE: Literal["source"] = "source"
SUBJECT: Literal["subject"] = "subject"
PRODUCT: Literal["product"] = "product"

MAX_PASS_FRAMES = 30 * FPS
MAX_WAIVERS = 50
MAX_REPORT_TRACKS = 100
MAX_KEY_LENGTH = 64
PLAN_VERSION = 1
REPORT_VERSION = 1
SINGLE_ROLE_GREY: tuple[int, int, int] = (225, 225, 225)

RENDER_SEC_PER_FRAME = 0.4
EXTRAS_SEC_PER_FRAME = 0.6
SCAN_SEC_PER_FRAME = 0.2
CLEAN_SEC_PER_FRAME = 0.6
FACE_SCAN_SEC_PER_FRAME = 0.05
MAX_SOURCE_WORK_SEC = 3600

_NPY_MAGIC = b"\x93NUMPY"
_MAX_SIZE_NPY_BYTES = 4096
_NPY_INT_DTYPES: dict[str, str] = {
    "|i1": "3b",
    "<i2": "<3h",
    ">i2": ">3h",
    "<i4": "<3i",
    ">i4": ">3i",
    "<i8": "<3q",
    ">i8": ">3q",
    "<u4": "<3I",
    "<u8": "<3Q",
}

_PLAN_KEYS = {
    "version",
    "width",
    "height",
    "totalFrames",
    "mode",
    "roles",
    "extraKeys",
    "cuts",
    "passes",
    "keepExtras",
    "cleanOverlay",
    "faceGate",
    "waivers",
    "videoFile",
    "masksFile",
}
_ROLE_KEYS = {"key", "name", "kind", "colour", "keepAsFilmed"}
_PASS_KEYS = {"startFrame", "endFrame", "padFrames", "realEnd"}
_WAIVER_KEYS = {"fromFrame", "toFrame", "box"}
_REPORT_KEYS = {
    "version",
    "status",
    "passes",
    "personLeakFrames",
    "message",
    "firstFrame",
    "faceLeakFrames",
    "faceTracks",
    "waivedFaceFrames",
    "keptRoleName",
    "faceFiles",
}


@dataclass(frozen=True)
class ClayRole:
    key: str
    name: str
    kind: Literal["subject", "product"]
    colour: tuple[int, int, int]
    keep_as_filmed: bool = False


@dataclass(frozen=True)
class PassSpec:
    start_frame: int
    end_frame: int
    pad_frames: int
    real_end: int


@dataclass(frozen=True)
class FaceWaiver:
    from_frame: int
    to_frame: int
    box: tuple[float, float, float, float]


@dataclass(frozen=True)
class ClayPlan:
    width: int
    height: int
    total_frames: int
    mode: Literal["clay", "source"]
    roles: tuple[ClayRole, ...]
    extra_keys: tuple[str, ...]
    cuts: tuple[int, ...]
    passes: tuple[PassSpec, ...]
    keep_extras: bool
    clean_overlay: bool
    face_gate: bool
    waivers: tuple[FaceWaiver, ...]
    video_file: str
    masks_file: str

    def to_json(self) -> str:
        return json.dumps(
            {
                "version": PLAN_VERSION,
                "width": self.width,
                "height": self.height,
                "totalFrames": self.total_frames,
                "mode": self.mode,
                "roles": [
                    {
                        "key": r.key,
                        "name": r.name,
                        "kind": r.kind,
                        "colour": list(r.colour),
                        "keepAsFilmed": r.keep_as_filmed,
                    }
                    for r in self.roles
                ],
                "extraKeys": list(self.extra_keys),
                "cuts": list(self.cuts),
                "passes": [
                    {
                        "startFrame": p.start_frame,
                        "endFrame": p.end_frame,
                        "padFrames": p.pad_frames,
                        "realEnd": p.real_end,
                    }
                    for p in self.passes
                ],
                "keepExtras": self.keep_extras,
                "cleanOverlay": self.clean_overlay,
                "faceGate": self.face_gate,
                "waivers": [
                    {
                        "fromFrame": w.from_frame,
                        "toFrame": w.to_frame,
                        "box": list(w.box),
                    }
                    for w in self.waivers
                ],
                "videoFile": self.video_file,
                "masksFile": self.masks_file,
            }
        )

    @classmethod
    def from_json(cls, text: str) -> ClayPlan:
        """Parse a clay plan; raises ValueError on any missing/extra key or invalid value."""
        data = _exact(_loads(text), _PLAN_KEYS, "plan")
        if type(data["version"]) is not int or data["version"] != PLAN_VERSION:
            raise ValueError(f"plan version must be {PLAN_VERSION}")
        width = _json_int(data["width"], "width", 1)
        height = _json_int(data["height"], "height", 1)
        total_frames = _json_int(data["totalFrames"], "totalFrames", 1)
        mode = _json_mode(data["mode"])
        roles = _json_roles(data["roles"])
        role_keys = {r.key for r in roles}
        extra_keys = _json_extra_keys(data["extraKeys"], role_keys)
        cuts = _json_cuts(data["cuts"])
        passes = _json_passes(data["passes"], total_frames)
        keep_extras = _json_bool(data["keepExtras"], "keepExtras")
        clean_overlay = _json_bool(data["cleanOverlay"], "cleanOverlay")
        face_gate = _json_bool(data["faceGate"], "faceGate")
        waivers = _json_waivers(data["waivers"])
        video_file = _plain_filename(data["videoFile"], "videoFile")
        masks_file = _plain_filename(data["masksFile"], "masksFile")
        return cls(
            width=width,
            height=height,
            total_frames=total_frames,
            mode=mode,
            roles=roles,
            extra_keys=extra_keys,
            cuts=cuts,
            passes=passes,
            keep_extras=keep_extras,
            clean_overlay=clean_overlay,
            face_gate=face_gate,
            waivers=waivers,
            video_file=video_file,
            masks_file=masks_file,
        )


@dataclass(frozen=True)
class ClayReport:
    status: Literal["ok", "body_leak", "face_leak"]
    passes: tuple[str, ...]
    person_leak_frames: int | None = None
    message: str | None = None
    first_frame: int | None = None
    face_leak_frames: int | None = None
    face_tracks: int | None = None
    waived_face_frames: int | None = None
    kept_role_name: str | None = None
    face_files: tuple[str, ...] = ()

    def to_json(self) -> str:
        return json.dumps(
            {
                "version": REPORT_VERSION,
                "status": self.status,
                "passes": list(self.passes),
                "personLeakFrames": self.person_leak_frames,
                "message": self.message,
                "firstFrame": self.first_frame,
                "faceLeakFrames": self.face_leak_frames,
                "faceTracks": self.face_tracks,
                "waivedFaceFrames": self.waived_face_frames,
                "keptRoleName": self.kept_role_name,
                "faceFiles": list(self.face_files),
            }
        )


def parse_report(text: str, plan: ClayPlan) -> ClayReport:
    """Parse and validate a child clay report against `plan`; raises ValueError if invalid."""
    data = _exact(_loads(text), _REPORT_KEYS, "report")
    if type(data["version"]) is not int or data["version"] != REPORT_VERSION:
        raise ValueError(f"report version must be {REPORT_VERSION}")
    raw_status = data["status"]
    status: Literal["ok", "body_leak", "face_leak"]
    if raw_status == "ok":
        status = "ok"
    elif raw_status == "body_leak":
        status = "body_leak"
    elif raw_status == "face_leak":
        status = "face_leak"
    else:
        raise ValueError(f"report status is invalid: {raw_status!r}")
    passes = tuple(
        _plain_filename(name, f"report passes[{i}]")
        for i, name in enumerate(_json_list(data["passes"], "passes"))
    )
    person_leak_frames = _json_optional_int(data["personLeakFrames"], "personLeakFrames")
    message = _json_optional_str(data["message"], "message")
    first_frame = _json_optional_int(data["firstFrame"], "firstFrame")
    face_leak_frames = _json_optional_int(data["faceLeakFrames"], "faceLeakFrames")
    face_tracks = _json_optional_int(data["faceTracks"], "faceTracks")
    waived_face_frames = _json_optional_int(data["waivedFaceFrames"], "waivedFaceFrames")
    kept_role_name = _json_optional_str(data["keptRoleName"], "keptRoleName")
    face_files = tuple(
        _plain_filename(name, f"report faceFiles[{i}]")
        for i, name in enumerate(_json_list(data["faceFiles"], "faceFiles"))
    )
    if status == "ok":
        expected = tuple(f"clay_{i:02d}.mp4" for i in range(len(plan.passes)))
        if passes != expected:
            raise ValueError(f"report passes {passes!r} do not match expected {expected!r}")
    elif status == "body_leak":
        if message is None or not message.strip():
            raise ValueError("body_leak report requires a non-empty message")
    else:
        if message is None or not message.strip():
            raise ValueError("face_leak report requires a non-empty message")
        if not face_files or face_files[0] != "face_report.json":
            raise ValueError("face_leak report requires face_report.json first in faceFiles")
    return ClayReport(
        status=status,
        passes=passes,
        person_leak_frames=person_leak_frames,
        message=message,
        first_frame=first_frame,
        face_leak_frames=face_leak_frames,
        face_tracks=face_tracks,
        waived_face_frames=waived_face_frames,
        kept_role_name=kept_role_name,
        face_files=face_files,
    )


def _whole(value: Any) -> TypeGuard[int]:
    return type(value) is int


def _is_unit_number(value: Any) -> bool:
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        return False
    return math.isfinite(value) and 0.0 <= value <= 1.0


def parse_colour(value: Any) -> tuple[int, int, int]:
    if isinstance(value, (str, bytes, bytearray)) or not isinstance(value, Sequence):
        raise PermanentError("contract_violation", "role colour must be a 3-item RGB sequence")
    if len(value) != 3:
        raise PermanentError("contract_violation", "role colour must have exactly 3 channels")
    channels: list[int] = []
    for channel in value:
        if not _whole(channel) or not 0 <= channel <= 255:
            raise PermanentError(
                "contract_violation", "role colour channels must be integers in 0..255"
            )
        channels.append(channel)
    return (channels[0], channels[1], channels[2])


def parse_roles(raw: Any) -> tuple[ClayRole, ...]:
    if not isinstance(raw, list) or not raw:
        raise PermanentError("contract_violation", "roles must be a non-empty list")
    if len(raw) > MAX_ROLES:
        raise PermanentError(
            "contract_violation", f"roles holds {len(raw)} items, at most {MAX_ROLES} allowed"
        )
    roles: list[ClayRole] = []
    seen: set[str] = set()
    for i, item in enumerate(raw):
        if not isinstance(item, dict):
            raise PermanentError("contract_violation", f"role {i}: must be an object")
        key = item.get("key")
        if not isinstance(key, str) or not 1 <= len(key) <= MAX_KEY_LENGTH:
            raise PermanentError(
                "contract_violation",
                f"role {i}: key must be a string of 1 to {MAX_KEY_LENGTH} characters",
            )
        if key in seen:
            raise PermanentError("contract_violation", f"role {i}: duplicate key {key!r}")
        colour = parse_colour(item.get("colour"))
        if colour != PALETTE[i]:
            raise PermanentError(
                "contract_violation",
                f"role {i} ({key!r}): colour {colour} does not match palette cell {i}",
            )
        raw_kind = item.get("kind")
        kind: Literal["subject", "product"]
        if raw_kind is None or raw_kind == SUBJECT:
            kind = SUBJECT
        elif raw_kind == PRODUCT:
            kind = PRODUCT
        else:
            raise PermanentError(
                "contract_violation", f"role {i}: kind must be 'subject' or 'product'"
            )
        raw_keep = item.get("keepAsFilmed")
        if raw_keep is None:
            keep = False
        elif isinstance(raw_keep, bool):
            if raw_keep and kind != PRODUCT:
                raise PermanentError(
                    "contract_violation", f"role {i}: keepAsFilmed is only allowed on product roles"
                )
            keep = raw_keep
        else:
            raise PermanentError("contract_violation", f"role {i}: keepAsFilmed must be a boolean")
        raw_name = item.get("name")
        name = raw_name.strip() if isinstance(raw_name, str) and raw_name.strip() else key
        seen.add(key)
        roles.append(ClayRole(key=key, name=name, kind=kind, colour=colour, keep_as_filmed=keep))
    return tuple(roles)


def source_colours(roles: Sequence[ClayRole]) -> tuple[tuple[int, int, int], ...]:
    subjects = [i for i, r in enumerate(roles) if r.kind != PRODUCT]
    covered = max(1, len(SOURCE_TINTS))
    if len(subjects) > covered:
        raise PermanentError(
            "contract_violation",
            f"keep-source-background mode supports at most {covered} subject roles, "
            f"got {len(subjects)}",
        )
    out = [r.colour for r in roles]
    for k, i in enumerate(subjects):
        out[i] = SINGLE_ROLE_GREY if len(subjects) == 1 else SOURCE_TINTS[k]
    return tuple(out)


def parse_cuts(raw: Any) -> tuple[int, ...]:
    if raw is None:
        return ()
    if not isinstance(raw, list):
        raise PermanentError("contract_violation", "cuts must be a list of non-negative integers")
    values: set[int] = set()
    for item in raw:
        if not _whole(item) or item < 0:
            raise PermanentError("contract_violation", "cuts must be non-negative integers")
        values.add(item)
    return tuple(sorted(values))


def parse_mode(raw: Any) -> Literal["clay", "source"]:
    if raw is None or raw == CLAY:
        return CLAY
    if raw == SOURCE:
        return SOURCE
    raise PermanentError("contract_violation", f"mode must be 'clay' or 'source', got {raw!r}")


def parse_clean(raw: Any) -> bool:
    if raw is None:
        return True
    if isinstance(raw, bool):
        return raw
    raise PermanentError("contract_violation", "cleanOverlay must be a boolean")


def parse_face_gate(raw: Any) -> bool:
    if raw is None:
        return False
    if isinstance(raw, bool):
        return raw
    raise PermanentError("contract_violation", "faceGate must be a boolean")


def parse_keep_extras(raw: Any) -> bool:
    if raw is None:
        return False
    if isinstance(raw, bool):
        return raw
    raise PermanentError("contract_violation", "keepExtras must be a boolean")


def parse_waivers(raw: Any) -> tuple[FaceWaiver, ...]:
    if raw is None:
        return ()
    if not isinstance(raw, list):
        raise PermanentError("contract_violation", "faceWaivers must be a list")
    if len(raw) > MAX_WAIVERS:
        raise PermanentError(
            "contract_violation",
            f"faceWaivers holds {len(raw)} items, at most {MAX_WAIVERS} allowed",
        )
    out: list[FaceWaiver] = []
    for i, item in enumerate(raw):
        if not isinstance(item, dict):
            raise PermanentError("contract_violation", f"faceWaiver {i}: must be an object")
        start, end, box = item.get("fromFrame"), item.get("toFrame"), item.get("box")
        if not _whole(start) or not _whole(end) or not 0 <= start <= end:
            raise PermanentError(
                "contract_violation", f"faceWaiver {i}: invalid frame range [{start!r}, {end!r}]"
            )
        if (
            not isinstance(box, list)
            or len(box) != 4
            or not all(_is_unit_number(v) for v in box)
            or not (box[0] < box[2] and box[1] < box[3])
        ):
            raise PermanentError(
                "contract_violation", f"faceWaiver {i}: box must be [x0, y0, x1, y1] in [0, 1]"
            )
        out.append(
            FaceWaiver(start, end, (float(box[0]), float(box[1]), float(box[2]), float(box[3])))
        )
    return tuple(out)


def parse_extras(raw: Any, role_keys: Sequence[str]) -> tuple[str, ...]:
    if raw is None:
        return ()
    if not isinstance(raw, list):
        raise PermanentError("contract_violation", "extras must be a list")
    if len(role_keys) + len(raw) > MAX_ROLES:
        raise PermanentError(
            "contract_violation",
            f"roles plus extras exceeds {MAX_ROLES} items",
        )
    role_set = set(role_keys)
    keys: list[str] = []
    seen: set[str] = set()
    for i, item in enumerate(raw):
        if not isinstance(item, dict):
            raise PermanentError("contract_violation", f"extra {i}: must be an object")
        key = item.get("key")
        if not isinstance(key, str) or not 1 <= len(key) <= MAX_KEY_LENGTH:
            raise PermanentError(
                "contract_violation",
                f"extra {i}: key must be a string of 1 to {MAX_KEY_LENGTH} characters",
            )
        if key in seen or key in role_set:
            raise PermanentError("contract_violation", f"extra {i}: duplicate key {key!r}")
        seen.add(key)
        keys.append(key)
    return tuple(keys)


def plan_passes(raw: Any, total_frames: int) -> tuple[PassSpec, ...]:
    if not _whole(total_frames) or total_frames < 1:
        raise PermanentError("contract_violation", "total_frames must be a positive integer")
    if raw is None or raw == []:
        if total_frames > MAX_PASS_FRAMES:
            raise PermanentError(
                "contract_violation",
                "a clip longer than 30 s must be split into passes at cut points",
            )
        tail = (-total_frames) % FPS
        raw = [{"startFrame": 0, "endFrame": total_frames - 1 + tail, "padFrames": tail}]
    if not isinstance(raw, list):
        raise PermanentError("contract_violation", "passes must be a list")
    out: list[PassSpec] = []
    expected_start = 0
    for i, item in enumerate(raw):
        if not isinstance(item, dict):
            raise PermanentError("contract_violation", f"pass {i + 1}: must be an object")
        a, b, pad = item.get("startFrame"), item.get("endFrame"), item.get("padFrames")
        if not (_whole(a) and _whole(b) and _whole(pad)):
            raise PermanentError(
                "contract_violation",
                f"pass {i + 1}: startFrame, endFrame and padFrames must be integers",
            )
        real_end = b - pad + 1
        span = b - a + 1
        if (
            a != expected_start
            or not 0 <= pad < FPS
            or real_end <= a
            or span % FPS != 0
            or span > MAX_PASS_FRAMES
        ):
            raise PermanentError(
                "contract_violation",
                f"pass {i + 1}: must be contiguous, a whole number of seconds and at most 30 s",
            )
        if real_end > total_frames:
            raise PermanentError(
                "contract_violation",
                f"pass {i + 1}: ends past the clip length ({total_frames} frames)",
            )
        out.append(PassSpec(start_frame=a, end_frame=b, pad_frames=pad, real_end=real_end))
        expected_start = real_end
    if out[-1].real_end <= total_frames - FPS:
        raise PermanentError("contract_violation", "passes do not cover the whole clip")
    return tuple(out)


def pass_of(frame: int, passes: Sequence[PassSpec]) -> int | None:
    for i, spec in enumerate(passes):
        if spec.start_frame <= frame < spec.real_end:
            return i
    return None


def check_source_work(passes: Sequence[PassSpec], clean: bool) -> None:
    frames = sum(p.real_end - p.start_frame for p in passes)
    per_frame = (
        RENDER_SEC_PER_FRAME
        + EXTRAS_SEC_PER_FRAME
        + SCAN_SEC_PER_FRAME
        + (CLEAN_SEC_PER_FRAME if clean else 0.0)
    )
    work = frames * per_frame
    if work > MAX_SOURCE_WORK_SEC:
        raise PermanentError(
            "duration_exceeded",
            f"source-background render needs {work:.0f} s of estimated work, "
            f"at most {MAX_SOURCE_WORK_SEC} s allowed",
        )


def read_npz_size(masks_path: Path, expected_roles: int) -> tuple[int, int, int]:
    """Inspect a masks `.npz` archive with stdlib only and return `(frame_count, height, width)`."""
    if not _whole(expected_roles) or expected_roles < 0:
        raise PermanentError("contract_violation", "expected_roles must be a non-negative integer")
    try:
        with zipfile.ZipFile(masks_path, "r") as archive:
            names = set(archive.namelist())
            if "size.npy" not in names:
                raise PermanentError("input_rejected", "masks archive is missing size.npy")
            role_members = {n for n in names if n.startswith("role_") and n.endswith(".npy")}
            expected_members = {f"role_{i}.npy" for i in range(expected_roles)}
            if role_members != expected_members:
                raise PermanentError(
                    "contract_violation",
                    f"masks archive holds {len(role_members)} role arrays, "
                    f"expected {expected_roles}",
                )
            info = archive.getinfo("size.npy")
            if info.file_size > _MAX_SIZE_NPY_BYTES:
                raise PermanentError("input_rejected", "size.npy exceeds expected header limit")
            with archive.open(info) as stream:
                raw = stream.read(_MAX_SIZE_NPY_BYTES + 1)
            if len(raw) > _MAX_SIZE_NPY_BYTES:
                raise PermanentError("input_rejected", "masks.npz size.npy is too large")
    except PermanentError:
        raise
    except (OSError, zipfile.BadZipFile, EOFError, zlib.error):
        raise PermanentError("input_rejected", "masks archive is not a readable zip file") from None
    frame_count, height, width = _parse_size_npy(raw)
    if frame_count <= 0 or height <= 0 or width <= 0:
        raise PermanentError(
            "contract_violation",
            f"masks size dimensions must be positive, got ({frame_count}, {height}, {width})",
        )
    return frame_count, height, width


def _parse_size_npy(raw: bytes) -> tuple[int, int, int]:
    if len(raw) < 10 or raw[:6] != _NPY_MAGIC:
        raise PermanentError("input_rejected", "size.npy is not a valid numpy file")
    major, minor = raw[6], raw[7]
    if (major, minor) == (1, 0):
        header_len = int(struct.unpack("<H", raw[8:10])[0])
        header_start = 10
        encoding = "latin1"
    elif (major, minor) in ((2, 0), (3, 0)):
        if len(raw) < 12:
            raise PermanentError("input_rejected", "truncated size.npy header")
        header_len = int(struct.unpack("<I", raw[8:12])[0])
        header_start = 12
        encoding = "latin1" if major == 2 else "utf-8"
    else:
        raise PermanentError("input_rejected", f"unsupported size.npy format {major}.{minor}")
    data_start = header_start + header_len
    if len(raw) < data_start:
        raise PermanentError("input_rejected", "truncated size.npy header")
    try:
        header_text = raw[header_start:data_start].decode(encoding)
        header = ast.literal_eval(header_text)
    except (UnicodeDecodeError, SyntaxError, ValueError, TypeError, MemoryError, RecursionError):
        raise PermanentError("input_rejected", "unreadable size.npy header") from None
    if not isinstance(header, dict):
        raise PermanentError("input_rejected", "size.npy header must be a dictionary")
    if header.get("shape") != (3,) or not isinstance(header.get("fortran_order"), bool):
        raise PermanentError("input_rejected", "size.npy must be a 1D array of length 3")
    descr = header.get("descr")
    fmt = _NPY_INT_DTYPES.get(descr) if isinstance(descr, str) else None
    if fmt is None:
        raise PermanentError("input_rejected", f"unsupported size.npy dtype {descr!r}")
    payload = raw[data_start:]
    if len(payload) != struct.calcsize(fmt):
        raise PermanentError("input_rejected", "size.npy payload size does not match header")
    a, b, c = struct.unpack(fmt, payload)
    return int(a), int(b), int(c)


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


def _json_list(value: Any, what: str, minimum: int = 0) -> list[Any]:
    if not isinstance(value, list) or len(value) < minimum:
        raise ValueError(f"{what} must be a list of at least {minimum} items")
    return value


def _json_int(value: Any, what: str, minimum: int = 0) -> int:
    if type(value) is not int or value < minimum:
        raise ValueError(f"{what} must be a whole number of at least {minimum}")
    return value


def _json_optional_int(value: Any, what: str) -> int | None:
    if value is None:
        return None
    return _json_int(value, what, 0)


def _json_optional_str(value: Any, what: str) -> str | None:
    if value is None:
        return None
    if not isinstance(value, str):
        raise ValueError(f"{what} must be a string or null")
    return value


def _json_bool(value: Any, what: str) -> bool:
    if not isinstance(value, bool):
        raise ValueError(f"{what} must be a boolean")
    return value


def _plain_filename(value: Any, what: str) -> str:
    if (
        not isinstance(value, str)
        or not value
        or value == "."
        or "/" in value
        or "\\" in value
        or ".." in value
        or "\x00" in value
    ):
        raise ValueError(f"{what} must be a plain filename")
    return value


def _json_mode(value: Any) -> Literal["clay", "source"]:
    if value == CLAY:
        return CLAY
    if value == SOURCE:
        return SOURCE
    raise ValueError(f"mode must be 'clay' or 'source', got {value!r}")


def _json_roles(raw: Any) -> tuple[ClayRole, ...]:
    items = _json_list(raw, "roles", 1)
    if len(items) > MAX_ROLES:
        raise ValueError(f"roles must have at most {MAX_ROLES} items")
    roles: list[ClayRole] = []
    seen: set[str] = set()
    for i, item in enumerate(items):
        entry = _exact(item, _ROLE_KEYS, f"role {i}")
        key = entry["key"]
        if not isinstance(key, str) or not 1 <= len(key) <= MAX_KEY_LENGTH or key in seen:
            raise ValueError(f"role {i} key is invalid or duplicate")
        name = entry["name"]
        if not isinstance(name, str) or not name.strip():
            raise ValueError(f"role {i} name must be a non-empty string")
        raw_kind = entry["kind"]
        kind: Literal["subject", "product"]
        if raw_kind == SUBJECT:
            kind = SUBJECT
        elif raw_kind == PRODUCT:
            kind = PRODUCT
        else:
            raise ValueError(f"role {i} kind must be 'subject' or 'product'")
        raw_colour = _json_list(entry["colour"], f"role {i} colour")
        if len(raw_colour) != 3 or any(
            type(c) is not int or not 0 <= c <= 255 for c in raw_colour
        ):
            raise ValueError(f"role {i} colour must be 3 integers in 0..255")
        keep = _json_bool(entry["keepAsFilmed"], f"role {i} keepAsFilmed")
        if keep and kind != PRODUCT:
            raise ValueError(f"role {i} keepAsFilmed is only allowed on product roles")
        seen.add(key)
        roles.append(
            ClayRole(
                key=key,
                name=name,
                kind=kind,
                colour=(int(raw_colour[0]), int(raw_colour[1]), int(raw_colour[2])),
                keep_as_filmed=keep,
            )
        )
    return tuple(roles)


def _json_extra_keys(raw: Any, role_keys: set[str]) -> tuple[str, ...]:
    items = _json_list(raw, "extraKeys")
    if len(role_keys) + len(items) > MAX_ROLES:
        raise ValueError(f"roles plus extraKeys must not exceed {MAX_ROLES}")
    keys: list[str] = []
    seen: set[str] = set()
    for i, key in enumerate(items):
        if (
            not isinstance(key, str)
            or not 1 <= len(key) <= MAX_KEY_LENGTH
            or key in seen
            or key in role_keys
        ):
            raise ValueError(f"extraKeys[{i}] is invalid or duplicate")
        seen.add(key)
        keys.append(key)
    return tuple(keys)


def _json_cuts(raw: Any) -> tuple[int, ...]:
    items = _json_list(raw, "cuts")
    values = [_json_int(c, f"cuts[{i}]", 0) for i, c in enumerate(items)]
    if values != sorted(set(values)):
        raise ValueError("cuts must be ascending distinct integers")
    return tuple(values)


def _json_passes(raw: Any, total_frames: int) -> tuple[PassSpec, ...]:
    items = _json_list(raw, "passes", 1)
    out: list[PassSpec] = []
    expected_start = 0
    for i, item in enumerate(items):
        entry = _exact(item, _PASS_KEYS, f"pass {i}")
        a = _json_int(entry["startFrame"], f"pass {i} startFrame", 0)
        b = _json_int(entry["endFrame"], f"pass {i} endFrame", 0)
        pad = _json_int(entry["padFrames"], f"pass {i} padFrames", 0)
        real_end = _json_int(entry["realEnd"], f"pass {i} realEnd", 1)
        span = b - a + 1
        if (
            real_end != b - pad + 1
            or a != expected_start
            or not 0 <= pad < FPS
            or real_end <= a
            or span % FPS != 0
            or span > MAX_PASS_FRAMES
            or real_end > total_frames
        ):
            raise ValueError(f"pass {i} bounds are invalid")
        out.append(PassSpec(start_frame=a, end_frame=b, pad_frames=pad, real_end=real_end))
        expected_start = real_end
    if out[-1].real_end <= total_frames - FPS:
        raise ValueError("passes do not cover the whole clip")
    return tuple(out)


def _json_waivers(raw: Any) -> tuple[FaceWaiver, ...]:
    items = _json_list(raw, "waivers")
    if len(items) > MAX_WAIVERS:
        raise ValueError(f"waivers must have at most {MAX_WAIVERS} items")
    out: list[FaceWaiver] = []
    for i, item in enumerate(items):
        entry = _exact(item, _WAIVER_KEYS, f"waiver {i}")
        start = _json_int(entry["fromFrame"], f"waiver {i} fromFrame", 0)
        end = _json_int(entry["toFrame"], f"waiver {i} toFrame", 0)
        if end < start:
            raise ValueError(f"waiver {i} toFrame must be >= fromFrame")
        box = _json_list(entry["box"], f"waiver {i} box")
        if (
            len(box) != 4
            or not all(_is_unit_number(v) for v in box)
            or not (box[0] < box[2] and box[1] < box[3])
        ):
            raise ValueError(f"waiver {i} box is invalid")
        out.append(
            FaceWaiver(start, end, (float(box[0]), float(box[1]), float(box[2]), float(box[3])))
        )
    return tuple(out)
