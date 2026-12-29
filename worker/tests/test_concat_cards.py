"""The cards of concat_video: still pictures with a text between the clips."""

from __future__ import annotations

import json
import subprocess
from collections.abc import Iterator
from pathlib import Path
from typing import Any

import pytest
from test_concat_video import (
    Clip,
    FakeRunner,
    clip,
    clip_keys,
    clips_for,
    ffprobe,
    flag_value,
    job_with,
    joined,
    lavfi,
    needs_ffmpeg,
    staged,
)

from flowcortex_worker.errors import PermanentError, TransientError
from flowcortex_worker.handlers import concat_video
from flowcortex_worker.runtime import ProcessRunner

CARD = {"clip": 2, "text": "Nửa đêm."}


class CardRunner(FakeRunner):
    """Also answers the probe of a picture, and can fail or talk while a card is drawn."""

    def __init__(self, clips: dict[Path, Clip], zoom_exit: int = 0, says: str = "") -> None:
        super().__init__(clips)
        self._zoom_exit = zoom_exit
        self._says = says

    def run(self, argv: list[str], cwd: Path | None = None) -> subprocess.CompletedProcess[bytes]:
        if argv[0] == "ffprobe" and "json" in argv:
            self.calls.append(list(argv))
            report = {
                "streams": [{"index": 0, "codec_type": "video", "width": 1536, "height": 864}],
                "format": {"format_name": "png_pipe"},
            }
            return subprocess.CompletedProcess(argv, 0, json.dumps(report).encode(), b"")
        done = super().run(argv, cwd)
        if any("zoompan" in arg for arg in argv) and self._zoom_exit != 0:
            return subprocess.CompletedProcess(argv, self._zoom_exit, b"", b"no zoom")
        return subprocess.CompletedProcess(argv, done.returncode, done.stdout, self._says.encode())


@pytest.fixture
def three(tmp_path: Path) -> dict[str, Path]:
    return staged(tmp_path, *clip_keys(3))


@pytest.fixture
def runners() -> Iterator[list[ProcessRunner]]:
    made: list[ProcessRunner] = []
    yield made
    for runner in made:
        runner.close()


def drawn(argv: list[str]) -> str:
    return flag_value(argv, "-vf")


def test_a_card_is_drawn_from_its_picture_and_leaves_the_clips_as_they_were(
    three: dict[str, Path], runners: list[ProcessRunner]
) -> None:
    clips = clips_for(three, clip_1=Clip(audio=False))
    plain, runner = CardRunner(clips), CardRunner(clips)
    runners += [plain, runner]
    params: dict[str, Any] = {"fit": "cover", "clipSeconds": [2, 3, 2]}

    concat_video.handle(job_with(**params), three, plain)
    concat_video.handle(job_with(**params, cards=[CARD]), three, runner)

    before, card, after = runner.normalised()
    was_before, _, was_after = plain.normalised()
    assert [before[:-1], after[:-1]] == [was_before[:-1], was_after[:-1]]
    assert card[card.index("-loop") : card.index("-loop") + 4] == ["-loop", "1", "-f", "png_pipe"]
    assert str(three["clip_2"]) in card
    assert "zoompan=z='min(zoom+0.0005,1.12)'" in drawn(card)
    assert "ass=filename=" in drawn(card)
    assert flag_value(card, "-t") == "3.000"
    # With the sound kept, a card gets the same silence as a clip without sound.
    assert concat_video.SILENCE in card
    assert card.count("-protocol_whitelist") == card.count("-i") == 2
    assert outside_the_filter(card) == outside_the_filter(before)


def outside_the_filter(argv: list[str]) -> list[str]:
    """How the part is encoded: everything from the codec to the frame rate."""
    return argv[argv.index("-c:v") : argv.index("-r") + 2]


def test_an_empty_list_of_cards_changes_nothing(
    three: dict[str, Path], runners: list[ProcessRunner]
) -> None:
    runner = CardRunner(clips_for(three))
    runners.append(runner)

    concat_video.handle(job_with(cards=[]), three, runner)

    assert not any("-loop" in argv for argv in runner.normalised())


@pytest.mark.parametrize(
    "cards",
    [
        "2",
        {"clip": 2, "text": "a"},
        ["a"],
        [None],
        [{"clip": 2}],
        [{"text": "a"}],
        [{"clip": 2, "text": 5}],
        [{"clip": 2, "text": None}],
        [{"clip": "2", "text": "a"}],
        [{"clip": True, "text": "a"}],
        [{"clip": 0, "text": "a"}],
        [{"clip": 4, "text": "a"}],
        [{"clip": 2, "text": "a", "colour": "red"}],
        [CARD, CARD],
        [{"clip": 2, "text": " "}],
        [{"clip": 2, "text": "Sông \u2016"}],
    ],
)
def test_a_list_of_cards_that_cannot_be_drawn_is_refused_before_any_process(
    three: dict[str, Path], runners: list[ProcessRunner], cards: Any
) -> None:
    runner = CardRunner(clips_for(three))
    runners.append(runner)

    with pytest.raises(PermanentError) as failure:
        concat_video.handle(job_with(clipSeconds=[2, 3, 2], cards=cards), three, runner)

    assert failure.value.code == "contract_violation"
    assert "cards" in failure.value.message
    assert runner.calls == []


def test_a_card_without_a_length_is_refused(
    three: dict[str, Path], runners: list[ProcessRunner]
) -> None:
    runner = CardRunner(clips_for(three))
    runners.append(runner)

    with pytest.raises(PermanentError, match="clipSeconds") as failure:
        concat_video.handle(job_with(cards=[CARD]), three, runner)

    assert failure.value.code == "contract_violation"
    assert runner.calls == []


def test_a_failed_zoom_falls_back_to_a_standing_picture_with_the_same_words(
    three: dict[str, Path], runners: list[ProcessRunner]
) -> None:
    runner = CardRunner(clips_for(three), zoom_exit=1)
    runners.append(runner)

    outcome = concat_video.handle(job_with(clipSeconds=[2, 3, 2], cards=[CARD]), three, runner)

    zoomed, standing = (argv for argv in runner.normalised() if "-loop" in argv)
    assert "zoompan" in drawn(zoomed)
    assert "zoompan" not in drawn(standing)
    assert drawn(standing).partition("ass=")[2] == drawn(zoomed).partition("ass=")[2] != ""
    assert outcome.data["clipCount"] == 3


def test_a_zoom_ended_by_a_signal_is_tried_again_later(
    three: dict[str, Path], runners: list[ProcessRunner]
) -> None:
    runner = CardRunner(clips_for(three), zoom_exit=-9)
    runners.append(runner)

    with pytest.raises(TransientError):
        concat_video.handle(job_with(clipSeconds=[2, 3, 2], cards=[CARD]), three, runner)


@pytest.mark.parametrize("missing", ["6C34", "1EB1"])
def test_a_letter_the_font_lacks_fails_the_join_for_good(
    three: dict[str, Path], runners: list[ProcessRunner], missing: str
) -> None:
    says = f"[Parsed_ass_4 @ 0x1] Glyph 0x{missing} not found, selecting one more font for (a, 700)"
    runner = CardRunner(clips_for(three), says=says)
    runners.append(runner)

    with pytest.raises(PermanentError) as failure:
        concat_video.handle(job_with(clipSeconds=[2, 3, 2], cards=[CARD]), three, runner)

    assert failure.value.code == "contract_violation"
    assert "clip_2" in failure.value.message
    assert f"U+{missing}" in failure.value.message


# --- real ffmpeg --------------------------------------------------------------------------


def white(path: Path, size: str) -> Path:
    return lavfi(
        path, f"color=c=white:size={size}:rate=25:duration=0.4", extra=("-pix_fmt", "yuv420p")
    )


def white_picture(path: Path, size: str) -> Path:
    return lavfi(path, f"color=c=white:size={size}", extra=("-frames:v", "1"))


def frames(film: Path, width: int, height: int) -> list[bytes]:
    """Every frame as grey pixels, a quarter of the size."""
    size = (width // 4) * (height // 4)
    raw = subprocess.run(
        [
            "ffmpeg", "-v", "error", "-i", str(film),
            "-vf", f"scale={width // 4}:{height // 4}", "-f", "rawvideo", "-pix_fmt", "gray", "-",
        ],
        check=True,
        capture_output=True,
    ).stdout  # fmt: skip
    return [raw[start : start + size] for start in range(0, len(raw), size)]


@needs_ffmpeg
@pytest.mark.parametrize(("aspect", "width", "height"), [("16:9", 1280, 720), ("9:16", 720, 1280)])
def test_the_words_stand_in_the_middle_of_every_frame_of_their_card_and_of_no_other(
    tmp_path: Path, aspect: str, width: int, height: int
) -> None:
    inputs = {
        "clip_1": white(tmp_path / "a.mp4", "320x180"),
        # Neither frame has this shape: the picture is cut, not framed by bars.
        "clip_2": white_picture(tmp_path / "card.png", "801x777"),
        "clip_3": white(tmp_path / "b.mp4", "320x180"),
    }
    output, runner = joined(
        inputs,
        aspectRatio=aspect,
        fit="cover",
        clipSeconds=[0.4, 0.5, 0.4],
        dropAudio=True,
        cards=[{"clip": 2, "text": "Nửa đêm, {\\an8}nước sông\ndâng 🌊 ngập khắp xã Hạ"}],
    )
    try:
        shown = frames(output, width, height)
        size = ffprobe(output, "-select_streams", "v:0", "-show_entries", "stream=width,height")
    finally:
        runner.close()

    assert size == f"{width},{height}"
    assert len(shown) == 12 + 15 + 12
    assert [index for index, frame in enumerate(shown) if min(frame) < 80] == list(range(12, 27))
    row = width // 4
    dark = [index for index, grey in enumerate(shown[12]) if grey < 80]
    left, right = min(index % row for index in dark), max(index % row for index in dark)
    top, bottom = dark[0] // row, dark[-1] // row
    assert right - left + 1 <= row * 0.8 + 1
    assert left + right == pytest.approx(row, abs=3)
    assert top + bottom == pytest.approx(height // 4, abs=3)
    # White letters inside the dark box.
    middle = [shown[12][y * row + x] for y in range(top, bottom) for x in range(left, right)]
    assert max(middle) > 200


@needs_ffmpeg
def test_a_card_is_encoded_like_its_neighbours_and_silent_when_the_sound_is_kept(
    tmp_path: Path,
) -> None:
    inputs = {
        "clip_1": clip(tmp_path / "a.mp4", "320x180", 1.0, 24000),
        "clip_2": white_picture(tmp_path / "card.png", "640x360"),
        "clip_3": clip(tmp_path / "b.mp4", "320x180", 1.0, None),
    }
    output, runner = joined(inputs, clipSeconds=[1, 1.5, 1], cards=[CARD])
    try:
        parts = {
            ffprobe(
                part,
                "-show_data_hash",
                "md5",
                "-show_entries",
                "stream=codec_name,profile,width,height,sample_aspect_ratio,pix_fmt,color_range,"
                "color_space,color_transfer,color_primaries,time_base,extradata_hash,sample_rate,"
                "channels",
            )
            for part in output.parent.glob("norm_*.mp4")
        }
        count = ffprobe(output, "-select_streams", "v:0", "-show_entries", "stream=nb_frames")
        sound = float(ffprobe(output, "-select_streams", "a:0", "-show_entries", "stream=duration"))
    finally:
        runner.close()

    assert len(parts) == 1
    assert count == str(30 + 45 + 30)
    assert sound == pytest.approx(3.5, abs=0.1)


@needs_ffmpeg
def test_a_video_named_as_a_card_and_a_picture_that_is_none_are_refused_for_good(
    tmp_path: Path,
) -> None:
    video = clip(tmp_path / "a.mp4", "320x180", 1.0, None)
    picture = white_picture(tmp_path / "card.png", "640x360")
    runner = ProcessRunner()
    try:
        with pytest.raises(PermanentError, match="clip_2"):
            concat_video.handle(
                job_with(clipSeconds=[1, 1], cards=[CARD]),
                {"clip_1": video, "clip_2": video},
                runner,
            )
        with pytest.raises(PermanentError, match="clip_2") as failure:
            concat_video.handle(
                job_with(clipSeconds=[1, 1]), {"clip_1": video, "clip_2": picture}, runner
            )
    finally:
        runner.close()

    assert failure.value.code == "input_rejected"
