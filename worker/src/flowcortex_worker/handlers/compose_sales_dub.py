"""`compose_sales_dub`: the original picture, separated music, Vietnamese voice and subtitles.

Each voiced line is located inside the single voice file (`align`), sped up by at most
`MAX_SPEEDUP` when it overruns its segment, cut with a short fade at the next segment's start
when it still does not fit, and placed at its segment's start. The music is lowered while a
voice plays. A non-vertical picture is centred in a 1080x1920 frame over a blurred copy of
itself. With no voiced line, the result is the picture and the music alone: no subtitles and
no AI label.
"""

from __future__ import annotations

import itertools
import json
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from ..contracts.media_job import MediaJob
from ..errors import PermanentError
from ..runtime import ProcessRunner
from . import HandlerOutcome, OutputFile, align, probe
from .align_audio import MAX_SPEEDUP

OUTPUT_NAME = "dubbed.mp4"
OUTPUT_MIME = "video/mp4"
DEFAULT_LABEL = "Lồng tiếng AI"
MAX_LABEL_CHARS = 64
FADE_OUT_MS = 50
# -12 dB, the level Master picked from the listening samples.
MUSIC_UNDER_VOICE = 0.2512
FRAME_WIDTH = 1080
FRAME_HEIGHT = 1920
SAMPLE_RATE = 48000
FONT = "DejaVu Sans"


@dataclass(frozen=True)
class Line:
    index: int
    start_ms: int
    end_ms: int
    vi: str


@dataclass(frozen=True)
class Placement:
    """A line's voice: `span` of the voice file, played at `start_ms` for `length_ms`."""

    line: Line
    span: align.Span
    tempo: float
    length_ms: int
    cut: bool

    @property
    def start_ms(self) -> int:
        return self.line.start_ms


@dataclass(frozen=True)
class Geometry:
    width: int
    height: int
    duration_ms: int

    @property
    def vertical(self) -> bool:
        return self.height > self.width

    @property
    def frame(self) -> tuple[int, int]:
        if self.vertical:
            return self.width - self.width % 2, self.height - self.height % 2
        return FRAME_WIDTH, FRAME_HEIGHT


def handle(job: MediaJob, inputs: Mapping[str, Path], processes: ProcessRunner) -> HandlerOutcome:
    label = _label(job.params)
    for key in ("media", "music", "manifest"):
        if key not in inputs:
            raise PermanentError(
                "contract_violation", f"compose_sales_dub needs an input with key {key!r}"
            )
    media, music = inputs["media"], inputs["music"]
    lines = [line for line in read_manifest(inputs["manifest"]) if line.vi.strip()]
    voice = inputs.get("voice")
    if lines and voice is None:
        raise PermanentError(
            "contract_violation", "the manifest lists voiced lines but no 'voice' input was given"
        )

    geometry = _geometry(media, processes)
    if any(line.start_ms >= geometry.duration_ms for line in lines):
        raise PermanentError("contract_violation", "a manifest line starts after the video ends")
    placements: list[Placement] = []
    if lines and voice is not None:
        spans = align.locate(voice, [line.vi for line in lines], processes)
        placements = plan(lines, spans, geometry.duration_ms)
    processes.check()

    workdir = media.parent
    subtitles = workdir / "dub.ass"
    label_file = workdir / "label.txt"
    if placements:
        subtitles.write_text(ass_document(lines, geometry.frame), encoding="utf-8")
        label_file.write_text(label, encoding="utf-8")
    output = workdir / OUTPUT_NAME
    argv = ffmpeg_command(
        media=media,
        music=music,
        voice=voice if placements else None,
        output=output,
        graph=filter_graph(geometry, placements, subtitles, label_file),
        duration_ms=geometry.duration_ms,
    )
    completed = processes.run(argv)
    if completed.returncode != 0 or not output.is_file() or output.stat().st_size == 0:
        output.unlink(missing_ok=True)
        raise PermanentError("compose_failed", "ffmpeg could not build the dubbed video")

    width, height = geometry.frame
    return HandlerOutcome(
        data={
            "width": width,
            "height": height,
            "durationMs": geometry.duration_ms,
            "voicedLines": len(placements),
            "spedUpLines": sum(1 for p in placements if p.tempo > 1.0),
            "cutLines": sum(1 for p in placements if p.cut),
        },
        files=[OutputFile(OUTPUT_NAME, OUTPUT_MIME, output)],
    )


def read_manifest(path: Path) -> list[Line]:
    """The manifest's lines, checked for the shape `tts` writes: ascending, non-overlapping."""
    try:
        document = json.loads(path.read_text(encoding="utf-8"))
        raw = document["segments"]
        if not isinstance(raw, list):
            raise TypeError
        lines = [_line(item) for item in raw]
    except (ValueError, KeyError, TypeError, UnicodeDecodeError):
        raise PermanentError(
            "contract_violation", "voice-manifest.json is not a segment manifest"
        ) from None
    for before, after in itertools.pairwise(lines):
        if after.start_ms < before.end_ms:
            raise PermanentError(
                "contract_violation", "voice-manifest.json segments overlap or are out of order"
            )
    return lines


def _line(item: Any) -> Line:
    index, start, end, vi = item["index"], item["startMs"], item["endMs"], item["vi"]
    for value in (index, start, end):
        if isinstance(value, bool) or not isinstance(value, int):
            raise TypeError
    if not isinstance(vi, str) or start < 0 or end <= start:
        raise ValueError
    return Line(index, start, end, vi)


def plan(lines: Sequence[Line], spans: Sequence[align.Span], clip_ms: int) -> list[Placement]:
    """Fits each located voice span into its segment.

    A span longer than its segment is sped up, by at most `MAX_SPEEDUP`; whatever still runs
    past the next segment's start (the clip's end for the last line) is cut there.
    """
    placements = []
    for i, (line, span) in enumerate(zip(lines, spans, strict=True)):
        slot = line.end_ms - line.start_ms
        tempo = 1.0 if span.duration_ms <= slot else min(span.duration_ms / slot, MAX_SPEEDUP)
        played = round(span.duration_ms / tempo)
        limit = lines[i + 1].start_ms if i + 1 < len(lines) else clip_ms
        room = limit - line.start_ms
        placements.append(Placement(line, span, tempo, min(played, room), played > room))
    return placements


def filter_graph(
    geometry: Geometry, placements: Sequence[Placement], subtitles: Path, label: Path
) -> str:
    width, height = geometry.frame
    if geometry.vertical:
        video = f"[0:v]scale={width}:{height},setsar=1"
    else:
        video = (
            "[0:v]split[bgsrc][fgsrc];"
            f"[bgsrc]scale={width}:{height}:force_original_aspect_ratio=increase,"
            f"crop={width}:{height},boxblur=20:2[bg];"
            f"[fgsrc]scale={width}:-2[fg];"
            "[bg][fg]overlay=(W-w)/2:(H-h)/2,setsar=1"
        )
    if placements:
        scale = width / FRAME_WIDTH
        video += (
            f",subtitles=filename={_escape(str(subtitles))}"
            f",drawtext=textfile={_escape(str(label))}:expansion=none"
            f":font={_escape(FONT)}:fontsize={round(40 * scale)}:fontcolor=white@0.85"
            f":x=w-tw-{round(40 * scale)}:y={round(60 * scale)}"
            f":box=1:boxcolor=black@0.35:boxborderw={round(12 * scale)}"
        )
    graph = [f"{video}[vout]"]

    if not placements:
        graph.append(f"[1:a]aresample={SAMPLE_RATE},apad[aout]")
        return ";".join(graph)

    ducked = "+".join(
        f"between(t,{p.start_ms / 1000:.3f},{(p.start_ms + p.length_ms) / 1000:.3f})"
        for p in placements
    )
    graph.append(
        f"[1:a]aresample={SAMPLE_RATE},apad,"
        f"volume='if({ducked},{MUSIC_UNDER_VOICE},1)':eval=frame[music]"
    )
    copies = "".join(f"[copy{i}]" for i in range(len(placements)))
    graph.append(f"[2:a]asplit={len(placements)}{copies}")
    for i, p in enumerate(placements):
        chain = [
            f"atrim=start={p.span.start_ms / 1000:.3f}:end={p.span.end_ms / 1000:.3f}",
            "asetpts=PTS-STARTPTS",
        ]
        if p.tempo > 1.0:
            chain.append(f"atempo={p.tempo:.4f}")
        if p.cut:
            fade = min(FADE_OUT_MS, p.length_ms)
            chain.append(f"atrim=duration={p.length_ms / 1000:.3f}")
            chain.append(f"afade=t=out:st={(p.length_ms - fade) / 1000:.3f}:d={fade / 1000:.3f}")
        chain.append(f"aresample={SAMPLE_RATE}")
        chain.append(f"adelay={p.start_ms}:all=1")
        graph.append(f"[copy{i}]{','.join(chain)}[voice{i}]")
    voices = "".join(f"[voice{i}]" for i in range(len(placements)))
    graph.append(f"{voices}amix=inputs={len(placements)}:normalize=0[voices]")
    graph.append("[music][voices]amix=inputs=2:normalize=0:duration=first[aout]")
    return ";".join(graph)


def ffmpeg_command(
    *, media: Path, music: Path, voice: Path | None, output: Path, graph: str, duration_ms: int
) -> list[str]:
    argv = ["ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y"]
    for source in (media, music, *([voice] if voice is not None else [])):
        argv += ["-protocol_whitelist", "file", "-i", str(source)]
    return [
        *argv,
        "-filter_complex", graph,
        "-map", "[vout]", "-map", "[aout]",
        "-t", f"{duration_ms / 1000:.3f}",
        "-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p",
        "-c:a", "aac", "-b:a", "160k", "-ar", str(SAMPLE_RATE),
        "-movflags", "+faststart",
        str(output),
    ]  # fmt: skip


def ass_document(lines: Sequence[Line], frame: tuple[int, int]) -> str:
    """Subtitles shown from each segment's start to its end, sized for the output frame."""
    width, height = frame
    scale = width / FRAME_WIDTH
    events = "\n".join(
        f"Dialogue: 0,{_ass_time(line.start_ms)},{_ass_time(line.end_ms)},Default,,0,0,0,,"
        f"{_ass_text(line.vi)}"
        for line in lines
    )
    return (
        "[Script Info]\nScriptType: v4.00+\nWrapStyle: 0\n"
        f"PlayResX: {width}\nPlayResY: {height}\n\n"
        "[V4+ Styles]\n"
        "Format: Name, Fontname, Fontsize, PrimaryColour, OutlineColour, BackColour, Bold, "
        "Italic, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV\n"
        f"Style: Default,{FONT},{round(58 * scale)},&H00FFFFFF,&H00000000,&H64000000,1,0,1,"
        f"{round(4 * scale)},0,2,{round(60 * scale)},{round(60 * scale)},{round(260 * scale)}\n\n"
        "[Events]\n"
        "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
        f"{events}\n"
    )


def _ass_time(ms: int) -> str:
    centis = ms // 10
    hours, minutes = centis // 360000, centis // 6000 % 60
    return f"{hours}:{minutes:02d}:{centis // 100 % 60:02d}.{centis % 100:02d}"


def _ass_text(text: str) -> str:
    # Braces open an override block and a backslash starts a tag (\N, \h): neither may come
    # from the line's text. The word joiner keeps a backslash visible but inert.
    flat = " ".join(text.split())
    return flat.replace("\\", "\\⁠").replace("{", "\\{").replace("}", "\\}")


def _escape(value: str) -> str:
    """Quotes a value for a filter option inside a -filter_complex graph (two escaping levels)."""
    option = value.replace("\\", "\\\\").replace("'", "\\'").replace(":", "\\:")
    for special in ("\\", "'", "[", "]", ",", ";"):
        option = option.replace(special, "\\" + special)
    return option


def _label(params: Mapping[str, Any]) -> str:
    label = params.get("label", DEFAULT_LABEL)
    if (
        not isinstance(label, str)
        or not label.strip()
        or len(label) > MAX_LABEL_CHARS
        or "\n" in label
        or "\r" in label
    ):
        raise PermanentError(
            "contract_violation",
            f"compose_sales_dub param 'label' must be one line of 1-{MAX_LABEL_CHARS} characters",
        )
    return label


def _geometry(media: Path, processes: ProcessRunner) -> Geometry:
    completed = processes.run(
        [
            "ffprobe", "-v", "error", "-protocol_whitelist", "file",
            "-print_format", "json", "-show_format", "-show_streams", str(media),
        ]
    )  # fmt: skip
    if completed.returncode != 0:
        raise PermanentError("compose_failed", "the source video could not be read")
    try:
        report = json.loads(completed.stdout)
    except ValueError:
        raise PermanentError("compose_failed", "the source video could not be read") from None
    summary = probe.summarize(report)
    width, height, duration = summary["width"], summary["height"], summary["durationMs"]
    if not width or not height or not duration:
        raise PermanentError("compose_failed", "the source video has no picture or duration")
    if _quarter_turn(report):
        width, height = height, width
    return Geometry(int(width), int(height), int(duration))


def _quarter_turn(report: Mapping[str, Any]) -> bool:
    """A phone video stored sideways is shown turned; ffmpeg turns it while decoding."""
    for stream in report.get("streams") or []:
        if stream.get("codec_type") != "video":
            continue
        for side in stream.get("side_data_list") or []:
            rotation = side.get("rotation")
            if isinstance(rotation, int | float) and abs(int(rotation)) % 180 == 90:
                return True
        rotate = (stream.get("tags") or {}).get("rotate")
        if rotate is not None and str(rotate).lstrip("-").isdigit():
            return abs(int(rotate)) % 180 == 90
        return False
    return False
