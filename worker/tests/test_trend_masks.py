"""Bit-packed mask stacks and the short-gap fill of the role tracker."""

from __future__ import annotations

import numpy as np

from flowcortex_worker.trend_studio import masks


def stack_with_counts(counts: list[int], height: int = 20, width: int = 20) -> masks.Packed:
    """A packed stack whose frame `i` has exactly `counts[i]` pixels set."""
    frames = np.zeros((len(counts), height, width), bool)
    for i, count in enumerate(counts):
        frames[i].reshape(-1)[:count] = True
    return masks.pack(frames)


def marked_frames(count: int, height: int = 4, width: int = 8) -> masks.Packed:
    """A packed stack where frame `i` has only row `i % height` set, so every frame differs."""
    frames = np.zeros((count, height, width), bool)
    for i in range(count):
        frames[i, i % height, :] = True
    return masks.pack(frames)


def test_pack_and_unpack_round_trip_a_width_that_is_not_a_multiple_of_8() -> None:
    rng = np.random.default_rng(7)
    frames = rng.random((5, 9, 13)) > 0.5

    packed = masks.pack(frames)

    assert packed.shape == (5, 9, 2)
    assert packed.dtype == np.uint8
    for i in range(5):
        assert np.array_equal(masks.unpack_frame(packed[i], 13), frames[i])


def test_packed_width_rounds_up_to_whole_bytes() -> None:
    assert masks.packed_width(13) == 2
    assert masks.packed_width(854) == 107
    assert masks.packed_width(8) == 1


def test_a_frame_needs_16_set_pixels_to_count_as_masked() -> None:
    packed = stack_with_counts([0, 15, 16, 200])

    assert masks.present_flags(packed).tolist() == [False, False, True, True]


def test_an_empty_stack_has_no_flags() -> None:
    packed = masks.pack(np.zeros((0, 4, 8), bool))

    flags = masks.present_flags(packed)

    assert flags.shape == (0,)
    assert flags.tolist() == []


def test_six_missing_frames_take_the_previous_frames_mask() -> None:
    packed = marked_frames(20)
    flags = np.ones(20, bool)
    flags[5:11] = False
    packed[5:11] = 0

    masks.fill_short_gaps(packed, flags)

    for i in range(5, 11):
        assert np.array_equal(packed[i], packed[4])


def test_seven_missing_frames_stay_empty() -> None:
    packed = marked_frames(20)
    flags = np.ones(20, bool)
    flags[12:19] = False
    packed[12:19] = 0

    masks.fill_short_gaps(packed, flags)

    assert not packed[12:19].any()


def test_frames_lost_at_the_scene_start_take_the_next_frames_mask() -> None:
    packed = marked_frames(20)
    flags = np.ones(20, bool)
    flags[0:3] = False
    packed[0:3] = 0

    masks.fill_short_gaps(packed, flags)

    for i in range(3):
        assert np.array_equal(packed[i], packed[3])


def test_a_scene_with_no_mask_at_all_is_left_alone() -> None:
    packed = np.zeros((10, 4, 1), np.uint8)

    masks.fill_short_gaps(packed, np.zeros(10, bool))

    assert not packed.any()


def test_fill_returns_the_same_array_it_edits() -> None:
    packed = marked_frames(6)
    flags = np.array([True, False, True, True, True, True])

    assert masks.fill_short_gaps(packed, flags) is packed
