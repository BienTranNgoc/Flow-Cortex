"""Clay-render engine child: `python -m flowcortex_worker.engines.clay_render`.

Renders depth-shaded clay passes or keep-source-background passes from a normalised clip and
bit-packed role masks. Module-level imports stay strictly within the standard library and
worker-stdlib modules so a worker image without ML libraries reaches `main` and exits with
`EXIT_UNLOADABLE`.
"""

from __future__ import annotations

import argparse
import contextlib
import json
import os
import subprocess
import sys
import time
from collections.abc import Callable, Sequence
from pathlib import Path
from typing import TYPE_CHECKING, Any, BinaryIO, Protocol

from ..trend_studio import overlay_track
from ..trend_studio.clay_plan import (
    CLAY,
    MAX_REPORT_TRACKS,
    PRODUCT,
    ClayPlan,
    ClayReport,
    pass_of,
)
from ..video_analysis.scenes import FPS
from . import EXIT_UNLOADABLE
from .device import DeviceUnavailable, torch_device
from .role_suggest import MODEL_ROOT, confine

if TYPE_CHECKING:
    import numpy as np
    from numpy.typing import NDArray

EXIT_LEAK_REJECTED = 4
EXIT_CLIP_SHORT = 5

DEPTH_MODEL_DIR = MODEL_ROOT / "trend" / "depth_anything_v2_small"
DETECTOR_MODEL_DIR = MODEL_ROOT / "trend" / "rtdetr_r50vd"
SAM2_MODEL_DIR = MODEL_ROOT / "trend" / "sam2"
OVERLAY_MODEL_ROOT = Path("/opt/flowcortex/models")

SAM2_CHECKPOINT = "sam2.1_hiera_tiny.pt"
SAM2_CONFIG = "configs/sam2.1/sam2.1_hiera_t.yaml"
PERSON_THRESHOLD = 0.5
PERSON_LABEL = "person"

CLEAN_DILATE_PX = 3
CLEAN_MARGIN = 32
KEPT_TEXT_SHARE = 0.9
KEPT_PRINT_SHARE = KEPT_TEXT_SHARE
PRINT_HOLDER_SHARE = 0.5
SCENE_TIMEOUT_SEC = 90
FACE_JPEG_QUALITY = 85
FFMPEG_CLOSE_TIMEOUT_SEC = 60.0

_UNLINK_RETRIES = 5
_UNLINK_DELAY_SEC = 0.05
_STDERR_TAIL_LIMIT = 300


class UnloadableError(RuntimeError):
    """Required ML library or local model weights cannot be loaded."""


class ClipTooShortError(RuntimeError):
    """The video ended before the last frame required by the pass plan."""


class ClayEngines(Protocol):
    def nearness(self, frame_bgr: NDArray[np.uint8]) -> NDArray[np.float32]: ...

    def people(self, frame_bgr: NDArray[np.uint8]) -> list[NDArray[np.bool_]]: ...

    def text_boxes(self, frame_bgr: NDArray[np.uint8]) -> list[tuple[int, int, int, int]]: ...

    def inpaint(
        self, frame_bgr: NDArray[np.uint8], mask: NDArray[np.uint8]
    ) -> NDArray[np.uint8]: ...

    def faces(
        self, frame_bgr: NDArray[np.uint8]
    ) -> list[tuple[float, float, float, float, float]]: ...


def _configure_threads(torch_mod: Any) -> None:
    if hasattr(os, "sched_getaffinity"):
        torch_mod.set_num_threads(len(os.sched_getaffinity(0)))


class LocalClayEngines:
    """Lazy offline-only loader for depth, person segmentation, overlay cleaning, and YuNet."""

    def __init__(
        self,
        depth_dir: Path = DEPTH_MODEL_DIR,
        detector_dir: Path = DETECTOR_MODEL_DIR,
        sam2_dir: Path = SAM2_MODEL_DIR,
        overlay_dir: Path | None = None,
    ) -> None:
        self._depth_dir = depth_dir
        self._detector_dir = detector_dir
        self._sam2_dir = sam2_dir
        self._overlay_dir = overlay_dir
        self._device = "cpu"
        self._depth_processor: Any = None
        self._depth_model: Any = None
        self._detector_processor: Any = None
        self._detector_model: Any = None
        self._person_ids: set[int] = set()
        self._sam2_predictor: Any = None
        self._overlay_engines: Any = None
        self._face_detector: Any = None

    def load_for_plan(self, plan: ClayPlan) -> None:
        self._ensure_depth()
        if plan.keep_extras or plan.mode != CLAY:
            self._ensure_people()
        if plan.mode != CLAY and plan.clean_overlay:
            self._ensure_overlay_clean()
        if plan.mode != CLAY and plan.face_gate:
            self._ensure_face((plan.width, plan.height))

    def _ensure_depth(self) -> tuple[Any, Any]:
        if self._depth_model is not None:
            return self._depth_processor, self._depth_model
        if not self._depth_dir.is_dir():
            raise UnloadableError(f"depth model directory missing: {self._depth_dir}")
        try:
            import torch
            from transformers import AutoImageProcessor, AutoModelForDepthEstimation

            _configure_threads(torch)
            self._device = torch_device(torch)
            processor = AutoImageProcessor.from_pretrained(
                self._depth_dir, local_files_only=True
            )
            model = (
                AutoModelForDepthEstimation.from_pretrained(
                    self._depth_dir, local_files_only=True
                )
                .to(self._device)
                .eval()
            )
        except (ImportError, OSError, DeviceUnavailable) as failed:
            raise UnloadableError(f"depth model cannot be loaded: {failed!r}") from failed
        self._depth_processor = processor
        self._depth_model = model
        return processor, model

    def _ensure_people(self) -> tuple[Any, Any, Any]:
        if self._sam2_predictor is not None:
            return self._detector_processor, self._detector_model, self._sam2_predictor
        if not self._detector_dir.is_dir():
            raise UnloadableError(f"detector model directory missing: {self._detector_dir}")
        checkpoint = self._sam2_dir / SAM2_CHECKPOINT
        if not checkpoint.is_file():
            raise UnloadableError(f"SAM 2 checkpoint missing: {checkpoint}")
        try:
            import torch
            from hydra.errors import HydraException
            from sam2.build_sam import build_sam2
            from sam2.sam2_image_predictor import SAM2ImagePredictor
            from transformers import RTDetrForObjectDetection, RTDetrImageProcessor

            _configure_threads(torch)
            self._device = torch_device(torch)
            processor = RTDetrImageProcessor.from_pretrained(
                self._detector_dir, local_files_only=True
            )
            detector = (
                RTDetrForObjectDetection.from_pretrained(
                    self._detector_dir, local_files_only=True
                )
                .to(self._device)
                .eval()
            )
            person_ids = {
                int(index)
                for index, name in detector.config.id2label.items()
                if name == PERSON_LABEL
            }
            if not person_ids:
                raise UnloadableError(
                    f"RT-DETR in {self._detector_dir} has no {PERSON_LABEL!r} label"
                )
            sam2_model = build_sam2(SAM2_CONFIG, str(checkpoint), device=self._device)
            predictor = SAM2ImagePredictor(sam2_model)
        except UnloadableError:
            raise
        except (ImportError, OSError, HydraException, DeviceUnavailable) as failed:
            raise UnloadableError(
                f"person segmentation models cannot be loaded: {failed!r}"
            ) from failed
        self._detector_processor = processor
        self._detector_model = detector
        self._person_ids = person_ids
        self._sam2_predictor = predictor
        return processor, detector, predictor

    def _ensure_overlay_clean(self) -> Any:
        if self._overlay_engines is not None:
            return self._overlay_engines
        try:
            import easyocr  # noqa: F401
            import torch  # noqa: F401

            from ..overlay import models as overlay_models

            if self._overlay_dir is not None:
                os.environ[overlay_models.MODEL_ROOT_ENV] = str(self._overlay_dir)
            root = overlay_models.model_root()
            if not (root / overlay_models.LAMA_MODEL_FILE).is_file():
                raise FileNotFoundError(f"LaMa weights missing at {root}")
            easyocr_dir = root / overlay_models.EASYOCR_DIR / "model"
            craft_file = easyocr_dir / "craft_mlt_25k.pth"
            if not craft_file.is_file():
                raise FileNotFoundError(f"EasyOCR CRAFT weights missing at {craft_file}")
            self._overlay_engines = overlay_models.ModelEngines()
        except (ImportError, OSError, RuntimeError) as failed:
            raise UnloadableError(
                f"overlay clean models cannot be loaded: {failed!r}"
            ) from failed
        return self._overlay_engines

    def _ensure_face(self, size: tuple[int, int]) -> Any:
        if self._face_detector is not None:
            return self._face_detector
        try:
            import cv2

            from ..overlay import models as overlay_models
        except (ImportError, OSError, RuntimeError) as failed:
            raise UnloadableError(f"face detector cannot be loaded: {failed!r}") from failed
        try:
            if self._overlay_dir is not None:
                os.environ[overlay_models.MODEL_ROOT_ENV] = str(self._overlay_dir)
            path = overlay_models.require_face_model()
            self._face_detector = cv2.FaceDetectorYN.create(
                str(path),
                "",
                size,
                overlay_models.FACE_SCORE_THRESHOLD,
                overlay_models.FACE_NMS_THRESHOLD,
                overlay_models.FACE_TOP_K,
            )
        except (cv2.error, OSError, RuntimeError) as failed:
            raise UnloadableError(f"face detector cannot be loaded: {failed!r}") from failed
        return self._face_detector

    def nearness(self, frame_bgr: NDArray[np.uint8]) -> NDArray[np.float32]:
        import cv2
        import numpy as np
        import torch

        processor, model = self._ensure_depth()
        rgb = cv2.cvtColor(frame_bgr, cv2.COLOR_BGR2RGB)
        inputs = processor(images=rgb, return_tensors="pt").to(self._device)
        with torch.no_grad():
            depth = model(**inputs).predicted_depth
        out: NDArray[np.float32] = np.asarray(depth[0].float().cpu().numpy(), dtype=np.float32)
        return out

    def people(self, frame_bgr: NDArray[np.uint8]) -> list[NDArray[np.bool_]]:
        import cv2
        import numpy as np
        import torch

        processor, detector, predictor = self._ensure_people()
        height, width = frame_bgr.shape[:2]
        rgb = cv2.cvtColor(frame_bgr, cv2.COLOR_BGR2RGB)
        inputs = processor(images=rgb, return_tensors="pt").to(self._device)
        with torch.no_grad():
            outputs = detector(**inputs)
        found = processor.post_process_object_detection(
            outputs, threshold=PERSON_THRESHOLD, target_sizes=torch.tensor([[height, width]])
        )[0]
        boxes = [
            box
            for label, box in zip(
                found["labels"].tolist(), found["boxes"].tolist(), strict=True
            )
            if int(label) in self._person_ids
        ]
        if not boxes:
            return []
        out: list[NDArray[np.bool_]] = []
        with torch.inference_mode():
            predictor.set_image(rgb)
            for x0, y0, x1, y1 in boxes:
                masks, _, _ = predictor.predict(
                    box=np.array([x0, y0, x1, y1], dtype=np.float32), multimask_output=False
                )
                out.append(np.asarray(masks[0] > 0, dtype=bool))
        return out

    def text_boxes(self, frame_bgr: NDArray[np.uint8]) -> list[tuple[int, int, int, int]]:
        boxes: list[tuple[int, int, int, int]] = self._ensure_overlay_clean().text_boxes(frame_bgr)
        return boxes

    def inpaint(
        self, frame_bgr: NDArray[np.uint8], mask: NDArray[np.uint8]
    ) -> NDArray[np.uint8]:
        cleaned: NDArray[np.uint8] = self._ensure_overlay_clean().inpaint(frame_bgr, mask)
        return cleaned

    def faces(
        self, frame_bgr: NDArray[np.uint8]
    ) -> list[tuple[float, float, float, float, float]]:
        height, width = frame_bgr.shape[:2]
        detector = self._ensure_face((width, height))
        detector.setInputSize((width, height))
        _, found = detector.detect(frame_bgr)
        if found is None:
            return []
        return [
            (float(row[0]), float(row[1]), float(row[2]), float(row[3]), float(row[-1]))
            for row in found
        ]


def _unlink_quietly(path: Path) -> None:
    for attempt in range(_UNLINK_RETRIES):
        try:
            path.unlink(missing_ok=True)
            return
        except PermissionError:
            if attempt + 1 < _UNLINK_RETRIES:
                time.sleep(_UNLINK_DELAY_SEC)
        except OSError:
            return


def _last_stderr_line(path: Path) -> str:
    try:
        text = path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return "no error output"
    lines = [line.strip() for line in text.splitlines() if line.strip()]
    return (lines[-1] if lines else "no error output")[:_STDERR_TAIL_LIMIT]


class PassWriter:
    """Writes raw RGB frames to an H.264 MP4 via ffmpeg using a scratch stderr log file."""

    def __init__(self, path: Path, width: int, height: int) -> None:
        self.path = path
        self._stderr_path = Path(f"{path}.stderr.log")
        self._closed = False
        self._frames_written = 0
        self._stderr_file: BinaryIO = self._stderr_path.open("wb")
        try:
            self._proc: subprocess.Popen[bytes] = subprocess.Popen(
                [
                    "ffmpeg",
                    "-y",
                    "-nostdin",
                    "-hide_banner",
                    "-loglevel",
                    "error",
                    "-f",
                    "rawvideo",
                    "-pix_fmt",
                    "rgb24",
                    "-s",
                    f"{width}x{height}",
                    "-r",
                    str(FPS),
                    "-i",
                    "-",
                    "-c:v",
                    "libx264",
                    "-pix_fmt",
                    "yuv420p",
                    "-crf",
                    "16",
                    "-movflags",
                    "+faststart",
                    str(path),
                ],
                stdin=subprocess.PIPE,
                stdout=subprocess.DEVNULL,
                stderr=self._stderr_file,
            )
        except BaseException:
            self._stderr_file.close()
            _unlink_quietly(self._stderr_path)
            raise

    def _finish(self, *, abort: bool) -> tuple[int, str, bool]:
        self._closed = True
        stdin = self._proc.stdin
        if stdin is not None:
            with contextlib.suppress(OSError):
                stdin.close()
        timed_out = False
        if abort:
            if self._proc.poll() is None:
                with contextlib.suppress(OSError):
                    self._proc.kill()
            try:
                self._proc.wait(timeout=FFMPEG_CLOSE_TIMEOUT_SEC)
            except subprocess.TimeoutExpired:
                with contextlib.suppress(OSError):
                    self._proc.kill()
                self._proc.wait()
        else:
            try:
                self._proc.wait(timeout=FFMPEG_CLOSE_TIMEOUT_SEC)
            except subprocess.TimeoutExpired:
                timed_out = True
                with contextlib.suppress(OSError):
                    self._proc.kill()
                self._proc.wait()
        with contextlib.suppress(OSError):
            self._stderr_file.close()
        detail = _last_stderr_line(self._stderr_path)
        _unlink_quietly(self._stderr_path)
        code = self._proc.returncode if self._proc.returncode is not None else -1
        return code, detail, timed_out

    def write(self, rgb: NDArray[np.uint8]) -> None:
        if self._closed or self._proc.stdin is None:
            raise RuntimeError(f"PassWriter for {self.path.name} is already closed")
        try:
            self._proc.stdin.write(rgb.tobytes())
        except OSError as failed:
            _, detail, _ = self._finish(abort=True)
            raise RuntimeError(
                f"ffmpeg failed while writing {self.path.name}: {detail}"
            ) from failed
        self._frames_written += 1

    def close(self, abort: bool = False) -> None:
        if self._closed:
            return
        code, detail, timed_out = self._finish(abort=abort)
        if abort:
            return
        if timed_out:
            raise RuntimeError(f"ffmpeg timed out closing {self.path.name}: {detail}")
        if self._frames_written == 0:
            _unlink_quietly(self.path)
            raise RuntimeError("ffmpeg wrote no frames")
        if code != 0 or not self.path.is_file() or self.path.stat().st_size == 0:
            raise RuntimeError(
                f"ffmpeg failed closing {self.path.name} (exit {code}): {detail}"
            )


def _seed_frames(seeds: Any, total: int) -> frozenset[int] | None:
    import numpy as np

    if seeds is None:
        return None
    if (
        seeds.ndim != 1
        or not np.issubdtype(seeds.dtype, np.integer)
        or (seeds.size and (int(seeds.min()) < 0 or int(seeds.max()) >= total))
    ):
        raise ValueError("masks archive holds invalid seed frame indices")
    return frozenset(int(s) for s in seeds)


def load_masks(
    path: Path, count: int, width: int, height: int
) -> tuple[list[NDArray[np.uint8]], list[frozenset[int] | None]]:
    """Load bit-packed `[frame, height, ceil(width/8)]` masks and optional `seeds_i` sets."""
    import numpy as np

    from ..trend_studio.masks import packed_width

    try:
        with np.load(path) as data:
            role_keys = [name for name in data.files if name.startswith("role_")]
            if len(role_keys) != count:
                raise ValueError(
                    f"masks archive holds {len(role_keys)} role arrays, expected {count}"
                )
            size_arr = data["size"]
            if size_arr.ndim != 1 or size_arr.shape != (3,):
                raise ValueError("masks archive size must be a 1D array of length 3")
            size = [int(v) for v in size_arr]
            roles: list[NDArray[np.uint8]] = [np.asarray(data[f"role_{i}"]) for i in range(count)]
            seeds_raw = [
                data[f"seeds_{i}"] if f"seeds_{i}" in data.files else None for i in range(count)
            ]
    except ValueError:
        raise
    except (KeyError, OSError) as failed:
        raise ValueError(f"masks archive {path.name} is unreadable") from failed
    want = (size[0], height, packed_width(width))
    if size[0] <= 0 or size[1:] != [height, width]:
        raise ValueError(f"masks archive dimensions {size} do not match {width}x{height}")
    if any(m.dtype != np.uint8 or m.shape != want for m in roles):
        raise ValueError(f"masks archive role arrays do not match expected uint8 shape {want}")
    return roles, [_seed_frames(s, size[0]) for s in seeds_raw]


def render_clay_passes(
    video_path: Path,
    plan: ClayPlan,
    masks: Sequence[NDArray[np.uint8]],
    work_dir: Path,
    engines: ClayEngines,
) -> ClayReport:
    import cv2
    import numpy as np

    from ..trend_studio import clay
    from ..trend_studio import masks as mask_packing

    width, height = plan.width, plan.height
    role_count = len(plan.roles)
    role_stacks = masks[:role_count]
    kinds = [r.kind for r in plan.roles]
    colours = [r.colour for r in plan.roles]
    order = clay.draw_order(kinds)
    state = clay.ClayState(role_count)
    cuts = set(plan.cuts)
    pass_names = tuple(f"clay_{i:02d}.mp4" for i in range(len(plan.passes)))
    pass_paths = [work_dir / name for name in pass_names]
    last_real = max(p.real_end for p in plan.passes)

    reader = cv2.VideoCapture(str(video_path))
    writer: PassWriter | None = None
    last_rgb: NDArray[np.uint8] | None = None
    current: int | None = None
    try:
        if not reader.isOpened():
            raise RuntimeError(f"cannot open video {video_path.name}")
        for i in range(last_real):
            ok, raw_frame = reader.read()
            if not ok:
                raise ClipTooShortError(
                    f"the normalised clip has {i} frames but the plan needs {last_real}"
                )
            if i in cuts:
                state.reset()
            p = pass_of(i, plan.passes)
            if p is None:
                continue
            frame: NDArray[np.uint8] = np.asarray(raw_frame, dtype=np.uint8)
            role_masks: list[NDArray[np.bool_] | None] = [
                mask_packing.unpack_frame(m[i], width)
                if i < len(m) and bool(m[i].any())
                else None
                for m in role_stacks
            ]
            near_raw = engines.nearness(frame)
            near: NDArray[np.float32] = cv2.resize(
                near_raw, (width, height), interpolation=cv2.INTER_LINEAR
            ).astype(np.float32)
            extras = (
                clay.unmarked_extras(engines.people(frame), role_masks)
                if plan.keep_extras
                else None
            )
            rgb = clay.render_frame(near, role_masks, colours, order, state, extras)
            if p != current:
                writer = PassWriter(pass_paths[p], width, height)
                current = p
            assert writer is not None
            writer.write(rgb)
            last_rgb = rgb
            if i == plan.passes[p].real_end - 1:
                for _ in range(plan.passes[p].pad_frames):
                    writer.write(last_rgb)
                writer.close()
                writer = None
    finally:
        reader.release()
        if writer is not None:
            writer.close(abort=True)
    return ClayReport(status="ok", passes=pass_names)


def _people_masks(
    video_path: Path,
    width: int,
    height: int,
    masks: Sequence[NDArray[np.uint8]],
    kinds: Sequence[str],
    last_real: int,
    engines: ClayEngines,
) -> tuple[
    list[NDArray[np.uint8]],
    list[list[list[NDArray[np.uint8]]]],
    NDArray[np.uint8],
    list[list[int]],
]:
    import cv2
    import numpy as np

    from ..trend_studio import masks as mask_packing
    from ..trend_studio import source_bg

    row_bytes = mask_packing.packed_width(width)
    role_count = len(kinds)
    visible = [np.zeros((last_real, height, row_bytes), np.uint8) for _ in masks]
    detected: list[list[list[NDArray[np.uint8]]]] = [
        [[] for _ in range(last_real)] for _ in masks
    ]
    strangers = np.zeros((last_real, height, row_bytes), np.uint8)
    areas = [[0] * last_real for _ in kinds]

    reader = cv2.VideoCapture(str(video_path))
    try:
        if not reader.isOpened():
            raise RuntimeError(f"cannot open video {video_path.name}")
        for i in range(last_real):
            ok, raw_frame = reader.read()
            if not ok:
                raise ClipTooShortError(
                    f"the normalised clip has {i} frames but the plan needs {last_real}"
                )
            frame: NDArray[np.uint8] = np.asarray(raw_frame, dtype=np.uint8)
            tracked = [
                mask_packing.unpack_frame(m[i], width)
                if i < len(m)
                else np.zeros((height, width), bool)
                for m in masks
            ]
            people = engines.people(frame)
            takers: list[NDArray[np.bool_] | None] = [
                None
                if (r < role_count and kinds[r] == PRODUCT) or not bool(t.any())
                else t
                for r, t in enumerate(tracked)
            ]
            assigned, rest = source_bg.assign_people(people, takers)
            for r, own in enumerate(tracked):
                det = np.zeros((height, width), bool)
                for person in assigned[r]:
                    det |= person
                combined = own | det
                visible[r][i] = mask_packing.pack(combined)
                detected[r][i] = [mask_packing.pack(person) for person in assigned[r]]
                if r < role_count:
                    areas[r][i] = int(combined.sum())
            lost = np.zeros((height, width), bool)
            for person in rest:
                lost |= person
            strangers[i] = mask_packing.pack(lost)
    finally:
        reader.release()
    return visible, detected, strangers, areas


def _printed_on_kept(
    person: NDArray[np.bool_], kept: NDArray[np.bool_], holder: NDArray[np.bool_]
) -> bool:
    area = int(person.sum())
    return (
        area > 0
        and int((person & kept).sum()) >= KEPT_PRINT_SHARE * area
        and area < PRINT_HOLDER_SHARE * int(holder.sum())
    )


def _overlay_plan(
    video_path: Path,
    last_real: int,
    cuts: Sequence[int],
    width: int,
    height: int,
    engines: ClayEngines,
) -> list[list[overlay_track.Box4]]:
    import cv2
    import numpy as np

    wanted = set(overlay_track.sample_frames(last_real, cuts))
    found: dict[int, list[tuple[int, int, int, int]]] = {}
    reader = cv2.VideoCapture(str(video_path))
    try:
        if not reader.isOpened():
            raise RuntimeError(f"cannot open video {video_path.name}")
        for i in range(last_real):
            ok, raw_frame = reader.read()
            if not ok:
                raise ClipTooShortError(
                    f"the normalised clip has {i} frames but the plan needs {last_real}"
                )
            if i in wanted:
                found[i] = engines.text_boxes(np.asarray(raw_frame, dtype=np.uint8))
    finally:
        reader.release()
    tracks = overlay_track.build_tracks(found, cuts, width, height)
    return overlay_track.overlay_boxes_by_frame(tracks, last_real, cuts)


def _scene_scores(video_path: Path) -> list[float]:
    cmd = [
        "ffmpeg",
        "-hide_banner",
        "-nostats",
        "-nostdin",
        "-loglevel",
        "error",
        "-protocol_whitelist",
        "file",
        "-i",
        str(video_path),
        "-an",
        "-vf",
        "select='gte(scene,0)',metadata=print:key=lavfi.scene_score:file=-",
        "-f",
        "null",
        "-",
    ]
    try:
        out = subprocess.run(
            cmd,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=SCENE_TIMEOUT_SEC,
        )
    except subprocess.TimeoutExpired:
        raise RuntimeError("ffmpeg scene score pass timed out") from None
    if out.returncode != 0:
        raise RuntimeError(f"ffmpeg scene score pass failed (exit {out.returncode})")
    scores: dict[int, float] = {}
    frame: int | None = None
    try:
        for line in out.stdout.splitlines():
            if line.startswith("frame:"):
                frame = int(line.split()[0][len("frame:") :])
            elif line.startswith("lavfi.scene_score=") and frame is not None:
                scores[frame] = float(line.split("=", 1)[1])
    except ValueError:
        raise RuntimeError("ffmpeg returned unreadable scene scores") from None
    return [scores.get(i, 0.0) for i in range(max(scores, default=-1) + 1)]


def _product_text(box: tuple[int, int, int, int], kept: NDArray[np.bool_] | None) -> bool:
    if kept is None:
        return False
    h, w = kept.shape
    x0, x1, y0, y1 = (int(v) for v in box)
    x0, x1 = max(0, x0), min(w, x1)
    y0, y1 = max(0, y0), min(h, y1)
    if x1 <= x0 or y1 <= y0:
        return False
    return bool(kept[y0:y1, x0:x1].mean() >= KEPT_TEXT_SHARE)


def _clean_frame(
    frame: NDArray[np.uint8],
    boxes: Sequence[tuple[int, int, int, int]],
    kept: NDArray[np.bool_] | None,
    engines: ClayEngines,
) -> tuple[NDArray[np.uint8], bool]:
    import numpy as np

    from ..overlay.geometry import residual_mask, text_box_mask, tighten_text_mask

    product = [b for b in boxes if _product_text(b, kept)]
    rest = [b for b in boxes if not _product_text(b, kept)]
    if not rest:
        return frame, False
    rough = text_box_mask(frame.shape, rest)
    mask = tighten_text_mask(frame, rough, CLEAN_DILATE_PX)
    if product and kept is not None:
        mask[kept & (text_box_mask(frame.shape, product) > 0)] = 0
    if not mask.any():
        return frame, False
    h, w = mask.shape
    ys, xs = np.nonzero(mask)
    y0 = max(0, int(ys.min()) - CLEAN_MARGIN)
    y1 = min(h, int(ys.max()) + 1 + CLEAN_MARGIN)
    x0 = max(0, int(xs.min()) - CLEAN_MARGIN)
    x1 = min(w, int(xs.max()) + 1 + CLEAN_MARGIN)
    crop = frame[y0:y1, x0:x1]
    hole = mask[y0:y1, x0:x1]
    fixed = engines.inpaint(crop, hole)
    residue = residual_mask(fixed, hole, CLEAN_DILATE_PX)
    if residue.any():
        fixed = engines.inpaint(fixed, residue)
    out = frame.copy()
    inside = hole > 0
    out[y0:y1, x0:x1][inside] = fixed[inside]
    return out, True


def _face_jpeg(rgb: NDArray[np.uint8], box: tuple[float, float, float, float]) -> bytes:
    import cv2

    from ..trend_studio import source_bg

    crop_bgr = cv2.cvtColor(source_bg.face_crop(rgb, box), cv2.COLOR_RGB2BGR)
    ok, buf = cv2.imencode(".jpg", crop_bgr, [cv2.IMWRITE_JPEG_QUALITY, FACE_JPEG_QUALITY])
    if not ok:
        raise RuntimeError("failed to encode face crop JPEG")
    return bytes(buf.tobytes())


def _report_box(box: tuple[float, float, float, float], width: int, height: int) -> list[float]:
    x0, y0, x1, y1 = box
    return [
        round(max(0.0, x0) / width, 4),
        round(max(0.0, y0) / height, 4),
        round(min(float(width), x1) / width, 4),
        round(min(float(height), y1) / height, 4),
    ]


def _write_face_report(
    work_dir: Path,
    tracks: Sequence[Any],
    face_crops: dict[int, bytes],
    width: int,
    height: int,
) -> tuple[str, ...]:
    listed = tracks[:MAX_REPORT_TRACKS]
    entries: list[dict[str, Any]] = []
    crop_files: list[str] = []
    for track in listed:
        crop_name = f"face_{track['id']}.jpg"
        crop_bytes = face_crops[id(track["best"][1])]
        (work_dir / crop_name).write_bytes(crop_bytes)
        crop_files.append(crop_name)
        entries.append(
            {
                "id": track["id"],
                "fromFrame": track["fromFrame"],
                "toFrame": track["toFrame"],
                "box": _report_box(track["box"], width, height),
                "score": round(track["score"], 3),
                "cropFile": crop_name,
            }
        )
    report_payload = {
        "version": 1,
        "fps": FPS,
        "width": width,
        "height": height,
        "tracks": entries,
        "truncated": len(tracks) > len(listed),
    }
    (work_dir / "face_report.json").write_text(json.dumps(report_payload), encoding="utf-8")
    return ("face_report.json", *crop_files)


def render_source_passes(
    video_path: Path,
    plan: ClayPlan,
    masks: Sequence[NDArray[np.uint8]],
    seeds: Sequence[frozenset[int] | None],
    work_dir: Path,
    engines: ClayEngines,
    scene_scores_fn: Callable[[Path], list[float]] | None = None,
) -> ClayReport:
    import cv2
    import numpy as np

    from ..trend_studio import clay, source_bg
    from ..trend_studio import masks as mask_packing

    width, height = plan.width, plan.height
    roles_count = len(plan.roles)
    kinds = [r.kind for r in plan.roles]
    colours = [r.colour for r in plan.roles]
    kept = [r.keep_as_filmed for r in plan.roles]
    names = [r.name for r in plan.roles]
    cuts = set(plan.cuts)
    last_real = max(p.real_end for p in plan.passes)

    overlays = (
        _overlay_plan(video_path, last_real, plan.cuts, width, height, engines)
        if plan.clean_overlay
        else None
    )

    bounded = [
        r for r in range(roles_count) if kept[r] and r < len(seeds) and seeds[r] is not None
    ]
    shot: set[int] = set(cuts)
    allowed: dict[int, set[int]] = {}
    if bounded:
        scores_fn = scene_scores_fn or _scene_scores
        shot = source_bg.shot_cuts(scores_fn(video_path), cuts)
        allowed = {r: source_bg.allowed_shots(seeds[r], shot, last_real) for r in bounded}

    visible, detected, strangers, areas = _people_masks(
        video_path, width, height, masks, kinds, last_real, engines
    )
    medians = [source_bg.median_area(a) for a in areas]
    subjects = [r for r, k in enumerate(kinds) if k != PRODUCT]
    marked_people = subjects + list(range(roles_count, len(masks)))
    order = clay.draw_order(kinds)

    pass_names = tuple(f"clay_{i:02d}.mp4" for i in range(len(plan.passes)))
    pass_paths = [work_dir / name for name in pass_names]
    scans: list[tuple[int, list[float]]] = []
    face_scans: list[tuple[int, list[source_bg.FaceHit]]] = []
    face_crops: dict[int, bytes] = {}
    unpacked: dict[int, list[NDArray[np.bool_]]] = {}

    reader = cv2.VideoCapture(str(video_path))
    writer: PassWriter | None = None
    last_rgb: NDArray[np.uint8] | None = None
    current: int | None = None
    try:
        if not reader.isOpened():
            raise RuntimeError(f"cannot open video {video_path.name}")
        for i in range(last_real):
            ok, raw_frame = reader.read()
            if not ok:
                raise ClipTooShortError(
                    f"the normalised clip has {i} frames but the plan needs {last_real}"
                )
            p = pass_of(i, plan.passes)
            if p is None:
                continue
            frame: NDArray[np.uint8] = np.asarray(raw_frame, dtype=np.uint8)
            window = source_bg.union_window(i, last_real, cuts)
            for j in [k for k in unpacked if k < window.start]:
                del unpacked[j]
            for j in window:
                if j not in unpacked:
                    unpacked[j] = [
                        mask_packing.unpack_frame(v[j], width) for v in visible
                    ] + [mask_packing.unpack_frame(strangers[j], width)]
            amodal: list[NDArray[np.bool_] | None] = [
                None
                if kept[r]
                else (
                    source_bg.product_block([unpacked[j][r] for j in window], i - window.start)
                    if kinds[r] == PRODUCT
                    else source_bg.role_block([unpacked[j][r] for j in window])
                )
                for r in range(roles_count)
            ]
            kept_mask: NDArray[np.bool_] | None = None
            kept_regions: list[tuple[int, NDArray[np.bool_]]] = []
            kept_window = source_bg.union_window(i, last_real, shot)
            for r in range(roles_count):
                if not kept[r]:
                    continue
                own = kept_window if r in allowed else window
                region = source_bg.kept_region([unpacked[j][r] for j in own], i - own.start)
                if (
                    region is not None
                    and r in allowed
                    and source_bg.shot_index(i, shot) not in allowed[r]
                ):
                    region = None
                if region is not None:
                    kept_mask = region if kept_mask is None else kept_mask | region
                    kept_regions.append((r, region))
            if kept_mask is not None:
                people_under = [
                    (mask_packing.unpack_frame(m, width), r)
                    for r in marked_people
                    for m in detected[r][i]
                ]
                kept_mask, _ = source_bg.drop_people_under_kept(
                    kept_mask,
                    [
                        m
                        for m, r in people_under
                        if not _printed_on_kept(m, kept_mask, unpacked[i][r])
                    ],
                )
            if overlays is not None and overlays[i]:
                frame, _ = _clean_frame(frame, overlays[i], kept_mask, engines)
            near_raw = engines.nearness(frame)
            near: NDArray[np.float32] = cv2.resize(
                near_raw, (width, height), interpolation=cv2.INTER_LINEAR
            ).astype(np.float32)
            blocks: list[NDArray[np.bool_] | None] = [
                None
                if block_r is None
                else source_bg.occluder_cutout(
                    block_r,
                    near,
                    unpacked[i][r],
                    source_bg.missed_frame(areas[r][i], medians[r]),
                )
                for r, block_r in enumerate(amodal)
            ]
            extras = [
                source_bg.extra_block([unpacked[j][r] for j in window])
                for r in range(roles_count, len(masks) + 1)
            ]
            frame_rgb: NDArray[np.uint8] = np.asarray(
                cv2.cvtColor(frame, cv2.COLOR_BGR2RGB), dtype=np.uint8
            )
            rgb, painted = source_bg.paint_frame(
                frame_rgb, blocks, colours, order, extras, kept=kept_mask
            )
            painted_bgr: NDArray[np.uint8] = np.asarray(
                cv2.cvtColor(rgb, cv2.COLOR_RGB2BGR), dtype=np.uint8
            )
            found = engines.people(painted_bgr)
            if plan.face_gate:
                owners: list[tuple[int, NDArray[np.bool_] | None]] = (
                    []
                    if kept_mask is None
                    else [(r, region & kept_mask) for r, region in kept_regions]
                )
                hits = source_bg.frame_faces(engines.faces(painted_bgr), painted, owners)
                for hit in hits:
                    if not source_bg.waived(hit, i, plan.waivers):
                        face_crops[id(hit)] = _face_jpeg(rgb, hit["box"])
                face_scans.append((i, hits))
            cover = source_bg.scan_cover(painted, amodal, kept=kept_mask)
            scans.append((i, [source_bg.mask_outside_share(m, cover) for m in found]))
            if p != current:
                writer = PassWriter(pass_paths[p], width, height)
                current = p
            assert writer is not None
            writer.write(rgb)
            last_rgb = rgb
            if i == plan.passes[p].real_end - 1:
                for _ in range(plan.passes[p].pad_frames):
                    writer.write(last_rgb)
                writer.close()
                writer = None
    finally:
        reader.release()
        if writer is not None:
            writer.close(abort=True)

    leaks, first = source_bg.leak_verdict(scans)
    if plan.face_gate:
        face_frames, face_first, tracks, waived_frames, owner = source_bg.face_verdict(
            face_scans, plan.waivers
        )
        if face_first is not None:
            face_files = _write_face_report(work_dir, tracks, face_crops, width, height)
            for path in pass_paths:
                _unlink_quietly(path)
            label = names[owner] if owner is not None and owner < len(names) else None
            return ClayReport(
                status="face_leak",
                passes=(),
                person_leak_frames=leaks,
                message=source_bg.face_leak_message(face_first, len(tracks), label),
                first_frame=face_first,
                face_leak_frames=face_frames,
                face_tracks=len(tracks),
                waived_face_frames=waived_frames,
                kept_role_name=label,
                face_files=face_files,
            )
        return ClayReport(status="ok", passes=pass_names, person_leak_frames=leaks)

    if first is not None:
        for path in pass_paths:
            _unlink_quietly(path)
        return ClayReport(
            status="body_leak",
            passes=(),
            person_leak_frames=leaks,
            first_frame=first,
            message=source_bg.leak_message(first),
        )
    return ClayReport(status="ok", passes=pass_names)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="clay_render")
    parser.add_argument("--work-dir", required=True, type=Path)
    parser.add_argument("--plan", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--model-dir", type=Path, default=MODEL_ROOT / "trend")
    parser.add_argument("--overlay-models", type=Path, default=None)
    args = parser.parse_args(argv)

    try:
        work_dir = args.work_dir.resolve()
        model_dir = confine(args.model_dir, work_dir, MODEL_ROOT)
        plan_path = confine(args.plan, work_dir)
        output_path = confine(args.output, work_dir)
        overlay_dir = (
            confine(args.overlay_models, work_dir, MODEL_ROOT, OVERLAY_MODEL_ROOT)
            if args.overlay_models is not None
            else None
        )
    except ValueError as refused:
        parser.error(str(refused))

    try:
        plan = ClayPlan.from_json(plan_path.read_text(encoding="utf-8"))
        video_path = confine(work_dir / plan.video_file, work_dir)
        masks_path = confine(work_dir / plan.masks_file, work_dir)
    except (OSError, ValueError) as refused:
        print(f"the clay plan is unusable: {refused}", file=sys.stderr)
        return 1

    try:
        import cv2 as _cv2  # noqa: F401
        import numpy as _np  # noqa: F401

        engines = LocalClayEngines(
            depth_dir=model_dir / "depth_anything_v2_small",
            detector_dir=model_dir / "rtdetr_r50vd",
            sam2_dir=model_dir / "sam2",
            overlay_dir=overlay_dir,
        )
        engines.load_for_plan(plan)
    except (ImportError, UnloadableError) as failed:
        print(f"the clay renderer cannot be loaded: {failed}", file=sys.stderr)
        return EXIT_UNLOADABLE

    try:
        expected_masks = len(plan.roles) + len(plan.extra_keys)
        masks, seeds = load_masks(masks_path, expected_masks, plan.width, plan.height)
        if plan.mode == CLAY:
            report = render_clay_passes(video_path, plan, masks, work_dir, engines)
        else:
            report = render_source_passes(video_path, plan, masks, seeds, work_dir, engines)
    except UnloadableError as failed:
        print(f"the clay renderer cannot be loaded: {failed}", file=sys.stderr)
        return EXIT_UNLOADABLE
    except ClipTooShortError as failed:
        print(str(failed), file=sys.stderr)
        return EXIT_CLIP_SHORT
    except (OSError, ValueError, RuntimeError) as failed:
        print(f"the clay renderer failed: {failed}", file=sys.stderr)
        return 1

    output_path.write_text(report.to_json(), encoding="utf-8")
    if report.status == "body_leak":
        print(report.message or "body leak detected", file=sys.stderr)
        return EXIT_LEAK_REJECTED
    return 0


if __name__ == "__main__":
    sys.exit(main())
