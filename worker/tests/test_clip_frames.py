"""`clip_frames`: frames of one clip side by side, with nothing drawn on them."""

from __future__ import annotations

import io
import json
import shutil
import subprocess
from pathlib import Path
from typing import Any

import pytest
from conftest import job_body
from PIL import Image

from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError, TransientError
from flowcortex_worker.handlers import HandlerOutcome, clip_frames
from flowcortex_worker.runtime import ProcessKilled, ProcessRunner

needs_ffmpeg = pytest.mark.skipif(
    shutil.which("ffmpeg") is None, reason="ffmpeg is installed in the worker image"
)

BAR = clip_frames.BAR_PX
COLOURS = {"red": (255, 0, 0), "lime": (0, 255, 0), "blue": (0, 0, 255), "white": (255, 255, 255)}
INVALID_DATA = b"Invalid data found when processing input"


class RecordingRunner(ProcessRunner):
    def __init__(self) -> None:
        super().__init__()
        self.done: list[subprocess.CompletedProcess[bytes]] = []

    def run(self, argv: list[str], cwd: Path | None = None) -> subprocess.CompletedProcess[bytes]:
        completed = super().run(argv, cwd)
        self.done.append(completed)
        return completed

    def tools(self) -> list[str]:
        return [completed.args[0] for completed in self.done]


class FakeTools(ProcessRunner):
    """Answers ffprobe and ffmpeg itself; without arguments both succeed on a clip of 4 seconds."""

    def __init__(
        self,
        *,
        probe: tuple[int, bytes, bytes] | None = None,
        decode: tuple[int, bytes, bytes] = (0, b"", b""),
    ) -> None:
        super().__init__()
        self.answers = {"ffprobe": probe or (0, report(), b""), "ffmpeg": decode}
        self.ran: list[str] = []

    def run(self, argv: list[str], cwd: Path | None = None) -> subprocess.CompletedProcess[bytes]:
        self.ran.append(argv[0])
        return subprocess.CompletedProcess(argv, *self.answers[argv[0]])


def report(*, width: int = 64, height: int = 36, duration: str = "4.0") -> bytes:
    stream = {"index": 0, "codec_type": "video", "width": width, "height": height}
    container = {"format_name": "mov,mp4,m4a,3gp,3g2,mj2", "duration": duration}
    return json.dumps({"streams": [stream], "format": container}).encode()


def raw_frames(count: int, *, width: int = 32, height: int = 18) -> bytes:
    return bytes(width * height * 3) * count


def look(video: Path, at_ms: Any, runner: ProcessRunner | None = None) -> HandlerOutcome:
    job = MediaJob.model_validate(job_body(capability="clip_frames", params={"atMs": at_ms}))
    return clip_frames.handle(job, {"video": video}, runner or ProcessRunner())


def four_colours(path: Path, size: str = "64x36") -> Path:
    """One second each of red, lime, blue and white."""
    sources = [
        part
        for colour in COLOURS
        for part in ("-f", "lavfi", "-i", f"color=c={colour}:s={size}:d=1:r=25")
    ]
    subprocess.run(
        [
            "ffmpeg", "-v", "error", "-y", *sources,
            "-filter_complex", "[0:v][1:v][2:v][3:v]concat=n=4:v=1:a=0[v]", "-map", "[v]",
            "-c:v", "libx264", "-pix_fmt", "yuv420p", "-f", "mp4", str(path),
        ],
        check=True,
    )  # fmt: skip
    return path


def with_zeroed_picture_data(path: Path, *, from_share: float) -> Path:
    """The same file with the picture data after `from_share` of it replaced by zeros."""
    data = bytearray(path.read_bytes())
    at = data.find(b"mdat")
    assert at != -1, "the muxer wrote no mdat box"
    start, end = at + 4, at - 4 + int.from_bytes(data[at - 4 : at], "big")
    first = start + int((end - start) * from_share)
    data[first:end] = bytes(end - first)
    path.write_bytes(data)
    return path


def picture(outcome: HandlerOutcome) -> Image.Image:
    [file] = outcome.files
    assert (file.name, file.mime) == ("frames.jpg", "image/jpeg")
    assert isinstance(file.body, bytes)
    with Image.open(io.BytesIO(file.body)) as image:
        assert image.format == "JPEG"
        return image.convert("RGB")


def flat_colour(area: Image.Image) -> tuple[int, int, int]:
    """The one colour of `area`; fails when anything is drawn on it."""
    channels: Any = area.getextrema()
    assert all(high - low <= 12 for low, high in channels), f"not one flat colour: {channels}"
    red, green, blue = ((low + high) // 2 for low, high in channels)
    return red, green, blue


def named(colour: tuple[int, int, int]) -> str:
    def distance(name: str) -> int:
        return sum(abs(a - b) for a, b in zip(colour, COLOURS[name], strict=True))

    return min(COLOURS, key=distance)


def tile(image: Image.Image, col: int, row: int, size: tuple[int, int]) -> Image.Image:
    """The inside of one tile, without the seam JPEG smears."""
    x, y = col * (size[0] + BAR), row * (size[1] + BAR)
    return image.crop((x + 8, y + 8, x + size[0] - 8, y + size[1] - 8))


@needs_ffmpeg
def test_a_wide_clip_gives_two_rows_of_two_frames_at_half_its_size(tmp_path: Path) -> None:
    clip = four_colours(tmp_path / "input", "1344x768")

    outcome = look(clip, [500, 1500, 2500, 3500])

    assert outcome.data == {"frames": 4}
    image = picture(outcome)
    size = (672, 384)
    assert image.size == (2 * 672 + BAR, 2 * 384 + BAR)
    cells = [(0, 0), (1, 0), (0, 1), (1, 1)]
    assert [named(flat_colour(tile(image, *cell, size))) for cell in cells] == list(COLOURS)
    upright_bar = image.crop((672 + 8, 0, 672 + BAR - 8, image.height))
    level_bar = image.crop((0, 384 + 8, image.width, 384 + BAR - 8))
    for bar in (upright_bar, level_bar):
        assert flat_colour(bar) == pytest.approx(clip_frames.BAR_COLOUR, abs=6)


@needs_ffmpeg
def test_an_upright_clip_gives_one_row(tmp_path: Path) -> None:
    clip = four_colours(tmp_path / "input", "768x1344")

    image = picture(look(clip, [500, 1500, 2500, 3500]))

    size = (384, 672)
    assert image.size == (4 * 384 + 3 * BAR, 672)
    shown = [named(flat_colour(tile(image, col, 0, size))) for col in range(4)]
    assert shown == list(COLOURS)
    for col in range(3):
        left = 384 + col * (384 + BAR)
        bar = image.crop((left + 8, 0, left + BAR - 8, image.height))
        assert flat_colour(bar) == pytest.approx(clip_frames.BAR_COLOUR, abs=6)


@needs_ffmpeg
def test_each_frame_is_the_one_on_screen_at_its_time(tmp_path: Path) -> None:
    clip = four_colours(tmp_path / "input")

    # Red ends and lime begins at 1000 ms; 990 and 999 lie on the same frame of the clip.
    image = picture(look(clip, [990, 999, 1000]))

    cells = [(0, 0), (1, 0), (0, 1)]
    shown = [named(flat_colour(tile(image, *cell, (32, 18)))) for cell in cells]
    assert shown == ["red", "red", "lime"]


@pytest.mark.parametrize(
    ("size", "count", "sheet_size"),
    [
        ((40, 20), 2, (2 * 40 + BAR, 20)),
        ((40, 20), 3, (2 * 40 + BAR, 2 * 20 + BAR)),
        ((40, 20), 5, (2 * 40 + BAR, 3 * 20 + 2 * BAR)),
        ((40, 20), 6, (2 * 40 + BAR, 3 * 20 + 2 * BAR)),
        ((20, 40), 2, (2 * 20 + BAR, 40)),
        ((20, 40), 3, (3 * 20 + 2 * BAR, 40)),
        ((20, 40), 5, (5 * 20 + 4 * BAR, 40)),
        ((20, 40), 6, (6 * 20 + 5 * BAR, 40)),
    ],
)
def test_frames_read_left_to_right_then_down_and_a_spare_place_is_bar(
    size: tuple[int, int], count: int, sheet_size: tuple[int, int]
) -> None:
    frames = [Image.new("RGB", size, (200, 10 * k, 0)) for k in range(count)]

    sheet = clip_frames.lay_out(frames)

    assert sheet.size == sheet_size
    cols = 2 if size[0] > size[1] else count
    places = {(col, row) for row in range(-(-count // cols)) for col in range(cols)}
    for k in range(count):
        col, row = k % cols, k // cols
        places.remove((col, row))
        corner = (col * (size[0] + BAR), row * (size[1] + BAR))
        assert sheet.getpixel(corner) == (200, 10 * k, 0)
    for col, row in places:
        corner = (col * (size[0] + BAR), row * (size[1] + BAR))
        assert sheet.getpixel(corner) == clip_frames.BAR_COLOUR


@needs_ffmpeg
def test_a_time_after_the_end_of_the_clip_is_left_out(tmp_path: Path) -> None:
    clip = four_colours(tmp_path / "input")

    outcome = look(clip, [500, 1500, 2500, 6000])

    assert outcome.data == {"frames": 3}
    assert picture(outcome).size == (2 * 32 + BAR, 2 * 18 + BAR)


@needs_ffmpeg
@pytest.mark.parametrize(("at_ms", "frames"), [([500, 6000], 1), ([5000, 6000], 0)])
def test_fewer_than_two_frames_is_a_success_without_a_file(
    tmp_path: Path, at_ms: list[int], frames: int
) -> None:
    outcome = look(four_colours(tmp_path / "input"), at_ms)

    assert outcome.data == {"frames": frames}
    assert outcome.files == []


@needs_ffmpeg
def test_the_times_hold_when_the_picture_changes_its_size(tmp_path: Path) -> None:
    halves = tmp_path / "halves.h264"
    for size, colours in (("64x36", ("red", "lime")), ("96x54", ("blue", "white"))):
        sources = [
            part
            for colour in colours
            for part in ("-f", "lavfi", "-i", f"color=c={colour}:s={size}:d=1:r=25")
        ]
        half = subprocess.run(
            [
                "ffmpeg", "-v", "error", *sources,
                "-filter_complex", "[0:v][1:v]concat=n=2:v=1:a=0[v]", "-map", "[v]",
                "-c:v", "libx264", "-bf", "0", "-pix_fmt", "yuv420p", "-f", "h264", "-",
            ],
            check=True,
            stdout=subprocess.PIPE,
        )  # fmt: skip
        with halves.open("ab") as file:
            file.write(half.stdout)
    clip = tmp_path / "input"
    subprocess.run(
        [
            "ffmpeg", "-v", "error", "-r", "25", "-f", "h264", "-i", str(halves),
            "-c", "copy", "-f", "mp4", str(clip),
        ],
        check=True,
    )  # fmt: skip

    outcome = look(clip, [500, 1500, 2500, 3500])

    assert outcome.data == {"frames": 4}
    image = picture(outcome)
    cells = [(0, 0), (1, 0), (0, 1), (1, 1)]
    assert [named(flat_colour(tile(image, *cell, (32, 18)))) for cell in cells] == list(COLOURS)


@needs_ffmpeg
def test_a_file_that_is_empty_or_cut_off_has_no_frames(tmp_path: Path) -> None:
    whole = four_colours(tmp_path / "whole").read_bytes()
    # The index of an mp4 is at its end, so a download that stopped early has none.
    for content in (b"", whole[: whole.index(b"moov") - 4]):
        damaged = tmp_path / "input"
        damaged.write_bytes(content)

        outcome = look(damaged, [500, 1500, 2500, 3500])

        assert outcome.data == {"frames": 0}
        assert outcome.files == []


@needs_ffmpeg
def test_a_clip_whose_picture_data_is_garbage_has_no_frames(tmp_path: Path) -> None:
    clip = with_zeroed_picture_data(four_colours(tmp_path / "input"), from_share=0)

    outcome = look(clip, [500, 1500, 2500, 3500])

    assert outcome.data == {"frames": 0}
    assert outcome.files == []


@needs_ffmpeg
def test_a_file_with_sound_only_has_no_frames(tmp_path: Path) -> None:
    source = tmp_path / "input"
    subprocess.run(
        [
            "ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "sine=duration=1",
            "-c:a", "aac", "-f", "mp4", str(source),
        ],
        check=True,
    )  # fmt: skip

    outcome = look(source, [100, 200])

    assert outcome.data == {"frames": 0}
    assert outcome.files == []


@pytest.mark.parametrize(
    ("code", "said"),
    [
        (1, INVALID_DATA),
        (183, b"[h264] error\n" + INVALID_DATA + b"\n"),
        (69, b"Error submitting packet to decoder: " + INVALID_DATA),
    ],
)
def test_a_decoder_that_calls_the_data_invalid_means_no_frames(code: int, said: bytes) -> None:
    # The exit code of the same damage differs between ffmpeg releases.
    runner = FakeTools(decode=(code, b"", said))

    assert look(Path("clip"), [500, 1500], runner).data == {"frames": 0}


def test_frames_decoded_before_the_damage_are_kept() -> None:
    runner = FakeTools(decode=(69, raw_frames(3), INVALID_DATA))

    outcome = look(Path("clip"), [500, 1500, 2500, 3500], runner)

    assert outcome.data == {"frames": 3}
    assert [file.name for file in outcome.files] == ["frames.jpg"]


@pytest.mark.parametrize(
    "runner",
    [
        FakeTools(probe=(-9, b"", b"")),
        FakeTools(decode=(-9, b"", b"")),
        FakeTools(decode=(-9, raw_frames(4), INVALID_DATA)),
        # ffmpeg catches a stop signal and leaves with 255.
        FakeTools(decode=(255, raw_frames(2), b"Exiting normally, received signal 15.")),
        FakeTools(probe=(1, b"", b"clip: Cannot allocate memory")),
        FakeTools(decode=(1, b"", b"Cannot allocate memory\n" + INVALID_DATA)),
        FakeTools(decode=(228, raw_frames(1), b"No space left on device")),
        FakeTools(decode=(0, raw_frames(1), b"clip: Input/output error")),
    ],
    ids=[
        "probe-killed", "decode-killed", "decode-killed-late", "decode-stopped",
        "probe-no-memory", "decode-no-memory", "disk-full", "read-error",
    ],
)  # fmt: skip
def test_trouble_of_the_machine_is_retried_and_never_reads_as_no_picture(
    runner: FakeTools,
) -> None:
    with pytest.raises(TransientError):
        look(Path("clip"), [500, 1500, 2500, 3500], runner)


@pytest.mark.parametrize(
    "runner",
    [
        FakeTools(probe=(1, b'{"error": {"code": -22}}', b"clip: Invalid argument")),
        FakeTools(probe=(1, b"", b"clip: Invalid argument")),
        FakeTools(probe=(0, b"no report", b"")),
        FakeTools(decode=(1, b"", b"Decoding requested, but no decoder found")),
        # Most of the clip was not decoded, but nothing says that the clip is at fault.
        FakeTools(decode=(69, b"", b"")),
        FakeTools(decode=(69, raw_frames(1), b"Not yet implemented in FFmpeg, patches welcome")),
        FakeTools(decode=(234, b"", b"Invalid argument\n" + INVALID_DATA)),
    ],
    ids=[
        "probe-refused", "probe-silent", "probe-unreadable", "no-decoder",
        "mostly-undecoded", "not-implemented", "other-end",
    ],
)
def test_a_failure_that_names_no_damage_fails_for_good(runner: FakeTools) -> None:
    with pytest.raises(PermanentError) as failed:
        look(Path("clip"), [500, 1500], runner)

    assert failed.value.code == "probe_failed"


def test_a_run_that_was_stopped_is_not_an_answer() -> None:
    runner = ProcessRunner()
    runner.kill("run_timeout")

    with pytest.raises(ProcessKilled):
        look(Path("clip"), [500, 1500], runner)


@pytest.mark.parametrize(
    ("probed", "code"),
    [
        (report(duration="60.001"), "duration_exceeded"),
        (report(width=4097, height=64), "input_rejected"),
        (report(width=64, height=4097), "input_rejected"),
    ],
)
def test_a_clip_over_a_limit_is_refused_before_decoding(probed: bytes, code: str) -> None:
    runner = FakeTools(probe=(0, probed, b""))

    with pytest.raises(PermanentError) as failed:
        look(Path("clip"), [500, 1500], runner)

    assert failed.value.code == code
    assert runner.ran == ["ffprobe"]


def test_a_clip_at_the_limits_is_read() -> None:
    probed = report(width=4096, height=2, duration="60.0")

    outcome = look(Path("clip"), [500, 1500], FakeTools(probe=(0, probed, b"")))

    assert outcome.data == {"frames": 0}


@needs_ffmpeg
def test_decoding_stops_after_the_last_wanted_frame(tmp_path: Path) -> None:
    clip = tmp_path / "input"
    subprocess.run(
        [
            "ffmpeg", "-v", "error", "-y",
            "-f", "lavfi", "-i", "testsrc=duration=55:size=64x64:rate=5",
            "-c:v", "libx264", "-g", "5", "-pix_fmt", "yuv420p", "-f", "mp4", str(clip),
        ],
        check=True,
    )  # fmt: skip
    with_zeroed_picture_data(clip, from_share=0.8)
    runner = RecordingRunner()

    outcome = look(clip, [500, 1500], runner)

    assert outcome.data == {"frames": 2}
    # Reaching the damaged end would have printed errors.
    assert runner.done[-1].stderr == b""


@needs_ffmpeg
def test_a_list_of_files_is_refused_and_not_followed(tmp_path: Path) -> None:
    four_colours(tmp_path / "clip.mp4")
    listed = tmp_path / "input"
    listed.write_text("ffconcat version 1.0\nfile clip.mp4\n", encoding="utf-8")
    runner = RecordingRunner()

    with pytest.raises(PermanentError) as failed:
        look(listed, [500, 1500], runner)

    assert failed.value.code == "probe_failed"
    assert runner.tools() == ["ffprobe"]


@needs_ffmpeg
def test_a_streaming_playlist_is_no_video_and_not_followed(tmp_path: Path) -> None:
    four_colours(tmp_path / "clip.mp4")
    playlist = tmp_path / "input"
    playlist.write_text(
        "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\nclip.mp4\n#EXT-X-ENDLIST\n",
        encoding="utf-8",
    )
    runner = RecordingRunner()

    # Without the file extension of a playlist ffprobe knows no format for it: invalid data.
    assert look(playlist, [500, 1500], runner).data == {"frames": 0}
    assert runner.tools() == ["ffprobe"]


@needs_ffmpeg
def test_the_tools_read_local_video_files_only_and_never_ask(tmp_path: Path) -> None:
    runner = RecordingRunner()

    look(four_colours(tmp_path / "input"), [500, 1500], runner)

    assert runner.tools() == ["ffprobe", "ffmpeg"]
    for completed in runner.done:
        argv = completed.args
        assert argv[argv.index("-protocol_whitelist") + 1] == "file"
        assert argv[argv.index("-format_whitelist") + 1] == "mov,matroska"
    assert "-nostdin" in runner.done[-1].args


@pytest.mark.parametrize(
    "at_ms",
    [
        None, 500, "500,1500", [], [500], [1, 2, 3, 4, 5, 6, 7],
        [500, 500], [1500, 500], [-1, 500], [500, 60_001],
        [500, 1500.0], [500, "1500"], [False, True], [500, None],
    ],
)  # fmt: skip
def test_the_times_are_two_to_six_rising_whole_numbers(at_ms: Any) -> None:
    runner = FakeTools()

    with pytest.raises(PermanentError) as failed:
        look(Path("clip"), at_ms, runner)

    assert failed.value.code == "contract_violation"
    assert "atMs" in failed.value.message
    assert runner.ran == []


@pytest.mark.parametrize("keys", [[], ["media"], ["video", "media"]])
def test_it_takes_exactly_one_video(keys: list[str]) -> None:
    job = MediaJob.model_validate(job_body(capability="clip_frames", params={"atMs": [1, 2]}))
    runner = FakeTools()

    with pytest.raises(PermanentError) as failed:
        clip_frames.handle(job, {key: Path(key) for key in keys}, runner)

    assert failed.value.code == "contract_violation"
    assert runner.ran == []
