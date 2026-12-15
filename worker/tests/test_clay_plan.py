"""Unit tests for clay palette, static overlay tracking, and clay plan/report contracts."""

from __future__ import annotations

import json
import math
import subprocess
import sys
import zipfile
from pathlib import Path
from typing import Any

import pytest

from flowcortex_worker.errors import PermanentError
from flowcortex_worker.trend_studio import clay_plan, overlay_track, palette
from flowcortex_worker.video_analysis.scenes import FPS


def _role_dict(
    index: int,
    *,
    key: str | None = None,
    name: str | None = None,
    kind: str | None = None,
    keep_as_filmed: Any = None,
    colour: Any = None,
) -> dict[str, Any]:
    item: dict[str, Any] = {
        "key": key if key is not None else f"role_{index}",
        "colour": list(palette.PALETTE[index]) if colour is None else colour,
    }
    if name is not None:
        item["name"] = name
    if kind is not None:
        item["kind"] = kind
    if keep_as_filmed is not None:
        item["keepAsFilmed"] = keep_as_filmed
    return item


def _sample_plan(*, pass_count: int = 1) -> clay_plan.ClayPlan:
    total = pass_count * 48
    passes = tuple(
        clay_plan.PassSpec(
            start_frame=i * 48,
            end_frame=(i + 1) * 48 - 1,
            pad_frames=0,
            real_end=(i + 1) * 48,
        )
        for i in range(pass_count)
    )
    return clay_plan.ClayPlan(
        width=480,
        height=854,
        total_frames=total,
        mode=clay_plan.SOURCE,
        roles=(
            clay_plan.ClayRole("host", "Host", clay_plan.SUBJECT, palette.PALETTE[0], False),
            clay_plan.ClayRole("bottle", "Bottle", clay_plan.PRODUCT, palette.PALETTE[1], True),
        ),
        extra_keys=("guest_1",),
        cuts=(24,),
        passes=passes,
        keep_extras=True,
        clean_overlay=False,
        face_gate=True,
        waivers=(clay_plan.FaceWaiver(0, 10, (0.1, 0.2, 0.4, 0.6)),),
        video_file="clip.mp4",
        masks_file="masks.npz",
    )


def _write_npz(
    path: Path,
    size: Any,
    *,
    role_names: list[str] | None = None,
    dtype: str = "int32",
) -> None:
    np: Any = pytest.importorskip("numpy")
    arrays: dict[str, Any] = {"size": np.asarray(size, dtype=getattr(np, dtype))}
    names = ["role_0"] if role_names is None else role_names
    for name in names:
        arrays[name] = np.zeros((1, 2, 2), dtype=np.uint8)
    np.savez_compressed(path, **arrays)


def test_palette_has_30_unique_entries_and_matching_names() -> None:
    assert len(palette.PALETTE) == 30
    assert len(palette.COLOUR_NAMES) == 30
    assert palette.MAX_ROLES == 30
    assert len(set(palette.PALETTE)) == 30
    assert len(set(palette.COLOUR_NAMES)) == 30
    for rgb in palette.PALETTE:
        assert len(rgb) == 3
        assert all(type(ch) is int and 0 <= ch <= 255 for ch in rgb)
    assert len(palette.SOURCE_TINTS) == 3
    assert len(palette.SOURCE_TINT_NAMES) == 3


def test_colour_name_exact_match_for_all_entries() -> None:
    for rgb, expected in zip(palette.PALETTE, palette.COLOUR_NAMES, strict=True):
        assert palette.colour_name(rgb) == expected
        assert palette.colour_name(list(rgb)) == expected


def test_colour_name_rejects_bool_bytes_bad_length_and_unknown() -> None:
    # PALETTE[15] is (0, 245, 0) and PALETTE[6] is (0, 0, 255); bools must not match 0.
    assert palette.colour_name((0, 245, 0)) == "bright green"
    assert palette.colour_name((False, 245, 0)) is None
    assert palette.colour_name((False, False, 255)) is None
    assert palette.colour_name(bytes([255, 255, 255])) is None
    assert palette.colour_name(bytearray([255, 255, 255])) is None
    assert palette.colour_name(()) is None
    assert palette.colour_name((255, 255)) is None
    assert palette.colour_name((255, 255, 255, 0)) is None
    assert palette.colour_name((1, 2, 3)) is None
    assert palette.colour_name((0, 0, 0)) is None


def test_shots_splits_and_ignores_out_of_range_cuts() -> None:
    assert overlay_track.shots(100, None) == [(0, 100)]
    assert overlay_track.shots(100, []) == [(0, 100)]
    assert overlay_track.shots(100, [-5, 0, 70, 30, 30, 100, 150]) == [
        (0, 30),
        (30, 70),
        (70, 100),
    ]
    assert overlay_track.shots(0, [10]) == []


def test_sample_frames_restarts_at_every_cut() -> None:
    assert overlay_track.sample_frames(10, None, step=3) == [0, 3, 6, 9]
    assert overlay_track.sample_frames(12, [5], step=3) == [0, 3, 5, 8, 11]
    assert overlay_track.sample_frames(0, None) == []


def test_same_band_checks_vertical_share_and_horizontal_overlap() -> None:
    assert overlay_track.same_band((10, 100, 20, 40), (50, 150, 25, 45)) is True
    assert overlay_track.same_band((10, 100, 20, 40), (10, 100, 30, 50)) is True
    assert overlay_track.same_band((10, 100, 20, 40), (10, 100, 31, 51)) is False
    assert overlay_track.same_band((10, 50, 20, 40), (50, 100, 20, 40)) is False
    assert overlay_track.same_band((10, 40, 20, 40), (60, 100, 20, 40)) is False
    assert overlay_track.same_band((10, 100, 20, 20), (10, 100, 20, 40)) is False


def test_merge_lines_merges_close_fragments_and_keeps_distant_separate() -> None:
    # Height is 20 so max merge gap is LINE_GAP * 20 = 60.
    merged = overlay_track.merge_lines(
        [(10, 40, 100, 120), (80, 120, 102, 122), (170, 210, 100, 120)]
    )
    assert merged == [(10, 210, 100, 122)]

    separate = overlay_track.merge_lines([(10, 40, 100, 120), (101, 140, 100, 120)])
    assert len(separate) == 2

    diff_rows = overlay_track.merge_lines([(10, 40, 100, 120), (50, 90, 200, 220)])
    assert len(diff_rows) == 2
    assert overlay_track.merge_lines([]) == []


def test_build_tracks_static_overlay_threshold_and_missed_sample_bridge() -> None:
    box = (100, 300, 50, 80)
    # 9 - 0 + 3 == 12 == MIN_FRAMES -> overlay.
    long_boxes: dict[int, list[tuple[int, int, int, int]] | None] = {
        0: [box],
        3: [box],
        6: None,
        9: [box],
    }
    tracks = overlay_track.build_tracks(long_boxes, cuts=None, width=1000, height=1000, step=3)
    assert len(tracks) == 1
    assert tracks[0].static is True
    assert tracks[0].overlay is True
    assert tracks[0].fixed == ("left", "centre", "right")
    assert tracks[0].frames == [0, 3, 9]

    # 6 - 0 + 3 == 9 < MIN_FRAMES in a single shot -> static but not overlay.
    short_boxes: dict[int, list[tuple[int, int, int, int]]] = {0: [box], 3: [box], 6: [box]}
    short_tracks = overlay_track.build_tracks(
        short_boxes, cuts=None, width=1000, height=1000, step=3
    )
    assert len(short_tracks) == 1
    assert short_tracks[0].static is True
    assert short_tracks[0].overlay is False


def test_build_tracks_cross_shot_static_overlay_promotes_short_shots() -> None:
    boxes: dict[int, list[tuple[int, int, int, int]]] = {
        0: [(100, 300, 50, 80)],
        3: [(100, 300, 50, 80)],
        6: [(100, 300, 50, 80)],
        9: [(102, 302, 51, 81)],
        12: [(102, 302, 51, 81)],
        15: [(102, 302, 51, 81)],
    }
    tracks = overlay_track.build_tracks(boxes, cuts=[9], width=1000, height=1000, step=3)
    assert len(tracks) == 2
    assert [t.shot for t in tracks] == [0, 1]
    assert all(t.static and t.overlay for t in tracks)


def test_build_tracks_drifting_text_is_not_overlay() -> None:
    # Horizontal drift of 40px per step (> DRIFT * 1000 = 20) while still overlapping previous box.
    boxes: dict[int, list[tuple[int, int, int, int]]] = {
        k * 3: [(100 + k * 40, 300 + k * 40, 50, 80)] for k in range(6)
    }
    tracks = overlay_track.build_tracks(boxes, cuts=None, width=1000, height=1000, step=3)
    assert len(tracks) == 1
    assert tracks[0].fixed == ()
    assert tracks[0].static is False
    assert tracks[0].overlay is False


def test_overlay_count_merges_tracks_across_shots() -> None:
    boxes: dict[int, list[tuple[int, int, int, int]]] = {
        0: [(100, 300, 50, 80), (100, 260, 800, 830)],
        3: [(100, 300, 50, 80), (100, 260, 800, 830)],
        6: [(100, 300, 50, 80), (100, 260, 800, 830)],
        9: [(100, 300, 50, 80), (100, 260, 800, 830)],
        12: [(103, 303, 50, 80)],
        15: [(103, 303, 50, 80)],
        18: [(103, 303, 50, 80)],
        21: [(103, 303, 50, 80)],
    }
    tracks = overlay_track.build_tracks(boxes, cuts=[12], width=1000, height=1000, step=3)
    assert len(tracks) == 3
    assert all(t.overlay for t in tracks)
    assert overlay_track.overlay_count(tracks, width=1000) == 2


def test_overlay_boxes_by_frame_respects_cuts_and_interpolates_changes() -> None:
    b0 = (10, 50, 20, 40)
    b1 = (12, 52, 20, 40)
    overlay = overlay_track.Track(
        shot=0, frames=[0, 3, 8], boxes=[b0, b1, b1], static=True, fixed=("left",), overlay=True
    )
    ignored = overlay_track.Track(
        shot=1, frames=[10, 13], boxes=[(5, 25, 5, 25), (5, 25, 5, 25)], overlay=False
    )
    per_frame = overlay_track.overlay_boxes_by_frame(
        [overlay, ignored], total=16, cuts=[10], step=3
    )
    assert len(per_frame) == 16
    assert per_frame[0] == [b0]
    assert per_frame[1] == [b0, b1]
    assert per_frame[2] == [b0, b1]
    assert per_frame[3] == [b1]
    assert per_frame[7] == [b1]
    assert per_frame[8] == [b1]
    assert per_frame[9] == [b1]
    assert all(per_frame[f] == [] for f in range(10, 16))


def test_parse_colour_valid_and_invalid() -> None:
    assert clay_plan.parse_colour([0, 128, 255]) == (0, 128, 255)
    assert clay_plan.parse_colour((255, 255, 255)) == (255, 255, 255)

    for bad in (
        [True, 0, 0],
        [0, False, 0],
        [0.0, 0, 0],
        [-1, 0, 0],
        [256, 0, 0],
        [0, 0],
        [0, 0, 0, 0],
        "rgb",
        b"\x00\x00\x00",
        None,
        42,
    ):
        with pytest.raises(PermanentError) as exc:
            clay_plan.parse_colour(bad)
        assert exc.value.code == "contract_violation"


def test_parse_roles_valid_and_rejections() -> None:
    roles = clay_plan.parse_roles(
        [
            _role_dict(0, key="host", name="  Host  "),
            _role_dict(1, key="bottle", name="   ", kind="product", keep_as_filmed=True),
        ]
    )
    assert roles == (
        clay_plan.ClayRole("host", "Host", "subject", palette.PALETTE[0], False),
        clay_plan.ClayRole("bottle", "bottle", "product", palette.PALETTE[1], True),
    )

    invalid_cases: list[Any] = [
        [],
        "not-a-list",
        [_role_dict(i % palette.MAX_ROLES, key=f"r{i}") for i in range(palette.MAX_ROLES + 1)],
        [_role_dict(0, colour=list(palette.PALETTE[1]))],
        [_role_dict(0, key="dup"), _role_dict(1, key="dup")],
        [_role_dict(0, key="host", kind="subject", keep_as_filmed=True)],
        [_role_dict(0, key="host", keep_as_filmed=True)],
        [_role_dict(0, key="host", kind="product", keep_as_filmed="yes")],
        [_role_dict(0, key="host", kind="unknown")],
        [_role_dict(0, key="")],
        [_role_dict(0, key="x" * (clay_plan.MAX_KEY_LENGTH + 1))],
        ["not-a-dict"],
    ]
    for raw in invalid_cases:
        with pytest.raises(PermanentError) as exc:
            clay_plan.parse_roles(raw)
        assert exc.value.code == "contract_violation"


def test_source_colours_for_subject_counts_and_products() -> None:
    s0 = clay_plan.ClayRole("s0", "S0", "subject", palette.PALETTE[0])
    s1 = clay_plan.ClayRole("s1", "S1", "subject", palette.PALETTE[1])
    s2 = clay_plan.ClayRole("s2", "S2", "subject", palette.PALETTE[2])
    s3 = clay_plan.ClayRole("s3", "S3", "subject", palette.PALETTE[3])
    prod = clay_plan.ClayRole("p0", "P0", "product", palette.PALETTE[4], True)

    assert clay_plan.source_colours([s0]) == (clay_plan.SINGLE_ROLE_GREY,)
    assert clay_plan.source_colours([s0, prod]) == (clay_plan.SINGLE_ROLE_GREY, prod.colour)
    assert clay_plan.source_colours([s0, prod, s1]) == (
        palette.SOURCE_TINTS[0],
        prod.colour,
        palette.SOURCE_TINTS[1],
    )
    assert clay_plan.source_colours([s0, s1, s2]) == palette.SOURCE_TINTS
    assert clay_plan.source_colours([prod]) == (prod.colour,)

    with pytest.raises(PermanentError) as exc:
        clay_plan.source_colours([s0, s1, s2, s3])
    assert exc.value.code == "contract_violation"


def test_parse_cuts_mode_and_boolean_flags() -> None:
    assert clay_plan.parse_cuts(None) == ()
    assert clay_plan.parse_cuts([40, 10, 40, 0]) == (0, 10, 40)
    for bad_cuts in ("10", [-1], [True], [1.5]):
        with pytest.raises(PermanentError) as exc:
            clay_plan.parse_cuts(bad_cuts)
        assert exc.value.code == "contract_violation"

    assert clay_plan.parse_mode(None) == "clay"
    assert clay_plan.parse_mode("clay") == "clay"
    assert clay_plan.parse_mode("source") == "source"
    with pytest.raises(PermanentError):
        clay_plan.parse_mode("other")

    assert clay_plan.parse_clean(None) is True
    assert clay_plan.parse_clean(False) is False
    with pytest.raises(PermanentError):
        clay_plan.parse_clean(1)

    assert clay_plan.parse_face_gate(None) is False
    assert clay_plan.parse_face_gate(True) is True
    with pytest.raises(PermanentError):
        clay_plan.parse_face_gate("true")

    assert clay_plan.parse_keep_extras(None) is False
    assert clay_plan.parse_keep_extras(True) is True
    with pytest.raises(PermanentError):
        clay_plan.parse_keep_extras(0)


def test_parse_waivers_valid_and_rejections() -> None:
    assert clay_plan.parse_waivers(None) == ()
    waivers = clay_plan.parse_waivers(
        [
            {"fromFrame": 0, "toFrame": 0, "box": [0, 0, 1, 1]},
            {"fromFrame": 5, "toFrame": 20, "box": [0.1, 0.2, 0.6, 0.9]},
        ]
    )
    assert waivers == (
        clay_plan.FaceWaiver(0, 0, (0.0, 0.0, 1.0, 1.0)),
        clay_plan.FaceWaiver(5, 20, (0.1, 0.2, 0.6, 0.9)),
    )

    too_many = [
        {"fromFrame": i, "toFrame": i, "box": [0.0, 0.0, 0.5, 0.5]}
        for i in range(clay_plan.MAX_WAIVERS + 1)
    ]
    invalid_cases: list[Any] = [
        "not-a-list",
        too_many,
        ["not-a-dict"],
        [{"fromFrame": 10, "toFrame": 5, "box": [0.0, 0.0, 0.5, 0.5]}],
        [{"fromFrame": -1, "toFrame": 5, "box": [0.0, 0.0, 0.5, 0.5]}],
        [{"fromFrame": False, "toFrame": 5, "box": [0.0, 0.0, 0.5, 0.5]}],
        [{"fromFrame": 0, "toFrame": 5, "box": [0.5, 0.0, 0.5, 0.5]}],
        [{"fromFrame": 0, "toFrame": 5, "box": [0.0, 0.6, 0.5, 0.5]}],
        [{"fromFrame": 0, "toFrame": 5, "box": [-0.1, 0.0, 0.5, 0.5]}],
        [{"fromFrame": 0, "toFrame": 5, "box": [0.0, 0.0, 1.1, 0.5]}],
        [{"fromFrame": 0, "toFrame": 5, "box": [0.0, 0.0, True, 0.5]}],
        [{"fromFrame": 0, "toFrame": 5, "box": [0.0, 0.0, math.nan, 0.5]}],
        [{"fromFrame": 0, "toFrame": 5, "box": [0.0, 0.0, 0.5]}],
    ]
    for raw in invalid_cases:
        with pytest.raises(PermanentError) as exc:
            clay_plan.parse_waivers(raw)
        assert exc.value.code == "contract_violation"


def test_parse_extras_valid_overlap_and_limit() -> None:
    assert clay_plan.parse_extras(None, ["host"]) == ()
    assert clay_plan.parse_extras([{"key": "e1"}, {"key": "e2"}], ["host"]) == ("e1", "e2")

    role_keys = [f"r{i}" for i in range(29)]
    assert clay_plan.parse_extras([{"key": "e0"}], role_keys) == ("e0",)

    invalid_cases: list[tuple[Any, list[str]]] = [
        ("not-a-list", ["host"]),
        (["not-a-dict"], ["host"]),
        ([{"key": ""}], ["host"]),
        ([{"key": "host"}], ["host"]),
        ([{"key": "e1"}, {"key": "e1"}], ["host"]),
        ([{"key": "e0"}, {"key": "e1"}], role_keys),
    ]
    for raw, keys in invalid_cases:
        with pytest.raises(PermanentError) as exc:
            clay_plan.parse_extras(raw, keys)
        assert exc.value.code == "contract_violation"


def test_plan_passes_defaults_multipass_and_rejections() -> None:
    default_padded = clay_plan.plan_passes(None, 50)
    assert default_padded == (clay_plan.PassSpec(0, 71, 22, 50),)
    assert clay_plan.plan_passes([], 48) == (clay_plan.PassSpec(0, 47, 0, 48),)
    assert clay_plan.plan_passes(None, clay_plan.MAX_PASS_FRAMES) == (
        clay_plan.PassSpec(0, clay_plan.MAX_PASS_FRAMES - 1, 0, clay_plan.MAX_PASS_FRAMES),
    )

    with pytest.raises(PermanentError) as exc:
        clay_plan.plan_passes(None, clay_plan.MAX_PASS_FRAMES + 1)
    assert exc.value.code == "contract_violation"

    multi = clay_plan.plan_passes(
        [
            {"startFrame": 0, "endFrame": 479, "padFrames": 0},
            {"startFrame": 480, "endFrame": 1007, "padFrames": 8},
        ],
        total_frames=1000,
    )
    assert multi == (
        clay_plan.PassSpec(0, 479, 0, 480),
        clay_plan.PassSpec(480, 1007, 8, 1000),
    )

    bad_cases: list[tuple[Any, int]] = [
        (None, 0),
        (None, True),
        ("bad", 48),
        (["not-a-dict"], 48),
        ([{"startFrame": 0, "endFrame": 47, "padFrames": False}], 48),
        # Gap between passes.
        (
            [
                {"startFrame": 0, "endFrame": 23, "padFrames": 0},
                {"startFrame": 25, "endFrame": 48, "padFrames": 1},
            ],
            48,
        ),
        # Non-whole number of seconds.
        ([{"startFrame": 0, "endFrame": 25, "padFrames": 0}], 26),
        # Pass longer than 30 s.
        (
            [{"startFrame": 0, "endFrame": clay_plan.MAX_PASS_FRAMES + FPS - 1, "padFrames": 0}],
            900,
        ),
        # Pad >= FPS.
        ([{"startFrame": 0, "endFrame": 47, "padFrames": FPS}], 48),
        # Ends past clip length.
        ([{"startFrame": 0, "endFrame": 47, "padFrames": 0}], 40),
        # Does not cover the whole clip (leaves >= FPS frames uncovered).
        ([{"startFrame": 0, "endFrame": 47, "padFrames": 0}], 72),
    ]
    for raw, total in bad_cases:
        with pytest.raises(PermanentError) as err:
            clay_plan.plan_passes(raw, total)
        assert err.value.code == "contract_violation"


def test_pass_of_and_check_source_work() -> None:
    passes = (
        clay_plan.PassSpec(0, 23, 0, 24),
        clay_plan.PassSpec(24, 47, 4, 44),
    )
    assert clay_plan.pass_of(-1, passes) is None
    assert clay_plan.pass_of(0, passes) == 0
    assert clay_plan.pass_of(23, passes) == 0
    assert clay_plan.pass_of(24, passes) == 1
    assert clay_plan.pass_of(43, passes) == 1
    assert clay_plan.pass_of(44, passes) is None

    # 2500 frames: clean=False -> 3000 s (ok), clean=True -> 4500 s (> 3600 s).
    big_pass = (clay_plan.PassSpec(0, 2499, 0, 2500),)
    clay_plan.check_source_work(big_pass, clean=False)
    with pytest.raises(PermanentError) as exc:
        clay_plan.check_source_work(big_pass, clean=True)
    assert exc.value.code == "duration_exceeded"


def test_clay_plan_json_round_trip_and_rejections() -> None:
    plan = _sample_plan(pass_count=2)
    encoded = plan.to_json()
    assert clay_plan.ClayPlan.from_json(encoded) == plan

    base: dict[str, Any] = json.loads(encoded)

    with pytest.raises(ValueError):
        clay_plan.ClayPlan.from_json("{not json")

    with pytest.raises(ValueError):
        clay_plan.ClayPlan.from_json(encoded.replace("0.1", "NaN", 1))

    with pytest.raises(ValueError):
        clay_plan.ClayPlan.from_json(json.dumps({**base, "unexpected": 1}))

    missing_key = dict(base)
    del missing_key["videoFile"]
    with pytest.raises(ValueError):
        clay_plan.ClayPlan.from_json(json.dumps(missing_key))

    for bad_name in ("../clip.mp4", "dir/clip.mp4", "dir\\clip.mp4", ".", "", "a\x00b.mp4"):
        with pytest.raises(ValueError):
            clay_plan.ClayPlan.from_json(json.dumps({**base, "videoFile": bad_name}))

    with pytest.raises(ValueError):
        clay_plan.ClayPlan.from_json(json.dumps({**base, "version": 2}))

    with pytest.raises(ValueError):
        clay_plan.ClayPlan.from_json(json.dumps({**base, "cuts": [24, 12]}))


def test_clay_report_json_round_trip_and_rejections() -> None:
    plan = _sample_plan(pass_count=2)

    ok_report = clay_plan.ClayReport(status="ok", passes=("clay_00.mp4", "clay_01.mp4"))
    assert clay_plan.parse_report(ok_report.to_json(), plan) == ok_report

    body_report = clay_plan.ClayReport(
        status="body_leak",
        passes=(),
        person_leak_frames=4,
        message="A real person's body is visible.",
        first_frame=12,
    )
    assert clay_plan.parse_report(body_report.to_json(), plan) == body_report

    face_report = clay_plan.ClayReport(
        status="face_leak",
        passes=(),
        message="A real person's face is visible.",
        first_frame=24,
        face_leak_frames=3,
        face_tracks=1,
        waived_face_frames=2,
        kept_role_name="Bottle",
        face_files=("face_report.json", "face_01.jpg"),
    )
    assert clay_plan.parse_report(face_report.to_json(), plan) == face_report

    ok_data: dict[str, Any] = json.loads(ok_report.to_json())
    with pytest.raises(ValueError):
        clay_plan.parse_report(json.dumps({**ok_data, "extra": True}), plan)
    with pytest.raises(ValueError):
        clay_plan.parse_report(json.dumps({**ok_data, "passes": ["clay_00.mp4"]}), plan)
    with pytest.raises(ValueError):
        clay_plan.parse_report(
            json.dumps({**ok_data, "passes": ["../clay_00.mp4", "clay_01.mp4"]}), plan
        )

    body_data: dict[str, Any] = json.loads(body_report.to_json())
    with pytest.raises(ValueError):
        clay_plan.parse_report(json.dumps({**body_data, "message": "   "}), plan)

    face_data: dict[str, Any] = json.loads(face_report.to_json())
    with pytest.raises(ValueError):
        clay_plan.parse_report(json.dumps({**face_data, "faceFiles": ["face_01.jpg"]}), plan)
    with pytest.raises(ValueError):
        clay_plan.parse_report(
            json.dumps({**face_data, "faceFiles": ["face_report.json", "../face_01.jpg"]}), plan
        )

    nan_payload = face_report.to_json().replace('"firstFrame": 24', '"firstFrame": NaN')
    with pytest.raises(ValueError):
        clay_plan.parse_report(nan_payload, plan)


def test_read_npz_size_int32_and_int64(tmp_path: Path) -> None:
    p32 = tmp_path / "masks32.npz"
    _write_npz(p32, [48, 480, 854], role_names=["role_0", "role_1"], dtype="int32")
    assert clay_plan.read_npz_size(p32, expected_roles=2) == (48, 480, 854)

    p64 = tmp_path / "masks64.npz"
    _write_npz(p64, [120, 720, 1280], role_names=["role_0"], dtype="int64")
    assert clay_plan.read_npz_size(p64, expected_roles=1) == (120, 720, 1280)


def test_read_npz_size_rejects_role_mismatch_bad_dims_and_corrupt_zip(tmp_path: Path) -> None:
    mismatch = tmp_path / "mismatch.npz"
    _write_npz(mismatch, [24, 64, 64], role_names=["role_0"], dtype="int32")
    with pytest.raises(PermanentError) as exc:
        clay_plan.read_npz_size(mismatch, expected_roles=2)
    assert exc.value.code == "contract_violation"

    zero_dim = tmp_path / "zero.npz"
    _write_npz(zero_dim, [0, 64, 64], role_names=["role_0"], dtype="int32")
    with pytest.raises(PermanentError) as exc:
        clay_plan.read_npz_size(zero_dim, expected_roles=1)
    assert exc.value.code == "contract_violation"

    neg_dim = tmp_path / "neg.npz"
    _write_npz(neg_dim, [24, -1, 64], role_names=["role_0"], dtype="int32")
    with pytest.raises(PermanentError) as exc:
        clay_plan.read_npz_size(neg_dim, expected_roles=1)
    assert exc.value.code == "contract_violation"

    bad_dtype = tmp_path / "float.npz"
    _write_npz(bad_dtype, [24.0, 64.0, 64.0], role_names=["role_0"], dtype="float32")
    with pytest.raises(PermanentError) as exc:
        clay_plan.read_npz_size(bad_dtype, expected_roles=1)
    assert exc.value.code == "input_rejected"

    bad_shape = tmp_path / "shape.npz"
    _write_npz(bad_shape, [24, 64], role_names=["role_0"], dtype="int32")
    with pytest.raises(PermanentError) as exc:
        clay_plan.read_npz_size(bad_shape, expected_roles=1)
    assert exc.value.code == "input_rejected"

    corrupt = tmp_path / "corrupt.npz"
    corrupt.write_bytes(b"not a zip archive")
    with pytest.raises(PermanentError) as exc:
        clay_plan.read_npz_size(corrupt, expected_roles=1)
    assert exc.value.code == "input_rejected"

    missing_size = tmp_path / "no_size.npz"
    with zipfile.ZipFile(missing_size, "w") as archive:
        archive.writestr("role_0.npy", b"ignored")
    with pytest.raises(PermanentError) as exc:
        clay_plan.read_npz_size(missing_size, expected_roles=1)
    assert exc.value.code == "input_rejected"


def test_core_modules_import_without_numpy_cv2_or_torch() -> None:
    script = (
        "import sys\n"
        "sys.modules['numpy'] = None\n"
        "sys.modules['cv2'] = None\n"
        "sys.modules['torch'] = None\n"
        "from flowcortex_worker.trend_studio import clay_plan, overlay_track, palette\n"
        "assert palette.MAX_ROLES == 30\n"
        "assert overlay_track.STEP == 3\n"
        "assert clay_plan.PLAN_VERSION == 1\n"
    )
    completed = subprocess.run(
        [sys.executable, "-c", script],
        check=False,
        capture_output=True,
        text=True,
    )
    assert completed.returncode == 0, completed.stderr
