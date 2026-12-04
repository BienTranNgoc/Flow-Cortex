"""Pure rules of role tracking: roles, marks, windows, work ceiling, gaps, plan and report."""

from __future__ import annotations

import json
from typing import Any

import pytest

from flowcortex_worker.errors import PermanentError
from flowcortex_worker.trend_studio.marks import (
    Mark,
    Role,
    mark_frames,
    object_count,
    to_pixels,
    validate_marks,
    validate_roles,
)
from flowcortex_worker.trend_studio.scenes import Scene
from flowcortex_worker.trend_studio.tracking import (
    MAX_PASS_FRAMES,
    PlanMark,
    PlanObject,
    TrackPlan,
    Window,
    check_work,
    find_gaps,
    parse_report,
    pass_frames,
    plan_windows,
)

SCENES = [Scene(0, 0, 24), Scene(1, 24, 72), Scene(2, 72, 96)]
ROLES = [Role("a", False), Role("p", True)]


def refusal(call: Any, *args: Any) -> PermanentError:
    with pytest.raises(PermanentError) as caught:
        call(*args)
    assert caught.value.code == "contract_violation"
    return caught.value


def point_mark(role: str, scene: int, frame: int | None = None, **extra: Any) -> dict[str, Any]:
    mark: dict[str, Any] = {"roleKey": role, "scene": scene, "points": [[0.5, 0.5]], **extra}
    if frame is not None:
        mark["frame"] = frame
    return mark


def marked(*extra: dict[str, Any]) -> list[dict[str, Any]]:
    """Marks that satisfy `ROLES` (every role marked) plus the given ones."""
    return [point_mark("a", 0, 3), point_mark("p", 1, 30), *extra]


# --- roles -------------------------------------------------------------------------------------


def test_roles_are_accepted_and_extra_keys_ignored() -> None:
    raw = [{"key": "a"}, {"key": "b", "kind": "product", "label": "x", "instances": 2}]

    assert validate_roles(raw) == [Role("a", False), Role("b", True)]


def test_a_subject_kind_and_a_null_kind_are_not_products() -> None:
    raw = [{"key": "a", "kind": "subject"}, {"key": "b", "kind": None}]

    assert validate_roles(raw) == [Role("a", False), Role("b", False)]


@pytest.mark.parametrize(
    ("raw", "position"),
    [
        ([], None),
        (None, None),
        ("a", None),
        ([{"key": "a"}, {"key": "a"}], 1),
        ([{"key": "a", "kind": "prop"}], 0),
        ([{"key": "a"}, {"key": "b", "kind": "Product"}], 1),
        ([{"key": "a", "kind": 1}], 0),
        ([{"key": "a"}, {"key": 7}], 1),
        ([{"key": ""}], 0),
        ([{"key": "k" * 65}], 0),
        (["a"], 0),
        ([{}], 0),
    ],
)
def test_malformed_roles_are_refused_naming_the_position(raw: Any, position: int | None) -> None:
    error = refusal(validate_roles, raw)

    if position is not None:
        assert f"role {position}" in error.message


def test_thirty_one_roles_are_refused_naming_thirty() -> None:
    error = refusal(validate_roles, [{"key": f"r{i}"} for i in range(31)])

    assert "30" in error.message


def test_thirty_roles_of_sixty_four_characters_are_accepted() -> None:
    raw = [{"key": f"{i:02d}".ljust(64, "k")} for i in range(30)]

    assert len(validate_roles(raw)) == 30


def test_a_long_kind_is_not_echoed_whole() -> None:
    error = refusal(validate_roles, [{"key": "a"}, {"key": "b", "kind": "z" * 500}])

    assert len(error.message) < 200


# --- marks -------------------------------------------------------------------------------------


def test_marks_of_one_role_and_scene_are_ordered_by_frame() -> None:
    raw = marked(point_mark("a", 0, 20), point_mark("a", 0, 10))

    result = validate_marks(ROLES, raw, SCENES)

    assert [mark.frame for mark in result[("a", 0, 0)]] == [3, 10, 20]
    assert result[("a", 0, 0)][1] == Mark(10, points=((0.5, 0.5),))


def test_a_mark_without_a_frame_sits_on_the_middle_of_its_scene() -> None:
    result = validate_marks(ROLES, [point_mark("a", 0), point_mark("p", 1)], SCENES)

    assert result[("p", 1, 0)][0].frame == 48


def test_a_box_and_negative_points_are_kept_and_an_empty_negative_is_dropped() -> None:
    raw = [
        {"roleKey": "a", "scene": 0, "frame": 3, "box": [0.1, 0.2, 0.3, 0.4], "negative": []},
        {"roleKey": "a", "scene": 0, "frame": 5, "points": [[0, 1]], "negative": [[0.9, 0.9]]},
        point_mark("p", 1),
    ]

    result = validate_marks(ROLES, raw, SCENES)

    assert result[("a", 0, 0)] == [
        Mark(3, box=(0.1, 0.2, 0.3, 0.4)),
        Mark(5, points=((0.0, 1.0),), negative=((0.9, 0.9),)),
    ]


def test_two_objects_of_a_product_on_one_frame_are_two_entries() -> None:
    raw = [
        point_mark("a", 0),
        {"roleKey": "p", "scene": 0, "frame": 12, "box": [0.1, 0.1, 0.4, 0.4], "instance": 0},
        {"roleKey": "p", "scene": 0, "frame": 12, "box": [0.5, 0.5, 0.9, 0.9], "instance": 1},
    ]

    result = validate_marks(ROLES, raw, SCENES)

    assert sorted(result) == [("a", 0, 0), ("p", 0, 0), ("p", 0, 1)]


@pytest.mark.parametrize(
    ("bad", "reason"),
    [
        ({"roleKey": "zz", "scene": 0}, "roleKey"),
        ({"roleKey": ["a"], "scene": 0}, "roleKey"),
        ({"roleKey": "a", "scene": 3}, "scene"),
        ({"roleKey": "a", "scene": True}, "scene"),
        ({"roleKey": "a", "scene": "0"}, "scene"),
        ({"roleKey": "a", "scene": 0, "frame": 24}, "frame"),
        ({"roleKey": "a", "scene": 0, "frame": 12.0}, "frame"),
        ({"roleKey": "a", "scene": 0, "frame": True}, "frame"),
        ({"roleKey": "p", "scene": 0, "frame": 1, "instance": 8}, "instance"),
        ({"roleKey": "p", "scene": 0, "frame": 1, "instance": -1}, "instance"),
        ({"roleKey": "p", "scene": 0, "frame": 1, "instance": True}, "instance"),
        ({"roleKey": "a", "scene": 0, "frame": 1, "instance": 1}, "only a product"),
        (
            {"roleKey": "a", "scene": 0, "box": [0.1, 0.1, 0.2, 0.2], "points": [[0.5, 0.5]]},
            "not both or neither",
        ),
        ({"roleKey": "a", "scene": 0}, "not both or neither"),
        ({"roleKey": "a", "scene": 0, "negative": [[0.5, 0.5]]}, "negative points need"),
        ({"roleKey": "a", "scene": 0, "points": []}, "must not be empty"),
        ({"roleKey": "a", "scene": 0, "points": [[1.2, 0.5]]}, "coordinates"),
        ({"roleKey": "a", "scene": 0, "points": [["0.5", 0.5]]}, "coordinates"),
        ({"roleKey": "a", "scene": 0, "points": [[0.5]]}, "[x, y]"),
        ({"roleKey": "a", "scene": 0, "points": [[float("nan"), 0.5]]}, "coordinates"),
        ({"roleKey": "a", "scene": 0, "points": [[True, 0.5]]}, "coordinates"),
        ({"roleKey": "a", "scene": 0, "box": [0.5, 0.1, 0.5, 0.2]}, "x0 < x1"),
        ({"roleKey": "a", "scene": 0, "box": [0.1, 0.5, 0.2, 0.4]}, "y0 < y1"),
        ({"roleKey": "a", "scene": 0, "box": [0.1, 0.1, 0.2]}, "box must be"),
        ({"roleKey": "a", "scene": 0, "points": [[0.5, 0.5]], "negative": 3}, "must be a list"),
        (
            {"roleKey": "a", "scene": 0, "points": [[0.5, 0.5]], "negative": [[0.5, 2]]},
            "coordinates",
        ),
        ("not an object", "must be an object"),
    ],
)
def test_a_bad_mark_is_refused(bad: Any, reason: str) -> None:
    error = refusal(validate_marks, ROLES, marked(bad), SCENES)

    assert error.message.startswith("mark 2")
    assert reason in error.message


def test_a_bad_mark_names_its_position_and_role() -> None:
    error = refusal(validate_marks, ROLES, marked({"roleKey": "p", "scene": 9}), SCENES)

    assert "mark 2" in error.message
    assert "'p'" in error.message


def test_two_marks_on_the_same_frame_name_the_role() -> None:
    error = refusal(
        validate_marks, ROLES, [point_mark("a", 0, 12), point_mark("a", 0, 12)], SCENES
    )

    assert "'a'" in error.message
    assert "frame 12" in error.message


def test_a_role_that_is_never_marked_is_named() -> None:
    error = refusal(validate_marks, ROLES, [point_mark("a", 0)], SCENES)

    assert "'p'" in error.message
    assert "position 1" in error.message


def test_no_marks_at_all_leaves_the_first_role_unmarked() -> None:
    assert "'a'" in refusal(validate_marks, ROLES, [], SCENES).message
    assert "marks must be a list" in refusal(validate_marks, ROLES, None, SCENES).message


def test_a_role_key_in_a_message_is_bounded() -> None:
    error = refusal(validate_marks, ROLES, [{"roleKey": "x" * 5000, "scene": 0}], SCENES)

    assert len(error.message) < 200


# --- pixels, frames and counts -----------------------------------------------------------------


def test_marks_are_scaled_to_pixels_with_scene_local_frames() -> None:
    marks = [
        Mark(30, points=((0.5, 0.25),), negative=((1.0, 0.0),)),
        Mark(40, box=(0.25, 0.5, 0.75, 1.0)),
    ]

    assert to_pixels(marks, 854, 480, 24) == [
        Mark(6, points=((427.0, 120.0),), negative=((854.0, 0.0),)),
        Mark(16, box=(213.5, 240.0, 640.5, 480.0)),
    ]


def test_mark_frames_are_sorted_and_distinct_over_scenes_and_instances() -> None:
    marks = {
        ("a", 0, 0): [Mark(20, points=((0.5, 0.5),)), Mark(5, points=((0.5, 0.5),))],
        ("a", 2, 0): [Mark(80, points=((0.5, 0.5),))],
        ("a", 2, 1): [Mark(80, points=((0.5, 0.5),)), Mark(75, points=((0.5, 0.5),))],
        ("b", 0, 0): [Mark(1, points=((0.5, 0.5),))],
    }

    assert mark_frames(marks, "a") == [5, 20, 75, 80]
    assert mark_frames(marks, "c") == []


def test_object_count_is_the_highest_marked_instance_plus_one() -> None:
    point = Mark(1, points=((0.5, 0.5),))
    marks = {("p", 0, 2): [point], ("a", 0, 0): [point], ("q", 0, 0): [point], ("q", 1, 1): [point]}

    assert object_count(marks) == {"p": 3, "a": 1, "q": 2}


def test_a_product_marked_only_as_its_third_object_is_accepted() -> None:
    raw = [point_mark("a", 0), {**point_mark("p", 1), "instance": 2}]

    assert object_count(validate_marks(ROLES, raw, SCENES)) == {"a": 1, "p": 3}


# --- windows -----------------------------------------------------------------------------------


def test_a_long_scene_splits_into_overlapping_windows() -> None:
    assert plan_windows(255, [20, 110, 200]) == [
        Window(0, 145, "key", (20, 110)),
        Window(144, 255, "key", (200,)),
    ]


def test_unmarked_windows_follow_the_nearest_marked_one() -> None:
    windows = plan_windows(500, [300])

    assert windows == [
        Window(288, 433, "key", (300,)),
        Window(432, 500, "fwd", ()),
        Window(144, 289, "back", ()),
        Window(0, 145, "back", ()),
    ]
    assert all(w.end - w.start <= 145 for w in windows)
    covered = {frame for w in windows for frame in range(w.start, w.end)}
    assert covered == set(range(500))


def test_an_unmarked_window_between_two_marked_ones_follows_the_earlier() -> None:
    windows = plan_windows(432, [0, 431])

    assert [(w.start, w.end, w.kind) for w in windows] == [
        (0, 145, "key"),
        (288, 432, "key"),
        (144, 289, "fwd"),
    ]


def test_a_one_second_scene_is_one_key_window() -> None:
    assert plan_windows(24, [12]) == [Window(0, 24, "key", (12,))]


@pytest.mark.parametrize(
    ("frame_count", "seeds"), [(0, [0]), (24, []), (24, [24]), (24, [-1]), (-5, [0])]
)
def test_window_planning_refuses_seeds_outside_the_scene(
    frame_count: int, seeds: list[int]
) -> None:
    with pytest.raises(ValueError, match=r"positive|seeds"):
        plan_windows(frame_count, seeds)


# --- work ceiling ------------------------------------------------------------------------------


def one_mark(frame: int) -> Mark:
    return Mark(frame, points=((0.5, 0.5),))


def test_two_marks_in_a_one_second_scene_count_two_passes() -> None:
    marks = {("a", 0, 0): [one_mark(2), one_mark(9)]}

    assert pass_frames([Scene(0, 0, 24)], marks) == 48


def test_a_product_with_two_objects_and_another_role_count_per_object() -> None:
    marks = {
        ("a", 0, 0): [one_mark(2)],
        ("p", 0, 0): [one_mark(3)],
        ("p", 0, 1): [one_mark(4)],
    }

    assert pass_frames([Scene(0, 0, 24)], marks) == 72


@pytest.mark.parametrize(("roles", "expected"), [(3, 4347), (4, 5796)])
def test_a_sixty_second_scene_costs_per_role(roles: int, expected: int) -> None:
    marks = {(f"r{i}", 0, 0): [one_mark(0)] for i in range(roles)}

    assert pass_frames([Scene(0, 0, 1440)], marks) == expected


@pytest.mark.parametrize(("count", "expected"), [(30, 4446), (40, 5896)])
def test_many_marks_in_a_ten_second_scene_cost_per_mark(count: int, expected: int) -> None:
    marks = {("a", 0, 0): [one_mark(3 * i) for i in range(count)]}

    assert pass_frames([Scene(0, 0, 240)], marks) == expected


def test_a_later_scene_counts_from_its_own_start() -> None:
    marks = {("a", 1, 0): [one_mark(30)]}

    assert pass_frames([Scene(0, 0, 24), Scene(1, 24, 72)], marks) == 48


def test_the_ceiling_is_5082_frame_passes() -> None:
    assert MAX_PASS_FRAMES == 5082

    check_work(5082)
    with pytest.raises(PermanentError) as caught:
        check_work(5083)
    assert caught.value.code == "duration_exceeded"
    assert "5083" in caught.value.message
    assert "5082" in caught.value.message


# --- gaps --------------------------------------------------------------------------------------


def test_a_run_of_seven_absent_frames_is_a_gap_and_six_is_not() -> None:
    seven = [True] * 6 + [False] * 7 + [True] * 5
    six = [True] * 6 + [False] * 6 + [True] * 5

    assert find_gaps(seven, 24) == [(30, 36)]
    assert find_gaps(six, 24) == []


def test_a_run_at_the_end_of_the_scene_is_reported_to_its_last_frame() -> None:
    assert find_gaps([True] * 3 + [False] * 8, 10) == [(13, 20)]


def test_a_scene_lost_from_its_first_frame_is_one_gap() -> None:
    assert find_gaps([False] * 7, 0) == [(0, 6)]
    assert find_gaps([], 0) == []


def test_two_long_runs_are_two_gaps() -> None:
    flags = [False] * 7 + [True] + [False] * 8

    assert find_gaps(flags, 100) == [(100, 106), (108, 115)]


# --- plan and report ---------------------------------------------------------------------------


def plan() -> TrackPlan:
    return TrackPlan(
        width=854,
        height=480,
        frame_count=96,
        decoded_frames=96,
        roles=("a", "p"),
        seeds=((12, 80), (30, 40)),
        objects=(
            PlanObject("a", 0, 0, 0, 24, (PlanMark(12, ((427.0, 240.0),), None, ((1.5, 2.5),)),)),
            PlanObject(
                "p", 1, 0, 24, 72, (PlanMark(6, None, (10.0, 20.0, 300.0, 400.0), ()),)
            ),
            PlanObject("p", 1, 1, 24, 72, (PlanMark(16, ((5.0, 6.0), (7.0, 8.0)), None, ()),)),
            PlanObject("a", 2, 0, 72, 96, (PlanMark(8, ((1.0, 1.0),), None, ()),)),
        ),
    )


def plan_data() -> dict[str, Any]:
    data: dict[str, Any] = json.loads(plan().to_json())
    return data


def test_a_plan_survives_json_unchanged() -> None:
    assert TrackPlan.from_json(plan().to_json()) == plan()


def test_the_plan_format_is_the_pinned_one() -> None:
    data = plan_data()

    assert data["version"] == 1
    assert data["framePattern"] == "track_frame_%05d.jpg"
    assert data["roles"] == ["a", "p"]
    assert data["objects"][1]["marks"] == [
        {"frame": 6, "points": None, "box": [10.0, 20.0, 300.0, 400.0], "negative": []}
    ]


def broken(change: Any) -> str:
    data = plan_data()
    change(data)
    return json.dumps(data)


@pytest.mark.parametrize(
    "change",
    [
        lambda d: d.pop("width"),
        lambda d: d.__setitem__("extra", 1),
        lambda d: d["objects"][0].pop("start"),
        lambda d: d["objects"][0].__setitem__("extra", 1),
        lambda d: d["objects"][0]["marks"][0].pop("negative"),
        lambda d: d.__setitem__("version", 2),
        lambda d: d.__setitem__("version", True),
        lambda d: d.__setitem__("width", True),
        lambda d: d.__setitem__("height", 480.0),
        lambda d: d.__setitem__("framePattern", "frame_%d.jpg"),
        lambda d: d.__setitem__("decodedFrames", 97),
        lambda d: d.__setitem__("decodedFrames", 0),
        lambda d: d.__setitem__("decodedFrames", 80),
        lambda d: d["objects"][0]["marks"][0].__setitem__("frame", 24),
        lambda d: d["objects"][3]["marks"][0].__setitem__("frame", 24),
        lambda d: d["objects"][0]["marks"][0].__setitem__("frame", True),
        lambda d: d["objects"][0]["marks"][0].__setitem__("frame", -1),
        lambda d: d["objects"][0]["marks"][0].__setitem__("box", [1.0, 1.0, 2.0, 2.0]),
        lambda d: d["objects"][1]["marks"][0].__setitem__("points", [[1.0, 1.0]]),
        lambda d: d["objects"][1]["marks"][0].__setitem__("box", None),
        lambda d: d["objects"][0]["marks"][0].__setitem__("points", None),
        lambda d: d["objects"][1]["marks"][0].__setitem__("box", [10.0, 20.0, 10.0, 400.0]),
        lambda d: d["objects"][0]["marks"][0].__setitem__("points", [[900.0, 1.0]]),
        lambda d: d["objects"][0]["marks"][0].__setitem__("points", [["1", 1.0]]),
        lambda d: d["objects"][0]["marks"][0].__setitem__("points", []),
        lambda d: d["objects"][0].__setitem__("role", "zz"),
        lambda d: d["objects"][0].__setitem__("instance", 8),
        lambda d: d["objects"][0].__setitem__("end", 97),
        lambda d: d["objects"][0].__setitem__("marks", []),
        lambda d: d.__setitem__("objects", []),
        lambda d: d["seeds"].pop(),
        lambda d: d["seeds"].__setitem__(0, [80, 12]),
        lambda d: d["seeds"].__setitem__(0, [96]),
        lambda d: d.__setitem__("roles", ["a", "a"]),
        lambda d: d.__setitem__("roles", ["a", ""]),
    ],
)
def test_a_malformed_plan_is_a_value_error(change: Any) -> None:
    with pytest.raises(ValueError):
        TrackPlan.from_json(broken(change))


@pytest.mark.parametrize("text", ["", "[]", "{", "NaN", '{"version": NaN}', "[" * 100000])
def test_a_plan_that_is_not_an_object_is_a_value_error(text: str) -> None:
    with pytest.raises(ValueError):
        TrackPlan.from_json(text)


def test_a_non_finite_pixel_is_refused() -> None:
    text = plan().to_json().replace("427.0", "Infinity")

    with pytest.raises(ValueError):
        TrackPlan.from_json(text)


def report(**change: Any) -> dict[str, Any]:
    objects = [
        {
            "role": obj.role,
            "scene": obj.scene,
            "instance": obj.instance,
            "present": [1] * (obj.end - obj.start),
        }
        for obj in plan().objects
    ]
    data: dict[str, Any] = {"objects": objects}
    data.update(change)
    return data


def test_a_report_of_the_right_shape_is_one_flag_list_per_object() -> None:
    data = report()
    data["objects"][0]["present"][3] = 0

    flags = parse_report(json.dumps(data), plan())

    assert [len(f) for f in flags] == [24, 48, 48, 24]
    assert flags[0][3] is False
    assert flags[0][4] is True
    assert all(flags[1])


@pytest.mark.parametrize(
    "change",
    [
        lambda d: d["objects"].pop(),
        lambda d: d["objects"].append(d["objects"][0]),
        lambda d: d["objects"].reverse(),
        lambda d: d["objects"][0]["present"].pop(),
        lambda d: d["objects"][0]["present"].append(1),
        lambda d: d["objects"][0]["present"].__setitem__(0, 2),
        lambda d: d["objects"][0]["present"].__setitem__(0, True),
        lambda d: d["objects"][0]["present"].__setitem__(0, 0.0),
        lambda d: d["objects"][0]["present"].__setitem__(0, None),
        lambda d: d["objects"][0].__setitem__("instance", True),
        lambda d: d["objects"][0].__setitem__("scene", 1),
        lambda d: d["objects"][0].pop("present"),
        lambda d: d["objects"][0].__setitem__("extra", 1),
        lambda d: d.__setitem__("extra", 1),
    ],
)
def test_a_malformed_report_is_a_value_error(change: Any) -> None:
    data = report()
    change(data)

    with pytest.raises(ValueError):
        parse_report(json.dumps(data), plan())


@pytest.mark.parametrize("text", ["", "not json", "[]", "null", '{"objects": "x"}'])
def test_a_report_that_is_not_json_of_the_shape_is_a_value_error(text: str) -> None:
    with pytest.raises(ValueError):
        parse_report(text, plan())


def test_a_report_holds_zero_on_frames_the_decode_did_not_write() -> None:
    short = TrackPlan(**{**plan().__dict__, "decoded_frames": 90})
    data = report()
    data["objects"][3]["present"][18:] = [0] * 6

    flags = parse_report(json.dumps(data), short)
    assert flags[3][17] is True
    assert flags[3][18:] == [False] * 6

    data = report()
    with pytest.raises(ValueError, match="past the decoded frames"):
        parse_report(json.dumps(data), short)
