# Nhật ký quyết định kiến trúc — Flow-Cortex

Mỗi ADR ghi **Bối cảnh → Quyết định → Hệ quả**. Mục mới được thêm ở cuối. Mỗi quyết định hiện có phần tóm tắt tiếng Việt, kèm bản chi tiết lịch sử và các phép đo gốc. Tiêu đề lịch sử giữ anchor để tham chiếu.

---

## ADR-0001 — Adopt the reference conventions in tiers

Áp dụng quy ước DigiShield theo từng tầng để khởi động nhanh. Phạm vi sản phẩm và cấu trúc build đã được cập nhật bởi các quyết định sau.

- **Status:** the tiering below still holds; two parts are superseded. Product
  scope is full feature parity with Xood (ADR-0007, "Xood is the functional
  target", 2026-11-06), not a scaled-down personal project. The single Gradle
  module and the deferred `buildSrc` / Spring Modulith / contract-first / CI
  tiers have landed (ADR-0003, ADR-0005, `.github/`).
- **Context:** Flow-Cortex adopts the DigiShield reference repo's conventions,
  but DigiShield is a multi-team enterprise system (9 modules, Terraform/EKS,
  three static-analysis gates, full BRD/FRD/ADR doc set). Copying all of that
  on day one, before any product code exists, is over-engineering.
- **Decision:** Adopt only "Tầng 0–1" at the start:
  - Git discipline (Conventional Commits + protected `main`) — copied verbatim.
  - `.editorconfig`, ESLint/Prettier, layered package structure.
  - A single Gradle module (not a multi-module build) until a second bounded
    context actually exists.
  - Coverage (JaCoCo / Vitest) **measured, not gated** — the gate is a later,
    separate decision once real numbers exist.
  - Deferred: convention plugins (`buildSrc`), Spring Modulith, Checkstyle/
    SpotBugs gates, contract-first codegen, CI/CD, Terraform.
- **Consequences:** Fast to start and easy to run. When the project grows,
  promote to a multi-module build (extract `buildSrc` convention plugins), turn
  the coverage measurement into a ratchet gate, and add the deferred tầng in
  order. The reference repo remains the template for each step.

---

## ADR-0002 — Java 25 + Spring Boot 4.1, Gradle Kotlin DSL

Dùng Java 25, Spring Boot 4.1 và Gradle Kotlin DSL để đồng bộ toolchain. Các test MVC và import cần theo cách tổ chức package của Spring Boot 4.

- **Context:** Match the reference stack and the JDK already installed on the
  dev machine.
- **Decision:** Java 25 toolchain, Spring Boot 4.1.0, Gradle 9.6.1 (Kotlin DSL),
  `io.spring.dependency-management` for BOM-managed versions.
- **Consequences:** Spring Boot 4 reorganised some packages — e.g. the MVC test
  slice (`@WebMvcTest`) moved to `org.springframework.boot.webmvc.test.autoconfigure`
  and now needs `spring-boot-starter-webmvc-test` (it is no longer part of
  `spring-boot-starter-test`). Keep this in mind when copying Boot 2/3 examples.

---

## ADR-0003 — Modular monolith via Spring Modulith

Tách monolith thành các mô-đun nghiệp vụ được Spring Modulith kiểm tra. Mô-đun giao tiếp qua package công khai `api`.

- **Context:** The `workflow` module is the second bounded context, exactly
  the trigger ADR-0001 named for promoting off a single Gradle module. A
  layering convention enforced only by code review (as in ADR-0001's "Tầng
  0–1") does not scale past one contributor — a cross-module import that
  shouldn't exist can land silently.
- **Decision:** A Gradle multi-module build (`:boot:app` composition root +
  `:modules:user`/`:modules:workflow` + `:shared:web`/`:shared:security`) with
  Spring Modulith (BOM 2.1): every module is an `@ApplicationModule` with an
  explicit, exhaustive `allowedDependencies` list, and `:boot:app`'s
  `ModularityTests.verify()` fails the build on any undeclared cross-module
  import. Chosen over splitting into separate deployable services for the
  same "gradual extraction" rationale as the DigiShield reference repo's own
  ADR-001 — a real network/deploy boundary isn't warranted yet for a
  two-module solo project, but the code is laid out to extract cleanly later.
- **Consequences:** A direct sub-package of `com.flowcortex` (e.g.
  `com.flowcortex.api`) becomes its own Modulith module the moment anything is
  added to it — composition-root-only code lives under `com.flowcortex.app.*`
  instead. Cross-module reuse must go through a module's `@NamedInterface`
  `api` package, never its `domain`/`infrastructure` internals. Extracting a
  module into its own deployable later is a smaller, lower-risk move than it
  would have been from one flat package tree.

---

## ADR-0004 — Flyway migrations, `ddl-auto: validate`

Flyway quản lý schema thông qua migration có phiên bản ngày. Hibernate kiểm tra schema bằng `ddl-auto: validate` khi khởi động.

- **Context:** Both business modules need persistence. Letting Hibernate
  auto-generate/alter the schema (`ddl-auto: update`/`create`) is convenient
  but non-reproducible across environments and silently drifts as entities
  change; a versioned migration tool makes schema changes explicit and
  reviewable instead.
- **Decision:** Flyway owns the schema — date-versioned migrations
  (`V<yyyy.MM.dd>.NNN__*.sql`) under `classpath:db/migration` — and Hibernate
  is `ddl-auto: validate` only: it checks entity mappings against what Flyway
  already applied and never mutates the schema itself. One dialect
  everywhere (Postgres) makes `validate` hold identically in every profile —
  Testcontainers Postgres for every test, the compose `postgres:17` service
  for dev, no H2 anywhere (H2 lacks `jsonb`/`timestamptz`, and enabling it
  would mean disabling Flyway for that profile, falsifying the very
  guarantee this ADR is about). On Spring Boot 4.1, Flyway needs three
  dependencies, not the commonly-documented one: `flyway-core` +
  `flyway-database-postgresql` (without it Flyway silently no-ops on an empty
  database) + `spring-boot-flyway` (Boot 4.1 split `FlywayAutoConfiguration`
  into its own starter — without it Flyway never runs at all).
- **Consequences:** Every schema change is an explicit, committed migration
  file reviewable in a PR — no environment can silently drift via auto-DDL,
  and a mapping/migration mismatch fails startup loudly instead of
  corrupting data at runtime. As of this change every table is greenfield
  (task group 3 has zero rows anywhere), so every migration to date is a
  plain `CREATE`; the expand → migrate → contract dance only starts to
  matter the day a populated table needs to change shape.

---

## ADR-0005 — Contract-first OpenAPI + generated frontend client

Lưu snapshot OpenAPI và sinh client frontend từ hợp đồng. CI kiểm tra snapshot và client khi hợp đồng thay đổi.

- **Context:** The backend and frontend are two separate codebases (no
  shared TypeScript monorepo), so nothing stops a controller's response
  shape from silently drifting away from what the frontend was hand-typed
  to expect — the exact failure mode a contract needs to catch at CI time,
  not at runtime in front of a user.
- **Decision:** `springdoc-openapi-starter-webmvc-ui:3.1.1` (pinned exactly —
  the version that resolved springdoc's early-Boot-4/Jackson-3 introspection
  friction, issues #3169/#3268) generates the live document at
  `/v3/api-docs`; a backend test writes it to the committed `docs/openapi.yaml`,
  the single source of truth. `orval` generates a typed `fetch`-based client
  from that file into `packages/api-client/src/generated/` (`npm run gen:api`;
  it lived in `frontend/src/api/generated/` until ADR-0008 shared it between
  both SPAs).
  Both `backend-ci` and `frontend-ci` regenerate their artifact and run
  `git diff --exit-code` against it, so an uncommitted regeneration on
  either side — a controller change without a refreshed snapshot, or a
  snapshot change without a refreshed client — fails CI.
- **Consequences:** The frontend's types can never silently diverge from
  what the backend actually serves; a mismatch is a CI failure, not a
  runtime surprise discovered later. Every controller change now carries a
  small extra step before commit (`./gradlew test` regenerates the
  snapshot; `npm run gen:api` at the repo root regenerates the client). The snapshot must be
  byte-deterministic across regenerations or the diff check itself becomes
  flaky — enforced by pinning a fixed relative `servers: - url: /` rather
  than letting springdoc bake in the test's random port.

---

## ADR-0006 — RFC 9457 `ProblemDetail` + Jakarta Bean Validation as the uniform error contract

Chuẩn hóa lỗi HTTP bằng `ProblemDetail` theo RFC 9457 và xác thực đầu vào bằng Jakarta Bean Validation.

- **Context:** An inconsistent per-endpoint error shape is a gap the
  DigiShield adoption analysis found in that very reference repo. Flow-Cortex
  wants one uniform, machine-parseable error contract from the first
  controller onward, not retrofitted after several modules already disagree.
- **Decision:** A global `@RestControllerAdvice` in `:shared:web` — extending
  `ResponseEntityExceptionHandler` so Spring MVC's own 405/415/406 handling
  is preserved rather than collapsed into generic 500s — maps every handled
  exception (`NotFoundException`, `ConflictException`, authentication/
  authorization failures, and Jakarta Bean Validation failures via
  `MethodArgumentNotValidException`/`ConstraintViolationException`) to
  `application/problem+json` (RFC 9457) with `type`/`title`/`status`/`detail`
  always set, plus a field-keyed `errors` member on validation failures.
  Every inbound request `record` carries `@Valid` + Jakarta constraints.
- **Consequences:** Every module's controllers get 400/401/403/404/409/500
  handling for free — a new module only has to throw the shared exception
  types, which is why `shared :: web` is in every module's
  `allowedDependencies` (ADR-0003). Clients, including the generated
  frontend client (ADR-0005), get one predictable error shape to branch on
  instead of a different one per endpoint.

---

## ADR-0007 — Media engine: RabbitMQ + a Python worker + an S3-compatible store

Tách tác vụ media ra worker Python, truyền công việc và kết quả qua RabbitMQ, lưu tệp trong kho tương thích S3. Bên dưới ghi riêng quyết định về tải tệp, timeout và retry.

- **Context:** The pipeline's real work (download, demucs, FFmpeg) is slow,
  CPU-bound and Python-native, so it cannot run inside an API request or an
  API thread. The engine needs a durable hand-off to a separate process, a
  bound on every state a step can sit in, results applied exactly once despite
  at-least-once delivery, and a place for large files that never streams them
  through the API. This change ships that path with one capability, `probe`
  (ffprobe), on the seeded "Check a video file" workflow.
- **Decision — messaging:** RabbitMQ `4.3.6-management` (4.2's community
  support ended 2026-07-31). The API declares the topology at startup: exchange
  `media` (direct, alternate exchange `media.unrouted`), quorum queues
  `media.jobs`, `media.results`, `media.progress`, dead-lettering through
  `media.dlx` to one DLQ each. Outbound jobs go through Spring Modulith's event
  publication registry as the transactional outbox (a job exists iff the claim
  committed), with a resubmitter for failed publications; inbound results and
  progress are transactional `@RabbitListener`s. Alternatives: **SQS**
  (AWS-only), **Kafka** (partition head-of-line blocking, no per-message ack, a
  5-minute poll interval — the right tool for the later run-event stream
  (superseded by ADR-0009), the wrong one for tasks), **BullMQ** (no Java client),
  **a DB-table queue** (couples the worker to the schema; a broker was chosen for
  its learning value), and the **delayed-message plugin** for backoff (archived).
- **Decision — worker:** Python 3.12, one blocking `pika` connection owned by
  the main thread, prefetch 1, the handler on one worker thread that reaches
  pika only through `add_callback_threadsafe`. Message shapes are JSON Schemas
  in `contracts/`, validated by Bean Validation in Java and by generated
  pydantic models in Python. The worker is keyless and has no internet egress:
  its only compose network is `internal`.
- **Decision — input:** the member uploads the file through a stateless
  presigned PUT into a separate uploads bucket; the API derives the key from
  the caller's identity and HEADs the object when the run starts. Two buckets
  (`flowcortex-uploads`, `flowcortex-media`) instead of prefixes, because R2
  tokens cannot scope by prefix. URL ingest left this change: an IP-pinned HTTP
  guard cannot protect yt-dlp, which the reference system's worker runs on
  `params.url` unguarded (Xood `xood-media-worker/tasks/video_fetch.py:140-145`;
  its `_is_private_host` exists only at `src/swap_lib.py:496`). The download
  capability must therefore use egress isolation (a forward proxy or a
  dedicated network).
- **Decision — store:** `minio/*` has been 404 on Docker Hub since 2026-09-11,
  and `quay.io/minio/*` is frozen at 2025-09-07 with CVE-2026-41145, so the
  store is Silo, pinned by digest:
  `pgsty/silo:RELEASE.2026-09-16T00-00-00Z@sha256:635197cb9f36d01bee221d34d1c7d7960f6a95c48b0b6c01d99cd13bdae51a46`
  (amd64 + arm64; `mc` is bundled, so the one-shot init uses the same image).
  Garage is the fallback if Silo stops releasing. Production runs the same Silo
  on the Oracle A1 VM's block volume. Config is provider-neutral (`S3_*`), so
  another S3-compatible store is a configuration change.
- **Decision — timeouts and retries:** Temporal's three bounds: a queue
  deadline set at claim (`queue_timeout`), a lease from **pickup** extended by
  each heartbeat (`lease_expired`), and a run deadline per delivery
  (`run_timeout`), enforced by a backend reaper. `attempt` is an API-owned
  fencing token that every result CAS checks; it stays 1 here, and transient
  failures are retried by the broker only. API-owned retry (`attempt + 1` with
  backoff, Temporal's model) is the follow-up for the first real capability,
  demucs.
- **Measured during apply (not assumed):**
  - **Delivery limit on 4.3.6 quorum queues:** with `x-delivery-limit=3` a
    message is delivered 4 times, then dead-lettered with reason
    `delivery_limit`. A reject and a channel close with the message unacked are
    counted; a nack and a consumer-timeout return are not (they raise the new
    `x-acquired-count` instead). So the worker's transient path backs off, then
    rejects, never nacks.
  - **Presigned PUT on Silo:** `content-length` is signed, and a wrong byte
    count or Content-Type is refused with 403. Expiry is checked when the
    request starts: a PUT that starts inside a 5 s TTL and ends after it gets
    200.
  - **CORS:** Silo's CORS is global and env-only; a comma-separated
    `MINIO_API_CORS_ALLOW_ORIGIN` works (each listed origin is echoed, any
    other gets no allow header).
- **Bugs worked around (Spring Modulith 2.1.0 and 2.1.1; worth reporting
  upstream):** AMQP externalization drops the configured `.headers(...)`, so
  a `RabbitTemplate` before-publish post-processor sets the job's message and
  correlation ids. The insight starter CGLIB-proxies exposed
  `GenericFilterBean`s, and startup dies with an NPE; servlet filters are
  marked as infrastructure beans, which it skips.
- **Consequences:**
  - `/readyz` covers the topology declaration at startup and then ignores the
    broker, by design: the outbox and the resubmitter cover a broker outage,
    while a broker in readiness would turn a broker blip into a full outage.
    A broker-down alert belongs on the overlay's metrics.
  - A result whose routing key matches no queue is parked on `media.unrouted`
    instead of being dropped, and the reaper closes its step.
  - Only the first step of a workflow may be remote: its input is the
    uploaded file, which only the first step receives.
  - The backend and the worker share the broker's default account, acceptable
    only because every broker port is loopback-bound. A dedicated
    least-privilege worker user arrives with the `deploy-oracle-a1` change.
  - Queue arguments are immutable on the broker: changing the consumer timeout
    or the delivery limit on an existing broker leaves the backend not ready
    until the queue is deleted (LOCAL_SETUP.md §3).
  - **Divergence from DigiShield:** it has no broker in its compose, runs its
    worker as a Spring profile of the same JAR and keeps events in-process
    (Modulith only). Here the cross-process hop is the broker and the worker
    is a separate Python service, because the capabilities are Python tools.
  - **Xood is the functional target:** Nodi FlowCortex is built toward feature
    parity with Xood (`xood-backend`, `xood-frontend`, `xood-admin`,
    `xood-media-worker`, `xood-clay-render`) at their `main` branch. Every Xood
    capability, including every media-worker task, is in scope and is ported
    domain by domain. Xood
    sets *what* the product does; this ADR and ADR-0001…0008 set *how* it is
    built. Adopted as-is: the inline/remote split (HTTP-provider steps stay in
    the API, where the keys live), a backend reaper for stale steps, a keyless
    worker. Ported with a safer mechanism, same behaviour: message bodies get a
    JSON Schema in `contracts/` instead of none; an unknown capability is
    refused instead of falling back to a default; results return over the
    broker instead of an HMAC callback; URL fetch (`video_fetch`) runs behind
    egress isolation instead of unguarded.
  - ADR-0009 supersedes the earlier plan that named Kafka for a later run-event
    stream: run events go to the browser over SSE, fanned out between backend
    instances through a RabbitMQ exchange.

---

## ADR-0008 — npm workspaces + a separate admin SPA

Dùng npm workspaces để chia sẻ mã giữa ứng dụng thành viên và SPA quản trị. Mỗi giao diện giữ điểm vào và quy trình build riêng.

- **Context:** The engine needs an operator view (every user's runs, the media
  jobs with their delivery counts and timeout markers, user management) that
  members must never load. The member SPA and that console would otherwise
  copy the generated API client and the error-boundary code.
- **Decision:** A separate `admin/` SPA (Vite, React, the same tooling as
  `frontend/`), its own nginx image (listening on 8080 in the container,
  published on host port 5174), with one permission table
  (`can(role, action)`) that both the route guard and the sidebar read. The
  repo root is an npm workspace (`frontend`, `admin`, `packages/*`) with one
  lockfile; `packages/api-client` holds the orval-generated client
  (ADR-0005) and `packages/ui-kit` the route error boundary and the client
  error reporter. Both are source packages consumed by Vite and TypeScript
  directly, with no build step. The alternative, `/admin/*` routes inside the
  member SPA, was rejected for learning value, and because it ships the admin
  code to every member.
- **Consequences:** Users moved from the member app to the console. The admin
  API (`/api/v1/admin/**`) has its own security chain and kill switch. Both
  SPA images build from the repo root, so a root `.dockerignore` keeps
  `backend/`, `worker/` and every `node_modules` out of the context. Nothing
  imports a sibling app by relative path (AGENTS.md §10); the packages are
  the sanctioned shared code. CI installs once at the root and runs each check
  across the workspaces.

---

## ADR-0009 — Realtime transport: Server-Sent Events

Dùng Server-Sent Events để đẩy cập nhật tiến độ và trạng thái từ backend đến giao diện.

- **Context:** A run advances on the worker and in the API, and the run page
  learned about it by polling `GET /api/v1/runs/{id}` on a timer. The product
  needs push for run progress now and for chat later, always from the server to
  the browser. Several backend instances may run, and a browser can hold the
  stream through nginx in the frontend container and, in the AWS overlay,
  through Caddy as well.
- **Decision — transport:** Server-Sent Events over `GET /api/v1/realtime/stream`
  with repeated `topic` query values (`user`, `run:<uuid>`; a later module adds
  a topic by registering a `TopicAuthorizer`). SSE is one-way, rides plain
  HTTP, and the browser resumes it with `Last-Event-ID`. Alternatives: a
  **WebSocket** gateway (Xood runs three) is two-way and heavier than a one-way
  push needs; two directions are a later ADR. **LISTEN/NOTIFY** or **Redis** for
  fan-out were not added. **Kafka**, which ADR-0007 named for this stream, is
  not needed: the events are signals that a refetch repairs, not a log.
- **Decision — auth:** the client uses `fetch` with `Authorization: Bearer` and
  parses the stream in `packages/api-client`; native `EventSource` is not used.
  The access token lives in storage and the only cookie is path-scoped to
  `/api/v1/auth`, so `EventSource` cannot authenticate here without a new ticket
  endpoint or cookie. The endpoint answers 401 before any stream byte for a bad
  token or a deleted user, 400 for a topic no authorizer claims, 404 for a
  topic the caller may not read (a foreign run looks like a missing one), and
  429 past the per-user cap. A stream ends cleanly at the expiry of the token
  that opened it, and the client reconnects with its refreshed token.
- **Decision — events:** `run.updated` carries only `{runId}`; the client
  refetches the run, so the owner-scoped read model stays the one source of
  truth. Each frame has `id: <instanceId>:<seq>`, `event: <type>` and a JSON
  `data`. A heartbeat comment (`: ping`) goes out every 15 s.
- **Decision — fan-out and replay:** publishing sends the event to the durable
  fanout exchange `realtime.events`; each instance, the publisher included,
  consumes it from its own exclusive, auto-delete queue (`x-max-length` 10,000)
  and delivers to its local streams, so there is one delivery path. Messages are
  non-persistent. Each instance keeps an in-memory replay ring (1,000 events or
  120 s). A `Last-Event-ID` naming this instance and a seq inside the ring
  replays; anything else, including another instance's id, gets one `resync`
  event and the client refetches. A consumer that recovers from a broker failure
  sends `resync` to every open stream. Limits: 8 topics per stream and 5 streams
  per user, per instance; client backoff 1-30 s with full jitter. All are
  starting values, measured only for the heartbeat.
- **Decision — threads:** the module never blocks a caller. `publish` hands the
  event to its own single-thread executor with a bounded queue, and a full queue
  drops the event with a WARN; the hub owns its scheduler for heartbeats, expiry
  and writes. Neither is exposed as a Spring `TaskScheduler` or `Executor` bean,
  because Boot's shared pools back off when one exists. A bounded broker connect
  timeout keeps a hung broker from holding a committing thread. On context close
  the hub completes every stream so graceful shutdown does not wait on them.
- **Decision — proxies:** nginx gets a `/api/v1/realtime/` location with
  `proxy_buffering off`, a `proxy_read_timeout` of 150 s (ten heartbeats) and no
  `add_header`, since a location that declares one drops the server-level
  security headers; the backend also sends `X-Accel-Buffering: no`. Caddy routes
  that path to `frontend:8080` without `encode`, whose default matcher includes
  `text/*`, while every other path keeps compression. No polling fallback is
  kept: two live paths for one thing is the debt this decision removes.
- **Amendment (2026-11-15, support-realtime-gateway) — revocation and the admin
  app:** a `TopicAuthorizer` may declare its topics revocable. The hub asks it
  again about each of them every `flowcortex.realtime.recheck-interval` (60 s)
  on its own `realtime-recheck` thread, never on the heartbeat and write threads,
  and completes a stream it refuses without an error event, which frees the
  user's slot; the client's reconnect then gets 404. An authorizer that throws
  keeps the stream until the next recheck, so a database blip does not drop every
  stream at once, and the token expiry still bounds the stream. Run, chat and
  `user` topics are not revocable and are never rechecked. The admin app's nginx
  and its Caddy site carry the stream the same way the member app's do.
- **Consequences:**
  - Supersedes the ADR-0007 consequence that left run events to a later Kafka
    stream, and that Decision's naming of Kafka for it.
  - The client owns the SSE parser and the reconnect loop, locked by tests.
  - A signal lost while connected is repaired by `resync` on consumer recovery
    and by the client's refetch on every reconnect and window focus; a publish
    dropped on a full queue is repaired only by the next event, reconnect or
    focus.
  - Replay is per instance, so a reconnect that lands on another instance
    resyncs; correctness costs one refetch.
  - A browser holds few HTTP/1.1 connections per origin; one stream per open
    run page and the per-user cap keep a normal session inside it.
  - Out of scope: two-way channels (a later ADR) and a durable event log.
  - The realtime module depends on `user :: api` and never on `workflow`; run
    ownership reaches it through the `TopicAuthorizer` SPI.

---

## ADR-0010 — Egress isolation: one forward proxy with a domain allowlist

Định tuyến truy cập ra ngoài qua forward proxy với danh sách tên miền cho phép. Các phần bên dưới ghi phạm vi áp dụng và cấu hình triển khai.

- **Context:** ADR-0007 left URL ingest out because an IP-pinned HTTP guard
  cannot protect yt-dlp, and required the download capability to run behind
  egress isolation (`docs/ADR.md:191-196`, `:263-264`); this entry fulfils
  that. Every outbound call the stack makes today:
  - the backend: the Google OAuth token exchange and key fetch (both over
    `HttpURLConnection`), the help-center Gemini client (`HttpURLConnection`),
    the dub-step Gemini client (JDK `HttpClient`), and SMTP, which in the AWS
    overlay goes to an external relay;
  - the provider workers: `urllib` in the OpenAI, Seedance, Veo and Wan
    adapters, the Edge TTS websocket, and result downloads, which the adapters
    already restrict in code to a few vendor domains;
  - the media worker makes none.

  Before this change `backend` and both provider workers sat on the default
  compose network, which has a route out, so a bug in any of them could reach
  any host, including the cloud metadata address.
- **Decision:** a forward proxy plus a domain allowlist is the only way out.
  - **Proxy:** `egress-proxy` runs Smokescreen v0.1.0 with a default-deny
    policy (`enforce`) and a hostname allowlist. It sits on `internal` and on
    `egress`, the only network with a route out, and publishes no port.
    `backend`, `provider-worker` and `provider-video-worker` are attached to
    `internal` only, so a connection that skips the proxy fails.
  - **Private ranges:** after DNS resolution Smokescreen refuses private,
    loopback, link-local and carrier-grade-NAT addresses (and IPv6 forms that
    embed IPv4), even for an allowlisted name. Compose service names and the
    metadata address are therefore unreachable through it. No range exception
    is configured.
  - **Engine choice:** Smokescreen was built for SSRF defence, so the private
    range block is its default behaviour, and SMTP over CONNECT needs no port
    exception. It publishes no image for v0.1.0, so `infra/egress-proxy/`
    builds one: the release tarball is fetched per architecture and checked
    against pinned SHA-256 values, and the runtime stage is
    `gcr.io/distroless/static:nonroot` pinned by digest. `egress-proxy` also
    starts with `--disable-acl-policy-action=open` and loads its ACL through
    `--egress-acl-file`, because Smokescreen v0.1.0 enforces the disabled
    policy only on an ACL given by that flag (an `acl_file` in the config
    file alone still starts on an open default). The committed ACL therefore
    cannot be widened to an open policy by editing its default.
  - **Open tier for URL downloads:** a second service, `egress-fetch`, runs
    the same image with the policy `open` (any public host) behind the same
    private-range block, rate limits (100 concurrent requests, 50 requests per
    second, burst 150, 50 concurrent CONNECT tunnels) and its own network
    `fetch`, which is `internal` and has no member but `egress-fetch` and
    `fetch-worker`. Only URL-fetch code joins `fetch`; `backend`, the media
    worker and the provider workers stay on `internal` and cannot reach it.
    `fetch-worker` (the media image on `media.fetch.jobs`, `fetch_video` only)
    is the one URL-fetch service: it sits on `internal` and `fetch`, holds no
    database credential, and has its own object-store key that can only write
    under `flowcortex-media/runs/`, so a compromised downloader reads no
    upload and no run object.
  - **Topology:** services that publish a host port keep `default` (a
    published port on a container whose only networks are internal did not
    work when tried), so `postgres`, `mailpit`, `frontend` and `admin` are on
    `default` and `internal`. `127.0.0.1:8080` is kept by a one-line relay,
    `api-publish` (`alpine/socat`, pinned by digest), on `default` and
    `internal`, so every caller of that address is unchanged.
  - **Clients:** the backend JVM gets `JAVA_TOOL_OPTIONS` with the proxy and a
    `http.nonProxyHosts` list for the internal services; the provider workers
    get `HTTP_PROXY`, `HTTPS_PROXY` and `WSS_PROXY` (the Edge TTS websocket
    reads `WSS_PROXY`) and a `NO_PROXY` list for `minio`, `rabbitmq` and
    `otel-collector`. In the AWS overlay SMTP goes through the proxy with the
    Jakarta Mail `mail.smtp.proxy.host` and `.port` properties.
  - **Guard:** `scripts/check-egress-isolation.sh` reads
    `docker compose config` for the base file and each overlay and fails when
    an application service regains a non-internal network, when anything but
    the two proxies is on `egress`, when a proxy publishes a port, when
    `fetch` is not internal or has a member besides `egress-fetch` and
    `fetch-worker`, when `fetch-worker` leaves `internal` and `fetch`, or when
    its object-store key or broker user equals another service's. CI runs it.
  - **Allowlist per environment:** the committed list is
    `infra/egress-proxy/acl.yaml`, seeded with the hosts the code calls:
    `*.googleapis.com`, `api.openai.com`, `api.replicate.com`,
    `replicate.delivery`, `*.replicate.delivery`, `*.bytepluses.com`,
    `*.volces.com`, `*.aliyuncs.com` and `speech.platform.bing.com`. Compose
    mounts the file named by `EGRESS_ACL_FILE` (default: the committed one);
    `compose.aws.yaml` requires the variable, so the AWS host keeps its own
    copy outside the checkout, with its SMTP relay host added.
  - **Add a host without a code deploy:** edit the file `EGRESS_ACL_FILE`
    names, then run `docker compose up -d --force-recreate egress-proxy`. No
    application image is rebuilt and neither the backend nor a worker is
    restarted. A live reload was not measured, so recreate is the documented
    path. Policy `report` (allow and log unlisted hosts) exists for finding
    hosts before enforcing.
  - **URL downloads and yt-dlp:** they run in `fetch-worker` and use
    `egress-fetch` and nothing else,
    because yt-dlp resolves and follows hosts a vendor allowlist cannot list,
    and an IP-pinned HTTP guard cannot protect it (ADR-0007). The risk that
    remains is that a URL-fetch bug can send traffic to any public host; the
    private-range block, the rate limits, the internal-only `fetch` network
    and the guard script bound it. **No residential upstream proxy exists at
    launch**: nothing has measured that a platform blocks the cloud address,
    and an upstream proxy adds cost and a third party that sees every URL. A
    measured platform block on the deployment's address reopens that decision;
    the hook is an upstream-proxy setting on `egress-fetch`, so no application
    code changes. Adding it is a change of its own. The open tier itself is
    reopened for review if the limits prove wrong for real traffic: the values
    are Smokescreen's README example, not tuned to Nodi.
- **Alternatives:**
  - **Squid:** rejected. Its default configuration uses the private ranges as
    source ACLs, so a destination block has to be written by hand and kept
    correct, and it denies CONNECT to ports other than 443 by default, so SMTP
    through the proxy needs an exception. Smokescreen gives both for free.
  - **No proxy: a host firewall, or `enable_ip_masquerade=false` on
    `default`:** rejected. Neither is portable to the compose smoke job, and
    the second fails open when the host does its own NAT.
  - **A single enforce-only proxy with no open tier:** rejected, because URL
    downloads cannot be allowlisted.
  - **Dropping the `backend` publish and sending callers through `frontend`:**
    rejected: `/readyz` is not under `/api/`, so the nginx proxy and several
    scripts and docs would change.
- **Consequences:**
  - **High availability:** a single `egress-proxy` container with
    `restart: unless-stopped`. It is a single point of failure for third-party
    calls; replicas are the follow-up. The image has no shell, so there is no
    container healthcheck and dependents wait with `service_started`.
  - **Fail closed:** while the proxy is down, or when a client ignores the
    proxy settings, the call fails instead of connecting directly: the
    network is internal. The Python adapters raise `TransientError` on
    `URLError`, and Google sign-in answers its existing token-endpoint
    failure.
  - **An allowlist gap breaks one provider** while the rest work.
    Operator-supplied base URLs (`SCRIPT_PROVIDER_BASE_URL`,
    `FLOWCORTEX_PROVIDER_BASE_URL`, `SEEDANCE_BASE_URL`, `GEMINI_BASE_URL`)
    point at hosts the seed cannot know, so the operator lists the exact host.
    A `*.` glob does not match the bare domain: `SEEDANCE_BASE_URL` may be the
    bare `bytepluses.com` (`worker/src/flowcortex_worker/provider/seedance_adapter.py:226`
    accepts it), which then needs its own entry, and a `GEMINI_BASE_URL` host
    outside `*.googleapis.com` needs one too.
  - **Client rule for later changes:** the JDK `HttpClient` and
    `HttpURLConnection` honour the JVM proxy properties, so a client built on
    them needs no extra setting. Any other client library is checked against
    the proxy when it is introduced, or configured with the proxy explicitly;
    Reactor Netty does not honour the properties by default. A client that
    ignores them fails closed on the internal network, which is a defect to
    fix, not a bypass.
  - **Services with a published port keep a route out** (`default`), so they
    must not run URL-fetching or other outbound-call code; the guard script
    lists them by name, and a new service fails the check until it is
    internal-only or consciously added to that list.
  - **Large downloads:** result downloads of up to 100 MB pass through the
    proxy; a 32 MB ranged download through `egress-proxy` completed in 2.7 s,
    and the tunnel idle timeout on slower or larger transfers was not measured.
  - **Client address:** direct calls to `127.0.0.1:8080` now reach `backend`
    from the relay container. Every host caller already shared one address,
    so per-IP limits behave as before; browser calls through `frontend` keep
    the forwarded client address.
  - **Operator docs:** `LOCAL_SETUP.md` describes which services have no
    internet route and how to add a host.

## ADR-0011 — GPU workers: external APIs first, self-host later

Dùng API ngoài cho công việc cần GPU trong giai đoạn đầu. Đánh giá lại phương án tự vận hành theo nhu cầu và chi phí thực tế.

- **Context:** Xood is the functional target (ADR-0007, `docs/ADR.md:252`), and
  part of its media work is GPU-class: face swap, upscaling, FLUX.2 image
  generation, SAM 2.1 role tracking, RT-DETR role suggestion, LaMa overlay
  clean-up, demucs stem separation, Depth Anything / clay render and Blender
  preview. Every change that ports one of them needs to know whether it is a
  provider adapter, a CPU handler or a self-host item; without this entry each
  re-decides it. Vendor calls already leave from a provider worker today
  (Seedance on BytePlus, WAN on Replicate), and the backend calls Google OAuth
  and Gemini, while OpenAI calls leave from a provider worker; ADR-0010 lists
  both tiers. No fal integration exists, and
  `infra/egress-proxy/acl.yaml` has no fal host. Production is described as an
  Oracle A1 VM (`docs/ADR.md:203`); whether it offers a GPU was not verified.
- **Decision — policy:** GPU-class capabilities are served by external APIs
  (fal, Replicate, BytePlus) called per use first, and self-hosted on a GPU
  later, once the threshold below is met. The per-call price of an API is a
  `rateCardRef` row of the rate-card contract owned by the
  `step-pricing-contract` change, not a new price table here;
  `step-pricing-contract` is a dependency that is not on `origin/development`
  yet (`CreditAccounts.estimate(List<String>)` is the only pricing surface
  there).
- **Decision — boundaries kept:** a vendor API is called by the backend or by a
  provider worker (the two tiers ADR-0010 lists). The media worker stays
  keyless with no internet egress (ADR-0007, `docs/ADR.md:185`). Vendor calls
  leave through ADR-0010's "Egress isolation: one forward proxy with a domain
  allowlist": the adapter change that first calls a new vendor host adds it to
  `infra/egress-proxy/acl.yaml` and to the adapter's in-code result-download
  host list. ADR-0007 is not edited here; reconciling its "HTTP-provider steps
  stay in the API, where the keys live" (`docs/ADR.md:258`) with the
  provider-worker tier is left open.
- **Decision — classes:** *API-available* means Xood's code calls a vendor API
  for that capability. *CPU-first* means no API is confirmed, so the capability
  runs on CPU first. *Self-host-later* means the capability is, or would be, a
  GPU item once the threshold is met. Each row separates what Xood's code
  proves (a cited `file:line`) from what a provider catalogue claims; a
  catalogue claim reads `verified @ <URL, date>` or `unverified` with what
  would settle it. No catalogue was read for this entry (no web access in the
  authoring session), so every catalogue cell is `unverified`: reading the
  fal, Replicate and BytePlus catalogues for the capability settles it, and a
  row that turns out API-available is an edit of that one row.

  | Capability | Class | Xood evidence | Catalogue status | Next change |
  |---|---|---|---|---|
  | Upscale: clarity, seedvr2, flux video, SUPIR | API-available | fal queue API: `clarity-upscale.provider.ts:78,120`; `seedvr2-upscale.provider.ts:89,128`; `flux-video-upscale.provider.ts:186-188`; `supir-upscale.provider.ts:11-15`, registered at `providers.module.ts:434` | unverified: fal model pages not read | `provider-upscalers` |
  | Face swap video, whole person (`video.person_swap`) | API-available | fal `fal-ai/pixverse/swap`: `fal-pixverse-swap.provider.ts:75,129` | unverified: the "Endpoint verified 2026-09-07" note is Xood's own claim; the fal page would settle it | `provider-face-swap-detect` |
  | Face swap image and video, face only | no commercial path verified | InsightFace inswapper, "free/non-commercial, internal use": `face-swap.provider.ts:28,72` (CPU sidecar), `video-swap.provider.ts:35,110`, `Dockerfile.gpu:2-4` | n/a: the model licence restricts commercial use, so a licensed model or API would settle it | none (a later licence decision) |
  | FLUX.2 image generation | API-available for image generation in general; FLUX.2-klein itself self-host-later | `flux2-klein-selfhost.provider.ts:22-26` (self-hosted on Xood's GPU), `providers.module.ts:318`; `byteplus-seedream.provider.ts` and `gemini-pro-image.provider.ts` exist | unverified: a FLUX.2-klein listing on fal or Replicate would settle it | `worker-gpu-self-host` for FLUX.2-klein |
  | demucs (`audio.separate`) | CPU-first | `tasks/demucs.py:295` (`device="cpu"`), `Dockerfile.local-demucs`; `demucs-separate.provider.ts:28-36` (self-hosted on a separate media box over HTTP, not a vendor) | unverified: no API found; a fal or Replicate demucs model would settle it | `worker-audio-separate-speakers-beats`; GPU in `worker-gpu-self-host` |
  | SAM 2.1 (`video.track_roles`) | CPU-first, feasibility unmeasured, expected to promote | `tasks/track_roles.py:33-35` (GPU figure only: T4 on g4dn.xlarge, SAM 2.1 tiny) | unverified | `worker-track-roles`; GPU in `worker-gpu-self-host` |
  | RT-DETR (`video.role_suggest`) | CPU-first | `tasks/role_suggest.py:3`; `video-role-suggest.provider.ts:11` ("GPU worker") | unverified | `worker-trend-role-suggest`; GPU in `worker-gpu-self-host` |
  | LaMa (`image.clean_overlay`) | CPU-first | `image-clean-overlay.provider.ts:35` ("FREE (self-host)"); `tasks/image_clean_overlay.py:76` (`lama_inpaint`); `requirements.txt:39` | unverified | `worker-image-clean-overlay` |
  | Depth Anything / clay render | CPU-first; GPU self-host-later | `xood-clay-render/depth.py:37-39` (CPU fallback, "roughly 10x slower"); `ark.py` calls BytePlus for generation | unverified | `worker-gpu-self-host` (clay pipeline is a separate follow-up) |
  | Blender preview (`video.preview`) | CPU-first | consumer `video-project/preview/preview-job.ts:18` names a "worker blender"; its source is not in the available Xood copies | unverified: no per-call API known | `worker-blender-preview`; GPU render in `worker-gpu-self-host` |

  Paths are relative to the Xood repositories `xood-backend/src/providers/providers/`
  (`*.provider.ts`), `xood-media-worker/` (`tasks/`, `Dockerfile*`,
  `requirements.txt`) and `xood-clay-render/`, at the origin/main commits read:
  `xood-backend` f1aaea107, `xood-media-worker` 1b8f15c63, `xood-clay-render`
  d89eaf235. The
  face-only rows are not ported: product parity for face swap is the fal
  whole-person swap.
- **Decision — threshold:** a capability moves from an API to self-hosting
  when, for that capability, `S` (trailing-30-day API spend, calls times the
  `rateCardRef` price) is at least `H` (all-in monthly cost of the smallest GPU
  host that meets the capability's latency), and the measured call volume would
  keep that host busy for at least a fraction `U` (utilisation) of its hours.
  The constants `U`, the review period, `H` and the call volume are not set
  here; the `worker-gpu-self-host` proposal fills them once rate-card rows and a
  checked GPU price exist. No capability moves before they are filled, and this
  entry carries no figure for them.
- **Decision — promotion of CPU-first capabilities:** a CPU-first capability is
  promoted, to an API or to self-hosting, when its measured P95 CPU wall time
  exceeds the capability's `flowcortex.media.max-runtime` value. The handler
  change measures it: `worker-track-roles` for `video.track_roles` (expected
  to promote: Xood's only figure is for a GPU), `worker-trend-role-suggest` for
  `video.role_suggest`, `worker-audio-separate-speakers-beats` for
  `audio.separate`, `worker-image-clean-overlay` for `image.clean_overlay` and
  `worker-blender-preview` for `video.preview`. Clay render has no measuring
  change yet: `worker-gpu-self-host` or the clay-pipeline follow-up must name
  its owner before it can cross the threshold.
- **Consequences:**
  - API-available rows go to the provider-adapter changes
    `provider-face-swap-detect` (whole-person swap) and `provider-upscalers`
    (all four upscalers, though the roadmap row names three). Both add the fal
    queue and result hosts (Xood evidence `queue.fal.run`, `*.fal.media`; a
    `*.` glob does not match the bare domain) to `infra/egress-proxy/acl.yaml`
    and to the adapter's result-download host list.
  - CPU-first rows go to `worker-track-roles`, `worker-trend-role-suggest`,
    `worker-audio-separate-speakers-beats`, `worker-image-clean-overlay` and
    `worker-blender-preview`; each owns the measurement that promotes it.
  - Self-host-later items (GPU image, GPU autoscale, FLUX.2-klein, and the GPU
    leg of demucs, SAM 2.1, RT-DETR, Depth Anything and Blender) belong to
    `worker-gpu-self-host`, a follow-up that also chooses the host and vendor;
    this entry chooses neither.
  - The face-only face-swap rows have no owner until a licensed model is
    chosen. Whole-person swap compliance (deepfake audit logging, AI-content
    labelling) is not gated by this entry.

## ADR-0012 — Connector credential key custody

Tách việc lưu giữ khóa khỏi dữ liệu thông tin xác thực của connector. Các phần bên dưới mô tả ranh giới truy cập khóa.

- **Context:** a member's connector secrets (a Telegram bot token, an HTTP
  connector's API key) are stored in `connector_auth` and read back by the
  server to call the third party. A database dump or backup alone must not
  yield a usable secret, keys must be rotatable without a data migration, and
  a ciphertext copied from one member's row to another must not decrypt.
  The stack is a single-host Compose deployment (`compose.aws.yaml`) with no
  cloud key service wired in. The choice was made when the store
  landed and recorded in
  `openspec/changes/archive/2026-11-08-connector-auths-encrypted-credentials/proposal.md:90`;
  this entry is its permanent home.
- **Decision:** an environment keyring, with the key id inside the stored
  value and the row identity bound into the ciphertext.
  - **Cipher:** AES-256-GCM through the JDK's `javax.crypto` (12-byte random
    nonce, 128-bit tag, 32-byte key from base64); no new dependency.
  - **Stored value:** one `text` string, `kid.iv.tag.ct` (each part but the
    key id base64). The key id matches `[a-z0-9]{1,16}`; decryption uses the key
    the value names, encryption uses the current one.
  - **Associated data:** `userId|provider`, so a value moved to another
    member's row or another provider's row fails authentication.
  - **Keyring:** `FLOWCORTEX_CONNECTORS_ENCRYPTION_CURRENT` names the current
    key id and `FLOWCORTEX_CONNECTORS_ENCRYPTION_KEYS_<ID>` holds each key
    (`openssl rand -base64 32`). Rotating is: add a key, switch the current id;
    values under the old key stay readable until it is retired.
- **Alternatives rejected:**
  - One unversioned env key: no rotation path, and a wrong key shows up only
    when a secret is read.
  - A cloud KMS envelope: a cloud SDK, a network call on every read, an egress
    allowlist entry, and no KMS wiring in the single-host stack.
- **Consequences:**
  - **Losing a key makes the secrets stored under it unreadable;** the
    member is asked to connect again (`connector.credentialUnreadable`). Keys
    live in the host's environment, outside the repository and the database.
  - **The key and the data are in the same trust zone** (the host running
    the backend): this protects against a leaked database or backup, not
    against a compromised backend host.
  - **No re-encrypt job yet:** old values keep their old key id until a
    follow-up re-encrypts them, so a key cannot be retired while rows use it.
  - **No key custody beyond the host:** backing up the keyring is the
    operator's job and is documented in `.env.example`.

---

## ADR-0013 — Payment gateway

Tổ chức thanh toán qua cổng thanh toán và hợp đồng theo nhà cung cấp. Xem ADR-0028 cho bổ sung về MoMo.

- **Context:** Nodi will take payments through third-party providers that
  charge the payer on their own page and report the result later. Nothing in
  the stack touches a payment yet. A provider's result reaches us twice: the
  payer's browser comes back to a return URL, and the provider calls us. Only
  the second is something the provider vouches for. Callbacks are retried and
  can arrive out of order, so a "last write wins" handler can double-credit or
  move a settled payment backwards. ADR-0007 sends our own worker's results
  over the broker instead of an HMAC callback; a third-party provider cannot
  publish to our broker, so that rule does not carry over. Payments open only
  in Vietnam (the region gate), so the only currency is VND.
- **Decision:** one gateway shape for every provider.
  - **Where adapters live:** in the backend, in `:modules:billing`, behind one
    provider port. No provider type crosses the port. Money state and the
    credit ledger change in one database transaction, which a separate process
    cannot join.
  - **Opening a payment:** the backend mints the order reference and the
    request reference and records the operation before it calls the provider
    through the port. A retry of the same operation reuses the same request
    reference, so the provider deduplicates it. The browser receives only the
    provider's pay URL. The return URL carries only our order reference and is
    observation-only: it feeds a journey event, never a state change.
  - **Outbound calls:** through `egress-proxy` and its allowlist (ADR-0010).
    Each adapter's change adds its provider host to `infra/egress-proxy/acl.yaml`.
  - **Inbound results:** a provider's asynchronous result arrives as an HTTPS
    callback on a backend route. The signature is verified over the raw request
    bytes before any JSON binding, because a binding step that drops unknown
    fields removes fields the provider signed. The verified payload is then
    normalised into the provider event of
    `contracts/payment-provider-event.schema.json`.
  - **Callback for an order that is not ours:** a verified callback whose order
    reference is not of our shape, or was never minted, is refused before
    normalisation, answered as the provider's protocol requires (so it stops
    retrying), logged without its payload and counted. Examples are a
    misconfigured merchant, a sandbox, or a replay from another environment.
  - **State authority:** only a verified provider callback or a
    server-initiated status query changes a payment's state. A journey event or
    a return URL never does. A verified callback is applied idempotently on
    (provider, request reference) or (provider, provider transaction id),
    changes state only when its amount equals the amount recorded at opening,
    and events are ordered by the provider's timestamp, not by the time we
    received them.
  - **Journey events:** the payer's page reports what the browser saw through
    `contracts/payment-journey-event.schema.json`. They are observations: not
    trusted, not tied to a member in the log, and no caller-chosen string
    reaches the log stream.
  - **Shapes:** the order reference is `fc_` plus 32 lowercase hex digits (35
    characters, within the 64-byte order-id ceiling providers set); the request
    reference is a UUID; amounts are integers in đồng.
  - **Off until contracted:** every adapter has its own enable property,
    default false, and the backend starts with every adapter off. The merchant
    contract and fees are signed by the operator before an adapter is turned on.
- **Alternatives:**
  - **A separate payment-gateway process that receives callbacks and relays
    them over the broker:** rejected. It adds a second public ingress and a
    second place for provider keys, and the state change still has to land in
    the backend's transaction.
  - **Polling-only settlement:** rejected. The payer usually returns before the
    provider has settled, and polling every open payment grows with traffic.
    A status query stays as the server-initiated way to settle a payment whose
    callback never arrived.
- **Consequences:**
  - **ADR-0007 is scoped, not reversed:** "results over the broker instead of
    an HMAC callback" governs our own worker, which can publish to our broker.
    A third-party provider cannot, so provider results come in as a signed
    callback.
  - **A new public route per provider:** each adapter exposes a callback route
    that must be reachable by the provider and must read raw bytes; its change
    owns the signature scheme and any source-address check.
  - **Foreign references are dropped, not stored:** the ledger can join on the
    order reference because every event carries one of our shape.
  - **A two-way door for now:** the two schemas have no consumer yet. Once an
    adapter, the checkout pages and the transaction ledger use them, an edit
    goes through the changes that consume them.
- **Amendment (2026-12-23) — credits after commit, and a simulated provider
  for dev:**
  - **Credits are added after commit, not in the payment's transaction.** The
    Decision said money state and the credit ledger change in one database
    transaction. A paid top-up instead commits its payment with a
    `PaymentStatusChangedEvent` carrying the credits, and the `credit` module's
    listener adds them afterwards, with retries. A unique index on
    `credit_ledger (source_id) WHERE kind = 'topup'` holds it to once per
    payment. `billing` still does not depend on `credit`.
  - **A simulated provider exists only in dev.** `vietqr` has no bank and no
    money: the order's own member asks for a bank notice, which goes through
    the callback inbox and the ledger. It carries no signature and has no
    public callback route, so "only a verified provider callback or a
    server-initiated status query changes a payment's state" does not hold for
    it: the signed-in member is the source. Expiry is applied from our own
    clock and states no provider time. It is off by default
    (`flowcortex.billing.vietqr-simulation.enabled`), and with it on the
    backend refuses to start without the `dev` profile. A real bank notice
    service would get its own provider key and replace only the source of the
    notice, with its own verification.

---

## ADR-0022 — Personal access tokens: decoder dispatch, role-less principal, route allowlist

Phân luồng bộ giải mã token, xác thực PAT với principal không mang vai trò và giới hạn các route chấp nhận PAT.

Number provisional until merge; see `openspec/changes/identity-step-up-pat`.

- **Context:** Admin accounts need to call the API from scripts without a
  browser session. Every bearer chain is a resource server over one `JwtDecoder`
  bean and every controller reads the caller as a `Jwt`, so a second credential
  type must arrive as a `Jwt` or each chain and controller changes.
- **Decision:**
  - **Resolved inside the shared JWT decoder.** `PatAwareJwtDecoder` sends a
    bearer starting with `fc_pat_` to the user module's authenticator and
    everything else to the HS256 decoder unchanged. The authenticator builds a
    `Jwt` with the owner's id as `sub`, the claim `fc_auth = "pat"` and **no
    `role` claim**, so a token carries no authority of its own; an unknown,
    expired, revoked or ineligible token is a `BadJwtException` (401) and no
    other credential is tried. No chain configuration and no controller changed.
  - **The route allowlist decides where a token may act**, independent of how
    admin routes authorize. `PatRouteInterceptor` matches the route pattern
    Spring resolved against `PatRoutePolicy` (workflows, runs, review tasks,
    uploads, product videos, credits, and `GET /api/v1/auth/me`) and answers
    403 `PAT_NOT_ALLOWED` for anything else, whatever the owner's role. A token
    cannot mint a step-up proof or another token. A role-guarded route that
    denies the role-less principal first is answered with the same code.
  - **The throttle runs before authentication.** `PatRateLimitFilter` counts
    every `fc_pat_` bearer, valid or not, against registry limiters keyed on
    the SHA-256 of the token (60 per minute, 1000 per day), so a replayed
    revoked or mistyped token is limited and nothing raw reaches the store.
  - **A switch.** `flowcortex.auth.personal-access-tokens.enabled` defaults to
    off: the token routes answer 503, every `fc_pat_` bearer answers 401, rows
    are kept and work again when it is turned back on.
  - **Stored form.** The token is `fc_pat_` plus 32 random bytes in base64url;
    only its SHA-256 hex is stored (`personal_access_token.token_hash`), and the
    raw value is shown once in the create response. Creating needs a single-use
    step-up proof minted by re-entering the password.
- **Consequences:**
  - **A database read per token request:** the decoder looks the token up and
    reads the owner row, so a demoted or suspended admin's tokens stop on the
    next request. The per-token budget bounds this per value, not across many
    distinct unknown values; a per-IP failed-token limiter is a follow-up.
  - **A login lockout does not stop issued tokens**, because anyone who knows an
    admin's email can cause one; revoke, suspension, demotion and the switch do.
  - **A route added under an allowlisted prefix is reachable by tokens
    automatically**, so a reviewer adding one checks it against this table.
  - **Changing the prefix or the hash** means revoking every issued token.

---

## ADR-0016 — Runtime settings registry

Đưa cấu hình runtime vào registry để đọc giá trị có kiểu và quản lý thay đổi theo từng khóa.

- **Context:** Operator-tunable values (the Help Center assistant switch and
  its four daily limits) were bound once from environment variables at
  startup, with one ad-hoc table per feature for the switch. Changing a limit
  meant a restart, there was no common history, and a console page would have
  needed per-feature code. Every later runtime switch would have repeated the
  pattern.
- **Decision:** One registry of typed keys, decided at read time.
  - **Declaration:** each module declares its own keys as `SettingDefinition`
    beans (key, type, bounds, code default, a supplier of the configured
    value); the settings module collects them at startup and refuses a
    duplicate, a malformed name, bounds with min above max, a configured value
    outside its bounds, and any key whose segment looks like a secret
    (`key`, `token`, `secret`, `password`). No secret is ever a setting.
  - **Composition:** one pure function decides every read. The environment is
    the configured layer. A switch is tri-state there: configured off vetoes
    whatever is stored, configured on turns the switch on when nothing is
    stored, unset defers to stored-else-code-default. An integer is stored,
    else configured. A stored value beats the configured one except for the
    veto.
  - **Reads never throw:** one primary-key query outside the caller's
    transaction, no cache. A failed read or unparseable stored text degrades
    by type (a switch to off, an integer to its configured value), increments
    `settings.read.degraded{key}` and logs the key, never the text.
  - **Writes:** one transaction per key under a per-key advisory lock; the
    value and its history row commit together, an unchanged value records
    nothing, and a reset deletes the stored value and records one row.
  - **Surface:** an admin API gated by `platform.setting.view|update` lists
    keys with their source, edits, resets and pages the history; the console
    Settings page renders any declared key from that API.
- **Consequences:**
  - A later key adds a declaration and copy, no store or page code.
  - A switch fails closed on a database fault, intended for cost-bearing
    switches; a key whose safe position is "on" needs a hold-last policy
    first.
  - Every read is one indexed query; a cache would need cross-instance
    invalidation and is deferred until there is more than one instance.
  - `support_settings` stays unread after the switch is copied, so rolling the
    release back still serves the pre-upgrade switch; a cleanup change drops
    it.

## ADR-0028 — MoMo payment provider

Tích hợp MoMo theo ranh giới của mô-đun thanh toán. Các phần bên dưới mô tả xử lý trạng thái và thông báo từ nhà cung cấp.

- **Context:** ADR-0013 defines one gateway shape for every provider and
  leaves each adapter to its own change. MoMo is the first adapter. It opens a
  payment on its own page, then reports the result twice: the payer returns to
  our return URL, and MoMo posts an IPN to a backend route. Outbound calls
  must go through `egress-proxy` and its allowlist (ADR-0010). No contract with
  MoMo is signed yet, so the adapter has to start switched off. The IPN is
  retried by MoMo and can be forged by anyone who can reach the route, so what
  is checked, in what order, and what is stored must be fixed before a payment
  can settle on it.
- **Decision:**
  - **Scope:** one-time payments. Recurring payments are added by
    `billing-recurring-mandates-a` on the same port.
  - **Where it lives:** the provider port and the MoMo adapter are in
    `:modules:billing`. No MoMo type crosses the port.
  - **Signing:** HMAC-SHA256, hex, over the field list MoMo declares for each
    request and callback kind, taken from the raw bytes parsed as strict JSON
    (duplicate keys, an absent signed field or a signed value that is neither
    a string nor an integral number are refused). Signatures compare in constant time. A signature failure is
    answered and counted without echoing any received value.
  - **Amount range:** 1,000 to 50,000,000 đồng, checked before anything is
    signed or sent, so an amount MoMo would refuse never leaves the process.
  - **Failures:** every outbound call is bounded by a timeout. A transport
    failure, a timeout or an unreadable answer is reported as unresolved: the
    payment is neither failed nor settled by it, because MoMo may have created
    it. A per-instance circuit breaker opens after 5 consecutive failures for
    30 s, then lets one probe through; a call it refuses says that nothing was
    sent, so that operation is not in doubt.
  - **Callback admission, in this order:** source allowlist (everything else
    is answered 403 before the body is read or the database touched) ->
    signature verification over the raw bytes -> reference check (our order
    reference shape and a minted order) -> cross-check of the order and amount
    through the order-lookup port -> one accepted inbox row per request id.
    Answers carry status only. A repeated request id is answered 204 and adds
    no accepted row; each rejected callback writes its own evidence row.
  - **Hand-off:** the callback only writes an inbox row, in a single insert
    with no wider transaction. The ledger reads accepted rows; no Modulith
    event or broker message is involved.
  - **Off by default:** `flowcortex.billing.momo.enabled` is false. When it is
    true, startup fails fast on a missing partner code or key, a base,
    redirect or IPN URL that is not absolute https with a host, or an
    unreadable source allowlist, rather than at the first payment. The sandbox
    host default lives only in `application.yml` and `.env.example`, so an
    explicitly blank base URL is reported instead of silently using it.
  - **Refund query matching:** a refund-query entry counts as ours when it
    names our order id, or when it is the only entry and names no order id.
    Deviation from Xood's `refund-query-outcome.ts`, which also accepts a sole
    entry naming another order: that would settle a refund MoMo never saw.
- **Alternatives:**
  - **Resilience4j for the breaker:** rejected. A new dependency whose
    count-based window needs a failure-rate setting to mimic "consecutive
    failures" and whose half-open state admits several calls; a small
    state machine over an injected clock is unit-testable.
  - **A Modulith event or a RabbitMQ message to hand the callback to the
    ledger:** rejected. The durable row is the hand-off; an event adds a
    delivery that can be lost between the row and the consumer.
  - **Record first, then verify:** rejected for the admission path. It costs a
    body read and a row per forged request; the allowlist and the signature
    check come first and only a request that passes them is stored, except the
    reference-check evidence row below.
  - **A runtime check instead of a startup check:** rejected. Configuration is
    static at startup, so the fault is knowable before the first payment.
- **Consequences:**
  - **ADR-0013 is refined in one sentence:** "foreign references are not
    stored" covers the provider event and payment state. A verified callback
    for an order that is not ours is still kept as a rejected
    `reference_not_ours` evidence row with its raw bytes and no event, so it is
    never read by the ledger yet remains evidence for a dispute or a
    misconfigured merchant. Logs still carry no payload value.
  - **The source allowlist assumes the current trusted ingress chain** (Caddy
    -> frontend nginx -> Tomcat) resolving the real caller. It must be revisited
    if a CDN or a public load balancer is added, or every callback becomes 403.
  - **The ledger consumes accepted rows** and owns turning them into payment
    state; this change stops at the durable row.
  - **MoMo cannot be enabled before an order lookup exists**, because the
    cross-check has nothing to ask.
  - **Settings move to runtime** with `payment-admin-settings`; until then
    they are application properties read at startup.

---

## ADR-0024 — A step may wait on a child run

Cho phép bước cha chờ một lượt chạy con và dùng kết quả của lượt con để tiếp tục.

- **Context:** ADR-0007's run engine runs one workflow's steps in order. A step
  either runs inline and returns its output, or hands a job to the media engine
  and waits for a media event. The `workflow.call` step type runs another
  workflow as part of a run, so a step must be able to wait on a whole run, and
  `workflow_run` must be able to name its parent.
- **Decision:**
  - **A third step mode, `NESTED`.** The step starts its child run inside its
    own claim transaction, so a crash cannot leave a running step with no child,
    and finishes when the child ends, the way a remote step finishes on a media
    event. No thread waits; `REMOTE` keeps meaning "media". The child is an
    ordinary run owned by the parent run's owner, started for the workflow's
    served steps, and charged step by step at its own claims, so nothing is
    charged twice; `workflow.call` itself is priced `free`.
  - **A run-finished signal at every terminal transition.** Wherever a run
    becomes `completed`, `error` or `cancelled`, the same transaction calls
    `ChildRuns.finished(runId)`, which publishes `ChildRunFinishedEvent` only
    for a run that has a parent step. The listener completes or fails the parent
    step with the existing compare-and-set on `running` and attempt, so a late
    or repeated signal changes nothing. Today these are
    `RunStepTransactions.completeRunIfAllStepsCompleted`, `failRunning` (and its
    settle branch), `settleIfCancelling` from `complete`,
    `RunCancellation.cancelRun` when it settles at once, and a child stopped by
    its parent.
  - **Stops go down the tree.** Stopping a run, or failing its `workflow.call`
    step (for instance by the reaper at its run deadline), stops the unfinished
    children, each under its own owner, and theirs in turn.
  - **Bounded shape.** Depth is 0 to 2, enforced by the executor and by a
    database check; a workflow naming itself or an ancestor is refused; one
    step attempt has at most one child (a unique index); a child may not be a
    Product Video run, need an upload, or contain an approval checkpoint.
    `flowcortex.workflow.call.max-runtime` bounds how long a step waits.
- **Consequences:**
  - `workflow_run` gains `parent_run_id`, `parent_step_id`,
    `parent_step_attempt` and `call_depth`; the migration is additive and
    two-way, and existing rows read as roots at depth 0.
  - **A new terminal transition must call `ChildRuns.finished`.** One that does
    not leaves the parent step waiting until its run deadline, then failing
    `run_timeout`. The list above is the places to check.
  - A lost signal costs at most the wait up to that run deadline.
  - The executor and `RunCreation` need the step registry, which takes the
    executor; they resolve it, and the start guards, when they run rather than
    at construction.

---

## ADR-0029 — A member's account deletion is a request with a grace deadline

Yêu cầu xóa tài khoản của thành viên là một bản ghi kèm hạn chờ khôi phục. Trạng thái được suy ra từ hạn chờ, các điều kiện chặn do từng mô-đun đóng góp qua SPI, còn việc xóa dữ liệu thực tế thuộc thay đổi finalizer riêng. Các phần bên dưới mô tả bản ghi, cổng chặn, quy tắc hủy và hệ quả.

- **Context:** A member can ask to leave, but erasing an account is
  irreversible and must wait for a recovery window. Access tokens are
  stateless and live 15 minutes, so ending sessions does not end a token
  already issued. Other modules own the data that decides whether an account
  may leave (running workflows, open Help Center requests), and Spring
  Modulith forbids reading their tables from the user module. Nothing erases
  data at the deadline yet, so the feature has to ship switched off.
- **Decision:**
  - **One request row plus a projection.** `account_deletion_request` records
    each request (`pending` or `cancelled`); a partial unique index allows one
    pending row per user, and the row carries no foreign key to the user so an
    administrator's hard delete keeps the record. `app_user` gains
    `deletion_requested_at` and `deletion_scheduled_at`, both set or both null
    by a database check, and the request, the projection and the revocation of
    every refresh session commit in one transaction.
  - **State is derived, never stored.** `NONE` when nothing is requested,
    `PENDING` while now is strictly before the deadline, `EXPIRED` at the
    deadline or later, or when the deadline is missing. Every reader
    (the gate, the status route, the session endpoint, cancel) calls the same
    comparison with the injected clock, so the deadline never depends on a job
    having run.
  - **A gate beside the phone gate.** One interceptor on `/api/v1/**` reads
    the projection from `app_user` by primary key on every request, never from
    the access token, and refuses everything except an explicit list: the
    session endpoint, sign-out, the public credential routes (listed one by
    one, not by prefix), the deletion routes themselves, the features list and
    client-error reports. It runs after the admin and token-route checks and
    before the phone gate, so a pending account is told about its deletion
    first. Sign-in is unchanged: a pending account signs in with its normal
    credentials, lands on its wall and may cancel; suspension still wins.
  - **Cancel up to the deadline only.** Cancel is a conditional update on a
    pending row whose deadline is still ahead; the same comparison decides
    whether a refusal is "expired" or "nothing pending".
  - **Blockers are contributed through an SPI.** The user module owns
    `AccountDeletionBlocker`; each module implements it for the data it owns
    and the user module never reads their tables. Keys are unique and shaped
    `module.condition`, validated at startup. Operators edit each condition's
    switch, order and text in `deletion_block_condition`; a disabled condition
    is not evaluated, which is the escape hatch for an account stuck behind
    activity it cannot end. A blocker that fails to read answers "unavailable"
    (503), never a partial list or "eligible".
  - **Guards at request time.** The feature switch and the grace period
    (1 to 365 days, default 30) are runtime settings; the switch is off by
    default. Only roles positively known to be end-user roles may request;
    staff and administrator accounts are removed by an administrator. A
    request spends a step-up proof for a dedicated purpose, checked after the
    cheap refusals and after the answer for an account that already has a
    request.
  - **Erasure is not here.** Deleting the account's data at the deadline
    belongs to the finalizer change; this change stops at a request that can
    be made, shown, blocked and cancelled.
- **Consequences:**
  - The finalizer and recovery changes extend the same rows: the `state` check
    widens in their own migration, and nothing is migrated.
  - **A later feature that starts background work for a member** (batches,
    schedules) contributes a blocker instead of checking for a pending
    deletion at each starter.
  - **A run started in the same instant as the request** can commit after
    eligibility passed; the finalizer re-checks before erasing.
  - An access token issued before the request keeps working on the
    cancel route (and nothing else) for at most its remaining 15 minutes.
  - Rolling the release back makes a pending account fully usable again until
    the release returns; requests and deadlines survive. Turn the switch off
    first to stop new requests.
  - The gate adds one primary-key read per signed-in request, the same budget
    as the phone gate.

---

## ADR-0043 — MCP authorization server: personal access tokens for consenting admins

Thêm máy chủ ủy quyền MCP cho quản trị viên chấp thuận cấp quyền qua token. Các phần bên dưới ghi quy tắc cấp, sử dụng và thu hồi.

Number provisional until merge; see `openspec/changes/mcp-oauth-runtime/`.

- **Context:** An MCP client (Claude Desktop, Claude Code, claude.ai) needs a
  credential for the Nodi API without handling an admin's password. ADR-0022
  made the personal access token the one scripted credential of an admin
  account, with its own cap, route allowlist and revocation. The client must get
  one through an OAuth 2.1 authorization-code flow with PKCE, with the admin's
  consent in the member app.
- **Decision:**
  - **The access token is a personal access token.** The token endpoint answers
    with a new `fc_pat_` token named `MCP: <client name>`, minted through the
    one port `OAuthTokenIssuer` of the token service, so the cap of live tokens,
    the eligibility rule (an active, unlocked super admin whose admin access is
    not disabled), the route allowlist, the profile page and credential-reset
    revocation all apply unchanged. No refresh token and no second credential
    store.
  - **Consent needs a signed-in session and a fresh step-up proof.** The grant
    spends a `PAT_CREATE` proof after the request, eligibility and cap checks
    pass, so a refusal for any other reason leaves the proof usable; a token
    cannot reach the consent routes (`PAT_NOT_ALLOWED`). The page shows the
    client name and redirect host the server holds, never values from the link.
  - **Clients and codes are stored durably.** Registrations (`oauth_client`, the
    SHA-256 of the secret only), codes (`oauth_authorization_code`, the SHA-256
    of the code, 5 minutes) and the link from a token to its client
    (`oauth_issued_token`) live in the database, so every instance and every
    restart agrees. A code is redeemed by one conditional `UPDATE`; a replay
    revokes the token its first redemption produced.
  - **Redirect URI policy.** Registration takes 1-5 absolute URIs without
    fragment or user information: `https` anywhere, `http` only on `localhost`,
    `127.0.0.1` or `[::1]`. Matching is exact, except that the port of a
    registered loopback `http` URI is ignored (RFC 8252). An unregistered
    redirect URI is refused before anything is redirected.
  - **Revocation is scoped to the issuing client.** `POST /api/v1/oauth/revoke`
    authenticates the client and revokes a token only when this flow issued it
    to that client; every other authenticated request answers 200 and changes
    nothing.
  - **A switch, off by default.** `flowcortex.auth.mcp-oauth.enabled` answers
    503 on every route and the metadata document while off; turning it on
    without personal access tokens or `flowcortex.app.public-url` stops startup.
    Registration, and token and revocation requests, are limited per client IP
    on the shared registry.
- **Consequences:**
  - **Open dynamic registration** lets anyone create client rows; the per-IP
    limit and the purge of unused clients after 30 days bound it, and a client
    name shown on the consent page is the registered one, not a link value.
  - **A wrong verifier burns the code**, so a client that sends one restarts the
    consent; this stops verifier guessing.
  - **An admin credential reaches an outside client** after one consent: the
    step-up proof, the auth events (`OAUTH_CONSENT_GRANTED`, `PAT_CREATED`,
    `OAUTH_CODE_REPLAYED`, `PAT_REVOKED`) and revocation on the profile page are
    the controls.
  - **Resource indicators are accepted and ignored**; the token is valid on the
    whole Nodi API within the allowlist, not bound to an MCP server.

---

## ADR-0032 — A step may fan out child steps within its run

Cho phép một bước mở rộng danh sách đầu vào thành các bước con trong cùng lượt chạy. Các phần bên dưới mô tả cách tổng hợp kết quả và xử lý lỗi.

The number is provisional: it is the next free one on the base when this was
written, and whichever change merges first takes it.

- **Context:** ADR-0007's run engine runs a workflow's steps in order, one at a
  time, and ADR-0024 lets a step wait on a whole child run. Neither can run the
  same step once per item of a list, with a bounded number in flight, inside one
  run. An `iterate` step does: it reads a list and runs one child step of a
  configured type per item. A child run per item (the `workflow.call` route)
  would need a workflow to be a run of, would make run history and run lists
  count N runs per iterate, and would make each child pay the run start guards.
  An executor that calls the child executors itself on a thread pool would give
  the children no claim, charge, lease or reaper, hold a thread for the step's
  whole runtime, and lose every in-flight child on a crash.
- **Decision:**
  - **Children are run steps of the same run.** One `run_step` row per item,
    with `parent_step_id`, `parent_attempt` and `item_index`, run by the
    existing claim, executors, lease, reaper and credit ledger. The child has
    the parent's `step_order`, so output prefixes and the output URL route are
    unchanged; a child file is named `item-<index>-<attempt>-<name>` and lands
    under the iterate step's prefix.
  - **A fourth step mode, `FANOUT`.** `NESTED` means "finish on a child run's
    signal" with a fixed deadline; an iterate step finishes from its own rows,
    with a deadline derived from its item count. The parent's progress runs
    inside the run's advance on every advance: an ordered decision table over
    the children's states (an unpaid child, a failed child under fail-fast,
    every child terminal, dispatch up to the free slots, wait). No thread polls.
  - **The concurrency cap is enforced by the claim statement.** The claim of a
    child counts the running children of its parent attempt inside its own
    `UPDATE ... WHERE`, after the run's row lock serialises the claims of one
    run, so two advances cannot both claim past the cap. A regenerate carries
    the same predicate. Children of a type that runs on the shared provider pool
    run at a lower effective concurrency, so one iterate step cannot overflow it.
  - **The stalled sweep counts an idle iterate step as stalled.** A run whose
    advance was lost after a child ended still has a running step, which the
    sweep would skip until the deadline; the sweep ignores a running `iterate`
    row with no running child of its current attempt.
  - **Soft stop.** A stop or a fail-fast lets the children in flight finish and
    skips the pending ones; the parent then fails `iterate_cancelled` (stop) or
    with the failed item's error (fail-fast). An inline thread or a provider
    call cannot be recalled, and its result would land on a failed row.
  - **The child list is closed.** The children's types are a fixed list
    intersected with the registered types, all inline with resolved input.
    A type joins the list only in a change that also routes its start and
    authoring guards (credit estimate, availability, owner and authoring checks)
    through the expansion of an iterate step to its child type, because a guard
    that reads only the top-level type would let an iterate step run an
    author-chosen request, with a child type's credentials, that the guard
    exists to forbid. Remote and parked types are out of scope: N media jobs
    would share one output prefix, and a parked child has no signal path into a
    fan-out.
  - **Step lists stay top-level only.** `findByRunIdOrderByStepOrderAsc` keeps
    its name and returns rows with no parent; children are read through their
    own queries (`findCurrentChildren`, `findChildStates`, ...). The step
    ladder, run retry, step retry, request keys and nested-run results keep
    meaning "the run's steps" with no change.
- **Consequences:**
  - `run_step` gains `parent_step_id`, `parent_attempt` and `item_index`; the
    migration is additive; two-way only while no child row or iterate step
    exists, one-way after (rollback path in the V2026.11.15.220 header).
    `uq_run_step_order` is replaced by two
    partial unique indexes, one for top-level rows and one per child, built
    before the old key is dropped so top-level uniqueness never lapses.
  - **A new step reader must decide whether it wants children.** The default
    query hides them; a reader that needs every row of a run must say so.
  - **A child's end calls `childClosed` under the run lock.** It covers these
    transitions: a child completes (the completed parent's output is regathered
    when the child was regenerated); a child fails (the parent keeps its earlier
    result; a running parent in a `cancelling` run with no running sibling fails
    `iterate_cancelled`, which settles the run); the iterate step fails (its
    pending children are skipped); a stop settles at once or from the last
    child's end (every idle iterate parent fails `iterate_cancelled` first). A
    new terminal transition of a child or of the parent must go through the
    same call, or the parent waits for its deadline and then fails `run_timeout`.
  - A child that fails refunds its own charge and does not mark the run; only a
    top-level failure halts the run. A child that fails `INSUFFICIENT_CREDITS`
    fails the parent whatever the item-error mode, because every later child
    would fail the same way.
  - A retried iterate step reuses the completed children of the earlier attempt
    on the same input with no claim and no charge, so a fail-fast step over
    fifty paid items failing at item forty does not charge forty again.
  - `iterate` is priced `free`; the children are charged by their own rows at
    their own claims, and the credit estimate counts the item cap times the
    child price.
  - A lost signal costs at most the wait up to the sweep or the parent's
    deadline.

---

## ADR-0037 — TOTP second factor at session creation

The number is provisional: it is the next free one when this was written, and
whichever change merges first takes it.

- **Context:** A password, or a Google account, is the only proof behind every
  session, including those of the accounts that read personal data and change
  other accounts (the super admin and the four staff roles that reach the
  console). The access token is a stateless JWT with no session id, and a
  session is a refresh-token family, so a per-session "verified" flag in the
  Xood style has no row to live on at request time. Member sign-in has no route
  guard to hang such a flag on either.
- **Decision:**
  - **The second factor is asked where a first factor becomes a session.**
    Password login, Google sign-in and the email and password-link sign-ins all
    go through one gate. An account with TOTP on gets no session: the answer is
    `202` and an `HttpOnly`, `Secure`, `SameSite=Strict` challenge cookie
    (`totp_challenge`, or `totp_challenge_admin` for the admin client) scoped to
    `/api/v1/auth/login/totp`, valid 5 minutes, stored only as a hash. The code
    goes to that route, which carries no bearer token (`permitAll`). Completion
    re-runs the checks the first factor ran (account not locked, active, email
    confirmed for the password and link origins) and refuses with 401 when TOTP
    is no longer on, so a suspension, disable or reset during the window cannot
    be outrun. A challenge is spent once by a conditional `UPDATE` and dies at
    the fifth wrong code. Accounts without TOTP see no change. Google sign-in
    carries the challenge in the cookie and redirects to `/login/totp`, never in
    a URL.
  - **The session carries a mark, not a lookup.** Completion opens a refresh
    family with `refresh_token.mfa_verified_at` set, and every rotation copies
    it and mints the access token with an `mfa: true` claim (absent otherwise,
    so older tokens read as unverified). Enabling TOTP revokes every other
    family of the account and opens one marked family. Admin requests read the
    claim from the token they already resolve and add no query.
  - **The admin decision has one more step, before the super-admin pass.** The
    order is: no keys, deny; deactivated, `admin-disabled`; a console account
    (super admin or staff role) whose session has no mark, 403 `mfa-required`
    with an `enrolled` flag; super admin, allow; then the keys. An end user
    keeps `forbidden`, so a member is never sent to an enrollment screen for a
    route it may never use. Every caller of the decision passes the step,
    including the programmatic check behind `/users/{id}` writes and support
    ticket closing, which reads the claim from the security context. Creating a
    personal access token needs a marked session too (`PAT_MFA_REQUIRED`, the
    proof not spent), and so does granting an MCP authorization, whose consent
    check reports the account as not eligible without it. An un-enrolled console account still gets a session,
    because enrollment needs an authenticated caller; every governed route
    refuses it and the console shows only the setup screen. Chat and member
    routes are not governed and stay open to it.
  - **The requirement has a switch, and the switch is configuration.**
    `flowcortex.auth.totp.admin-required` (default `true`) lifts the console
    requirement and the refusal to turn TOTP off for a console account. It is
    not a console toggle, so a stolen super-admin session cannot turn the factor
    off. It does not remove the factor from an account that has it: an enrolled
    account is still asked for its code at sign-in.
  - **A code is accepted once, and wrong ones are bounded.** RFC 6238 HMAC-SHA1,
    6 digits, 30 seconds, the previous, current and next step accepted. The
    matched step is claimed by a conditional `UPDATE` that only moves
    `last_used_step` forward, so a replay or a second request with the same code
    loses. Ten consecutive wrong codes lock the account for 15 minutes, counted
    and locked by one `UPDATE`; a right code while locked is refused without
    claiming its step. Every check runs under the account's `user_totp` row lock
    (`SELECT … FOR UPDATE`) in a transaction that commits a wrong code's count
    before the refusal is thrown, so concurrent guesses are examined one at a
    time and a request that starts after the lock sees it; the claim and the
    recovery-code delete also refuse a locked account in their own statement.
    Ten recovery codes (50 bits each, shown once) are stored
    as keyed HMACs and spent by deleting the row; regenerating them needs a TOTP
    code, never a recovery code. Disabling needs a code, not a password, so a
    Google-only account can turn it off, and is refused for a console account
    while the requirement is on.
  - **Starting and confirming a setup need a fresh password check.** A stolen
    access token must not be able to enrol an authenticator of its own, so
    `POST /auth/totp/setup` spends a `TOTP_SETUP` step-up proof first and
    `POST /auth/totp/enable` spends a `TOTP_ENABLE` proof (both 300 s, single
    use, from `POST /me/step-up`, 403 `STEP_UP_REQUIRED` without one). Enable
    spends its proof only once the code matched, so a mistyped code does not
    cost the member another password entry. An account with no password cannot
    mint a proof and so cannot enrol, as with API tokens.
  - **The keyring encrypts every secret and the app does not start without it.**
    Secrets are AES-256-GCM with the account id as associated data, stored as
    `kid.iv.tag.ct`, so a copied value cannot be opened under another account.
    The keyring is `flowcortex.auth.totp.keys.<id>` with `current-key-id`; the
    environment fills `keys.k1` from `FLOWCORTEX_AUTH_TOTP_KEYS_K1` (32 random
    bytes, base64), the dev profile supplies a fixed non-secret key, and a
    missing or invalid key stops startup in every other profile. Recovery-code
    hashes use a key derived from the same ring per key id. A secret the keyring
    cannot open answers 503 `TOTP_UNAVAILABLE` and is not counted as a wrong
    code. Operators: generate the key with `openssl rand -base64 32`, set it in
    the deploy host's `.env` (compose passes it) and back it up with the other
    deployment secrets before the release. Losing it makes every secret
    unreadable. Rotating adds a new key id and moves `current-key-id`; an old id
    stays in the ring while any secret or recovery code still lives under it, and
    nothing re-encrypts them in bulk.
  - **Reset is a write on `/api/v1/users/{id}`, under the owner scope of every
    other write there.** It needs `user.account.update`, plus
    `system.admin_account.manage` for a console target, and is never allowed on
    oneself. One transaction deletes the secret, the recovery codes and the live
    challenges of the target and revokes its refresh tokens and personal access
    tokens; the next sign-in is password-only. Enable, disable, reset (actor and
    target), lock, recovery-code use, regeneration and a failed sign-in code
    each write one auth event, none carrying a code or a secret.
  - **Break-glass for a super admin no live owner can reach.** A super admin is
    owned by its creator, and the owner scope lets only the owner reach it. The
    self-owned root admin, and any super admin whose owner is gone, is therefore
    reachable by nobody through the API. If its device is lost, in order:
    1. Its recovery codes: sign in with one, then enroll again.
    2. Operator SQL against the production database, in one transaction:
       `DELETE FROM user_totp WHERE user_id = '<id>';`
       `DELETE FROM user_recovery_code WHERE user_id = '<id>';`
       `DELETE FROM login_challenge WHERE user_id = '<id>';`
       `UPDATE refresh_token SET revoked_at = now() WHERE user_id = '<id>' AND revoked_at IS NULL;`
       `UPDATE personal_access_token SET revoked_at = now() WHERE user_id = '<id>' AND revoked_at IS NULL;`
       The account then signs in with its password, reaches only the setup
       screen and enrolls a new device. The SQL writes no auth event, so the
       operator records it in the incident log.

    The same SQL covers an unreadable secret after a lost keyring. Setting
    `FLOWCORTEX_AUTH_TOTP_ADMIN_REQUIRED=false` in the host `.env` and
    recreating the backend container is the other tool, for a blocked rollout
    (console accounts that cannot enroll); it is not a way past a lost device,
    because the sign-in challenge is not part of the requirement.
- **Consequences:**
  - New tables `user_totp`, `user_recovery_code` and `login_challenge`, and a
    nullable `refresh_token.mfa_verified_at`; the migration is additive and
    two-way (rollback in its header). The auth retention job deletes expired and
    spent challenges.
  - `POST /api/v1/auth/login`, `/auth/confirm-email` and `/auth/password-link`
    gain a `202` answer. A client that treats any 2xx as tokens breaks; the
    member app, the admin SPA and the compose smoke probe are the consumers, and
    all handle it.
  - Deploying turns the requirement on for every console account at once; each
    enrolls from the setup screen on its next admin request. The switch ends a
    blocked rollout without a code change.
  - An access token minted before an enable or a reset stays valid for at most
    its 15-minute lifetime, the window that already exists for a suspension;
    refresh is refused at once.
  - The lockout is flat: 10 guesses per 15 minutes is about 960 a day against
    three accepted codes in a million, and every lock is audited. An escalating
    lockout is a later change.
  - An un-enrolled console account can enroll with a password-only session, so
    whoever holds that password first can bind their own authenticator to it. A
    notification on enable would detect it and is a later change.
  - Existing integration tests run with the requirement off and a test keyring;
    the TOTP tests share one context with it on, a movable clock and a mutable
    requirement.
  - The cipher follows ADR-0012's keyring pattern as a second copy, because the
    connector one is package-private to its module; the two merge when a shared
    home exists.

## ADR-0044 — Kiểm tra ảnh trước khi tạo lượt chạy

`image.inspect` là capability do Admin quản trị. Ad Video gọi service kiểm tra ảnh qua API trước khi tạo lượt chạy. Các tính năng khác có thể thêm bộ tiêu chí và dùng cùng service. LLM slot quản lý model và giới hạn thời gian. API khởi chạy giữ hợp đồng cũ và kiểm tra dữ liệu tệp một lần nữa trên chính ảnh dùng để tạo bản sao.

Lỗi tệp chặn khởi chạy. Nhận xét AI là cảnh báo có thể bỏ qua sau khi xác nhận. Capability mặc định tắt để có thể đo chất lượng trên môi trường thử nghiệm trước khi bật rộng. [Kiến trúc](ARCHITECTURE.md#kiểm-tra-ảnh-đầu-vào-bằng-ai)

## ADR-0045 — One library for every file a space keeps

**Context.** A member has two places that hold files: the asset library (run results and run inputs) and Drive. Neither
lets a file be put into the library without running a workflow.

**Decision.** The asset library is the one library. This step adds direct uploads to it; Drive items, routes and quota
are unchanged.

- A direct upload is `space_asset.source = 'library'`, and documents are `kind = 'document'`. `upload` keeps meaning a
  run input: its purge follows run-input retention, and reusing it would mix files that count towards upload storage
  with files that do not.
- The file is stored at `drive/<spaceId>/<assetId>` with the `drive-pending` and `drive-file` retention tags. The store
  policy and lifecycle already cover that prefix, and the later merge needs no object move.
- Saving copies and verifies the content outside a transaction, then inserts the row under a per-space advisory lock
  and publishes an event in the same transaction. A module listener locks the row and confirms the copy after the
  commit; a failure is retried for about the day a pending copy lives, the release after a purge for a week. No request
  deletes a row it has written. A pending copy without a row expires by itself, and every attempt has its own key.
- Direct uploads of a space are capped at `flowcortex.assets.upload-max-bytes-per-space` (default 5 GB), the Trash
  included, checked at the grant and again inside the insert transaction.

**Later steps.** (1) One list: Drive items move into the library, and the two quotas become one. (2) Each file shows
where it came from, where it is used and the consent recorded for it. (3) One picker over the library for workflows,
entities and chat.

**Consequences.** `runId` of an asset is optional in the API. Until step 1 a space has two separate storage limits. A
backend from before this change must not serve a space that already holds direct uploads to a new client.

## ADR-0046 — One library, and a retired `drive_item` table

**Context.** After ADR-0045 a member still saw two places for files. No space held a Drive item, nothing outside the
Drive page read them, and their save path could lose a file when the server stopped mid-save.

**Decision.** The library is the only place for files, with two tabs: Files and Result history (the Memory of completed
runs). This replaces the later step of ADR-0045 that moved Drive items into the library.

- The Drive item, upload and suggestion routes are removed, not adapted to the library: their only callers were the
  Drive page and local test scripts, and there were no rows.
- No migration. `drive_item` stays, with nothing reading or writing it, so an older version can be deployed again. Its
  row count is checked before a deploy; if it is not zero, a copy step comes first.
- The `drive` module keeps Memory and the earlier-results move. The Memory routes, the `/assets` route and the `drive/`
  object keys of library files keep their names.

**Consequences.** A space has one upload storage limit. The former `/drive` addresses redirect into the library. Saving a
text of its own or a middle-step result with one click is no longer offered; a file can be downloaded from the run and
uploaded. Dropping `drive_item` is a later change.

## ADR-0047 — Ranh giới phụ thuộc

**Bối cảnh.** Khi engine gọi trực tiếp mã sản phẩm, mỗi tích hợp mới có thể buộc engine thay đổi. Trên giao diện, đường dẫn import sâu có thể trỏ tới cả API công khai lẫn chi tiết triển khai. Chỉ đếm số cấp thư mục sẽ phân loại sai hai trường hợp này.

**Quyết định.** Mỗi mô-đun sở hữu dữ liệu và chính sách của mình. Sản phẩm tích hợp qua hợp đồng công khai của engine. Giữ nguyên phạm vi phụ thuộc hiện có từ `workflow` đến `cvcheck :: api` cho đến khi đảo chiều. Trong Member và Admin, chủ tính năng quyết định công khai hợp đồng qua `index.ts` hoặc đường dẫn con. Một khai báo `export` riêng lẻ chưa đủ để xác định hợp đồng dùng chung.

**Hệ quả.** Kiểm tra phụ thuộc backend bằng Gradle và Spring Modulith. Khi review frontend, xác minh hợp đồng công khai và ngăn truy cập trực tiếp vào trạng thái nội bộ. Không bắt buộc tạo `index.ts` cho mọi tính năng. Thu hẹp ngoại lệ khi sửa phần liên quan, tránh di chuyển hàng loạt. Xem [kiến trúc](ARCHITECTURE.md#ranh-giới-mô-đun-và-tính-năng) và [quy tắc phụ thuộc](../agent-kit/rules/architecture-boundaries.md).
