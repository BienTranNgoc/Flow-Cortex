"""Unit tests for clay-mode and source-background compositing, occlusion, and face gate logic."""

from __future__ import annotations

import pytest

pytest.importorskip("numpy")
pytest.importorskip("cv2")

import numpy as np
from numpy.typing import NDArray

from flowcortex_worker.trend_studio import clay, source_bg
from flowcortex_worker.trend_studio.clay_plan import PRODUCT, SUBJECT, FaceWaiver


def _rect(h: int, w: int, y0: int, y1: int, x0: int, x1: int) -> NDArray[np.bool_]:
    mask: NDArray[np.bool_] = np.zeros((h, w), dtype=bool)
    mask[y0:y1, x0:x1] = True
    return mask


def _hit(
    x: float,
    y: float,
    w: float,
    h: float,
    score: float,
    *,
    owner: int | None = None,
    img_w: float = 100.0,
    img_h: float = 100.0,
) -> source_bg.FaceHit:
    return {
        "box": (x, y, w, h),
        "score": score,
        "centre": ((x + w / 2.0) / img_w, (y + h / 2.0) / img_h),
        "owner": owner,
    }


def test_paint_embossed_block_thin_and_wide_masks() -> None:
    empty = np.zeros((20, 20), dtype=bool)
    canvas = np.zeros((20, 20), dtype=np.float32)
    clay.paint_embossed_block(canvas, empty, 200.0)
    assert not canvas.any()

    thin = _rect(20, 20, 5, 15, 8, 11)
    clay.paint_embossed_block(canvas, thin, 200.0)
    assert np.allclose(canvas[thin], 160.0)
    assert np.allclose(canvas[~thin], 0.0)

    wide_canvas = np.zeros((60, 60), dtype=np.float32)
    wide = _rect(60, 60, 10, 50, 10, 50)
    clay.paint_embossed_block(wide_canvas, wide, 200.0)
    assert float(wide_canvas[30, 30]) == pytest.approx(200.0)
    assert 200.0 * clay.RIM_LEVEL <= float(wide_canvas[10, 30]) < 200.0
    assert np.allclose(wide_canvas[~wide], 0.0)


def test_paint_colour_block_flat_vs_shaded_and_thin() -> None:
    wide = _rect(60, 60, 10, 50, 10, 50)
    colour = (200, 100, 50)

    flat = np.zeros((60, 60, 3), dtype=np.float32)
    clay.paint_colour_block(flat, wide, colour, rim=1.0)
    assert np.allclose(flat[wide], [200.0, 100.0, 50.0])

    shaded = np.zeros((60, 60, 3), dtype=np.float32)
    clay.paint_colour_block(shaded, wide, colour, rim=0.55)
    assert np.allclose(shaded[30, 30], [200.0, 100.0, 50.0])
    assert 0.55 * 200.0 <= float(shaded[10, 30, 0]) < float(shaded[30, 30, 0])

    thin = _rect(20, 20, 5, 15, 8, 11)
    thin_low = np.zeros((20, 20, 3), dtype=np.float32)
    clay.paint_colour_block(thin_low, thin, colour, rim=0.55)
    assert np.allclose(thin_low[thin], [160.0, 80.0, 40.0])

    thin_high = np.zeros((20, 20, 3), dtype=np.float32)
    clay.paint_colour_block(thin_high, thin, colour, rim=0.95)
    assert np.allclose(thin_high[thin], [190.0, 95.0, 47.5])


def test_paint_outline_paints_only_exterior_band() -> None:
    mask = _rect(30, 30, 10, 20, 10, 20)
    canvas = np.full((30, 30, 3), 100.0, dtype=np.float32)

    clay.paint_outline(canvas, mask, width=0, level=25.0)
    assert np.allclose(canvas, 100.0)

    clay.paint_outline(canvas, mask, width=2, level=25.0)
    assert np.allclose(canvas[mask], 100.0)
    assert np.allclose(canvas[9, 15], 25.0)
    assert np.allclose(canvas[8, 15], 25.0)
    assert np.allclose(canvas[0, 0], 100.0)


def test_clean_role_mask_drops_speckles_and_fills_interior_holes() -> None:
    mask = _rect(100, 100, 20, 70, 20, 70)
    mask[35:55, 35:55] = False
    mask[2:4, 2:4] = True

    cleaned = clay.clean_role_mask(mask)
    assert not cleaned[2:4, 2:4].any()
    assert cleaned[35:55, 35:55].all()
    assert cleaned[20:70, 20:70].all()
    assert not clay.clean_role_mask(np.zeros((20, 20), dtype=bool)).any()


def test_fill_occlusion_extends_only_inside_lower_convex_hull() -> None:
    lower = _rect(100, 100, 20, 70, 20, 35) | _rect(100, 100, 20, 70, 55, 70)
    upper = _rect(100, 100, 25, 65, 35, 55) | _rect(100, 100, 25, 65, 75, 90)

    empty = np.zeros((100, 100), dtype=bool)
    assert np.array_equal(clay.fill_occlusion(lower, empty), lower)
    assert np.array_equal(clay.fill_occlusion(empty, upper), empty)

    filled = clay.fill_occlusion(lower, upper)
    assert filled[30:60, 40:50].all()
    assert not filled[30:60, 80:88].any()


def test_draw_order_subjects_before_products_lowest_index_last() -> None:
    assert clay.draw_order([SUBJECT, SUBJECT, PRODUCT, PRODUCT]) == [1, 0, 3, 2]
    assert clay.draw_order([PRODUCT, SUBJECT, PRODUCT, SUBJECT]) == [3, 1, 2, 0]
    assert clay.draw_order([]) == []


def test_unmarked_extras_filters_overlap_above_threshold() -> None:
    role = _rect(100, 100, 10, 30, 10, 30)
    full_overlap = _rect(100, 100, 10, 30, 10, 30)
    high_overlap = _rect(100, 100, 10, 30, 22, 42)  # 40% overlap > 30%
    low_overlap = _rect(100, 100, 10, 30, 25, 45)  # 25% overlap <= 30%
    disjoint = _rect(100, 100, 60, 80, 60, 80)
    empty = np.zeros((100, 100), dtype=bool)

    kept_all = clay.unmarked_extras([full_overlap, disjoint], [None])
    assert len(kept_all) == 2

    kept = clay.unmarked_extras(
        [full_overlap, high_overlap, low_overlap, disjoint, empty],
        [None, role],
    )
    assert len(kept) == 2
    assert np.array_equal(kept[0], low_overlap)
    assert np.array_equal(kept[1], disjoint)


def test_clay_state_and_shade_background_smoothing_and_reset() -> None:
    state = clay.ClayState(role_count=2)
    near1 = np.tile(np.linspace(0.0, 10.0, 40, dtype=np.float32), (40, 1))
    gray1, scaled1 = clay.shade_background(near1, state)

    expected1 = np.asarray(np.percentile(near1, [2, 98]), dtype=np.float64)
    assert state.anchors is not None
    assert np.allclose(state.anchors, expected1)
    assert gray1.shape == (40, 40)
    assert 0.0 <= float(scaled1.min()) <= float(scaled1.max()) <= 1.0
    assert clay.DEFAULT_LOOK.background[0] - 1e-4 <= float(gray1.min())
    assert float(gray1.max()) <= clay.DEFAULT_LOOK.background[1] + 1e-4

    near2 = np.tile(np.linspace(100.0, 200.0, 40, dtype=np.float32), (40, 1))
    clay.shade_background(near2, state)
    expected2 = np.asarray(np.percentile(near2, [2, 98]), dtype=np.float64)
    smoothed = clay.ANCHOR_SMOOTHING * expected1 + (1.0 - clay.ANCHOR_SMOOTHING) * expected2
    assert np.allclose(state.anchors, smoothed)

    state.accumulators[0] = np.ones((40, 40), dtype=np.float32)
    state.reset()
    assert state.anchors is None
    assert state.accumulators == [None, None]

    clay.shade_background(near2, state)
    assert state.anchors is not None
    assert np.allclose(state.anchors, expected2)


def test_render_frame_default_and_legacy_look_with_extras_and_occlusion() -> None:
    near = np.tile(np.linspace(0.0, 1.0, 100, dtype=np.float32), (100, 1))
    subject = _rect(100, 100, 15, 85, 15, 55)
    product = _rect(100, 100, 35, 65, 40, 70)
    extra = _rect(100, 100, 15, 85, 78, 95)
    colours = [(255, 255, 255), (40, 110, 255)]
    order = clay.draw_order([SUBJECT, PRODUCT])

    state_default = clay.ClayState(role_count=2)
    rgb_default = clay.render_frame(
        near,
        [subject, product],
        colours,
        order,
        state_default,
        extras=[extra],
        look=clay.DEFAULT_LOOK,
    )
    assert rgb_default.shape == (100, 100, 3)
    assert rgb_default.dtype == np.uint8
    assert tuple(int(c) for c in rgb_default[50, 48]) == (40, 110, 255)
    assert tuple(int(c) for c in rgb_default[50, 27]) == (255, 255, 255)
    assert tuple(int(c) for c in rgb_default[50, 86]) == (160, 160, 160)
    assert tuple(int(c) for c in rgb_default[14, 27]) == (25, 25, 25)

    state_legacy = clay.ClayState(role_count=2)
    rgb_legacy = clay.render_frame(
        near,
        [subject, product],
        colours,
        order,
        state_legacy,
        extras=[extra],
        look=clay.LEGACY_LOOK,
    )
    assert int(rgb_legacy[50, 78, 0]) < int(rgb_legacy[50, 86, 0])
    assert int(rgb_legacy[14, 27, 0]) >= clay.LEGACY_LOOK.background[0]

    # Occlusion: upper bridges a gap inside lower's convex hull; lower's accumulator fills it
    # while upper still renders on top.
    split_lower = _rect(100, 100, 20, 70, 20, 35) | _rect(100, 100, 20, 70, 55, 70)
    bridge_upper = _rect(100, 100, 25, 65, 35, 55)
    state_occ = clay.ClayState(role_count=2)
    rgb_occ = clay.render_frame(
        near,
        [split_lower, bridge_upper],
        colours,
        [0, 1],
        state_occ,
        look=clay.DEFAULT_LOOK,
    )
    assert state_occ.accumulators[0] is not None
    assert float(state_occ.accumulators[0][45, 45]) == pytest.approx(1.0)
    assert tuple(int(c) for c in rgb_occ[45, 45]) == (40, 110, 255)


def test_union_window_clamps_to_bounds_and_cuts() -> None:
    assert source_bg.union_window(20, 100, [], window=12) == range(8, 33)
    assert source_bg.union_window(3, 10, [], window=12) == range(0, 10)
    assert source_bg.union_window(20, 100, [15, 25], window=12) == range(15, 25)
    assert source_bg.union_window(15, 100, [15, 25], window=12) == range(15, 25)


def test_role_block_product_block_kept_region_and_extra_block() -> None:
    assert source_bg.role_block([None]) is None
    assert source_bg.extra_block([None]) is None
    assert source_bg.product_block([None, np.zeros((30, 30), dtype=bool)], centre=0) is None
    assert source_bg.kept_region([None, np.zeros((30, 30), dtype=bool)], centre=0) is None

    m0 = _rect(60, 60, 20, 35, 20, 35)
    m1 = _rect(60, 60, 22, 37, 22, 37)
    raw_union = m0 | m1
    rblock = source_bg.role_block([m0, None, m1])
    assert rblock is not None
    assert rblock[raw_union].all()
    assert int(rblock.sum()) > int(raw_union.sum())

    eblock = source_bg.extra_block([m0, m1])
    assert eblock is not None
    assert int(eblock.sum()) > int(raw_union.sum())

    # Nearest non-empty fallback: prefers centre - d over centre + d when equidistant.
    left = _rect(60, 60, 10, 20, 10, 20)
    right = _rect(60, 60, 40, 50, 40, 50)
    empty = np.zeros((60, 60), dtype=bool)
    pblock = source_bg.product_block([left, empty, right], centre=1)
    assert pblock is not None
    assert pblock[15, 15]
    assert not pblock[45, 45]

    pblock_right = source_bg.product_block([None, empty, right], centre=1)
    assert pblock_right is not None
    assert pblock_right[45, 45]

    kept = source_bg.kept_region([None, empty, right], centre=1)
    assert kept is not None
    assert kept[right].all()
    assert int(right.sum()) < int(kept.sum()) < int(pblock_right.sum())


def test_shot_cuts_shot_index_and_allowed_shots() -> None:
    scores = [0.9, 0.05, 0.12, 0.11, 0.5]
    assert source_bg.shot_cuts(scores, cuts=[0, -2, 3]) == {2, 3, 4}

    cuts = [0, 10, 25]
    assert source_bg.shot_index(0, cuts) == 0
    assert source_bg.shot_index(9, cuts) == 0
    assert source_bg.shot_index(10, cuts) == 1
    assert source_bg.shot_index(24, cuts) == 1
    assert source_bg.shot_index(25, cuts) == 2

    assert source_bg.allowed_shots(None, cuts=[10, 25], total=40) == {0, 1, 2}
    assert source_bg.allowed_shots(None, cuts=[], total=0) == set()
    assert source_bg.allowed_shots([2, 26], cuts=[10, 25], total=40) == {0, 2}


def test_drop_people_under_kept() -> None:
    kept_none, dropped_none = source_bg.drop_people_under_kept(None, [_rect(20, 20, 0, 10, 0, 10)])
    assert kept_none is None
    assert dropped_none is False

    kept = _rect(40, 40, 10, 30, 10, 30)
    mostly_inside = _rect(40, 40, 15, 25, 15, 25)  # 100% inside kept -> dropped
    mostly_outside = _rect(40, 40, 0, 20, 0, 20)  # 100/400 = 25% inside kept -> kept
    empty = np.zeros((40, 40), dtype=bool)

    unchanged, dropped_false = source_bg.drop_people_under_kept(
        kept, [None, empty, mostly_outside]
    )
    assert unchanged is not None
    assert dropped_false is False
    assert np.array_equal(unchanged, kept)

    carved, dropped_true = source_bg.drop_people_under_kept(
        kept, [mostly_outside, mostly_inside]
    )
    assert carved is not None
    assert dropped_true is True
    assert not (carved & mostly_inside).any()
    assert carved[12, 12]


def test_median_area_missed_frame_and_occluder_cutout() -> None:
    assert source_bg.median_area([]) == 0.0
    assert source_bg.median_area([0, 0]) == 0.0
    assert source_bg.median_area([0, 100, 200, 400]) == 200.0

    assert source_bg.missed_frame(59, 100.0) is True
    assert source_bg.missed_frame(60, 100.0) is False
    assert source_bg.missed_frame(0, 0.0) is False

    near = np.full((20, 20), 0.1, dtype=np.float32)
    near[14:, :] = 0.9  # Top 30% nearest pixels -> strictly above 65th percentile.
    block = _rect(20, 20, 5, 18, 5, 15)
    visible = _rect(20, 20, 5, 16, 5, 15)

    missed_out = source_bg.occluder_cutout(block, near, visible, missed=True)
    assert np.array_equal(missed_out, block)
    missed_out[0, 0] = True
    assert not block[0, 0]

    visible_out = source_bg.occluder_cutout(block, near, visible, missed=False)
    assert visible_out[5:14, 5:15].all()
    assert visible_out[14:16, 5:15].all()
    assert not visible_out[16:18, 5:15].any()


def test_assign_people_overlap_tracked_share_and_tie_break() -> None:
    # Person 0 matches tracked[0] via >30% person overlap.
    t0 = _rect(40, 40, 0, 10, 0, 4)
    p0 = _rect(40, 40, 0, 10, 0, 10)  # 40/100 = 0.4 > 0.3

    # Person 1 matches tracked[1] via >=50% tracked share even though person overlap is 25%.
    t1 = _rect(40, 40, 20, 30, 0, 10)  # area 100
    p1 = _rect(40, 40, 20, 40, 0, 20)  # area 400, overlap 100 (25% of p1, 100% of t1)

    unmatched = _rect(40, 40, 0, 10, 30, 40)
    empty = np.zeros((40, 40), dtype=bool)

    assigned, rest = source_bg.assign_people([p0, p1, unmatched, empty], [t0, t1, None])
    assert len(assigned[0]) == 1 and np.array_equal(assigned[0][0], p0)
    assert len(assigned[1]) == 1 and np.array_equal(assigned[1][0], p1)
    assert assigned[2] == []
    assert len(rest) == 1 and np.array_equal(rest[0], unmatched)

    # Tie-break: higher overlap wins; equal overlap keeps lower role index.
    candidate = _rect(20, 20, 0, 10, 0, 10)
    small = _rect(20, 20, 0, 10, 0, 5)  # overlap 50
    large = _rect(20, 20, 0, 10, 2, 10)  # overlap 80
    assigned_hi, _ = source_bg.assign_people([candidate], [small, large])
    assert len(assigned_hi[1]) == 1

    tie_a = _rect(20, 20, 0, 10, 0, 5)
    tie_b = _rect(20, 20, 0, 10, 5, 10)
    assigned_tie, _ = source_bg.assign_people([candidate], [tie_a, tie_b])
    assert len(assigned_tie[0]) == 1 and assigned_tie[1] == []


def test_one_piece_connectivity() -> None:
    assert source_bg.one_piece(None) is False
    assert source_bg.one_piece(np.zeros((10, 10), dtype=bool)) is False
    assert source_bg.one_piece(_rect(10, 10, 2, 5, 2, 5)) is True

    two_parts = _rect(10, 10, 1, 3, 1, 3) | _rect(10, 10, 6, 8, 6, 8)
    assert source_bg.one_piece(two_parts) is False

    diagonal = np.zeros((10, 10), dtype=bool)
    diagonal[2, 2] = True
    diagonal[3, 3] = True
    assert source_bg.one_piece(diagonal) is True


def test_paint_frame_respects_order_extras_and_kept_cutout() -> None:
    frame_rgb = np.full((60, 60, 3), (10, 200, 10), dtype=np.uint8)
    extra = _rect(60, 60, 5, 25, 5, 25)
    role0 = _rect(60, 60, 15, 55, 15, 55)
    role1 = _rect(60, 60, 30, 55, 30, 55)
    kept = _rect(60, 60, 38, 46, 38, 46)

    rgb, painted = source_bg.paint_frame(
        frame_rgb,
        [role0, role1],
        [(255, 0, 0), (0, 0, 255)],
        [0, 1],
        [extra],
        kept=kept,
    )
    assert tuple(int(c) for c in rgb[0, 0]) == (10, 200, 10)
    assert not painted[0, 0]

    assert int(rgb[10, 10, 0]) == int(rgb[10, 10, 1]) == int(rgb[10, 10, 2])
    assert int(rgb[10, 10, 0]) > 0
    assert painted[10, 10]

    assert int(rgb[20, 20, 0]) > 100 and int(rgb[20, 20, 2]) == 0
    assert int(rgb[50, 50, 2]) > 100 and int(rgb[50, 50, 0]) == 0

    assert tuple(int(c) for c in rgb[42, 42]) == (10, 200, 10)
    assert not painted[42, 42]


def test_scan_cover_mask_outside_share_and_body_leak_helpers() -> None:
    painted = _rect(20, 20, 0, 10, 0, 10)
    amodal = _rect(20, 20, 0, 10, 10, 15)
    kept = _rect(20, 20, 10, 15, 0, 10)

    cover = source_bg.scan_cover(painted, [amodal, None], kept=kept)
    assert cover[5, 5] and cover[5, 12] and cover[12, 5] and not cover[18, 18]
    assert not painted[5, 12]

    assert source_bg.mask_outside_share(np.zeros((20, 20), dtype=bool), painted) == 0.0
    assert source_bg.mask_outside_share(_rect(20, 20, 0, 10, 0, 10), painted) == 0.0
    assert source_bg.mask_outside_share(_rect(20, 20, 0, 10, 5, 15), painted) == pytest.approx(0.5)
    assert source_bg.mask_outside_share(_rect(20, 20, 10, 20, 10, 20), painted) == 1.0

    assert source_bg.leak_verdict([(0, [0.1, 0.49]), (5, [0.5]), (12, [0.2, 0.8])]) == (2, 5)
    assert source_bg.leak_verdict([(0, [0.1]), (5, [])]) == (0, None)
    assert (
        source_bg.leak_message(24)
        == "A real person's body is visible in the kept source background at 1.0 s."
    )
    assert source_bg.leak_values(36) == {"kind": "body", "frameSec": 1.5}


def test_frame_faces_waived_and_face_tracks() -> None:
    painted = _rect(100, 100, 0, 40, 0, 40)
    kept_mask = _rect(100, 100, 60, 90, 60, 90)
    detections = [
        (10.0, 10.0, 20.0, 20.0, 0.9),  # Centre (20, 20) inside painted -> skipped.
        (65.0, 65.0, 20.0, 20.0, 0.8),  # Centre (75, 75) inside kept role 1.
        (10.0, 70.0, 20.0, 20.0, 0.7),  # Centre (20, 80) outside painted and kept.
        (10.0, 10.0, 0.0, 20.0, 0.9),  # Zero width -> skipped.
        (95.0, 95.0, 20.0, 20.0, 0.9),  # Centre (105, 105) out of bounds -> skipped.
    ]
    hits = source_bg.frame_faces(detections, painted, kept=[(0, None), (1, kept_mask)])
    assert len(hits) == 2
    assert hits[0]["owner"] == 1
    assert hits[0]["centre"] == pytest.approx((0.75, 0.75))
    assert hits[1]["owner"] is None

    waiver = FaceWaiver(from_frame=5, to_frame=10, box=(0.7, 0.7, 0.8, 0.8))
    assert source_bg.waived(hits[0], frame=5, waivers=[waiver]) is True
    assert source_bg.waived(hits[0], frame=11, waivers=[waiver]) is False
    assert source_bg.waived(hits[1], frame=5, waivers=[waiver]) is False

    # Merge gap <= 2 and IoU >= 0.3; split on gap > 2, low IoU, or same frame.
    h0 = _hit(10.0, 10.0, 20.0, 20.0, 0.6)
    h2 = _hit(12.0, 10.0, 20.0, 20.0, 0.95)
    h5 = _hit(12.0, 10.0, 20.0, 20.0, 0.8)
    h1_far = _hit(25.0, 10.0, 20.0, 20.0, 0.7)
    tracks = source_bg.face_tracks([(2, h2), (0, h0), (5, h5), (1, h1_far)])
    assert len(tracks) == 3
    merged = tracks[0]
    assert merged["fromFrame"] == 0
    assert merged["toFrame"] == 2
    assert merged["box"] == (10.0, 10.0, 32.0, 30.0)
    assert merged["score"] == pytest.approx(0.95)
    assert merged["best"] == (2, h2)


def test_face_verdict_face_crop_and_messages() -> None:
    w_hit = _hit(70.0, 70.0, 10.0, 10.0, 0.9, owner=1)
    waiver = FaceWaiver(0, 10, (0.7, 0.7, 0.8, 0.8))
    assert source_bg.face_verdict([(0, [w_hit])], [waiver]) == (0, None, [], 1, None)

    low_hit = _hit(10.0, 10.0, 20.0, 20.0, 0.4, owner=None)
    high_hit = _hit(40.0, 40.0, 20.0, 20.0, 0.9, owner=2)
    next_hit = _hit(41.0, 40.0, 20.0, 20.0, 0.8, owner=2)
    frames, first, tracks, waived_count, owner = source_bg.face_verdict(
        [(0, [w_hit]), (4, [low_hit, high_hit]), (5, [next_hit])],
        [waiver],
    )
    assert frames == 2
    assert first == 4
    assert len(tracks) == 2
    assert waived_count == 1
    assert owner == 2

    small_img = np.zeros((100, 100, 3), dtype=np.uint8)
    corner_crop = source_bg.face_crop(small_img, (0.0, 0.0, 20.0, 20.0))
    assert corner_crop.shape == (24, 24, 3)
    assert corner_crop.flags["C_CONTIGUOUS"]

    br_crop = source_bg.face_crop(small_img, (90.0, 90.0, 20.0, 20.0))
    assert br_crop.shape == (14, 14, 3)

    large_img = np.zeros((500, 600, 3), dtype=np.uint8)
    resized = source_bg.face_crop(large_img, (10.0, 10.0, 400.0, 200.0))
    assert max(resized.shape[:2]) == source_bg.FACE_CROP_MAX
    assert resized.shape[1] == source_bg.FACE_CROP_MAX
    assert resized.flags["C_CONTIGUOUS"]

    assert source_bg.face_leak_message(24, 2) == (
        "A real person's face is visible in the kept source background at 1.0 s (2 face tracks)."
    )
    assert source_bg.face_leak_values(24, 2) == {
        "kind": "face",
        "frameSec": 1.0,
        "faceTracks": 2,
        "keptRoleName": None,
    }
    assert source_bg.face_leak_message(36, 1, "Bottle") == (
        "A real person's face is visible in the kept source background at 1.5 s (1 face tracks), "
        'inside the keep-as-filmed region of "Bottle".'
    )
    assert source_bg.face_leak_values(36, 1, "Bottle") == {
        "kind": "face",
        "frameSec": 1.5,
        "faceTracks": 1,
        "keptRoleName": "Bottle",
    }
