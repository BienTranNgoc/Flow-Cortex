"""The worker reads the params contracts/step-param-schemas.json publishes for its media step types.

The snapshot is what the backend refuses on save and what the builder draws. For each media type
this drives the handler's own param reading (the handler, or the pure function it calls, with a
process runner that stops at the first tool call) and checks that: a config of the schema's
defaults plus a valid value per required key is not refused; each declared bound exceeded by one
step is refused and names the key, and the bound itself is accepted; a value outside a declared
choice list is refused; a missing required key is refused. The declared choice lists and ranges
are also compared with the constants the handlers hold, so a handler that widens or narrows one
fails here.
"""

from __future__ import annotations

import json
import subprocess
from collections.abc import Callable, Mapping
from pathlib import Path
from typing import Any, cast

import pytest
from conftest import job_body

from flowcortex_worker.assembly import duration as assembly_duration
from flowcortex_worker.captions import ass as caption_ass
from flowcortex_worker.captions import fonts
from flowcortex_worker.captions import style as caption_style
from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError
from flowcortex_worker.handlers import (
    align_audio,
    compose_dub,
    compose_sales_dub,
    concat_video,
    contact_sheet,
    derive,
    detect_shots,
    grade_match,
    inspect,
    probe,
    reframe,
    render_video,
    separate_audio,
    still,
    transcribe,
)
from flowcortex_worker.handlers._assembly_io import flag_param
from flowcortex_worker.overlay import params as overlay_params
from flowcortex_worker.render import document
from flowcortex_worker.runtime import ProcessRunner
from flowcortex_worker.video_ops import effects, stabilize
from flowcortex_worker.video_ops import grade as grade_ops
from flowcortex_worker.video_ops import reframe as reframe_ops
from flowcortex_worker.video_ops import still as still_ops

SNAPSHOT = Path(__file__).resolve().parents[2] / "contracts" / "step-param-schemas.json"
NOWHERE = Path("/nonexistent")
# Keys the worker never reads: Java strips outputInputs before the job is sent.
JAVA_ONLY = {"outputInputs"}


class Reached(Exception):
    """The handler read its params and started its first tool: the params were accepted."""


class StopAtFirstTool(ProcessRunner):
    def run(self, argv: list[str], cwd: Path | None = None) -> subprocess.CompletedProcess[bytes]:
        raise Reached(argv[0])


def _job(params: Mapping[str, Any]) -> MediaJob:
    return MediaJob.model_validate(job_body(params=dict(params)))


def _handler(module: Any, inputs: dict[str, Path]) -> Callable[[Mapping[str, Any]], None]:
    def drive(params: Mapping[str, Any]) -> None:
        module.handle(_job(params), inputs, StopAtFirstTool())

    return drive


def _caption(params: Mapping[str, Any]) -> None:
    # caption_burn probes the video before it reads its words: drive its pure param readers.
    flag_param(params, "preview")
    try:
        caption_ass.validate_words(params.get("words"), params.get("startOffset"))
        caption_style.resolve_style(params.get("style"), 1920)
    except (ArithmeticError, ValueError) as exc:
        raise PermanentError("contract_violation", str(exc)) from exc


def _overlay(params: Mapping[str, Any]) -> None:
    overlay_params.parse_params(params)


def _sales_dub(params: Mapping[str, Any]) -> None:
    # compose_sales_dub reads its manifest file before its first tool: drive its pure param reader.
    compose_sales_dub._label(params)


DRIVERS: dict[str, Callable[[Mapping[str, Any]], None]] = {
    "probe": _handler(probe, {"media": NOWHERE}),
    "align_audio": _handler(align_audio, {"speech": NOWHERE}),
    "render_video": _handler(render_video, {"media": NOWHERE}),
    "separate_audio": _handler(separate_audio, {"media": NOWHERE}),
    "compose_dub": _handler(compose_dub, {"voice": NOWHERE, "video": NOWHERE}),
    "inspect": _handler(inspect, {"video": NOWHERE}),
    "contact_sheet": _handler(contact_sheet, {"video": NOWHERE}),
    "detect_shots": _handler(detect_shots, {"video": NOWHERE}),
    "still": _handler(still, {"image": NOWHERE}),
    "reframe": _handler(reframe, {"video": NOWHERE}),
    "derive": _handler(derive, {"video": NOWHERE}),
    "grade_match": _handler(grade_match, {"shot_1": NOWHERE}),
    "concat_video": _handler(concat_video, {"clip_1": NOWHERE, "clip_2": NOWHERE}),
    "caption_burn": _caption,
    "clean_overlay": _overlay,
    "transcribe": _handler(transcribe, {"media": NOWHERE, "audio": NOWHERE}),
    "compose_sales_dub": _sales_dub,
}

# A valid value for each key the reader needs, on top of which one value at a time is made invalid.
VALID: dict[str, dict[str, Any]] = {
    "probe": {},
    "align_audio": {"profile": "vi_voice_v1", "targetDurationSeconds": 5},
    "render_video": {"profile": "vertical_ad_v1"},
    "separate_audio": {},
    "compose_dub": {},
    "inspect": {},
    "contact_sheet": {"stepMs": 1000, "maxFrames": 10},
    "detect_shots": {"srcInMs": 0, "srcOutMs": 1000, "threshold": 50},
    "still": {},
    "reframe": {},
    "derive": {"op": "cut"},
    "grade_match": {"trimMs": 300},
    "concat_video": {},
    "caption_burn": {"words": [{"start": 0, "end": 1, "word": "a"}]},
    "clean_overlay": {},
    "transcribe": {},
    "compose_sales_dub": {},
}

# A key that matters only under another one is tested with that one set.
CONTEXT: dict[str, dict[str, Any]] = {
    "derive.opParams.effect": {"op": "effect"},
    "derive.opParams.smoothing": {"op": "stabilize"},
    "derive.opParams.optzoom": {"op": "stabilize"},
}

# Checks the reader makes after it has run a tool, which this driver stops at; the choice list and
# bound are still compared with the handler's constants below.
AFTER_FIRST_TOOL = {"align_audio.targetDurationSeconds"}


def _snapshot() -> dict[str, Any]:
    return cast(dict[str, Any], json.loads(SNAPSHOT.read_text(encoding="utf-8"))["types"])


def _walk(fields: list[dict[str, Any]], prefix: str = "") -> list[tuple[str, dict[str, Any]]]:
    out: list[tuple[str, dict[str, Any]]] = []
    for field in fields:
        if not prefix and field["key"] in JAVA_ONLY:
            continue
        path = f"{prefix}{field['key']}"
        if field["kind"] == "object":
            out.extend(_walk(field["fields"], f"{path}."))
        elif field["kind"] == "list" and field["fields"]:
            out.extend((f"{path}[].{inner['key']}", inner) for inner in field["fields"])
        else:
            out.append((path, field))
    return out


def _with(base: Mapping[str, Any], path: str, value: Any) -> dict[str, Any]:
    """`base` with the value at `path` set; `a.b` nests an object, `a[].b` a one-item list."""
    out: dict[str, Any] = json.loads(json.dumps(base))
    if "[]." in path:
        key, inner = path.split("[].")
        items = out.get(key) or [{"x": 0.5, "y": 0.5, "w": 0.5, "h": 0.5}]
        items[0][inner] = value
        out[key] = items
        return out
    node = out
    *parents, last = path.split(".")
    for parent in parents:
        node = node.setdefault(parent, {})
    node[last] = value
    return out


def _without(base: Mapping[str, Any], path: str) -> dict[str, Any]:
    out: dict[str, Any] = json.loads(json.dumps(base))
    node = out
    *parents, last = path.split(".")
    for parent in parents:
        node = node[parent]
    node.pop(last, None)
    return out


def _contract_violation(
    drive: Callable[[Mapping[str, Any]], None], params: Mapping[str, Any]
) -> str | None:
    """The refusal the handler's param reading raises, or None when it read them and went on."""
    try:
        drive(params)
    except PermanentError as exc:
        if exc.code == "contract_violation":
            return str(exc)
        return None
    except Reached:
        return None
    return None


def _mentions(message: str | None, path: str) -> bool:
    if message is None:
        return False
    return path.replace("[]", "").split(".")[-1].lower() in message.lower()


def _cases() -> list[tuple[str, str, dict[str, Any]]]:
    cases: list[tuple[str, str, dict[str, Any]]] = []
    for step_type, entry in sorted(_snapshot().items()):
        if step_type in DRIVERS:
            cases.extend((step_type, path, field) for path, field in _walk(entry["fields"]))
    return cases


CASES = _cases()
IDS = [f"{step_type}.{path}" for step_type, path, _ in CASES]


def test_every_media_type_of_the_snapshot_has_a_driver() -> None:
    media = {
        "probe",
        "extract_audio",
        "align_audio",
        "render_video",
        "separate_audio",
        "compose_dub",
        "inspect",
        "contact_sheet",
        "detect_shots",
        "still",
        "flip",
        "reframe",
        "derive",
        "grade_match",
        "concat_video",
        "caption_burn",
        "clean_overlay",
        "transcribe",
        "compose_sales_dub",
    }
    types = _snapshot()
    assert media <= set(types)
    # extract_audio and flip read no config: the snapshot lists only outputInputs for them.
    for step_type in ("extract_audio", "flip"):
        assert [f["key"] for f in types[step_type]["fields"]] == ["outputInputs"]
    assert set(DRIVERS) == media - {"extract_audio", "flip"}


@pytest.mark.parametrize("step_type", sorted(DRIVERS))
def test_the_defaults_and_valid_values_are_accepted(step_type: str) -> None:
    config = dict(VALID[step_type])
    for path, field in _walk(_snapshot()[step_type]["fields"]):
        if "[]" in path or "." in path or field["default"] is None or path in config:
            continue
        config[path] = field["default"]
    declared = [
        path.split(".")[0].replace("[]", "") for path, _ in _walk(_snapshot()[step_type]["fields"])
    ]

    message = _contract_violation(DRIVERS[step_type], config)

    assert message is None or not any(_mentions(message, key) for key in declared), message


@pytest.mark.parametrize(("step_type", "path", "field"), CASES, ids=IDS)
def test_a_value_beyond_a_declared_bound_is_refused(
    step_type: str, path: str, field: dict[str, Any]
) -> None:
    if field["kind"] not in ("integer", "number") or f"{step_type}.{path}" in AFTER_FIRST_TOOL:
        pytest.skip("no numeric bound, or the reader checks it after its first tool")
    step = 1 if field["kind"] == "integer" else 0.001
    base = {**VALID[step_type], **CONTEXT.get(f"{step_type}.{path}", {})}
    beyond = [(field["min"], -step), (field["max"], step)]
    refused = 0
    for bound, delta in beyond:
        if bound is None:
            continue
        refused += 1
        message = _contract_violation(DRIVERS[step_type], _with(base, path, bound + delta))
        assert _mentions(message, path), (
            f"{step_type}.{path} = {bound + delta} is beyond the declared bound {bound} but the "
            f"worker "
            f"did not refuse it ({message!r})"
        )
    if refused == 0:
        pytest.skip("kind only")


# Keys the handler reads but whose refusal does not name the key (the colour message says only
# "colour must be #RRGGBB"), or never reads under this base config (render_video's mode).
UNNAMED_REFUSALS = {
    "caption_burn.style.textColor",
    "caption_burn.style.highlightColor",
    "caption_burn.style.outlineColor",
    "caption_burn.style.backdropColor",
    "render_video.mode",
}


def _schema_accepts(field: dict[str, Any], value: Any) -> bool:
    """The backend's ParamContract verdict on one value: a null reads as absent, a whole float as
    an integer, an empty string on an optional choice as absent; `json` takes anything."""
    kind = field["kind"]
    if kind == "json":
        return True
    if value is None:
        return not field["required"]
    if kind in ("choice", "integer", "number") and value == "" and not field["required"]:
        return True
    if kind in ("integer", "number"):
        if isinstance(value, bool) or not isinstance(value, int | float):
            return False
        if kind == "integer" and float(value) != int(value):
            return False
        low, high = field["min"], field["max"]
        return (low is None or value >= low) and (high is None or value <= high)
    if kind == "boolean":
        return isinstance(value, bool)
    if kind == "text":
        return isinstance(value, str)
    if kind == "choice":
        return isinstance(value, str) and value in field["choices"]
    return True


def _leniencies(field: dict[str, Any]) -> list[Any]:
    whole = field["default"] if field["default"] is not None else field["min"] or 1
    return [None, "", float(whole) if isinstance(whole, int | float) else 1.0]


@pytest.mark.parametrize(("step_type", "path", "field"), CASES, ids=IDS)
def test_what_the_reader_accepts_the_schema_accepts(
    step_type: str, path: str, field: dict[str, Any]
) -> None:
    """Reader acceptance is a subset of schema acceptance: a null, an empty choice or a whole-number
    float the handler takes must not be refused on save (the schema may accept more)."""
    if "[]" in path or f"{step_type}.{path}" in AFTER_FIRST_TOOL | UNNAMED_REFUSALS:
        pytest.skip("a list item, checked after the first tool, or a refusal that names no key")
    base = {**VALID[step_type], **CONTEXT.get(f"{step_type}.{path}", {})}
    for value in _leniencies(field):
        accepted = not _mentions(
            _contract_violation(DRIVERS[step_type], _with(base, path, value)), path
        )
        assert not accepted or _schema_accepts(field, value), (
            f"{step_type}.{path} = {value!r} is accepted by the worker but the schema "
            f"({field['kind']}, required={field['required']}) would refuse it on save"
        )


# A bound value the reader refuses only against another key (an end above its start).
CROSS_FIELD_BOUNDS = {"reframe.endSec", "derive.srcOutMs"}


@pytest.mark.parametrize(("step_type", "path", "field"), CASES, ids=IDS)
def test_a_value_on_a_declared_bound_is_accepted(
    step_type: str, path: str, field: dict[str, Any]
) -> None:
    if field["kind"] not in ("integer", "number") or f"{step_type}.{path}" in CROSS_FIELD_BOUNDS:
        pytest.skip("no numeric bound, or a cross-field one")
    base = {**VALID[step_type], **CONTEXT.get(f"{step_type}.{path}", {})}
    for bound in (field["min"], field["max"]):
        if bound is None:
            continue
        message = _contract_violation(DRIVERS[step_type], _with(base, path, bound))
        assert not _mentions(message, path), (
            f"{step_type}.{path} = {bound} is on the declared bound but the worker "
            f"refused it ({message!r})"
        )


@pytest.mark.parametrize(("step_type", "path", "field"), CASES, ids=IDS)
def test_a_value_outside_a_declared_choice_list_is_refused(
    step_type: str, path: str, field: dict[str, Any]
) -> None:
    if field["kind"] != "choice":
        pytest.skip("not a choice")
    base = {**VALID[step_type], **CONTEXT.get(f"{step_type}.{path}", {})}
    if step_type == "render_video" and path == "mode":
        pytest.skip("mode is read by the project renderer after its document is loaded")

    message = _contract_violation(DRIVERS[step_type], _with(base, path, "not-a-choice"))

    assert _mentions(message, path), (
        f"{step_type}.{path} = 'not-a-choice' is outside the declared choices "
        f"{field['choices']} but the worker "
        f"did not refuse it ({message!r})"
    )


@pytest.mark.parametrize(("step_type", "path", "field"), CASES, ids=IDS)
def test_a_missing_required_key_is_refused(
    step_type: str, path: str, field: dict[str, Any]
) -> None:
    if not field["required"] or "." in path or f"{step_type}.{path}" in AFTER_FIRST_TOOL:
        pytest.skip("not a required top-level key, or checked after the first tool")

    message = _contract_violation(DRIVERS[step_type], _without(VALID[step_type], path))

    assert _mentions(message, path), (
        f"{step_type}.{path} is declared required but the worker accepted its absence ({message!r})"
    )


def _choices(step_type: str, path: str) -> list[str]:
    for candidate, field in _walk(_snapshot()[step_type]["fields"]):
        if candidate == path:
            return cast(list[str], field["choices"])
    raise AssertionError(f"{step_type} declares no {path}")


def _bounds(step_type: str, path: str) -> tuple[Any, Any]:
    for candidate, field in _walk(_snapshot()[step_type]["fields"]):
        if candidate == path:
            return field["min"], field["max"]
    raise AssertionError(f"{step_type} declares no {path}")


@pytest.mark.parametrize(
    ("step_type", "path", "worker"),
    [
        ("separate_audio", "stems", list(separate_audio.STEMS)),
        ("compose_dub", "durationPolicy", list(assembly_duration.POLICIES)),
        ("concat_video", "durationPolicy", list(assembly_duration.POLICIES)),
        ("concat_video", "aspectRatio", list(concat_video.ASPECT_DIMS)),
        ("still", "motion", list(still_ops.MOTIONS)),
        ("reframe", "aspectRatio", list(reframe_ops.OUT_DIMS)),
        ("reframe", "cropMode", list(reframe_ops.CROP_MODES)),
        ("derive", "op", list(derive.OPS)),
        ("derive", "opParams.effect", list(effects.EFFECTS)),
        ("render_video", "mode", list(document.JOB_MODES)),
        (
            "render_video",
            "profile",
            [render_video.PROFILE, render_video.PROFILE_V2, *document.PROJECT_PROFILES],
        ),
        ("align_audio", "profile", [align_audio.PROFILE]),
        ("caption_burn", "style.fontFamily", list(fonts.ALLOWED_FONTS)),
        ("caption_burn", "style.highlightMode", list(caption_style._HIGHLIGHT_MODES)),
        ("caption_burn", "style.backdrop", [*caption_style._BACKDROPS, "custom"]),
        ("caption_burn", "style.outlineWidth", list(caption_style._OUTLINE_W)),
        ("caption_burn", "style.position", list(caption_style._ALIGN)),
        ("clean_overlay", "region", list(overlay_params.REGIONS)),
        ("transcribe", "language", [transcribe.LANGUAGE]),
    ],
)
def test_a_declared_choice_list_equals_the_handlers_list(
    step_type: str, path: str, worker: list[str]
) -> None:
    assert _choices(step_type, path) == worker


def test_the_declared_label_equals_the_handlers_constants() -> None:
    label = dict(_walk(_snapshot()["compose_sales_dub"]["fields"]))["label"]

    assert label["maxLength"] == compose_sales_dub.MAX_LABEL_CHARS
    assert label["default"] == compose_sales_dub.DEFAULT_LABEL


def test_the_declared_ranges_equal_the_handlers_constants() -> None:
    assert _bounds("still", "durationSec") == (
        still_ops.DURATION_RANGE[0],
        still_ops.DURATION_RANGE[1],
    )
    assert _bounds("still", "fps") == (still_ops.FPS_RANGE[0], still_ops.FPS_RANGE[1])
    assert _bounds("contact_sheet", "maxFrames") == (1, contact_sheet.MAX_FRAMES_CEILING)
    assert _bounds("detect_shots", "threshold") == tuple(detect_shots.THRESHOLD_RANGE)
    assert _bounds("derive", "opParams.smoothing") == tuple(stabilize.SMOOTHING_RANGE)
    assert _bounds("derive", "opParams.optzoom") == (
        min(stabilize.OPTZOOM_VALUES),
        max(stabilize.OPTZOOM_VALUES),
    )
    assert _bounds("clean_overlay", "strength") == (1, len(overlay_params.DILATE_BY_STRENGTH))
    assert [
        p.split(".")[-1]
        for p, _ in _walk(_snapshot()["clean_overlay"]["fields"])
        if p.startswith("customRegions")
    ] == list(overlay_params.BOX_KEYS)
    assert [
        k
        for k, _ in _walk(_snapshot()["clean_overlay"]["fields"])
        if "[]" not in k and k != "customRegions"
    ] == [
        "region",
        "strength",
        "extractText",
    ]
    assert grade_ops._TARGET_MAX == 255
