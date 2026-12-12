"""Voiceover stem timing, music ducking, 2-pass loudnorm and ebur128 verification."""

from __future__ import annotations

import json
import math
import re
import subprocess
from collections.abc import Mapping, Sequence
from pathlib import Path
from typing import Any

from ..errors import PermanentError, TransientError
from ..render.mix import parse_loudnorm
from ..runtime import ProcessRunner
from ..video_analysis.streams import last_line

MAX_TEMPO = 1.25
DEFAULT_LUFS = -14.0
DEFAULT_TP = -1.0
NORM_TP = -1.5
LUFS_TOL = 0.5

_I_RE = re.compile(r"I:\s+(-?[\d.]+|-?inf)\s+LUFS")
_TP_RE = re.compile(r"Peak:\s+(-?[\d.]+|-?inf)\s+dBFS")


def run_ff(
    args: Sequence[str], processes: ProcessRunner, what: str
) -> subprocess.CompletedProcess[bytes]:
    completed = processes.run(
        ["ffmpeg", "-nostdin", "-y", "-v", "error", "-threads", "4", *args]
    )
    if completed.returncode < 0:
        raise TransientError(f"bot_compose: {what} ended by signal {-completed.returncode}")
    if completed.returncode != 0:
        raise PermanentError(
            "compose_failed",
            f"bot_compose: {what} failed ({completed.returncode}): {last_line(completed.stderr)}",
        )
    return completed


def probe_media(path: Path, processes: ProcessRunner) -> dict[str, Any]:
    completed = processes.run(
        [
            "ffprobe", "-v", "error", "-protocol_whitelist", "file",
            "-show_format", "-show_streams", "-of", "json", str(path),
        ]
    )  # fmt: skip
    if completed.returncode < 0:
        raise TransientError(f"bot_compose: ffprobe ended by signal {-completed.returncode}")
    if completed.returncode != 0:
        raise PermanentError(
            "probe_failed", f"bot_compose: ffprobe failed: {last_line(completed.stderr)}"
        )
    try:
        doc = json.loads(completed.stdout)
    except ValueError as exc:
        raise PermanentError("probe_failed", "bot_compose: ffprobe returned invalid JSON") from exc
    if not isinstance(doc, dict):
        raise PermanentError("probe_failed", "bot_compose: ffprobe report is not an object")

    streams = [s for s in doc.get("streams") or [] if isinstance(s, dict)]
    fmt = doc.get("format") or {}
    try:
        duration_sec = float(fmt.get("duration") or 0.0)
    except (TypeError, ValueError):
        duration_sec = 0.0
    out: dict[str, Any] = {"durationSec": duration_sec}

    video = next((s for s in streams if s.get("codec_type") == "video"), None)
    audio = next((s for s in streams if s.get("codec_type") == "audio"), None)
    if video is not None:
        raw_rate = str(video.get("avg_frame_rate") or "0/1")
        num_s, _, den_s = raw_rate.partition("/")
        try:
            num, den = float(num_s), float(den_s or 1.0)
            fps = num / den if den > 0 else 0.0
        except ValueError:
            fps = 0.0
        out.update(
            width=video.get("width"),
            height=video.get("height"),
            fps=round(fps, 3),
            vcodec=video.get("codec_name"),
            pixFmt=video.get("pix_fmt"),
        )
    if audio is not None:
        out["acodec"] = audio.get("codec_name")
    return out


def voice_stem(
    lines: Sequence[Mapping[str, Any]],
    total_s: float,
    out: Path,
    processes: ProcessRunner,
) -> list[dict[str, Any]]:
    facts: list[dict[str, Any]] = []
    args: list[str] = []
    filters: list[str] = []
    for idx, line in enumerate(lines):
        wav = Path(line["wav"])
        dur = float(probe_media(wav, processes)["durationSec"])
        if dur <= 0:
            raise PermanentError(
                "input_rejected", f"bot_compose: voiceOver {line['id']} audio has no duration"
            )
        start = float(line["start"])
        end = float(line["end"])
        window = max(end - start, 0.1)
        tempo = min(max(dur / window, 1.0), MAX_TEMPO)
        eff = dur / tempo
        facts.append(
            {
                "id": line["id"],
                "ttsSec": round(dur, 2),
                "windowSec": round(window, 2),
                "tempo": round(tempo, 3),
                "startSec": start,
                "endSec": round(start + eff, 2),
                "overrun": eff > window + 0.05,
            }
        )
        delay_ms = int(start * 1000)
        args += ["-protocol_whitelist", "file", "-i", str(wav)]
        filters.append(
            f"[{idx}:a]aresample=48000,aformat=channel_layouts=mono,"
            f"atempo={tempo:.4f},asetpts=N/SR/TB,adelay={delay_ms}|{delay_ms}[v{idx}]"
        )

    if not lines:
        run_ff(
            [
                "-f", "lavfi", "-i", "anullsrc=r=48000:cl=mono",
                "-t", f"{total_s:.3f}", "-c:a", "pcm_f32le", str(out),
            ],
            processes,
            "silent voice stem",
        )  # fmt: skip
        return facts

    if len(lines) == 1:
        filters.append(f"[v0]apad,atrim=0:{total_s:.3f}[a]")
    else:
        labels = "".join(f"[v{i}]" for i in range(len(lines)))
        filters.append(
            f"{labels}amix=inputs={len(lines)}:normalize=0:dropout_transition=0,"
            f"apad,atrim=0:{total_s:.3f}[a]"
        )
    run_ff(
        [
            *args, "-filter_complex", ";".join(filters),
            "-map", "[a]", "-ar", "48000", "-ac", "1", "-c:a", "pcm_f32le", str(out),
        ],
        processes,
        "voice stem mix",
    )  # fmt: skip
    return facts


def music_pad(total_s: float, out: Path, processes: ProcessRunner, db: float = -20.0) -> None:
    expr = (
        "0.20*sin(2*PI*110*t)+0.14*sin(2*PI*164.81*t)+0.11*sin(2*PI*220*t)"
        "+0.07*sin(2*PI*277.18*t)*(0.65+0.35*sin(2*PI*0.11*t))"
    )
    fade_out = max(total_s - 1.5, 0.0)
    run_ff(
        [
            "-f", "lavfi", "-i", f"aevalsrc='{expr}':s=48000:d={total_s:.3f}",
            "-af",
            f"lowpass=f=1400,volume={db}dB,afade=t=in:d=1.5,afade=t=out:st={fade_out:.3f}:d=1.5",
            "-ac", "1", "-c:a", "pcm_f32le", str(out),
        ],
        processes,
        "music pad",
    )  # fmt: skip


def music_from_file(
    path: Path, total_s: float, out: Path, processes: ProcessRunner, db: float = -20.0
) -> None:
    fade_out = max(total_s - 1.5, 0.0)
    run_ff(
        [
            "-stream_loop", "-1", "-protocol_whitelist", "file", "-i", str(path),
            "-t", f"{total_s:.3f}",
            "-af",
            f"aresample=48000,aformat=channel_layouts=mono,volume={db}dB,"
            f"afade=t=in:d=1.5,afade=t=out:st={fade_out:.3f}:d=1.5",
            "-c:a", "pcm_f32le", str(out),
        ],
        processes,
        "music bed",
    )  # fmt: skip


def duck(music_wav: Path, voice_wav: Path, out: Path, processes: ProcessRunner) -> None:
    run_ff(
        [
            "-protocol_whitelist", "file", "-i", str(music_wav),
            "-protocol_whitelist", "file", "-i", str(voice_wav),
            "-filter_complex",
            "[0:a][1:a]sidechaincompress=threshold=0.02:ratio=12:attack=15:release=400:makeup=1[d]",
            "-map", "[d]", "-ar", "48000", "-ac", "1", "-c:a", "pcm_f32le", str(out),
        ],
        processes,
        "music ducking",
    )  # fmt: skip


def mix(voice_wav: Path, music_wav: Path, out: Path, processes: ProcessRunner) -> None:
    run_ff(
        [
            "-protocol_whitelist", "file", "-i", str(voice_wav),
            "-protocol_whitelist", "file", "-i", str(music_wav),
            "-filter_complex", "[0:a][1:a]amix=inputs=2:normalize=0[m]",
            "-map", "[m]", "-ar", "48000", "-c:a", "pcm_f32le", str(out),
        ],
        processes,
        "audio mix",
    )  # fmt: skip


def loudnorm_two_pass(
    src: Path, out: Path, target: float, tp: float, processes: ProcessRunner
) -> None:
    completed = processes.run(
        [
            "ffmpeg", "-nostdin", "-hide_banner", "-protocol_whitelist", "file",
            "-i", str(src), "-af", f"loudnorm=I={target}:TP={tp}:LRA=11:print_format=json",
            "-f", "null", "-",
        ]
    )  # fmt: skip
    if completed.returncode < 0:
        raise TransientError(
            f"bot_compose: loudnorm analysis ended by signal {-completed.returncode}"
        )
    if completed.returncode != 0:
        raise PermanentError(
            "audio_mix_failed",
            f"bot_compose: loudnorm analysis failed: {last_line(completed.stderr)}",
        )
    try:
        measured = parse_loudnorm(completed.stderr.decode("utf-8", "replace"))
        input_i = float(measured["input_i"])
        if math.isfinite(input_i):
            for key in ("input_tp", "input_lra", "input_thresh", "target_offset"):
                if measured[key] is None:
                    raise ValueError(f"missing {key}")
            af = (
                f"loudnorm=I={target}:TP={tp}:LRA=11:measured_I={measured['input_i']}"
                f":measured_TP={measured['input_tp']}:measured_LRA={measured['input_lra']}"
                f":measured_thresh={measured['input_thresh']}:offset={measured['target_offset']}"
                ":linear=true"
            )
        else:
            af = ""
    except (KeyError, TypeError, ValueError) as exc:
        raise PermanentError(
            "compose_failed", f"bot_compose: unreadable loudnorm analysis: {exc}"
        ) from exc

    if not af:
        run_ff(
            [
                "-protocol_whitelist", "file", "-i", str(src),
                "-ar", "48000", "-ac", "2", "-c:a", "pcm_f32le", str(out),
            ],
            processes,
            "silent audio pass-through",
        )  # fmt: skip
        return

    run_ff(
        [
            "-protocol_whitelist", "file", "-i", str(src),
            "-af", af, "-ar", "48000", "-ac", "2", "-c:a", "pcm_f32le", str(out),
        ],
        processes,
        "loudnorm pass 2",
    )  # fmt: skip


def measure_loudness(path: Path, processes: ProcessRunner) -> tuple[float | None, float | None]:
    completed = processes.run(
        [
            "ffmpeg", "-nostdin", "-hide_banner", "-nostats",
            "-protocol_whitelist", "file", "-i", str(path), "-vn",
            "-af", "ebur128=peak=true:framelog=quiet", "-f", "null", "-",
        ]
    )  # fmt: skip
    if completed.returncode < 0:
        raise TransientError(
            f"bot_compose: loudness measure ended by signal {-completed.returncode}"
        )
    if completed.returncode != 0:
        raise PermanentError(
            "audio_mix_failed",
            f"bot_compose: loudness measure failed: {last_line(completed.stderr)}",
        )
    stderr_text = completed.stderr.decode("utf-8", "replace")
    summary = stderr_text.rpartition("Summary:")[2]
    i_match = _I_RE.search(summary)
    tp_match = _TP_RE.search(summary)

    def _num(match: re.Match[str] | None) -> float | None:
        if match is None or match.group(1).endswith("inf"):
            return None
        return float(match.group(1))

    lufs = _num(i_match)
    return (None if lufs is not None and lufs <= -69.9 else lufs), _num(tp_match)


def mux_av(video: Path, audio_wav: Path, out: Path, processes: ProcessRunner) -> None:
    run_ff(
        [
            "-protocol_whitelist", "file", "-i", str(video),
            "-protocol_whitelist", "file", "-i", str(audio_wav),
            "-map", "0:v", "-map", "1:a",
            "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-ar", "48000", "-ac", "2",
            "-shortest", "-movflags", "+faststart", str(out),
        ],
        processes,
        "final mux",
    )  # fmt: skip
