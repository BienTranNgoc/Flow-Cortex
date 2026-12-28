"""Capabilities resolve through an explicit table; an unknown one never falls back."""

from __future__ import annotations

import json
import subprocess
import sys
from pathlib import Path

import pytest
from conftest import FakeConnection, assert_valid, job_body, published, run_consumer, settled
from pydantic import ValidationError

from flowcortex_worker import roles
from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError
from flowcortex_worker.handlers import (
    compose_dub,
    registry,
    render_video,
    role_suggest,
    track_roles,
)
from flowcortex_worker.roles import RoleError

BROKEN = "flowcortex_worker.handlers.not_installed"
TABLE = {
    "render_video": "flowcortex_worker.handlers.render_video",
    "probe": BROKEN,
}


@pytest.mark.parametrize("capability", ["unknown-thing", "", "echo"])
def test_unknown_capability_is_a_contract_violation(capability: str) -> None:
    with pytest.raises(PermanentError) as rejected:
        registry.resolve(capability)

    assert rejected.value.code == "contract_violation"


def test_job_naming_an_unknown_capability_is_answered_and_acked_without_a_handler() -> None:
    conn = FakeConnection()
    body = job_body(capability="unknown-thing")
    conn.deliver(body)

    run_consumer(conn, resolve=lambda c: pytest.fail("no handler may run"), until=settled)

    [result] = published(conn, "result")
    message = assert_valid(result.body, "media-result")
    assert message["jobId"] == body["jobId"]
    assert message["error"]["code"] == "contract_violation"
    assert message["error"]["retryable"] is False
    assert result.properties.correlation_id == body["runId"]
    assert conn.consume.acks == [1]


def test_body_without_usable_ids_is_dead_lettered() -> None:
    conn = FakeConnection()
    conn.deliver(json.dumps({"status": "done"}).encode())

    run_consumer(conn, until=settled)

    assert published(conn, "result") == []
    assert conn.consume.rejects == [(1, False)]


def test_a_handler_that_fails_to_import_is_skipped_when_unaccepted() -> None:
    handlers = registry.load_handlers(frozenset({"render_video"}), modules=TABLE)

    assert set(handlers) == {"render_video"}


def test_a_handler_that_fails_to_import_stops_the_worker_when_accepted() -> None:
    with pytest.raises(RoleError) as refused:
        registry.load_handlers(frozenset({"probe"}), modules=TABLE)

    assert "probe" in str(refused.value)


def test_no_accepted_list_loads_every_row_that_is_not_opt_in() -> None:
    handlers = registry.load_handlers(None)

    assert set(handlers) == set(registry.HANDLER_MODULES) - registry.OPT_IN_CAPABILITIES


def test_the_capabilities_that_need_a_dedicated_image_are_opt_in() -> None:
    assert set(registry.OPT_IN_CAPABILITIES) == {
        "preview_video",
        "clean_overlay",
        "transcribe",
        "hear_speech",
        "compose_sales_dub",
    }
    assert set(registry.HANDLER_MODULES) >= registry.OPT_IN_CAPABILITIES


@pytest.mark.parametrize("capability", sorted(registry.OPT_IN_CAPABILITIES))
def test_an_opt_in_capability_loads_only_when_named(capability: str) -> None:
    assert capability not in registry.load_handlers(None)
    assert set(registry.load_handlers(frozenset({capability}))) == {capability}
    assert capability in registry.load_handlers(frozenset({capability, "probe"}))


@pytest.mark.parametrize("capability", sorted(registry.OPT_IN_CAPABILITIES))
def test_a_generic_worker_refuses_an_opt_in_job_permanently_and_names_what_it_serves(
    capability: str,
) -> None:
    generic = registry.Registry(registry.load_handlers(None), None)

    with pytest.raises(PermanentError) as refused:
        generic.resolve(capability)

    assert refused.value.code == "contract_violation"
    assert "not accepted by this worker" in refused.value.message
    assert "probe" in refused.value.message


def test_the_module_level_resolve_does_not_serve_an_opt_in_capability() -> None:
    with pytest.raises(PermanentError, match="not accepted"):
        registry.resolve("preview_video")


def test_the_video_analysis_capabilities_are_registered() -> None:
    handlers = registry.load_handlers(None)

    wanted = {"inspect", "contact_sheet", "detect_shots", "scene_frames", "clip_frames"}
    assert wanted <= set(handlers)


def test_a_registered_capability_the_worker_does_not_accept_is_refused_without_a_handler() -> None:
    conn = FakeConnection()
    body = job_body(capability="probe")
    conn.deliver(body)
    render_only = registry.Registry(
        registry.load_handlers(frozenset({"render_video"})), frozenset({"render_video"})
    )

    run_consumer(conn, resolve=render_only.resolve, until=settled)

    [result] = published(conn, "result")
    message = assert_valid(result.body, "media-result")
    assert message["error"]["code"] == "contract_violation"
    assert message["error"]["retryable"] is False
    assert "render_video" in message["error"]["message"]
    assert conn.consume.acks == [1]


def test_the_default_registry_resolves_every_capability() -> None:
    default = registry.Registry(registry.load_handlers(None), None)

    assert default.resolve("render_video") is render_video.handle


def test_the_module_level_resolve_returns_the_render_handler() -> None:
    assert registry.resolve("render_video") is render_video.handle


def test_the_audio_capabilities_sit_beside_the_default_rows() -> None:
    for capability in ("separate_audio", "speakers", "beats", "caption_burn"):
        assert capability in registry.HANDLER_MODULES


def test_an_audio_only_worker_loads_just_its_handler() -> None:
    handlers = registry.load_handlers(frozenset({"separate_audio"}))

    assert set(handlers) == {"separate_audio"}


def test_the_audio_worker_loads_its_four_capabilities_without_the_speech_libraries() -> None:
    check = (
        "import sys\n"
        "from flowcortex_worker.handlers import registry\n"
        "wanted = frozenset({'separate_audio', 'transcribe', 'hear_speech', 'compose_sales_dub'})\n"
        "assert set(registry.load_handlers(wanted)) == wanted\n"
        "heavy = [m for m in ('numpy', 'torch', 'faster_whisper', 'ctranslate2')"
        " if m in sys.modules]\n"
        "sys.exit(f'imported {heavy}' if heavy else 0)\n"
    )

    completed = subprocess.run([sys.executable, "-c", check], capture_output=True, text=True)

    assert completed.returncode == 0, completed.stderr


ASSEMBLY = ("concat_audio", "timeline_audio", "segment_dub", "compose_dub", "concat_video")


def test_the_assembly_handlers_sit_beside_the_existing_rows() -> None:
    for capability in ASSEMBLY:
        assert registry.HANDLER_MODULES[capability] == f"flowcortex_worker.handlers.{capability}"
    assert {"render_video", "separate_audio", "probe"} <= set(registry.HANDLER_MODULES)


def test_the_assembly_handlers_are_not_opt_in() -> None:
    assert not set(ASSEMBLY) & registry.OPT_IN_CAPABILITIES
    assert set(ASSEMBLY) <= set(registry.load_handlers(None))


def test_the_render_worker_loads_exactly_its_two_capabilities() -> None:
    accepted = roles.accepted_capabilities("render_video,compose_dub", registry.HANDLER_MODULES)

    handlers = registry.load_handlers(accepted)

    assert set(handlers) == {"render_video", "compose_dub"}
    assert handlers["compose_dub"] is compose_dub.handle


def test_every_capability_a_compose_service_names_has_a_handler_row() -> None:
    compose = (Path(__file__).resolve().parents[2] / "docker-compose.yml").read_text()
    named = {
        entry.strip()
        for line in compose.splitlines()
        if line.strip().startswith("WORKER_CAPABILITIES:")
        for entry in line.split(":", 1)[1].split("#")[0].split(",")
        if entry.strip()
    }

    assert "compose_dub" in named
    assert not named - set(registry.HANDLER_MODULES)


@pytest.mark.parametrize(
    "capability",
    [c for c in ASSEMBLY if c not in ("compose_dub", "concat_video", "timeline_audio")],
)
def test_a_job_naming_a_handler_whose_enum_value_is_missing_is_rejected_by_the_job_model(
    capability: str,
) -> None:
    with pytest.raises(ValidationError):
        MediaJob.model_validate(job_body(capability=capability))


def test_importing_the_assembly_modules_pulls_in_only_the_standard_library_and_the_worker() -> None:
    script = (
        "import sys\n"
        "import flowcortex_worker.handlers.registry\n"
        "before = set(sys.modules)\n"
        + "".join(f"import flowcortex_worker.handlers.{name}\n" for name in ASSEMBLY)
        + "import flowcortex_worker.assembly.compose, flowcortex_worker.assembly.timeline\n"
        "print(','.join(sorted({m.split('.')[0] for m in set(sys.modules) - before})))\n"
    )

    completed = subprocess.run(
        [sys.executable, "-c", script], check=True, capture_output=True, text=True
    )

    added = {name for name in completed.stdout.strip().split(",") if name}
    assert not added - sys.stdlib_module_names - {"flowcortex_worker"}


def test_role_suggest_loads_alone() -> None:
    handlers = registry.load_handlers(frozenset({"role_suggest"}))

    assert set(handlers) == {"role_suggest"}
    assert handlers["role_suggest"] is role_suggest.handle


def test_the_role_suggest_module_imports_without_the_detector_libraries() -> None:
    check = (
        "import flowcortex_worker.handlers.role_suggest, sys; "
        "heavy = [m for m in ('torch', 'transformers') if m in sys.modules]; "
        "sys.exit(f'imported {heavy}' if heavy else 0)"
    )

    completed = subprocess.run([sys.executable, "-c", check], capture_output=True, text=True)

    assert completed.returncode == 0, completed.stderr


def test_track_roles_loads_alone() -> None:
    handlers = registry.load_handlers(frozenset({"track_roles"}))

    assert set(handlers) == {"track_roles"}
    assert handlers["track_roles"] is track_roles.handle


def test_the_track_roles_module_imports_without_the_tracker_libraries() -> None:
    check = (
        "import flowcortex_worker.handlers.track_roles, sys; "
        "heavy = [m for m in ('torch', 'numpy', 'sam2') if m in sys.modules]; "
        "sys.exit(f'imported {heavy}' if heavy else 0)"
    )

    completed = subprocess.run([sys.executable, "-c", check], capture_output=True, text=True)

    assert completed.returncode == 0, completed.stderr
