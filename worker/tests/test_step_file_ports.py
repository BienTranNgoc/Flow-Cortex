"""The worker handlers accept the input keys contracts/step-file-ports.json publishes.

The snapshot is what the builder offers as file references. For each step type that declares input
slots and has a handler, this feeds the handler one file per required key (numbered slots at their
minimum count) and checks that: it gets past its input-key check; for each required slot removed,
and for one key no slot declares, a handler that checks its keys refuses with `contract_violation`.
A slot the run's upload fills (`runUpload`) is driven twice, once under its declared key and once
under the run-bound key the worker receives (`media`, `image_<n>`).
"""

from __future__ import annotations

import json
import subprocess
from pathlib import Path
from typing import Any, cast

import pytest
from conftest import UPLOAD_BUCKET, job_body
from test_step_param_schemas import VALID

from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError
from flowcortex_worker.handlers import (
    align_audio,
    caption_burn,
    clean_overlay,
    compose_dub,
    compose_sales_dub,
    concat_video,
    contact_sheet,
    derive,
    detect_shots,
    extract_audio,
    flip,
    grade_match,
    inspect,
    probe,
    reframe,
    render_video,
    separate_audio,
    still,
    transcribe,
)
from flowcortex_worker.runtime import ProcessRunner

SNAPSHOT = Path(__file__).resolve().parents[2] / "contracts" / "step-file-ports.json"
UNKNOWN_KEY = "zz_unknown"

HANDLERS: dict[str, Any] = {
    "inspect": inspect,
    "contact_sheet": contact_sheet,
    "detect_shots": detect_shots,
    "still": still,
    "flip": flip,
    "reframe": reframe,
    "derive": derive,
    "grade_match": grade_match,
    "concat_video": concat_video,
    "caption_burn": caption_burn,
    "clean_overlay": clean_overlay,
    "probe": probe,
    "extract_audio": extract_audio,
    "align_audio": align_audio,
    "separate_audio": separate_audio,
    "compose_dub": compose_dub,
    "render_video": render_video,
    "transcribe": transcribe,
    "compose_sales_dub": compose_sales_dub,
}

# Params a handler needs before it reads its inputs, beside those of test_step_param_schemas.
PARAMS: dict[str, dict[str, Any]] = {**VALID, "flip": {}, "extract_audio": {}}

# These read the bound `media` by name and ignore any other key: they do not refuse an unknown one.
IGNORES_UNKNOWN_KEYS = {
    "probe",
    "extract_audio",
    "separate_audio",
    "transcribe",
    "compose_sales_dub",
}

# compose_sales_dub reads the voice manifest before its first tool, so that file must be one.
CONTENT = {"manifest": b'{"segments": []}'}


class Reached(Exception):
    """The handler passed its input-key check and started its first tool."""


class StopAtFirstTool(ProcessRunner):
    def run(self, argv: list[str], cwd: Path | None = None) -> subprocess.CompletedProcess[bytes]:
        raise Reached(argv[0])


def _snapshot() -> dict[str, Any]:
    return cast(dict[str, Any], json.loads(SNAPSHOT.read_text(encoding="utf-8"))["types"])


def _keys(slot: dict[str, Any], *, bound: bool) -> list[str]:
    """The keys one slot is fed under: its minimum count, or the run-bound key for a run upload."""
    if slot["runUpload"] and bound:
        return ["image_1"] if slot["numbered"] else ["media"]
    if slot["numbered"]:
        count = max(slot["min"], 1 if slot["runUpload"] else 0)
        return [f"{slot['key']}_{n}" for n in range(1, count + 1)]
    return [slot["key"]] if slot["required"] or slot["runUpload"] else []


def _drive(step_type: str, keys: list[str], tmp_path: Path) -> str | None:
    """The `contract_violation` the handler raises for these keys, or None when it passed them."""
    files = {key: tmp_path / key for key in keys}
    for key, path in files.items():
        path.write_bytes(CONTENT.get(key, b"x"))
    job = MediaJob.model_validate(
        job_body(
            params=dict(PARAMS[step_type]),
            inputs=[
                {"key": key, "bucket": UPLOAD_BUCKET, "objectKey": f"u-1/{key}"} for key in keys
            ],
        )
    )
    try:
        HANDLERS[step_type].handle(job, files, StopAtFirstTool())
    except PermanentError as exc:
        return str(exc) if exc.code == "contract_violation" else None
    except Reached:
        return None
    return None


def _typed() -> list[str]:
    return sorted(
        step_type
        for step_type, entry in _snapshot().items()
        if entry["inputs"] and step_type in HANDLERS
    )


def test_every_type_with_slots_has_a_handler_here() -> None:
    declared = {step_type for step_type, entry in _snapshot().items() if entry["inputs"]}
    assert declared == set(HANDLERS), (
        f"step types with declared slots and no handler: {sorted(declared - set(HANDLERS))}; "
        f"handlers here with no declared slot: {sorted(set(HANDLERS) - declared)}"
    )


@pytest.mark.parametrize("bound", [False, True], ids=["declared-keys", "run-bound-keys"])
@pytest.mark.parametrize("step_type", _typed())
def test_the_handler_accepts_the_declared_slots(
    step_type: str, bound: bool, tmp_path: Path
) -> None:
    slots = _snapshot()[step_type]["inputs"]
    keys = [key for slot in slots for key in _keys(slot, bound=bound)]

    message = _drive(step_type, keys, tmp_path)

    assert message is None, f"{step_type} refuses the declared keys {keys}: {message}"


def _required_cases() -> list[tuple[str, str]]:
    return [
        (step_type, slot["key"])
        for step_type in _typed()
        for slot in _snapshot()[step_type]["inputs"]
        if slot["required"]
    ]


@pytest.mark.parametrize(("step_type", "slot_key"), _required_cases())
def test_the_handler_refuses_a_missing_required_slot(
    step_type: str, slot_key: str, tmp_path: Path
) -> None:
    slots = _snapshot()[step_type]["inputs"]
    keys = [key for slot in slots if slot["key"] != slot_key for key in _keys(slot, bound=False)]

    message = _drive(step_type, keys, tmp_path)

    assert message is not None, (
        f"{step_type} accepts the inputs {keys} without its required '{slot_key}'"
    )


@pytest.mark.parametrize("step_type", [t for t in _typed() if t not in IGNORES_UNKNOWN_KEYS])
def test_the_handler_refuses_a_key_no_slot_declares(step_type: str, tmp_path: Path) -> None:
    slots = _snapshot()[step_type]["inputs"]
    keys = [key for slot in slots for key in _keys(slot, bound=False)] + [UNKNOWN_KEY]

    message = _drive(step_type, keys, tmp_path)

    assert message is not None, f"{step_type} accepts the key '{UNKNOWN_KEY}' that no slot declares"


def test_the_published_input_keys_are_unique_per_type() -> None:
    for step_type, entry in _snapshot().items():
        keys = [slot["key"] for slot in entry["inputs"] or []]
        assert len(keys) == len(set(keys)), f"{step_type} declares a slot key twice"


def test_a_numbered_slot_range_is_sound() -> None:
    for step_type, entry in _snapshot().items():
        for slot in entry["inputs"] or []:
            assert 0 <= slot["min"] <= slot["max"], f"{step_type}.{slot['key']}"
            assert slot["required"] == (slot["min"] >= 1), f"{step_type}.{slot['key']}"
            if not slot["numbered"]:
                assert slot["max"] == 1, f"{step_type}.{slot['key']}"
