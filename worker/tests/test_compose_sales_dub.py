"""`compose_sales_dub` builds the dubbed MP4 from the picture, music, voice and manifest."""

from __future__ import annotations

import json
import re
import subprocess
from pathlib import Path
from typing import Any

import pytest
from conftest import FakeRecogniser, job_body

from flowcortex_worker.contracts.media_job import MediaJob
from flowcortex_worker.errors import PermanentError
from flowcortex_worker.handlers import compose_sales_dub, separate_audio
from flowcortex_worker.handlers.align import Span
from flowcortex_worker.handlers.compose_sales_dub import Geometry, Line

CLIP_SECONDS = 4


def ffmpeg(*args: str) -> None:
    subprocess.run(["ffmpeg", "-v", "error", "-y", *args], check=True)


def make_video(path: Path, width: int, height: int) -> Path:
    ffmpeg(
        "-f", "lavfi", "-i", f"testsrc=duration={CLIP_SECONDS}:size={width}x{height}:rate=25",
        "-f", "lavfi", "-i", f"sine=duration={CLIP_SECONDS}",
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest",
        "-f", "mp4", str(path),
    )  # fmt: skip
    return path


def make_music(path: Path, expression: str = "0") -> Path:
    """The no_vocals stem as `separate_audio` encodes it: stereo AAC in an MP4 container."""
    ffmpeg(
        "-f", "lavfi", "-i", f"aevalsrc={expression}:s={separate_audio.RATE}:d={CLIP_SECONDS}",
        "-ac", str(separate_audio.CHANNELS), "-c:a", "aac", "-b:a", separate_audio.M4A_BITRATE,
        "-movflags", "+faststart", "-f", "mp4", str(path),
    )  # fmt: skip
    return path


def make_voice(path: Path, *spoken: tuple[float, float]) -> Path:
    """A 24 kHz voice file that sounds a tone in each `(start, end)` second range."""
    ranges = "+".join(f"between(t,{a},{b})" for a, b in spoken)
    ffmpeg(
        "-f", "lavfi", "-i", f"aevalsrc='if({ranges},0.5*sin(2*PI*440*t),0)':s=24000:d=6",
        "-c:a", "pcm_s16le", "-f", "wav", str(path),
    )  # fmt: skip
    return path


def write_manifest(path: Path, *lines: tuple[int, int, str]) -> Path:
    segments = [
        {"index": i + 1, "startMs": start, "endMs": end, "vi": vi}
        for i, (start, end, vi) in enumerate(lines)
    ]
    path.write_text(
        json.dumps({"voice": "Kore", "model": "tts", "segments": segments}), encoding="utf-8"
    )
    return path


def heard(*words: tuple[float, float, str]) -> dict[str, Any]:
    return {"words": [{"start": a, "end": b, "word": w} for a, b, w in words]}


def job(**params: Any) -> MediaJob:
    return MediaJob.model_validate(job_body(capability="compose_sales_dub", params=params))


def stream_info(path: Path) -> dict[str, Any]:
    out = subprocess.run(
        ["ffprobe", "-v", "error", "-print_format", "json", "-show_format", "-show_streams",
         str(path)],
        check=True, capture_output=True,
    ).stdout  # fmt: skip
    report: dict[str, Any] = json.loads(out)
    return report


def sounding_ranges(path: Path) -> list[tuple[float, float]]:
    """The ranges of `path`'s audio louder than -40 dB, from ffmpeg's silencedetect."""
    log = subprocess.run(
        ["ffmpeg", "-v", "info", "-i", str(path), "-af", "silencedetect=noise=-40dB:d=0.1",
         "-f", "null", "-"],
        check=True, capture_output=True,
    ).stderr.decode()  # fmt: skip
    starts = [float(x) for x in re.findall(r"silence_start: (-?[\d.]+)", log)]
    ends = [float(x) for x in re.findall(r"silence_end: ([\d.]+)", log)]
    return list(zip(ends, starts[1:], strict=False))


def mean_volume(path: Path) -> float:
    log = subprocess.run(
        ["ffmpeg", "-v", "info", "-i", str(path), "-af", "volumedetect", "-f", "null", "-"],
        check=True, capture_output=True,
    ).stderr.decode()  # fmt: skip
    return float(re.findall(r"mean_volume: (-?[\d.]+) dB", log)[0])


def composed_graphs(recogniser: FakeRecogniser) -> list[str]:
    return [
        argv[argv.index("-filter_complex") + 1]
        for argv in recogniser.ran_ffmpeg()
        if "-filter_complex" in argv
    ]


@pytest.fixture
def inputs(tmp_path: Path) -> dict[str, Path]:
    """One input per key, each in its own directory like the worker's downloads."""
    paths = {}
    for key in ("media", "music", "voice", "manifest"):
        (tmp_path / key).mkdir()
        paths[key] = tmp_path / key / "input"
    return paths


def two_lines(inputs: dict[str, Path], width: int, height: int) -> FakeRecogniser:
    make_video(inputs["media"], width, height)
    make_music(inputs["music"])
    make_voice(inputs["voice"], (0.5, 1.5), (2.5, 3.0))
    write_manifest(inputs["manifest"], (1000, 2200, "một hai"), (2500, 3500, "ba bốn"))
    return FakeRecogniser(heard((0.5, 1.5, "một hai"), (2.5, 3.0, "ba bốn")))


def test_a_vertical_clip_keeps_its_frame(inputs: dict[str, Path]) -> None:
    recogniser = two_lines(inputs, 360, 640)

    outcome = compose_sales_dub.handle(job(), inputs, recogniser)

    [output] = outcome.files
    assert (output.name, output.mime) == ("dubbed.mp4", "video/mp4")
    assert isinstance(output.body, Path)
    report = stream_info(output.body)
    video = next(s for s in report["streams"] if s["codec_type"] == "video")
    assert (video["width"], video["height"]) == (360, 640)
    assert abs(float(report["format"]["duration"]) - CLIP_SECONDS) <= 0.1
    assert outcome.data == {
        "width": 360,
        "height": 640,
        "durationMs": outcome.data["durationMs"],
        "voicedLines": 2,
        "spedUpLines": 0,
        "cutLines": 0,
    }
    [graph] = composed_graphs(recogniser)
    assert "subtitles=" in graph and "drawtext=" in graph


def test_a_horizontal_clip_is_centred_in_a_vertical_frame(inputs: dict[str, Path]) -> None:
    recogniser = two_lines(inputs, 640, 360)

    outcome = compose_sales_dub.handle(job(), inputs, recogniser)

    assert isinstance(outcome.files[0].body, Path)
    video = next(
        s for s in stream_info(outcome.files[0].body)["streams"] if s["codec_type"] == "video"
    )
    assert (video["width"], video["height"]) == (1080, 1920)
    [graph] = composed_graphs(recogniser)
    # The picture is scaled to the frame's width, never cropped; only the blurred copy is.
    assert "[fgsrc]scale=1080:-2[fg]" in graph
    assert "boxblur" in graph


def test_each_line_is_placed_at_its_segment_start(inputs: dict[str, Path]) -> None:
    recogniser = two_lines(inputs, 360, 640)

    outcome = compose_sales_dub.handle(job(), inputs, recogniser)

    assert isinstance(outcome.files[0].body, Path)
    first, second = sounding_ranges(outcome.files[0].body)
    assert abs(first[0] - 1.0) <= 0.06 and abs(first[1] - 2.0) <= 0.06
    assert abs(second[0] - 2.5) <= 0.06 and abs(second[1] - 3.0) <= 0.06


def test_a_line_that_fits_is_placed_unchanged() -> None:
    [placement] = compose_sales_dub.plan([Line(2, 5000, 9800, "x")], [Span(8420, 11080)], 12000)

    assert (placement.start_ms, placement.tempo, placement.length_ms) == (5000, 1.0, 2660)
    assert not placement.cut


def test_an_overrun_is_sped_up_at_most_one_and_a_half_times_then_cut_with_a_fade() -> None:
    lines = [Line(1, 0, 2000, "a"), Line(2, 2500, 3000, "b"), Line(3, 3000, 3500, "c")]
    spans = [Span(0, 4000), Span(5000, 5600), Span(6000, 6400)]

    slow, mild, fits = compose_sales_dub.plan(lines, spans, 10000)

    assert slow.tempo == 1.5
    assert (slow.length_ms, slow.cut) == (2500, True)
    assert (mild.tempo, mild.length_ms, mild.cut) == (1.2, 500, False)
    assert (fits.tempo, fits.cut) == (1.0, False)
    graph = compose_sales_dub.filter_graph(
        Geometry(360, 640, 10000), [slow], Path("/tmp/dub.ass"), Path("/tmp/label.txt")
    )
    assert "atempo=1.5000,atrim=duration=2.500,afade=t=out:st=2.450:d=0.050" in graph


def test_an_empty_line_gets_no_voice_and_no_subtitle(inputs: dict[str, Path]) -> None:
    make_video(inputs["media"], 360, 640)
    make_music(inputs["music"])
    make_voice(inputs["voice"], (0.5, 1.5))
    write_manifest(inputs["manifest"], (1000, 2200, "một hai"), (2500, 3500, "  "))
    recogniser = FakeRecogniser(heard((0.5, 1.5, "một hai")))

    outcome = compose_sales_dub.handle(job(), inputs, recogniser)

    assert outcome.data["voicedLines"] == 1
    subtitles = (inputs["media"].parent / "dub.ass").read_text(encoding="utf-8")
    assert subtitles.count("Dialogue:") == 1
    assert isinstance(outcome.files[0].body, Path)
    assert len(sounding_ranges(outcome.files[0].body)) == 1


def test_no_lines_and_no_voice_keep_the_music_at_full_level(inputs: dict[str, Path]) -> None:
    make_video(inputs["media"], 360, 640)
    make_music(inputs["music"], "0.3*sin(2*PI*220*t)")
    write_manifest(inputs["manifest"])
    del inputs["voice"]
    recogniser = FakeRecogniser()

    outcome = compose_sales_dub.handle(job(), inputs, recogniser)

    assert outcome.data["voicedLines"] == 0
    assert recogniser.ran_speech() == []
    [graph] = composed_graphs(recogniser)
    assert "subtitles" not in graph and "drawtext" not in graph and "volume" not in graph
    assert isinstance(outcome.files[0].body, Path)
    assert abs(mean_volume(outcome.files[0].body) - mean_volume(inputs["music"])) <= 1.0


@pytest.mark.parametrize("missing", ["manifest", "voice", "music", "media"])
def test_a_missing_input_is_a_contract_violation(inputs: dict[str, Path], missing: str) -> None:
    two_lines(inputs, 360, 640)
    del inputs[missing]

    with pytest.raises(PermanentError) as failed:
        compose_sales_dub.handle(job(), inputs, FakeRecogniser())

    assert failed.value.code == "contract_violation"


def test_a_line_the_voice_skipped_fails_alignment_and_builds_nothing(
    inputs: dict[str, Path],
) -> None:
    two_lines(inputs, 360, 640)
    recogniser = FakeRecogniser(heard((0.5, 1.5, "một hai")))

    with pytest.raises(PermanentError) as failed:
        compose_sales_dub.handle(job(), inputs, recogniser)

    assert failed.value.code == "voice_alignment_failed"
    assert composed_graphs(recogniser) == []
    assert not (inputs["media"].parent / "dubbed.mp4").exists()


def test_an_ffmpeg_failure_is_compose_failed(inputs: dict[str, Path]) -> None:
    recogniser = two_lines(inputs, 360, 640)
    inputs["music"].write_text("not audio")

    with pytest.raises(PermanentError) as failed:
        compose_sales_dub.handle(job(), inputs, recogniser)

    assert failed.value.code == "compose_failed"
    assert not (inputs["media"].parent / "dubbed.mp4").exists()


@pytest.mark.parametrize(
    "manifest",
    [
        "not json",
        json.dumps({"segments": [{"index": 1, "startMs": 900, "endMs": 800, "vi": "a"}]}),
        json.dumps({"segments": [{"index": 1, "startMs": 0, "endMs": 900, "vi": "a"},
                                 {"index": 2, "startMs": 800, "endMs": 1200, "vi": "b"}]}),
    ],
)  # fmt: skip
def test_a_malformed_manifest_is_a_contract_violation(
    inputs: dict[str, Path], manifest: str
) -> None:
    two_lines(inputs, 360, 640)
    inputs["manifest"].write_text(manifest)

    with pytest.raises(PermanentError) as failed:
        compose_sales_dub.handle(job(), inputs, FakeRecogniser())

    assert failed.value.code == "contract_violation"


def test_the_label_is_a_param_and_braces_in_a_line_stay_text() -> None:
    document = compose_sales_dub.ass_document([Line(1, 0, 1500, "a {\\b1} b")], (1080, 1920))

    # U+2060, the word joiner, keeps the backslash visible but inert.
    expected = "Dialogue: 0,0:00:00.00,0:00:01.50,Default,,0,0,0,,a \\{\\\u2060b1\\} b"
    assert expected in document
    with pytest.raises(PermanentError) as failed:
        compose_sales_dub.handle(job(label=""), {}, FakeRecogniser())
    assert failed.value.code == "contract_violation"
