# flowcortex-worker

One Python codebase serves two isolated runtimes:

- the media worker consumes the queue `MEDIA_QUEUE` names — `media.jobs` (the default),
  `media.render.jobs` (`render_video`, `compose_dub`, `still`, `flip`, `grade_match`,
  `concat_video`, `caption_burn`; compose service `render-worker`), `media.audio.jobs`
  (`separate_audio`, `transcribe`, `compose_sales_dub`, `hear_speech`, compose service
  `audio-worker`),
  `media.fetch.jobs` (`fetch_video`, compose
  service `fetch-worker`) or `media.overlay.jobs` (`clean_overlay`, `derive`, `reframe`, compose
  service `overlay-worker`) — reads assets, runs FFmpeg/FFprobe
  capabilities and publishes through exchange `media`. It runs the capabilities
  `WORKER_CAPABILITIES` lists, comma-separated (empty = every capability except the opt-in
  `preview_video`, `clean_overlay`, `transcribe`, `compose_sales_dub` and `hear_speech`, which need
  a dedicated image and run only when named). An
  unknown queue or capability name, or a listed handler that fails to import, exits non-zero
  before it connects; a job for a capability the worker does not run is a permanent
  `contract_violation`;
- the provider worker consumes the queue `PROVIDER_QUEUE` names — `provider.jobs` (script,
  storyboard, speech; the default) or `provider.video.jobs` (video clips, compose service
  `provider-video-worker`) — runs provider capabilities and publishes through
  exchange `provider`. Its deterministic fixture adapter is for development until OpenAI is wired.

Message shapes live in `../contracts/*.schema.json`.

**Audio lane** — `audio-worker` builds the `audio-runtime` Dockerfile target (the default `docker
build` target; `media-runtime` and `provider-runtime` are unchanged) on `media.audio.jobs` and
runs `separate_audio`, `transcribe` (Chinese speech as timed segments), `compose_sales_dub` (the
dubbed video with subtitles) and `hear_speech` (below). The image bakes torch (CPU), demucs `htdemucs`, the speaker and VAD
models, the beat model and faster-whisper `small`, each verified against a pinned sha256, so the
engines need no network at run time. Engines (`engines/separate.py`, `speakers.py`, `beats.py`) and
the speech recogniser (`speech.py`) run as child processes of the handler, so an out-of-memory kill or crash fails one job, not the worker. Licence texts for the
bundled models and libraries are under `/app/licenses` (`worker/docker/AUDIO-LICENSES.md`,
`speakers-NOTICE.txt`). Pool size: `MEDIA_AUDIO_WORKERS`; longest runs:
`FLOWCORTEX_MEDIA_MAX_RUNTIME_SEPARATE_AUDIO`, `_TRANSCRIBE`, `_COMPOSE_SALES_DUB` and
`_HEAR_SPEECH`.

**Hearing a line** — `hear_speech` takes one input `audio` (at most 60 s) and the param `language`
(`vi` or `en`, nothing else) and answers
`{"words": [{"word": "chào", "startMs": 400, "endMs": 850}]}`, with no file. Nothing heard is a
success with an empty list. The recogniser runs with its voice-activity filter and is never told
what the sound should say; no heard word is logged or put in an error message. A crash of the
recogniser is retried; a sound that cannot be decoded (`input_rejected`) or is too long
(`duration_exceeded`, checked before the model runs) is not. It is free, also for a member
without credits, and only runs the server makes use it: the backend refuses a member's workflow
that names it. Only `audio-worker` has it in `WORKER_CAPABILITIES`. **Deploy the audio worker (image and `WORKER_CAPABILITIES` together) before
the backend**: an older worker answers its jobs with `contract_violation`, and an older image does
not start when the variable names a capability it does not know.

`eval/hear_speech_eval.py` measures it on a folder of sounds with their written lines; the usage is
at the top of the script. It runs inside the audio image and needs no network.

The workflow `hear-speech-eval` measures it on the voices of a film: the local speech engine
(`infra/tts`) reads the lines of `eval/hear_speech_lines.json` through the worker's own adapter
(`eval/read_test_lines.py`), then the script above says how many right readings are called wrong, how
many changed texts go unnoticed, how much two readings of the same words differ, and the seconds and
memory of a line, for Vietnamese and English apart. No pull request runs it; start it by hand on
GitHub (Actions, `hear-speech-eval`, Run workflow), which GitHub offers once the workflow file is on
the default branch. The summary page of the run shows the numbers and every line that was not
`GOOD`; the sounds, the lists and the full logs are its artifact for 14 days.

**Frames of a clip** — `clip_frames` takes one input `video` (at most 60 s and 4096 pixels on a
side) and the param `atMs`, 2 to 6 rising whole numbers, and answers `{"frames": 4}` with the file
`frames.jpg`: the frame on screen at each time, at half the clip's size, with flat grey bars of
24 px between them and nothing drawn on the picture. The frames read left to right and then down:
two columns for a wide (or square) clip, one row for an upright one. With 3 or 5 wide frames the
last place has the colour of the bars. A time after the end of the clip is left out.
- **No picture** — fewer than 2 frames is a success with `frames` 0 or 1 and no file. That is the
  answer for a damaged file, one that is no video, one with sound only and a clip shorter than the
  times.
- **Nobody looked** — everything else fails the job. Retried: a tool stopped from outside, no
  memory, no disk, a read error. Not retried: a clip over a limit (`duration_exceeded`,
  `input_rejected`), a list of files (never followed) or a video that is not
  mp4/mov or webm/mkv, a missing decoder
  (`probe_failed`) and the time limit (`run_timeout`, `FLOWCORTEX_MEDIA_MAX_RUNTIME_CLIP_FRAMES`).
- **Who runs it** — any worker on `media.jobs` without a `WORKER_CAPABILITIES` list, so the compose
  service `worker`; one with a list must name it. It is free, also for a member without credits,
  and only runs the server makes use it, like `hear_speech`. **Deploy the worker before the
  backend**: an older worker answers its jobs with `contract_violation`.

**Render lane** — `render-worker` runs the `media-runtime` image on `media.render.jobs` and accepts
`render_video`, `compose_dub`, `still`, `flip`, `grade_match`, `concat_video` and `caption_burn`:
the whole-clip encodes, so none waits behind a probe or an audio job. Pool size:
`MEDIA_RENDER_WORKERS`. A capability added to the backend's render lane is added to the service's
`WORKER_CAPABILITIES` in the same change.

**Overlay lane** — `overlay-worker` builds the `overlay-runtime` Dockerfile target (OpenCV, the
vision child, EasyOCR, LaMa and YuNet baked in) on `media.overlay.jobs` and runs `clean_overlay`,
`derive` and `reframe`, on the `internal` network only. The image's own defaults are that queue and
those three capabilities (`MEDIA_QUEUE`, `WORKER_CAPABILITIES`), so a bare container never takes
`media.jobs`. Pool size: `MEDIA_OVERLAY_WORKERS`; longest runs:
`FLOWCORTEX_MEDIA_MAX_RUNTIME_CLEAN_OVERLAY`, `_DERIVE` and `_REFRAME`. The overlay host's free
memory against the 4.70 GiB peak below is checked after merge (see the figures at the end of the
image clean overlay section).

**Run** — `docker compose up worker provider-worker provider-video-worker` from the repo root (env in `.env`, see
`.env.example`). Local entrypoints are `uv run python -m flowcortex_worker` and
`uv run python -m flowcortex_worker.provider`. The API declares both broker topologies; workers
only consume and publish.

**Clear a dead letter** — inspect the message in the management UI (`127.0.0.1:15672`), then
`docker compose exec rabbitmq rabbitmqctl purge_queue <queue>` once it has been handled; a DLQ has
no TTL or consumer, so `WorkerDeadLetters` keeps firing until it is emptied.

**Test** — `uv sync && uv run ruff check . && uv run mypy && uv run pytest`. Needs Docker
(Testcontainers starts `rabbitmq:4.3.6-management` and the pinned Silo image) and `ffmpeg` /
`ffprobe` on `PATH` (`apt-get install ffmpeg`). `tests/test_broker_semantics.py` pins the broker's
delivery-limit, reject/nack and consumer-timeout behaviour; it takes about 10 s.

**Regenerate the contract models** — after editing a schema, run `bash scripts/gen_contracts.sh`
and commit `src/flowcortex_worker/contracts/`; never edit those files by hand (CI diffs them).

**Telemetry** — standard `OTEL_*` variables; `OTEL_TRACES_EXPORTER=none` (and `_LOGS_`, `_METRICS_`)
keeps spans and trace ids in the JSON logs without a collector.

**Image clean overlay** — the `clean_overlay` capability removes watermark-like overlays and
burned-in captions from one image: faces are protected, caption and logo regions are detected
(EasyOCR CRAFT plus a repeated-pattern search, or the `customRegions` boxes), filled with LaMa, and
the recognised text can be returned as layers.

- Params: `region` (`auto` or `manual`), `customRegions` (boxes `x`, `y`, `w`, `h` as ratios 0-1),
  `strength` (1-5), `extractText` (boolean). Any other key, or a value out of range, ends as
  `contract_violation`. Result: `clean.png` (BGRA when a PNG/WebP input had transparency) and the
  pipeline's result keys, among them `regionsRemoved` and `textLayers`.
- It runs only on the `overlay-runtime` image (`docker build --target overlay-runtime worker/`);
  compose service `overlay-worker` runs it on `media.overlay.jobs`. The default
  `media-runtime` and `provider-runtime` images are unchanged and never import numpy, OpenCV or
  torch. The handler is registered under `clean_overlay` through `HANDLER_MODULES` and is opt-in:
  the image sets `MEDIA_QUEUE=media.overlay.jobs` and
  `WORKER_CAPABILITIES=clean_overlay,derive,reframe`, and a worker without the name never loads it.
- Models live in `/opt/flowcortex/models` (`FLOWCORTEX_OVERLAY_MODELS`), sha256-checked at build
  time and again in the final stage; nothing is downloaded at run time. Licences and source URLs:
  `models/MODEL-LICENSES.md`.
- Only the child process decodes the image: PNG, JPEG and WebP up to `overlay/protocol.MAX_PIXELS`
  (4,194,304 = 2048×2048, the largest benchmarked size within budget); anything larger is
  `input_rejected`.
- **Measure** — `docker run --rm --network none --memory 6g --entrypoint python -v
  "$PWD/worker/scripts:/bench:ro" <overlay image> /bench/bench_clean_overlay.py` prints P50, P95 and
  peak RSS per size (1024², 2048², 3840×2160, 5000²), the CPU model and the torch thread count.
  Budget: 900 s wall and 6 GiB RSS per image. A size above `MAX_PIXELS` is run once and must end
  as `input_rejected` ("rejected by pixel cap (expected)"); only sizes within the cap count toward
  over budget. The `overlay-image` CI job runs it after the self-check and fails when a size
  within the cap is over budget; then lower `MAX_PIXELS` to the largest size within budget.
- CI measurement, latest run (GitHub-hosted runner, `cpu: AMD EPYC 9V45 96-Core Processor`, 4
  CPUs, 4 torch threads, `--network none --memory 6g`): 1024² P95 26.9 s (P50 26.0 s), peak RSS
  2.57 GiB; 2048² P95 120.0 s (P50 117.5 s), peak RSS 4.70 GiB; 3840×2160 and 5000² are rejected by
  the pixel cap. Runner speed varies between runs (2048² P95 was 225.0 s on an EPYC 9V74 runner),
  so the time budget has wide headroom while memory is the limiter: before the cap existed,
  3840×2160 peaked at 6.11 GiB (over the 6 GiB budget) and 5000² was killed by signal 9 (OOM).
  Hence the 2048² cap. The production worker host's figures are still to be added there.
- Promotion rule (ADR-0011): the measured P95 is compared with
  `flowcortex.media.max-runtime.clean_overlay` (10 minutes); the max-runtime must sit above it
  with headroom. The production P95 of `clean_overlay` is recorded here after merge.

## Preview video (`preview_video`)

Renders a white-block preview of one storyboard shot: dummies, stage, props, camera and
dialogue timing from a reduced storyboard document, through headless Blender 4.5 (Workbench,
software GL). `preview_video` is the worker capability, the name in `WORKER_CAPABILITIES` and
`HANDLER_MODULES`. The handler is registered but no job can reach it yet: `MediaJob.capability`
has no matching value until the enum owner adds the backend value `video.preview` with its queue,
routing and max-runtime (set from the cost figures below). It is opt-in: only a worker whose
`WORKER_CAPABILITIES` names `preview_video` (the `preview-runtime` image) serves it.

- **Input** — `doc` only: a storyboard document (`story.shots`, `story.sets`, `characters`);
  `tests/fixtures/preview/` holds five.
- **Params** — `shotId` (string), `aspect` (`9:16`, `16:9` or `1:1`), `send` (boolean, default
  false: also render the send version, which carries no labels, subtitles, extras or walls). Any
  other param, input, a wrong-typed leaf of the document, a document nested deeper than the JSON
  parser allows, or a shot longer than 720 frames (30 s at 24 fps) is refused before Blender starts.
- **Outputs** — `preview.mp4` (24 fps H.264 at 496×864, 854×480 or 640×640), `staging-card.json`,
  and `preview-send.mp4` when `send` is true. Data: `shotId`, `frames`, `width`, `height`,
  `durationSec`, `subjectInFrame` (false still succeeds), `blender`, `renderer`, `renderSec`
  (Blender's own build + render seconds, summed over both runs) and `warnings` (motions
  shortened or dropped, each with a closed `reason`).
- **Failures** — a refused document or param, a non-zero Blender exit, or an exit without a
  readable video and report is `PermanentError` `contract_violation`; a missing Blender is
  `provider_capability_unavailable` (the job is valid, the host lacks the tool); Blender
  ended by a signal (OOM kill) is a `TransientError` and is retried. The last 25 lines of Blender's
  output are logged with the exit code.
- **Environment** — `BLENDER_BIN` (default `/opt/blender/blender`), `PREVIEW_SCENE_SCRIPT`,
  `PREVIEW_FONT`, read at call time.

**Image `preview-runtime`** — `docker build --target preview-runtime worker/`, amd64 only (Blender
publishes no Linux arm64 build of 4.5; the stage stops on any other `TARGETARCH`). The tarball is
downloaded from `download.blender.org` and checked against its sha256, Blender lives in
`/opt/blender`, and the build runs `docker/preview_gate.py`: half a second of the smoke document
must render through the real handler as 12 frames at 496×864 with the subject in frame, or the
image is not produced. The stage sets `WORKER_CAPABILITIES=preview_video`,
`MEDIA_QUEUE=media.preview.jobs` and `LIBGL_ALWAYS_SOFTWARE=1` (Mesa stays on llvmpipe even when
the host exposes `/dev/dri`, so production renders the way the cost below was measured). The
role check refuses `media.preview.jobs` until the enum owner adds it to `MEDIA_QUEUES`, so a
container started early exits 2 instead of consuming `media.jobs`; that owner adds the queue with
no edit to the image.

**Scene tests** — `BLENDER_BIN=/path/to/blender uv run pytest tests/test_preview_scene.py -rs`
(skipped without `BLENDER_BIN`; about a minute on a 12-core machine, software rendering). The
`preview` CI job runs them against the pinned tarball, builds the image and measures the cost.

### Preview render cost

Measured by the `preview` CI job inside the built `preview-runtime` image: `docker run --cpus=4
--network none`, no `--device`, `preview_bench.py` over the 22 shots of the five fixture documents
at 9:16 (96 to 264 frames each, 3504 frames per version), through the real handler and
`ProcessRunner`. The bench fails, and prints no figures, unless every run reports a `llvmpipe`
renderer. Seconds are the handler call's wall time, as the job watchdog counts it.

| | per shot P50 | per shot P95 | per frame P50 | per frame P95 |
|---|---|---|---|---|
| preview | 27.43 s | 46.76 s | 0.187 s | 0.219 s |
| job with `send: true` (preview + send) | 53.77 s | 94.27 s | 0.362 s | 0.439 s |

Slowest single runs: 56.76 s (preview) and 115.96 s (job with `send: true`). CPU: AMD EPYC 9V45 96-Core Processor (a GitHub-hosted
`ubuntu-latest` runner limited to 4 CPUs), renderer `llvmpipe (LLVM 19.1.7, 256 bits)`, Blender
4.5.14 LTS. Run: https://github.com/BienTranNgoc/Flow-Cortex/actions/runs/43612114231 (job
`worker / preview`, step "Measure the render cost"). The 22 shots are a sample, so the handler caps
a shot at **720 frames (30 s at 24 fps)**, `MAX_FRAME_COUNT` in `preview/vocabulary.py`. At the
send-job per-frame P95 (0.439 s) a capped job takes about 316 s, and about 158 s without `send`
(0.219 s per frame). The enum owner sets the capability's max-runtime above the send figure with
headroom for runner speed (clean overlay P95 varied 2x between runners): 10 minutes leaves about
1.9x. Raise the cap only together with that max-runtime.

## Role suggestion (`role_suggest`)

Suggests where the people are in each scene of a normalised clip: it decodes the middle frame of
every scene and runs the RT-DETR `person` detector (Apache-2.0, `PekingU/rtdetr_r50vd`) on CPU.
The handler is registered under `role_suggest` in `HANDLER_MODULES` but no job can reach it yet:
`MediaJob.capability` has no matching value until the owner of the capability enum adds it with
the lane, the routing and the max-runtime.

| Capability | Image | Preset queue | Lane owner |
|---|---|---|---|
| `role_suggest` | `trend-runtime` (`docker build --target trend-runtime worker/`) | `media.trend.jobs` | the change that adds the `MediaCapability` value, its queue and a compose service |

- **Input** — `video` only: the normalised 24 fps clip of at most 60 s, the one `scene_frames`
  produced.
- **Params** — `scenes`: `scene_frames`' own list of `{index, startFrame, endFrame}` (other keys
  such as `frame` are ignored). Frames are integers (a boolean or `24.0` is refused); the scenes
  start at frame 0, run in order without gaps with `index` counting from 0, `endFrame` is
  exclusive; at most 288 scenes and a last `endFrame` of at most 1440 (60 s at 24 fps, the most
  `scene_frames` can produce).
- **Result** — data `{"suggestions": [{"scene": <index>, "boxes": [[x0, y0, x1, y1, score], …]}]}`,
  one item per scene, no output files. Boxes are fractions of the frame clamped to 0..1, a score
  of at least 0.5, best first; a scene with nobody in it has `boxes: []`.
- **Failures** — a refused scene list, a clip that is not 24/1 fps (the middle frame would not be
  the operator's), a scene whose middle frame lies past the clip, or another input key is
  `contract_violation`; a clip over 60 s is `duration_exceeded`; an unreadable file or a failed
  decode is `probe_failed`; the detector child exiting 3 (no model or no transformers in this
  image) is `provider_capability_unavailable`; any other detector failure is
  `provider_request_failed` (the last stderr line, the work directory masked) and a report that
  does not match the scenes is `provider_response_invalid`. A detector ended by a foreign signal
  (an out-of-memory kill) is a `TransientError` and is retried.
- **Process** — the detector runs as `python -m flowcortex_worker.engines.role_suggest`, a child
  of the job's process runner, so the watchdog's kill reaches it and the default worker never
  imports torch or transformers. One child loads the model once per job and detects every scene;
  nothing is kept warm between jobs.

**Image `trend-runtime`** — its own hash-pinned torch 2.5.1 (CPU) set in
`engines/requirements-trend.txt` (torch, torchvision, transformers, tokenizers, safetensors,
huggingface-hub, hydra-core, omegaconf, iopath and the rest; the header documents how it is
compiled against `uv.lock`); the audio image keeps torch 2.4.0 from
`engines/requirements-torch-cpu.txt`. SAM 2 is installed from a checkout of
`facebookresearch/sam2` whose commit id the build verifies. The model files are downloaded at
pinned revisions and checked against sha256 digests in `worker/Dockerfile`, and the children load
them with `HF_HUB_OFFLINE=1`, so nothing is fetched at run time. Licences and sources:
`docker/TREND-LICENSES.md` (`/app/licenses`). The stage presets
`WORKER_CAPABILITIES=role_suggest,track_roles` and `MEDIA_QUEUE=media.trend.jobs`; the role check
refuses that queue until the lane owner adds it, so a container started early exits 2 instead of
consuming `media.jobs`. SAM 2.1 tiny is baked on the image's own torch 2.5.1 set; Depth Anything is
still not installed here.

**Engine tests** — `tests/engines/test_trend_engine.py` and `tests/engines/test_track_engine.py`
run the real models and need the image: the `trend-engines` and `trend-track-engines` CI jobs
build `trend-runtime`, run it with `--network none` and fail if any test is skipped.

## Role tracking (`track_roles`)

Follows each operator-marked object through its scene of a normalised clip with SAM 2.1 tiny
(Apache-2.0) on CPU and returns the bit-packed masks. Registered under `track_roles` in
`HANDLER_MODULES`, outside the opt-in set, like `role_suggest`: no job can reach it until the
`MediaCapability` value arrives with the lane.

| Capability | Image | Preset queue | Lane owner |
|---|---|---|---|
| `track_roles` | `trend-runtime` (shared with `role_suggest`) | `media.trend.jobs` | the change that adds the `MediaCapability` value, its queue and a compose service |

- **Input** — `video` only: the normalised 24 fps clip of at most 60 s in one of the standard
  sizes.
- **Params** — `scenes` (as `role_suggest`); `roles`: 1 to 30 `{key, kind?}` with distinct keys of
  1 to 64 characters and `kind` absent, null, `subject` or `product` (other keys ignored);
  `marks`: `{roleKey, scene, frame?, instance?, points | box, negative?}` with coordinates as
  fractions of the frame, `frame` defaulting to the scene's middle frame and `instance` 0..7
  (above 0 only for a product role); every role needs a mark.
- **Result** — data `{"trackGaps": [{roleKey, scene, fromFrame, toFrame, instance?}]}`, the runs
  of more than 6 absent frames (shorter runs are filled); one output file `masks.npz`
  (`application/octet-stream`) holding `size` (`[frames, height, width]`), and per role `i` in
  request order `role_<i>`, a uint8 `[frame, height, ceil(width / 8)]` stack bit-packed along the
  width (the union of the role's objects), and `seeds_<i>`, the int32 marked frames.
- **Failures** — a refused input set, scene list, role list or mark (the message names the role
  key, scene, frame or position), a clip that is not 24/1 fps or not a standard size, or a mark
  past the decoded clip is `contract_violation`; a clip over 60 s, or a job needing more than
  5082 frame passes (`MAX_PASS_FRAMES`, 60 minutes at 17 s per clip second per pass), is
  `duration_exceeded`; an unreadable file or a failed decode is `probe_failed`; the tracker child
  exiting 3 (no model or no sam2 in the image) is `provider_capability_unavailable`; any other
  tracker failure is `provider_request_failed`; a report or archive that does not match the plan
  is `provider_response_invalid`. A tracker ended by a foreign signal (an out-of-memory kill) is a
  `TransientError`.
- **Process** — one `python -m flowcortex_worker.engines.track_roles` child per job loads the
  model once and tracks every object in windows of 6 s seeded from the marks; the default worker
  never imports torch, numpy or sam2.

### Role tracking cost

Measured by the `trend-track-engines` CI job (`scripts/track_roles_bench.py`, `docker run
--cpus=4 --network none`): three 480×854 clips with one box-marked role (24, 144 and 288 frames),
three runs each, then one memory run of 60 scenes × 24 frames with 30 roles. Per frame·pass seconds
are the job time minus the child's model load, divided by the job's frame·passes. The full run is
too slow for a pull request on a hosted CPU, so it is manual: dispatch `worker-ci` with
`full_track_bench` on (the trend lane only) and copy the figures from its job log here. A pull
request runs `track_roles_bench.py --quick` (the 24-frame clip twice, no memory run, 20-minute
step timeout), a smoke and cost check whose figures are not recorded. Until the full run is
recorded the worst case is unmeasured, and `flowcortex.media.max-runtime.track_roles` is not set.

### Role suggestion cost

Measured by the `trend-engines` CI job inside the built image: `docker run --cpus=4 --network
none`, `scripts/role_suggest_bench.py` generating three 480×854 24 fps clips (1 scene of 24 frames,
10 scenes of 24 frames, 288 scenes of 5 frames over 60 s), three runs each through the real handler
and `ProcessRunner`. Job seconds are the handler call's wall time, as the watchdog counts it;
per-scene seconds are the job time minus the child's measured model load, divided by the scene
count. The scene ceiling is structural (288), not derived from these figures.

| Clip | Scenes | Job P50 / P95 (s) | Per scene P50 / P95 (s) | Model load (s) | CPU | Threads |
|---|---|---|---|---|---|---|
| 1 scene × 24 frames | 1 | 4.52 / 5.40 | 1.936 / 2.694 | 2.61 | AMD EPYC 7763 64-Core Processor | 4 |
| 10 scenes × 24 frames | 10 | 15.66 / 15.82 | 1.300 / 1.310 | 2.66 | AMD EPYC 7763 64-Core Processor | 4 |
| 288 scenes × 5 frames | 288 | 347.69 / 348.75 | 1.198 / 1.202 | 2.60 | AMD EPYC 7763 64-Core Processor | 4 |

Peak resident memory of the detector children over every run: 822 MiB. The figures come from the
job log of the first `trend-engines` run on the pull request (job `worker / trend-engines`, step
"Measure the role suggestion cost"): https://github.com/BienTranNgoc/Flow-Cortex/actions/runs/45215044603/job/137833947550
(GitHub-hosted `ubuntu-latest` runner limited to 4 CPUs, 3 runs per clip, P95 is the slowest of the
three).

**348.75 s is the worst-case P95**: 288 scenes on a GitHub 4-vCPU runner. The enum owner sets
`flowcortex.media.max-runtime.role_suggest` from it with headroom for runner speed (clean overlay
P95 varied 2x between runners): **12 minutes (720 s)** leaves about 2.06x. A max-runtime below about
350 s makes the watchdog kill every worst-case job; the kill reaches the job as `ProcessKilled`, so it
fails every time. If a job may not take that long, ADR-0011 promotes the capability to an API
provider or `worker-gpu-self-host`.
