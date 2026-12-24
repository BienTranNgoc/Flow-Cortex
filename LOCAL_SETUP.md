# Local setup — Flow-Cortex

Goal: a fresh clone runs in a few minutes.

## Prerequisites

| Tool | Version | Notes |
|------|---------|-------|
| Docker | with Compose v2 | Enough on its own for the whole stack (§3). The backend and worker tests also need it (Testcontainers). |
| JDK  | 25      | `JAVA_HOME` must point at it — Gradle here is **not** configured to auto-download a JDK. |
| Node | ≥ 20    | For the member app, the admin console and the shared packages (npm workspaces). |
| uv   | any recent | Only for working on the worker (§2b); it installs Python 3.12 itself. |
| Git  | any     | Hooks are enabled per clone (step 0). |

Check the JDK:

```bash
echo "$JAVA_HOME"
java -version   # should report 25.x
```

## 0. Enable git hooks (once per clone)

```bash
bash scripts/setup-hooks.sh
```

This points `core.hooksPath` at `.githooks/`, activating:
- **commit-msg** — rejects commits that are not Conventional Commits or not in English.
- **pre-push** — blocks direct pushes to `production` / `main` / `master`.

Branch flow: `main` deploys staging, `production` deploys the live stack. Branch off
`development`, open the PR into `development` (`gh pr create --base development`);
on release, `development` is merged into `main`, then `main` into `production`.

**Windows:** line endings are pinned to LF by `.gitattributes`. If a clone made
before it landed still has CRLF files, re-checkout once on a clean tree:

```bash
git config core.autocrlf false
git rm -r --cached -q . && git reset --hard HEAD
```

## 1. Backend (Spring Boot)

The backend needs PostgreSQL (Flyway, `ddl-auto: validate`), RabbitMQ and the
object store to become ready. The tests bring their own (Testcontainers, needs
Docker running); `bootRun` needs them started yourself — easiest are the compose
ones (their ports are published on 127.0.0.1):

```bash
cd backend

./gradlew build            # compile + run all tests (Testcontainers → needs Docker)

# Start the database, the broker and the store (compose reads .env):
cp ../.env.example ../.env         # once — then replace every change-me value
docker compose -f ../docker-compose.yml up -d --wait postgres rabbitmq minio minio-init

set -a; . ../.env; set +a          # export the values from .env
SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/flowcortex \
SPRING_DATASOURCE_USERNAME=flowcortex \
SPRING_DATASOURCE_PASSWORD=$POSTGRES_PASSWORD \
SPRING_RABBITMQ_USERNAME=$RABBITMQ_DEFAULT_USER \
SPRING_RABBITMQ_PASSWORD=$RABBITMQ_DEFAULT_PASS \
S3_ENDPOINT=http://localhost:9000 \
S3_PUBLIC_ENDPOINT=http://localhost:9000 \
S3_ACCESS_KEY=$BACKEND_S3_ACCESS_KEY \
S3_SECRET_KEY=$BACKEND_S3_SECRET_KEY \
OLLAMA_BASE_URL=http://localhost:11434/v1 \
SPRING_PROFILES_ACTIVE=dev \
  ./gradlew bootRun                # start the API on http://localhost:8080

# Public readiness probe (no auth). It is 503 until the backend has declared the
# broker topology at startup:
curl http://localhost:8080/readyz
# -> {"status":"UP"}

# /api/v1/** is authenticated — log in first, then use the token. admin1 has two-factor
# sign-in on, so the password step answers 202 and sets a challenge cookie (-D prints the headers):
curl -s -D - -XPOST http://localhost:8080/api/v1/auth/login \
  -H 'content-type: application/json' \
  -d '{"email":"admin1@flowcortex.dev","password":"AdminPass123!"}'
# -> 202 { "status": "totp_required", "expiresIn": 300 }  and  Set-Cookie: totp_challenge=<value>; ...

# Second step: the code of the dev secret JBSWY3DPEHPK3PXP. Add that secret to any
# authenticator app, or compute the code here:
python3 -c 'import base64,hmac,struct,time; k=base64.b32decode("JBSWY3DPEHPK3PXP"); h=hmac.new(k,struct.pack(">Q",int(time.time())//30),"sha1").digest(); o=h[-1]&15; print("%06d"%((struct.unpack(">I",h[o:o+4])[0]&0x7FFFFFFF)%1000000))'
# The cookie is Secure, so over http://localhost send its value back as an explicit header:
curl -s -XPOST http://localhost:8080/api/v1/auth/login/totp \
  -H 'content-type: application/json' -H 'Cookie: totp_challenge=<value>' \
  -d '{"code":"<code>"}'
# -> { "accessToken": "...", "expiresIn": 900, "persistent": false }  (the refresh token arrives as an HttpOnly cookie)
```

The `dev` profile seeds two admins, `admin1@flowcortex.dev` and
`admin2@flowcortex.dev` (`AdminPass123!`), and one member, `member1@flowcortex.dev`
(`MemberPass123!`), plus three shared demo workflows: "Echo Demo", "Failing Demo"
and "Check a video file". These are dev-only credentials, never real passwords.
`admin1` also has two-factor sign-in on, under the fixed dev secret `JBSWY3DPEHPK3PXP`
(no recovery codes). The other seeded admins, `admin2` and `test@flowcortex.io`, are not
enrolled, so their first console sign-in meets the two-factor setup screen. A code is
accepted once: wait for the next 30-second step before signing `admin1` in again.
An admin's **Users** page lists only the users that admin created: `member1`
belongs to `admin1`, so sign in to the console as `admin1` to see it; `admin2`
starts with no users of its own. The **Runs** and **Media jobs** pages list every
user's runs, whichever admin signs in.

Text features (chat, CV check, `llm.text` steps) run on a local Ollama and need no
key. Compose does not publish its Ollama port, so for `bootRun` run Ollama 0.40.25 or
newer on the host, started with `OLLAMA_CONTEXT_LENGTH=16384`, then
`ollama pull qwen3.5:4b` and `ollama pull bge-m3`. Without it the API still starts and
only those features fail. The window must not be smaller than that: Ollama cuts a longer
prompt without saying so, and the backend refuses only what may not fit in 16384 tokens
(or in the `OLLAMA_CONTEXT_LENGTH` you give the backend).

Health and metrics (`/actuator/health`, `/actuator/prometheus`) answer on the
management port 8081, which compose never publishes; on 8080 use `/livez` and
`/readyz`.

Coverage report after `./gradlew test` (multi-module — the boot app aggregates ITs):
`backend/boot/app/build/reports/jacoco/test/html/index.html` (and each
`backend/modules/<m>/build/reports/jacoco/test/html/` for a module in isolation).

## 2. Member app and admin console (Vite + React, npm workspaces)

`frontend/` (member app), `admin/` (admin console) and `packages/*` (the shared
API client and UI pieces) are npm workspaces with one lockfile at the root, so
install from the root, never inside a workspace:

```bash
npm install                            # once, at the repo root

npm run dev -w frontend                # member app on http://localhost:5173 (or the next free port)
npm run dev -w admin                   # admin console on http://localhost:5174

npm test                               # Vitest, every workspace
npm run lint                           # ESLint, every workspace
npm run typecheck                      # tsc, every workspace
npm run test -w admin                  # one workspace only
npm run gen:api                        # regenerate packages/api-client from docs/openapi.yaml
```

Both apps call the API at the relative path `/api/v1`, so nothing needs
configuring: each dev server proxies `/api` to the backend of §1 on
<http://localhost:8080>, the way the nginx images do in compose. Start the
backend first. The backend sends no CORS headers, so open the apps on their dev
server ports, never through another origin.

## 2b. Media worker (Python)

```bash
cd worker
uv sync
uv run ruff check . && uv run mypy && uv run pytest
```

The tests start RabbitMQ and the object store with Testcontainers (Docker must be
running) and run the real `ffprobe`, so `ffmpeg` must be on `PATH`
(`apt-get install ffmpeg`). Details: [worker/README.md](worker/README.md).

## 3. Run the whole stack with Docker (optional)

For a one-command end-to-end run (or a demo) without installing a JDK, Node or
Python locally — only Docker is needed:

```bash
cp .env.example .env               # once — replace every change-me value (see the comments in it)
docker compose up --build
```

`.env.example` lists every variable compose reads, with what each one does. It
sets `SPRING_PROFILES_ACTIVE=dev`, so the stack seeds the demo accounts and the
three demo workflows of §1 (Echo, Failing, "Check a video file"); remove that
line for any shared or deployed stack.

It also sets `COMPOSE_PROFILES=local-llm`, which starts Ollama, and `OLLAMA_BASE_URL`,
which points the backend at it, so every text feature works without an API key. On the
first start the `ollama` service downloads the text and the embedding model (about 5 GB):
follow `docker compose logs -f ollama`; it turns `healthy` when both are there, and text
features fail until then. `up --wait` waits for it, so give a first start a long
`--wait-timeout`. Later starts reuse the `ollama_data` volume. With an NVIDIA card and the
[Container Toolkit](https://docs.docker.com/compose/how-tos/gpu-support/), add the
GPU file; without one the models run on the CPU, and slow answers can time out:

```bash
docker compose -f docker-compose.yml -f compose.gpu.yaml up --build
```

To use Gemini instead, set `GEMINI_API_KEY` and the model variables in `.env`, and
empty `COMPOSE_PROFILES` and `OLLAMA_BASE_URL`.

`docker compose ps -a` then shows thirteen services `healthy`, `rabbitmq-init` and
`minio-init` `Exited (0)`, and `mailpit`, `api-publish`, `egress-proxy` and
`egress-fetch` `Up` with no health status (they carry no healthcheck):

| Service | What it is | Address (all bound to 127.0.0.1) |
|---|---|---|
| `postgres` | the database | `localhost:5432` |
| `rabbitmq` | the broker: `media.*` and `provider.*` job/result/progress queues | AMQP `localhost:5672`, management UI <http://localhost:15672> (the `RABBITMQ_DEFAULT_*` account) |
| `minio` | the S3-compatible object store (the Silo image) | S3 API `localhost:9000`, console <http://localhost:9001> (the `MINIO_ROOT_*` account) |
| `rabbitmq-init` | one-shot: creates the provider workers' and the fetch worker's restricted broker users (`PROVIDER_RABBITMQ_*`, `FETCH_RABBITMQ_*`), then exits | — |
| `minio-init` | one-shot: creates the buckets, the 1-day uploads lifecycle, the run-input expiry and one least-privilege user per service, then exits | — |
| `mailpit` | the mail sink: catches every email the backend sends (confirmation links); nothing is delivered | web UI <http://localhost:8025>, SMTP `localhost:1025` |
| `backend` | the API (internal network only; it reaches the internet through `egress-proxy`) | <http://localhost:8080>, through `api-publish` (`/livez`, `/readyz`) |
| `api-publish` | a socat relay that publishes `backend` on `127.0.0.1:8080`, because a service on internal networks only cannot publish a port | <http://localhost:8080> |
| `egress-proxy` | the forward proxy with the domain allowlist: the only way the backend and the provider workers reach third parties | not published |
| `egress-fetch` | the open-policy proxy tier for URL downloads, on the `fetch` network; `fetch-worker` is its client | not published |
| `fetch-worker` | the same image on `media.fetch.jobs`: `fetch_video` only, the one service on `internal` and `fetch`. It downloads a member's link through `egress-fetch` (yt-dlp for platform pages, a guarded download for direct files); `FETCH_PLATFORM_LINKS_ENABLED` and `FETCH_UPSTREAM_ROTATES` set its behaviour. Its store key (`FETCH_S3_*`) can only write under `runs/`, its broker login (`FETCH_RABBITMQ_*`) can only consume `media.fetch.jobs` and publish to `media`, and it holds no database credential | none — it reaches the internet only through `egress-fetch` |
| `worker` | the Python media worker on `media.jobs` (internal network only, no proxy): probe, audio and caption jobs | none — and no internet access |
| `render-worker` | the same image on `media.render.jobs`: `render_video`, `compose_dub`, `still`, `flip`, `grade_match`, `concat_video` and `caption_burn` only. `MEDIA_RENDER_WORKERS` replicas (default 1), one encode each, so a render never waits behind a probe or audio job | none — and no internet access |
| `audio-worker` | the audio image (`audio-runtime`: torch, demucs, faster-whisper and the models baked in, large) on `media.audio.jobs`: `separate_audio`, `transcribe` and `compose_sales_dub` only. `MEDIA_AUDIO_WORKERS` replicas (default 1), one job each, so a separation never waits behind a probe or render. The first build of this image is slow and large | none — and no internet access |
| `overlay-worker` | the overlay image (`overlay-runtime`: OpenCV, EasyOCR, LaMa and YuNet baked in, large) on `media.overlay.jobs`: `clean_overlay`, `derive` and `reframe` only. `MEDIA_OVERLAY_WORKERS` replicas (default 1), one job each, so a watermark clean or a stabilize never waits behind an encode. On `internal` only. The first build of this image is slow and large | none — and no internet access |
| `provider-worker` | the Python provider worker, on `provider.jobs`: script, storyboard and speech — `SCRIPT_PROVIDER` (fixture or openai) and `SPEECH_PROVIDER` (fixture or edge). Edge TTS is demo-only — it calls Microsoft's undocumented Edge Read Aloud endpoint (no SLA, it has broken before) and sends the approved script there; keep the pinned `edge-tts` current and move production speech to a contracted provider | none |
| `provider-video-worker` | the same image on `provider.video.jobs`: the video clips — `VIDEO_PROVIDER` (fixture, seedance, veo or wan). `PROVIDER_VIDEO_WORKERS` replicas (default 2), one clip each, so a clip that runs for minutes never delays another run's script or speech. Seedance, Veo and Wan receive the storyboard scene prompts and the run's first product image | none |
| `ollama` | the local text and embedding models, with the `local-llm` profile: downloads the two default models when they are missing and keeps them loaded; the backend calls it on `internal` | not published |
| `frontend` | the member app (nginx, proxies `/api` to the backend) | <http://localhost:5173> |
| `admin` | the admin console (same) | <http://localhost:5174> |

Open the member app at <http://localhost:5173> and sign in as `member1`.
Admins use the console at <http://localhost:5174>: Runs, Media jobs and Users
(user management moved there from the member app).

**Check a video file, end to end.** In the member app open "Check a video file",
pick a short video or audio file and press Start: the file is uploaded, the worker
inspects it, and the run page shows the duration, dimensions and codecs, with a
summary (`video-summary.txt`) and the technical details (`video-details.json`) to
download. The run then
appears on the console's Runs page. Any short phone video works; to make a
1-second test clip:

```bash
ffmpeg -f lavfi -i testsrc=duration=1:size=320x240:rate=25 -f lavfi -i sine=duration=1 \
  -c:v libx264 -pix_fmt yuv420p -c:a aac -shortest /tmp/clip.mp4
# no ffmpeg on the host? use the worker image's:
docker compose exec -T worker ffmpeg -y -v error -f lavfi -i testsrc=duration=1:size=320x240:rate=25 \
  -f lavfi -i sine=duration=1 -c:v libx264 -pix_fmt yuv420p -c:a aac -shortest /tmp/clip.mp4
docker compose cp worker:/tmp/clip.mp4 /tmp/clip.mp4
```

`scripts/smoke-probe.sh` runs the same flow from the command line against the
running stack (a clip, a wrong-size upload, a text file posing as `.mp4`, the
download and the admin list) and exits non-zero on any miss. With
`FLOWCORTEX_AD_VIDEO_ENABLED=true` set for both the stack and the script it
also takes an Ad Video run through the provider worker, a script approval and
the media worker's render to a downloaded `video.mp4`. Both Compose and the
probe fall back to `FLOWCORTEX_PRODUCT_VIDEO_ENABLED` when the new flag is unset
or empty. CI includes Ad Video on every PR that touches the stack
(`.github/workflows/compose-smoke.yml`).

What to know about the media path:

- **Uploads go straight to the store.** The browser PUTs the file to a presigned
  URL, never through the API. Upload and download URLs are signed for
  `S3_PUBLIC_ENDPOINT` (`http://localhost:9000`, the store's loopback port), while
  the backend and the worker reach the store at `S3_ENDPOINT` (`http://minio:9000`,
  inside the compose network). Production is a configuration change only: Silo
  behind `https://media.<domain>`, DNS-only behind Cloudflare, since its proxy
  caps request bodies at 100 MB; a later move to Cloudflare R2 would use
  `https://<account>.r2.cloudflarestorage.com`, because R2 presigned URLs cannot
  use custom domains.
- **Upload limits.** `FLOWCORTEX_MEDIA_UPLOAD_MAX_VIDEO_BYTES` (500 MB),
  `FLOWCORTEX_MEDIA_UPLOAD_MAX_AUDIO_BYTES` (100 MB), `FLOWCORTEX_MEDIA_UPLOAD_MAX_IMAGE_BYTES`
  (10 MB) and `FLOWCORTEX_MEDIA_UPLOAD_EXTENSIONS` (`mp4,mov,webm,mkv,m4a,mp3,wav`). The server
  also reads each file's first bytes and refuses one whose content does not match its extension
  (`FLOWCORTEX_MEDIA_UPLOAD_CONTENT_CHECK_ENABLED`). An upload
  URL is valid for 15 minutes, and uploaded files are deleted after **1 day**.
  The video cap used to be `FLOWCORTEX_MEDIA_UPLOAD_MAX_BYTES`; a `.env` that still sets only
  the old name keeps its value, but rename it to `FLOWCORTEX_MEDIA_UPLOAD_MAX_VIDEO_BYTES`.
  A run keeps its own copy of each input image (`runs/<run>/inputs/` in the media
  bucket), tagged so the store deletes it after `RUN_INPUT_RETENTION_DAYS` (30);
  keep that at least as long as a run may wait for its script review.
- **Browser origins.** `MINIO_API_CORS_ALLOW_ORIGIN` lists the origins allowed to
  upload: the member app and the admin console, at `localhost` and `127.0.0.1` on
  ports 5173 and 5174. Add the production origins later; never `*`. The admin
  console's own content security policy also names the store's public origin
  (`MEDIA_ORIGIN`, set in compose to the value of `S3_PUBLIC_ENDPOINT`), or its
  uploads and thumbnails are blocked.
- **No run history yet.** The run page's address is the only way back to a run,
  so download the report before you leave the page.
- **The media worker has no internet egress**, by design: its only network is the
  internal compose network with the broker and the store. The backend and the provider
  workers are on that network too; their third-party calls go through `egress-proxy`
  (next bullet).
- **Egress isolation.** `backend`, `provider-worker`, `provider-video-worker` and `worker`
  have no route to the internet; only `egress-proxy` and `egress-fetch` are on the `egress`
  network that has one. `postgres`, `mailpit`, `frontend` and `admin` also keep the default
  network because they publish a port, so they must not run code that fetches URLs.
  - `egress-proxy` lets only allowlisted hostnames through, and refuses any name that
    resolves to a private, loopback, link-local or carrier-grade-NAT address, so
    `http://minio:9000/` is unreachable through it. The allowlist is
    `infra/egress-proxy/acl.yaml`, selected per environment by `EGRESS_ACL_FILE` in `.env`
    (default: that file).
  - `egress-fetch` is the open tier for URL downloads (any public host, same private-range
    block, rate-limited). Its `fetch` network is internal and has one other member,
    `fetch-worker`, the only service that downloads a member's link; no other service joins
    it or names `egress-fetch` as its proxy.
  - `127.0.0.1:8080` is served by the `api-publish` relay; callers are unchanged.
  - **Add a host** (a vendor, or an operator-supplied base URL such as `GEMINI_BASE_URL` or
    `SEEDANCE_BASE_URL`; list the exact host, because `*.example.com` does not match
    `example.com` itself): add it to the file `EGRESS_ACL_FILE` names, then run
    `docker compose up -d --force-recreate egress-proxy`. No image is rebuilt and the
    backend and workers are not restarted. A member's HTTP connector reaches only hosts on
    this list: until its host is added, its calls fail with `connector.upstreamUnavailable`.
    `compose.aws.yaml` refuses to start until
    `EGRESS_ACL_FILE` is set; keep the host's copy outside the checkout and add the SMTP relay
    host to it, plus the five registry hosts the payments region gate downloads from:
    `ftp.apnic.net`, `ftp.arin.net`, `ftp.ripe.net`, `ftp.lacnic.net`, `ftp.afrinic.net`.
  - The VietGuys SMS sender (`FLOWCORTEX_SMS_SENDER=vietguys`) reaches `api-v2.vietguys.biz` and
    `cloudsms4.vietguys.biz` (port 4438) through this proxy. Both hosts are in the committed file
    (a host-side `EGRESS_ACL_FILE` copy must list them too); another account's hosts are added by
    the same file edit. To rotate the key that seals the carrier tokens, add
    `FLOWCORTEX_SMS_CREDENTIAL_KEYS_K2` (`openssl rand -base64 32`), set
    `FLOWCORTEX_SMS_CREDENTIAL_CURRENT_KEY_ID=k2`, and keep `..._KEYS_K1` until the next token
    renewal has re-sealed both tokens under `k2`; only then drop `k1`.
  - A call that bypasses the proxy, or runs while the proxy is down, fails instead of
    connecting directly. Why and what else was weighed: `docs/ADR.md`, ADR-0010.
- **Every published port is loopback-only** (`127.0.0.1`). The backend's
  management port 8081 and the broker's metrics port 15692 are not published.
- **Store keys.** The backend, media worker and provider worker each have their own store user
  (`BACKEND_S3_*`, `WORKER_S3_*`, `PROVIDER_S3_*`, `FETCH_S3_*`; the fetch worker's key can only
  write under `flowcortex-media/runs/`); the root account (`MINIO_ROOT_*`) is used only by
  `minio` and `minio-init`. The backend and the media worker share the broker account
  (`RABBITMQ_DEFAULT_*`); the provider workers share their own (`PROVIDER_RABBITMQ_*`), which
  can only consume `provider.jobs` and `provider.video.jobs` and publish to the `provider` exchange;
  the fetch worker has its own (`FETCH_RABBITMQ_*`), which can only consume `media.fetch.jobs` and
  publish to the `media` exchange.

**Kill switches (rollout notes).** Each is an env var in `.env`, read at startup;
apply a change with `docker compose up -d backend`.

- `FLOWCORTEX_MEDIA_ENABLED=false`: the member app's upload and the start of a run
  with a media step answer 503 "Media engine is currently disabled", and the start
  form says so; a media step that was already claimed fails with "The media engine
  is switched off right now." Text-only workflows still run.
- `FLOWCORTEX_ADMIN_ENABLED=false`: every `/api/v1/admin/**` call answers 503 and
  the console's Runs and Media jobs pages show "Admin console is disabled". The
  member app is unaffected.
- `FLOWCORTEX_WORKFLOW_ENABLED=false`: no new runs (503); started and finished runs
  stay readable.
- `FLOWCORTEX_SPACES_ENABLED=false` (the default outside compose): the session space
  answers 503 "This feature is turned off"; personal spaces are still provisioned when
  an account is activated, so nothing is lost when it is turned on.
- `FLOWCORTEX_TRASH_ENABLED=false` (the default outside compose; compose turns it on):
  every `/api/v1/trash` route answers 503 "This feature is turned off" and the expiry sweep
  and reminder jobs do nothing; deletes are still recorded, so nothing is lost when it is
  turned on. Turning it on also needs `FLOWCORTEX_APP_PUBLIC_URL`, or the backend refuses
  to start.

**Demo switches.** Compose turns all five on; `application.yml` keeps the first four
off for a bare `bootRun` and any environment that does not set them. Same mechanism
as the kill switches: env var in `.env`, then `docker compose up -d backend`.
`GET /api/v1/features` (no sign-in needed) answers what the running backend has, and
the member app reads it once per session.

| Variable | On | Off |
|---|---|---|
| `FLOWCORTEX_AUTH_EMAIL_CONFIRMATION_ENABLED` | a new registration must open the emailed link before it can sign in | accounts are confirmed on creation and registering signs in |
| `FLOWCORTEX_PHONE_VERIFICATION_ENABLED` | the profile offers phone verification by SMS code | the phone endpoints answer 503 and the profile hides the section |
| `FLOWCORTEX_MEDIA_UPLOAD_CONTENT_CHECK_ENABLED` | an upload whose first bytes do not match its type is refused | the bytes are not checked (the size caps still apply) |
| `FLOWCORTEX_WORKFLOW_CANCEL_ENABLED` | a member can stop a running run | stopping answers 503 and the button is hidden |
| `FLOWCORTEX_WORKFLOW_SCHEDULES_ENABLED` | a member can set, pause and run workflow schedules and the cluster tick job fires due schedules | every schedule route answers 503 and the cluster tick job is idle |
| `FLOWCORTEX_COMMUNITY_ENABLED` | a member can turn on a page at `/u/<username>`, follow and block others, and post in the feed at `/community` | every community route answers 503 and the page sends the visitor home |
| `FLOWCORTEX_CREDITS_ENABLED` | runs are charged per step from a 1000-credit signup grant, and refunded on system failures | no balance check, charge or refund, and no balance in the header |

- **Payments region gate.** `FLOWCORTEX_BILLING_REGION_GATE_MODE` takes `off` (nobody is
  placed), `shadow` (the default: callers outside Vietnam are counted and logged, never refused)
  or `enforce` (they are refused with 403 on payment-opening requests). Anything else reads as
  `shadow`. A change needs a backend restart. `..._REFRESH_INTERVAL` and `..._REFRESH_INITIAL_DELAY`
  set the pace of the registry download (ISO-8601, default `PT24H` and `PT10M`).

- **MoMo payments.** `FLOWCORTEX_BILLING_MOMO_ENABLED` (default `false`) switches the MoMo provider on;
  while off, no MoMo bean exists, the callback route answers 404 and nothing leaves for MoMo. Turn it on
  only with a signed merchant contract: the backend then refuses to start, naming the property, unless
  `..._PARTNER_CODE`, `..._ACCESS_KEY`, `..._SECRET_KEY`, `..._REDIRECT_URL` and `..._IPN_URL` are set,
  `..._OFFERED_INSTRUMENTS` lists `wallet` and/or `domestic_card`, an order lookup is provided and
  `..._CALLBACK_SOURCE_ALLOWLIST` is a comma-separated list of the addresses or CIDR blocks MoMo calls
  back from (for example `118.69.210.244,118.68.171.0/24`; a space instead of a comma is refused).
  `..._IPN_URL` is the public callback URL and must end in `/api/v1/billing/webhooks/momo`.
  `..._BASE_URL` defaults to the sandbox (`https://test-payment.momo.vn`); production is
  `https://payment.momo.vn`. MoMo calls leave through the egress proxy, so a host-side
  `EGRESS_ACL_FILE` copy of `infra/egress-proxy/acl.yaml` must list both `payment.momo.vn` and
  `test-payment.momo.vn`. The source allowlist sees the public caller only through Caddy, the frontend
  nginx and Tomcat, each trusting the private hop before it; a CDN or public load balancer in front
  makes every callback look like it comes from the proxy and be refused with 403.

- **Email.** Every email the backend sends lands in Mailpit at
  <http://localhost:8025>; open the confirmation link from there. The link points
  at `FLOWCORTEX_APP_PUBLIC_URL` (compose default `http://localhost:5173`) and signs
  the member in; the app then asks for a name, an optional username and a new
  password, because confirming drops everything chosen at registration. The page
  works for 30 minutes; after that, or for an account that left without saving a
  password, "Email me a link" on the sign-in page mails a one-time set-password
  link (also to Mailpit). Saving a password ends the account's other sessions and
  mails a notice. With confirmation on, the backend refuses to
  start while `FLOWCORTEX_APP_PUBLIC_URL` or `SPRING_MAIL_HOST` is unset; the
  `dev` profile defaults them to `http://localhost:5173` and `localhost:1025`, so
  for a bare `bootRun` start the sink first: `docker compose up -d mailpit`.
  The public overlay (`compose.aws.yaml`) refuses to start until
  `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT` (usually 587), `SPRING_MAIL_USERNAME`
  and `SPRING_MAIL_PASSWORD` name a real SMTP relay, and it turns on SMTP login
  over STARTTLS, so account mail never lands in a sink there. To try a relay
  from the local stack, set the same four plus `SPRING_MAIL_SMTP_AUTH=true` and
  `SPRING_MAIL_SMTP_STARTTLS=true` in `.env`.
  Every mail comes from one sender, `FLOWCORTEX_MAIL_FROM_NAME`
  <`FLOWCORTEX_MAIL_FROM`> (default `Nodi <no-reply@flow-cortex.dev>`), and carries a text
  and an HTML part. `FLOWCORTEX_MAIL_LINK_SECRET` (at least 32 bytes) and
  `FLOWCORTEX_APP_PUBLIC_URL` become required once a care or promotional mail exists;
  `FLOWCORTEX_MAIL_LINK_RATE_LIMIT` and `FLOWCORTEX_MAIL_LINK_RATE_WINDOW` (defaults 10 per
  `60s`) bound the public unsubscribe-link calls.
  Accounts still unconfirmed after `FLOWCORTEX_AUTH_UNCONFIRMED_ACCOUNT_RETENTION`
  (72h) are deleted.
- **SMS.** No SMS is delivered. Compose sets `FLOWCORTEX_SMS_SENDER=outbox`, so each code
  goes to the `sms_outbox` table (kept 7 days), which admins read in the console
  (`GET /api/v1/admin/sms-outbox`, mapped only with that setting), or:

  ```bash
  docker compose exec postgres psql -U flowcortex flowcortex \
    -c "SELECT phone_e164, body, created_at FROM sms_outbox ORDER BY created_at DESC LIMIT 5"
  ```

  A bare `bootRun` has no sender: with `FLOWCORTEX_PHONE_VERIFICATION_ENABLED=true` it refuses
  to start until `FLOWCORTEX_SMS_SENDER=outbox` and a `FLOWCORTEX_PHONE_HASH_SECRET` of at
  least 32 characters are set too (compose supplies a dev-only one). The public overlay
  `compose.aws.yaml` turns phone verification off until a real SMS sender exists. Sending
  codes is rate-limited per member (10 codes and 3 different numbers a day), per client IP
  (30 an hour), per number and overall; the `FLOWCORTEX_PHONE_*` variables in `.env.example` set the limits.

**Connector key.** The compose stack needs `FLOWCORTEX_CONNECTORS_ENCRYPTION_KEYS_K1` in `.env`,
generated with `openssl rand -base64 32` (the `change-me` placeholder stops the backend). A bare
`bootRun` with `SPRING_PROFILES_ACTIVE=dev` uses the dev keyring instead. Key ids are lower-case
(`KEYS_K1` is id `k1`, and `CURRENT` must say `k1`). To rotate, add
`FLOWCORTEX_CONNECTORS_ENCRYPTION_KEYS_<ID>` to `.env` and a matching
`FLOWCORTEX_CONNECTORS_ENCRYPTION_KEYS_<ID>: ${...:?...}` line under `backend.environment` in
`docker-compose.yml` (compose forwards only the variables it names), then switch `CURRENT`.
Retiring a key means removing both lines.

**Resetting state.** `docker compose down -v` deletes every volume (database,
broker, store), so the next `up` seeds from scratch. You need it, or the narrower
fix named in each case, when:

- **Queue settings changed.** Queue arguments are fixed once a queue exists, so
  changing `FLOWCORTEX_MEDIA_CONSUMER_TIMEOUT` (or the delivery limit in code) on an
  existing broker makes the backend stay not-ready and log one ERROR naming the
  queue and the differing argument. Delete **every** job queue — `media.jobs`,
  `media.render.jobs`, `media.audio.jobs`, `media.fetch.jobs`, `media.overlay.jobs`, `provider.jobs` and `provider.video.jobs` — and restart the backend, or `down -v`:

  ```bash
  docker compose exec rabbitmq rabbitmqctl delete_queue media.jobs
  docker compose exec rabbitmq rabbitmqctl delete_queue media.render.jobs
  docker compose exec rabbitmq rabbitmqctl delete_queue media.audio.jobs
  docker compose exec rabbitmq rabbitmqctl delete_queue media.fetch.jobs
  docker compose exec rabbitmq rabbitmqctl delete_queue media.overlay.jobs
  docker compose exec rabbitmq rabbitmqctl delete_queue provider.jobs
  docker compose exec rabbitmq rabbitmqctl delete_queue provider.video.jobs
  docker compose up -d backend
  ```

  Deleting a queue drops the messages still waiting in it, so stop the workers first
  (`docker compose stop worker render-worker audio-worker overlay-worker fetch-worker provider-worker provider-video-worker`) if any run is in flight. The queues
  are recreated by the backend at startup with the new argument.
- **A store key was rotated.** `minio-init` creates a user for the new
  `BACKEND_S3_ACCESS_KEY` / `WORKER_S3_ACCESS_KEY` but leaves the old one in place.
  Remove it (`<old access key>` is the previous value):

  ```bash
  docker compose run --rm --no-deps --entrypoint sh minio-init -c \
    'MC_HOST_ROOT="http://$MINIO_ROOT_USER:$MINIO_ROOT_PASSWORD@minio:9000" mc admin user remove local <old access key>'
  ```
- **Runs from before the media engine.** A database from an earlier checkout can
  hold runs whose input is raw JSON text; they display as such. `down -v` clears
  them.

**Staging and live on one host.** `.github/workflows/deploy.yml` runs on the host's own
runner once ci is green on a push. Each environment has its own checkout, `.env`, volumes
and images:

| Branch | Stack | Checkout | Overlays after `docker-compose.yml` |
|---|---|---|---|
| `main` | staging, `https://app.staging.<domain>` | `/home/ubuntu/flow-cortex-staging` | `compose.aws.yaml`, `compose.staging.yaml` |
| `production` | live, `https://app.<domain>` | `/home/ubuntu/flow-cortex` | `compose.aws.yaml` |

The live Caddy serves both. It passes the staging hosts to `staging-edge`, the only
staging service on the shared network `flow-cortex-edge`; staging publishes no host port.

First setup of staging, in this order:

1. **DNS first.** Point the A records `app.staging.`, `admin.staging.` and
   `media.staging.<domain>` at the host before the live stack gets this release;
   until they resolve, its certificate requests for them fail.
2. **Memory and disk.** With the live stack busy, `free -h` must show room for a second
   one: compare `available` with what `docker stats --no-stream` adds up to. When memory
   runs out, the kernel ends staging processes first (`oom_score_adj`). Check `df -h` too:
   each stack keeps its own images and the previous set.
3. **Live stack.** Deploy a release that has `compose.staging.yaml` to it once: that
   creates `flow-cortex-edge`. Do not create the network by hand; compose refuses to
   adopt it.
4. **Checkout and `.env`.** As the runner's user, clone the repository to
   `/home/ubuntu/flow-cortex-staging` and copy `.env.example` to `.env` there. Generate
   every secret anew; share none with the live `.env`. Then set:
   - `COMPOSE_FILE=docker-compose.yml:compose.aws.yaml:compose.staging.yaml`, so that a
     command typed in that folder uses the overlays too (the workflow sets it itself);
   - `DOMAIN=staging.<domain>`;
   - `COMPOSE_PROFILES=` and `OLLAMA_BASE_URL=`, both empty, with hosted models instead:
     a second local model server takes about 6 GB more memory;
   - `EGRESS_ACL_FILE` to a copy of its own outside the checkout, and the `SPRING_MAIL_*`
     relay;
   - no `SPRING_PROFILES_ACTIVE=dev` line: staging is public.
5. **Variables.** Set the repository variables `DEPLOY_URL` (`https://app.<domain>`) and
   `STAGING_DEPLOY_URL` (`https://app.staging.<domain>`). While the one it needs is empty,
   a deploy stops before it changes anything.
6. Merge into `main`, or run the `deploy` workflow on `main` by hand.

**When a deploy fails**, at the build, the start or the check of the URL, the workflow
checks out the previous commit, puts its images back (kept as `:previous`) and starts them
without a build; the run still ends red. A first deploy has nothing to go back to. Database
migrations are not undone, so a release must leave a schema the previous one can run on.

**Upgrading an existing deployment** (a host with its own `.env` and volumes, such
as the demo server). Compare the host's `.env` with `.env.example` before pulling a
new release: compose refuses to start **any** service while a required variable is
missing, and names it. For the Ad Video release:

1. Add to `.env`:
   - **required:** `PROVIDER_RABBITMQ_USER` and `PROVIDER_RABBITMQ_PASS` — the provider
     worker's own broker user (letters, digits and `. _ ~ -` only; it goes in a URL);
   - optional, defaults shown in `.env.example`: `RUN_INPUT_RETENTION_DAYS`,
     `FLOWCORTEX_MEDIA_PROVIDER_MAX_RUNTIME`, `FLOWCORTEX_MEDIA_PROVIDER_QUEUE_TIMEOUT`.
2. Re-run both one-shot init services, so the broker user, the store policies and
   the run-input expiry exist (each is idempotent), then bring the rest up:

   ```bash
   docker compose up -d --force-recreate rabbitmq-init minio-init
   docker compose up -d
   ```

3. If `FLOWCORTEX_MEDIA_CONSUMER_TIMEOUT` changed, delete the job queues as in
   **Queue settings changed** above; otherwise the backend stays not-ready.

**Upgrading to the local text models.** The default text and embedding models changed
from Gemini to Ollama, and Ollama is off until `.env` sets `OLLAMA_BASE_URL`. On a host
that changes nothing, an `llm.text` step without a pinned model still runs on Gemini, but
chat and every other text feature fail. Do one of these before `up`:

- keep Gemini: in `.env`, set `FLOWCORTEX_CHAT_MODEL` for chat,
  `FLOWCORTEX_EMBEDDING_MODEL=gemini-embedding-001`, and the slots
  `FLOWCORTEX_DUB_TRANSLATE_MODELS`, `FLOWCORTEX_SUPPORT_ASSISTANT_MODEL`,
  `FLOWCORTEX_IMAGE_INSPECTION_MODELS`, `FLOWCORTEX_CV_CHECK_MODELS`,
  `FLOWCORTEX_CV_RANK_MODEL`, `FLOWCORTEX_QA_QUESTIONS_MODELS`,
  `FLOWCORTEX_RUN_INSIGHT_MODELS` and `FLOWCORTEX_CHAT_MEMORY_MODELS` to Gemini ids, and
  `FLOWCORTEX_CV_CHECK_SHORT_REPORT=false` for the full CV report; or
- use Ollama: set `COMPOSE_PROFILES=local-llm` and
  `OLLAMA_BASE_URL=http://ollama:11434/v1`.

Two old values in `.env` stop the backend from starting, so remove them or raise them:

- `GEMINI_ANSWER_TIMEOUT` below `60s` (`120s` with two assistant models): the Help Center
  assistant's models would outlast it;
- `FLOWCORTEX_CHAT_MEMORY_LEASE` below `250s` (`500s` with two memory models): the lease
  must cover two passes.

**Upgrading to the video worker pool.** Video clips now go to their own queue,
`provider.video.jobs`, which the backend declares at startup, and run on
`provider-video-worker`; `provider-worker` keeps script, storyboard and speech.
The `VIDEO_*`, `SEEDANCE_*`, `VEO_*` and `WAN_*` settings in `.env` now reach only
the video worker. New optional settings, defaults in `.env.example`:
`PROVIDER_VIDEO_WORKERS` (2), `FLOWCORTEX_MEDIA_PROVIDER_VIDEO_MAX_RUNTIME` (10m) and
`FLOWCORTEX_MEDIA_PROVIDER_VIDEO_QUEUE_TIMEOUT` (15m); `FLOWCORTEX_MEDIA_PROVIDER_MAX_RUNTIME`
is back to 2m, since it no longer covers clips. Upgrade with `provider.jobs` empty
(`rabbitmqctl list_queues name messages`): `provider-worker` answers a clip job the old
backend left there with `contract_violation` instead of running it, so that run fails and
has to be started again. Rolling the backend back to a build without `provider.video.jobs`
leaves any clip jobs waiting on that queue unconsumed, so drain it first. The provider
broker user needs read access to the new queue, which `rabbitmq-init` grants, so re-run it
before the video worker starts:

```bash
docker compose up -d --force-recreate rabbitmq-init
docker compose up -d --build
```

A video worker started before that re-run fails to consume (`ACCESS_REFUSED`) and keeps
reconnecting with backoff until the permission exists.

**Upgrading to link downloads.** `fetch_video` jobs go to their own queue, `media.fetch.jobs`
(the backend declares it at startup), and run on `fetch-worker`. Set `FETCH_S3_ACCESS_KEY`,
`FETCH_S3_SECRET_KEY`, `FETCH_RABBITMQ_USER` and `FETCH_RABBITMQ_PASS` in `.env` first (compose
refuses to start any service without them; the two broker values use only letters, digits and
`. _ ~ -`), then re-run `minio-init` and `rabbitmq-init` so the `flowcortex-fetch` store user and
policy and the worker's broker user exist before the worker starts:

```bash
docker compose up -d --force-recreate minio-init rabbitmq-init
docker compose up -d --build
```

Optional, defaults in `.env.example`: `FETCH_PLATFORM_LINKS_ENABLED`, `FETCH_UPSTREAM_ROTATES`
and `FLOWCORTEX_MEDIA_MAX_RUNTIME_FETCH_VIDEO`.

**Upgrading to clips made from the product photo.** Both clip steps now send the run's
first product photo (`image_1`) to the video provider: Veo receives the bytes, Seedance
and Wan a presigned URL that lives as long as the clip job may run (at most one hour). The
provider store user may now read
`runs/*/inputs/image_1` and no other run input, and writes only below a step attempt
(`runs/*/steps/*/attempts/*`), so it cannot replace a run input it sends to a vendor.
Re-run `minio-init` so the store applies that policy, or clip jobs fail reading the photo:

```bash
docker compose up -d --force-recreate minio-init
```

With `VIDEO_PROVIDER=seedance` or `wan`, set `S3_PUBLIC_ENDPOINT` in `.env` to the
store's public HTTPS address (`https://media.<domain>`; `compose.aws.yaml` sets it from
`DOMAIN`). The vendor downloads the photo from there, so `http://localhost:9000` cannot
work, and `provider-video-worker` refuses to start until the value is an `https://` URL.
Runs started before the upgrade finish without the photo.

**Upgrading across the speech contract change** (the Edge TTS release). Speech jobs
and results now carry the approved script revision and its provenance, and neither
side accepts the old shape, so an old message must not meet a new service:

1. **Before pulling or building the release**, so the old images are still the ones
   compose starts: stop new Ad Video work by setting
   `FLOWCORTEX_PRODUCT_VIDEO_ENABLED=false` and running `docker compose up -d backend`,
   and hold off script approvals for the window.
2. Keep the **old** backend and provider worker running until both provider queues
   show `0`. The old backend is what consumes `provider.results`, so stopping it
   first leaves old results behind for the new one to reject:

   ```bash
   docker compose exec rabbitmq rabbitmqctl list_queues name messages
   ```

3. Stop both, pull the release, then start the backend and the provider worker together,
   re-running `minio-init` so the narrowed provider store policy is applied:

   ```bash
   docker compose stop backend provider-worker
   docker compose up -d --build --force-recreate minio-init backend provider-worker
   ```

   Then set `FLOWCORTEX_PRODUCT_VIDEO_ENABLED` back and apply it with
   `docker compose up -d backend`.

The migration `V2026.10.14.004__product_video_speech_input_backfill.sql` gives runs
whose script was approved before the upgrade the revision the new speech step needs.
A run that reached the speech step on the old contract and was not backfilled fails
with `contract_violation`; start it again.

**Port 5173 already taken** (another local project, say). Publish the member app
on another port with an override file kept outside the checkout, and list the new
origin for uploads:

```bash
cat > ~/flow-cortex.ports.yaml <<'EOF'
services:
  frontend:
    ports: !override
      - "127.0.0.1:5190:8080"
EOF
# in .env:
#   COMPOSE_FILE=docker-compose.yml:/home/<you>/flow-cortex.ports.yaml   (an absolute path)
#   MINIO_API_CORS_ALLOW_ORIGIN=http://localhost:5190,http://127.0.0.1:5190
docker compose up -d
```

Without the new origin, the browser's upload is blocked by CORS.

This is for running/demoing the assembled stack. Day-to-day coding is still
faster with the compose infrastructure + `./gradlew bootRun` + `npm run dev`
(hot reload) as in §1 and §2.

### Trying the simulated credit top-up

A simulation: there is no bank and no money, and any member can mark their own order paid. It is off by default.

1. In `.env` set `FLOWCORTEX_BILLING_VIETQR_SIMULATION_ENABLED=true`, and keep `SPRING_PROFILES_ACTIVE=dev`
   (without `dev` the backend refuses to start) and `FLOWCORTEX_CREDITS_ENABLED=true` (the screens need credits;
   compose defaults to on, a bare `bootRun` without `.env` does not).
2. Rebuild and restart the app: `docker compose up -d --build backend frontend` (or restart `bootRun` with the same
   variables and `npm run dev -w frontend`).
3. `curl http://localhost:8080/api/v1/features` should show `"credits":true` and `"simulatedTopups":true`.
4. Sign in to the member app as `member1`, open `/billing/topups` (or select the balance in the header), pick a
   package, and on the payment screen use the test panel to send the exact amount. The screen reports completion once
   the credits are in the wallet. **Do not transfer money to the code shown.**

An order stays open for `FLOWCORTEX_BILLING_VIETQR_ORDER_LIFETIME` (default `PT15M`). What the other panel choices do
is listed in [the feature page](docs/features/credit-topup/README.md).

## 4. Observability overlay (optional)

`compose.observability.yaml` adds traces (Tempo), logs (Loki), metrics
(Prometheus + a PostgreSQL exporter) and dashboards (Grafana), all fed by one
OpenTelemetry collector. No core service depends on it: without it the backend
and the worker still create trace ids and log them, they just export nothing.

```bash
# .env needs GF_SECURITY_ADMIN_PASSWORD and POSTGRES_EXPORTER_PASSWORD (see .env.example);
# without the first, compose refuses to start and names the variable.
docker compose -f docker-compose.yml -f compose.observability.yaml up -d --build
# or, to make every `docker compose` command include it, add this line to .env:
#   COMPOSE_FILE=docker-compose.yml:compose.observability.yaml
```

- Grafana: <http://127.0.0.1:3000>. Sign in as `admin` with `GF_SECURITY_ADMIN_PASSWORD`;
  anonymous access and sign-up are off. Dashboards: Media engine, Spring Boot 3.x
  Statistics and JVM (Micrometer) for the backend, RabbitMQ-Overview, PostgreSQL
  Database, and Silo object store. Where the vendored ones come from:
  `observability/grafana/dashboards/SOURCES.md`.
- The admin password is applied only when the `grafana_data` volume is first
  created; changing `GF_SECURITY_ADMIN_PASSWORD` later has no effect. To change it
  on an existing volume (the new password is read from stdin, not the command line):

  ```bash
  printf '%s' '<new password>' | docker compose -f docker-compose.yml -f compose.observability.yaml \
    exec -T grafana grafana cli admin reset-admin-password --password-from-stdin
  ```
- Prometheus: <http://127.0.0.1:9090> (Status → Targets shows backend, rabbitmq,
  minio and postgres-exporter). Its API answers cross-origin requests only from
  `http://127.0.0.1:9090`, and its OTLP and remote-write endpoints take writes
  without authentication, so the port stays on loopback.
- Only those two ports are published, on loopback. Tempo, Loki, the collector,
  the exporter, the backend's 8081 and the broker's 15692 stay inside the compose network.
- The overlay sets `MINIO_PROMETHEUS_AUTH_TYPE=public` so Prometheus can scrape the
  object store without a token. While it is on, the store's metrics also answer
  without credentials on <http://127.0.0.1:9000/minio/v2/metrics/cluster>. That is
  loopback-only here; a shared or deployed host needs a bearer token instead.

Turning the overlay on recreates `backend`, `worker`, `render-worker`, `audio-worker`, `overlay-worker` and `minio`, which take their
exporter and metrics settings from it, and they come back healthy.

**Trace a failed job.** In the admin SPA (<http://127.0.0.1:5174>), open
**Media jobs** and copy the failed row's full job id. In Grafana, open
**Explore → Loki** and run:

```
{service_name=~"flow-cortex|flow-worker|render-worker|audio-worker|overlay-worker"} | jobId="<job id>"
```

Render jobs log as `render-worker`, audio separation jobs as `audio-worker` and overlay jobs as `overlay-worker`; the API's and the workers' lines for that job appear: dispatch, pickup, the worker's
`input downloaded` / `job answered`, and the API's `Job result applied` with the
error code. Expand a line and follow its `trace_id` link to Tempo. The trace runs
from the run's HTTP request through the job publication, the worker's processing
(with its `ffprobe` child span) and the API's result handling. In a trace,
**Logs for this trace** leads back to the log lines. A step the reaper closed has
its own trace (the reaper's), and its log lines carry the same `jobId` and `runId`.

**Check it end to end.** After one "Check a video file" run (upload, run, download), pass
the `X-Trace-Id` response header of `POST /api/v1/workflows/{id}/runs` to:

```bash
scripts/check-telemetry.sh <trace id>
```

It checks for one trace across both services, for log lines from both, for every
metrics target `up`, and for zero `X-Amz-Signature` / `X-Amz-Credential` /
`X-Amz-Security-Token` (any case) in the trace and log stores. The scanned traces
must include that run's trace and the upload-grant and outputs-URL requests. It
exits non-zero on any miss, and gives up after `TOTAL_TIMEOUT_SECONDS` (600).

The scan covers only what the stores return for the last `SINCE_MINUTES` (default
60), so run it within the hour after the run. Older data, and data stamped with a
time outside that window, is not read: a clean result says nothing about it. It
needs `bash`, `python3`, GNU `date` and `docker` on the host, and `curl` in the
Grafana image (Tempo and Loki are reached from inside that container).

**Memory.** Measured with `docker stats` after a few runs: about 1.15 GiB for the
overlay. Roughly: Tempo 500 MiB, Grafana 410, Loki 110, Prometheus 80,
collector 60, exporter 13. Every overlay service has a `mem_limit`; together
they cap the overlay near 2.3 GiB.

**Turn it off.** Remove the `COMPOSE_FILE` line from `.env` first if you added
it, then recreate the core from the core file alone:

```bash
docker compose --env-file .env up -d --remove-orphans
```

That removes the overlay containers and recreates `backend`, `worker`, `render-worker`, `audio-worker`, `overlay-worker` and `minio`
with their core settings: exporters `none`, and minio metrics behind auth again.
Do not use `docker compose -f docker-compose.yml -f compose.observability.yaml down`,
which stops the core too. Removing only the overlay services is not enough either,
because it leaves the backend and the worker exporting to a collector that is gone.
Telemetry data stays in the `tempo_data`, `loki_data`, `prometheus_data` and
`grafana_data` volumes.

The exporter's read-only `flowcortex_monitor` role stays in PostgreSQL. To drop it
too (the next overlay start creates it again):

```bash
docker compose exec postgres psql -U flowcortex -d flowcortex -c 'DROP ROLE IF EXISTS flowcortex_monitor;'
```

## Troubleshooting

- **Gradle can't find a JDK 25 / toolchain error** → `JAVA_HOME` isn't pointing
  at a JDK 25. Export it (e.g. in `~/.bashrc`) and reopen the shell.
- **Port 5173 already in use** → `npm run dev` falls back to the next free port;
  read the URL it prints. For the compose stack, remap the port as in §3 and list
  the new origin in `MINIO_API_CORS_ALLOW_ORIGIN`.
- **An upload fails in the browser but `scripts/smoke-probe.sh` passes** → the
  page's origin is missing from `MINIO_API_CORS_ALLOW_ORIGIN`.
- **The backend never turns healthy** → `docker compose logs backend`. The ERROR
  "The media broker topology could not be declared" means a changed queue setting
  on an existing broker (see "Resetting state" in §3).
- **The backend stops at startup with `Detected resolved migration not applied to
  database: 2026.11.26.530`** → your local database ran `V2026.11.26.610` or
  `V2026.11.26.900` before the model catalog migration `V2026.11.26.530` reached
  `development` (it merged after them), and Flyway refuses an older version than
  one already applied. Start the backend once with
  `SPRING_FLYWAY_OUT_OF_ORDER=true` added to the `bootRun` environment (or to
  the `backend` service in compose): Flyway applies `.530` and anything else
  pending, then later starts no longer need the flag. Throwaway data can instead
  be reset as in "Resetting state" (§3). Shared environments deploy from `main`
  and `production`, which receive these migrations together in version order, so
  they are not affected.
