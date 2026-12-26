# Sơ đồ thực thể và quan hệ — Flow-Cortex

Đối chiếu schema với [các migration Flyway](../backend/boot/app/src/main/resources/db/migration) theo ADR-0004. Hibernate dùng `ddl-auto: validate`. Cập nhật sơ đồ trong cùng PR khi migration thay đổi schema được mô tả. Chú thích cột bổ sung ý nghĩa và ràng buộc cần thiết.

## Sơ đồ ERD tổng quan toàn hệ thống

Sơ đồ dưới đây trình bày **33 bảng xương sống** đại diện cho mọi miền nghiệp vụ của Flow-Cortex, phân biệt trực quan **khóa ngoại vật lý trong cùng module (nét liền)** với **quan hệ logic xuyên module không khóa ngoại theo ADR-0003 (nét đứt)**. Chi tiết đầy đủ toàn bộ **177 bảng đang hoạt động** được chia theo các sơ đồ Mermaid phân hệ bên dưới, cùng danh mục **3 bảng ngừng sử dụng chờ xóa** ở cuối tài liệu (tổng **180/180 bảng** từ 212 migration Flyway).

![ERD tổng quan toàn hệ thống](diagrams/images/erd-overview.svg)

[Nguồn PlantUML](diagrams/source/erd-overview.puml)

## Sơ đồ tổng quan (`V2026.09.22.001` – `V2026.12.03.452`)

Sơ đồ nhóm các bảng tài khoản, workflow và dữ liệu hỗ trợ được trình bày chung. Các phần hồ sơ, MCP OAuth, cấu hình runtime, batch runs, space entities và trend taxonomy có sơ đồ riêng bên dưới. Phạm vi của mỗi sơ đồ được xác định bởi các bảng được liệt kê.

```mermaid
erDiagram
  app_user ||--o{ workflow : "owner_id (no FK)"
  app_user ||--o{ workflow_run : "owner_id (no FK)"
  app_user ||--o{ step_up_proof : "user_id, ON DELETE CASCADE"
  app_user ||--o{ personal_access_token : "user_id, ON DELETE CASCADE"
  workflow ||--|{ workflow_step : "workflow_id"
  workflow ||--o{ workflow_data_store : "workflow_id"
  workflow ||--o{ workflow_run : "workflow_id"
  workflow_run ||--o{ workflow : "sample_run_id, ON DELETE SET NULL"
  workflow_run ||--|{ run_step : "run_id"
  workflow_run ||--o{ media_asset_binding : "run_id"
  workflow_run ||--o| ad_video_input : "run_id"
  workflow_run ||--o| clip_run_claim : "run_id, UNIQUE, ON DELETE SET NULL"
  workflow_run ||--o{ review_task : "run_id"
  run_step ||--o| review_task : "run_step_id, UNIQUE — one checkpoint per step"
  review_task ||--o{ script_revision : "review_task_id"
  media_asset ||--o{ media_asset_binding : "asset_id"
  workflow ||--o{ workflow_bookmark : "workflow_id"
  workflow ||--o{ workflow_review : "workflow_id"
  workflow ||--o| workflow_discovery_stats : "workflow_id, ON DELETE CASCADE"
  workflow ||--o| workflow_rating_total : "workflow_id, ON DELETE CASCADE"
  workflow_review ||--o{ workflow_review_image : "review_id, ON DELETE CASCADE"
  workflow_review ||--o{ workflow_review_helpful : "review_id, ON DELETE CASCADE"
  workflow_review ||--o{ workflow_review_report : "review_id, ON DELETE CASCADE"
  workflow ||--o{ workflow_report : "workflow_id, ON DELETE CASCADE"
  workflow ||--o{ workflow_moderation_action : "workflow_id, ON DELETE CASCADE"
  workflow_report ||--o{ workflow_moderation_action : "report_id, ON DELETE SET NULL"
  media_asset ||--o| space_asset : "media_asset_id, UNIQUE (no FK)"
  space_asset ||--o{ space_asset_tag : "asset_id, ON DELETE CASCADE"

  app_user {
    uuid id PK
    uuid owner_id "administering ADMIN; an ADMIN is self-owned"
    varchar email UK "global uniqueness — login has no scope input"
    varchar password_hash
    varchar name
    varchar role "ADMIN | MEMBER"
    varchar status "ACTIVE | SUSPENDED"
    timestamptz username_changed_at "NULL until the first username change; the 30-day cooldown reads it"
    timestamptz created_at
    timestamptz updated_at
  }
  workflow {
    uuid id PK
    uuid owner_id
    varchar name
    boolean is_shared "true = listed to every authenticated user"
    varchar moderation_status "visible | hidden | removed, default visible; only a visible workflow reaches non-owners"
    timestamptz deleted_at "in the Trash or removed; NULL = live"
    timestamptz purged_at "deleted for good but kept so run history has its name; CHECK deleted_at is set"
    uuid cover_asset_id "the owner's space_asset image, no FK; reads drop one that is no longer live"
    uuid sample_run_id FK "the owner's completed run shown as the sample, ON DELETE SET NULL"
    varchar sample_hash "SHA-256 of the sample the owner confirmed; a read shows the sample only while its content has it"
    jsonb input_form "ordered fields of the input form; NULL = no form"
    timestamptz created_at
    timestamptz updated_at
  }
  workflow_step {
    uuid id PK
    uuid workflow_id FK
    smallint step_order "UNIQUE (workflow_id, step_order), contiguous from 1"
    varchar name
    varchar type "inline, provider remote, media remote, APPROVAL_CHECKPOINT or qa.review"
    jsonb config
    varchar input_ref "{step:K.field} or {data:KEY}; NULL = previous step's output"
  }
  workflow_data_store {
    uuid id PK
    uuid workflow_id FK
    text key "UNIQUE (workflow_id, key), at most 100 per workflow"
    text data_type "json by default; text, template or the owner's own word"
    jsonb value "at most 524288 bytes as compact JSON"
    int size_bytes
    boolean readable_by_runners "DEFAULT false; only marked entries are read by other members' runs and carried by copies"
    timestamptz created_at
    timestamptz updated_at "moves on every write; an edit names the one it saw"
  }
  workflow_run {
    uuid id PK
    uuid workflow_id FK
    uuid owner_id "runs are always owner-scoped, even for shared workflows"
    varchar status "running | completed | error"
    text input
    jsonb input_values "checked form answers by field key, read as {input:key}; NULL = run without a form"
    text error_message
    timestamptz started_at
    timestamptz finished_at
    timestamptz last_swept_at "reaper's stalled-run sweep; NULL = never (NULLS FIRST)"
    timestamptz repeat_confirmed_at "NULL; when the member agreed to send again what earlier runs sent before then"
  }
  run_step {
    uuid id PK
    uuid run_id FK
    smallint step_order "UNIQUE (run_id, step_order)"
    varchar type
    uuid origin_step_id "NULL; the first step this one does over again, no FK; partial index"
    jsonb config "copied from workflow_step when the run starts; dispatch reads only this copy"
    varchar input_ref "copied from workflow_step when the run starts"
    uuid reused_from_step_id FK "NULL; the step of an earlier run a retry carried this one over from"
    varchar status "pending | running | completed | error — claim = UPDATE ... WHERE status = 'pending'"
    text input "resolved input"
    text output
    text error_message
    timestamptz started_at "claim time"
    timestamptz finished_at
    timestamptz queue_deadline "set at claim — unpicked past it = queue_timeout"
    timestamptz picked_up_at "first pickup; NULL = still queued"
    timestamptz lease_until "extended by each heartbeat — lapsed = lease_expired"
    timestamptz run_deadline "set by each delivery's started — passed = run_timeout"
    smallint progress_percent "CHECK 0–100"
    text vendor_wait_phase "NULL; in_queue | starting_machine | no_capacity | rendering — the clip provider's wait, from the current delivery's heartbeat"
    integer vendor_wait_queue_position "NULL; jobs ahead, CHECK >= 0"
    integer vendor_wait_eta_min_seconds "NULL; CHECK >= 0"
    integer vendor_wait_eta_max_seconds "NULL; CHECK >= 0"
    timestamptz vendor_wait_reported_at "NULL; cleared by each delivery's started and by a re-arm"
    smallint attempt "DEFAULT 1; API-owned fencing token every result CAS checks, constant 1 here"
    smallint delivery_count "DEFAULT 0; broker redeliveries, display only"
    varchar error_code "queue_timeout | lease_expired | run_timeout | media_disabled | input_rejected | probe_failed | contract_violation | speech_too_long | workflow_changed"
    jsonb outputs "MediaOutput[] {name, bucket, objectKey, mime, bytes, meta} — object keys runs/{runId}/steps/{order}/{name}"
  }
  workflow_delivery {
    uuid id PK
    uuid run_step_id "UNIQUE with attempt; no FK, so a deleted run keeps counting"
    uuid origin_step_id "run_step.origin_step_id, or run_step_id when the step repeats nothing; index"
    smallint attempt "the step attempt that sent"
    uuid run_id "no FK"
    uuid owner_id "the runner; index (owner_id, channel, created_at)"
    text channel "telegram | email | slack"
    text status "sending | sent | unclear | failed"
    timestamptz created_at "written before the message leaves"
    timestamptz finished_at "NULL while sending"
  }
  clip_run_claim {
    uuid id PK
    uuid owner_id "application-enforced owner scope; index (owner_id, claimed_at)"
    timestamptz claimed_at "when the start passed the clip guard under the owner's advisory lock"
    uuid run_id FK "UNIQUE, NULL until the run-started event links it; unlinked past 5 minutes stops counting"
  }
  media_asset {
    uuid id PK "upload id for uploaded inputs"
    uuid owner_id "application-enforced owner scope"
    uuid space_id "personal space of the owner, NOT NULL, no FK"
    varchar kind "image | audio | video | binary"
    varchar bucket
    varchar object_key UK
    varchar mime_type
    bigint bytes
    varchar checksum "object-store SHA-256 when available"
    varchar status "ready"
    timestamptz expires_at "NULL until a retention policy is assigned"
    uuid source_run_step_id "output provenance; NULL for uploads"
    smallint source_attempt "attempt fence; NULL for uploads"
    timestamptz created_at
  }
  media_asset_binding {
    uuid run_id PK,FK
    varchar binding_key PK "image_1 .. image_10"
    uuid asset_id FK
    smallint position "UNIQUE (run_id, position), preserves request order"
    timestamptz created_at
  }
  space_asset {
    uuid id PK
    uuid space_id "owning space, no FK"
    uuid owner_id "no FK"
    uuid media_asset_id UK "the stored file; an upload asset points at the run's copy, a library asset is its upload id, no FK"
    varchar source "run | upload | library (index on space_id where library serves the storage sum)"
    varchar kind "video | image | audio | document"
    text title "1-200 code points"
    text title_base "run titles: the name before the (N) and index suffixes"
    integer title_version "N of the (N) suffix, 1 = none"
    varchar bucket "UNIQUE with object_key"
    varchar object_key
    varchar mime_type
    bigint bytes
    uuid run_id "producing run, or the run that bound the upload; NULL exactly when source = library"
    uuid run_step_id "NOT NULL exactly when source = run"
    uuid workflow_id
    text workflow_name "copied at registration"
    timestamptz created_at "index (space_id, created_at DESC, id DESC) serves the newest-first walk"
    boolean favorite "default false"
    timestamptz missing_at "set by a link route when the stored file is gone, NULL otherwise"
    text title_search "generated: asset_search_fold(title), accents/case/d-stroke folded"
    timestamptz deleted_at "Trash state, set together with deleted_by (CHECK ck_space_asset_trash), NULL = live"
    uuid deleted_by "member who moved it to the Trash, no FK"
  }
  space_asset_tag {
    uuid asset_id PK,FK "ON DELETE CASCADE"
    uuid space_id "copied for the per-space tag list, no FK"
    text label "1-40 characters, first label kept per tag_key"
    text tag_key PK "generated: asset_search_fold(label)"
    timestamptz created_at
  }
  space_asset_registration {
    uuid id PK
    varchar source_type "run_outputs | run_inputs, UNIQUE with source_id"
    uuid source_id "run id"
    uuid owner_id
    varchar status "pending | done | skipped | stuck"
    integer attempts "stuck at 288"
    varchar last_error_code
    timestamptz next_attempt_at "partial index WHERE status = pending"
    timestamptz lease_until "5 minutes from claim"
    uuid lease_token "fences finish and retry"
    timestamptz created_at
    timestamptz updated_at "finished rows deleted after 30 days"
  }
  trash_entry {
    uuid id PK
    varchar item_type "lowercase key, UNIQUE with item_id; the owning module's provider type"
    varchar item_id "the trashed row's id in its own module, no FK"
    uuid owner_id "the account that sees and acts on the entry, no FK"
    uuid deleted_by "no FK"
    text name "1-200 characters; NULL = untitled"
    text name_key "folded search key written by Java; empty when untitled"
    varchar location_code "message code of where the item lived"
    timestamptz deleted_at "expiry = deleted_at + retention, never stored"
    timestamptz reminded_at "NULL until the expiry reminder claims it; cleared when the item is deleted again"
  }
  ad_video_input {
    uuid run_id PK,FK
    varchar product_name
    varchar description
    varchar cta
    varchar price "optional confirmed claim"
    varchar promotion "optional confirmed claim"
    varchar aspect_ratio "9:16 in MVP"
    timestamptz created_at
  }
  review_task {
    uuid id PK
    uuid run_id FK "ON DELETE CASCADE"
    uuid run_step_id FK,UK "ON DELETE CASCADE — a step pauses at most once"
    varchar review_type "APPROVAL_CHECKPOINT | QA_REVIEW"
    varchar status "pending | approved | rejected | expired"
    text original_payload "the checkpoint's input, unwrapped from the provider result"
    text reviewed_payload "plain checkpoints only; a script task approves a revision instead"
    uuid reviewed_by
    timestamptz reviewed_at
    timestamptz created_at
    bigint version "JPA @Version — the decision's optimistic lock"
    uuid current_revision_id FK "the revision on screen; NULL = task keeps no revisions"
    uuid approved_revision_id FK "the revision that was approved; NULL until a decision"
    timestamptz expires_at "time limit; a pending task past it is ended expired by the sweep"
    jsonb questions "QA_REVIEW only: the questions shown"
    text questions_state "generating | ready; NOT NULL exactly when review_type = QA_REVIEW"
    jsonb answers "QA_REVIEW only: the answers given"
    text decision_key "Idempotency-Key of the decision that ended the task, 1-80 chars"
  }
  script_revision {
    uuid id PK
    uuid run_id FK "ON DELETE CASCADE"
    uuid review_task_id FK "ON DELETE CASCADE"
    integer revision_number "UNIQUE (review_task_id, revision_number), CHECK > 0"
    text content "CHECK length(btrim(content)) > 0 — revisions are never blank"
    uuid created_by "NULL for revision 1, which the provider wrote"
    timestamptz created_at
  }
  step_up_proof {
    uuid id PK
    uuid user_id FK "ON DELETE CASCADE"
    varchar purpose "closed list in code (StepUpPurpose), no CHECK"
    varchar token_hash UK "SHA-256 hex of the proof; the proof itself is never stored"
    timestamptz created_at
    timestamptz expires_at "index — retention scan"
    timestamptz consumed_at "set once by a conditional UPDATE; NULL = unspent"
  }
  personal_access_token {
    uuid id PK
    uuid user_id FK "ON DELETE CASCADE"
    varchar name "1-128 characters, chosen by the owner"
    varchar token_hash UK "SHA-256 hex of the fc_pat_ token; the token itself is never stored"
    timestamptz created_at
    timestamptz expires_at "1-365 days after creation"
    timestamptz last_used_at "NULL until first use; written at most once a minute"
    timestamptz revoked_at "NULL = not revoked; soft, the retention job deletes the row"
  }
  workflow_bookmark {
    uuid user_id PK "no FK — the user table belongs to another module"
    uuid workflow_id PK,FK
    timestamptz created_at "kept when the workflow leaves the member's sight, so it returns with its date"
  }
  workflow_review {
    uuid id PK
    uuid workflow_id FK "UNIQUE (workflow_id, user_id) — one review per member"
    uuid user_id "no FK"
    smallint rating "CHECK 1..5"
    varchar body "up to 5000, NULL when blank"
    integer helpful_count "CHECK >= 0; moved only by additive updates beside a mark insert or delete"
    timestamptz created_at
    timestamptz updated_at
  }
  workflow_review_image {
    uuid id PK
    uuid review_id FK
    smallint position "1..5, UNIQUE (review_id, position) DEFERRABLE INITIALLY DEFERRED"
    varchar bucket
    varchar object_key "workflow-review/<workflowId>/<userId>/<batch>/..."
    varchar content_type
    bigint size_bytes
    timestamptz created_at
  }
  workflow_review_helpful {
    uuid review_id PK,FK
    uuid user_id PK "no FK"
    timestamptz created_at
  }
  workflow_review_report {
    uuid review_id PK,FK
    uuid reporter_id PK "no FK; one report per reporter"
    varchar reason "spam | scam | harmful | harassment | misinformation | copyright | nsfw | other"
    varchar details "up to 1000"
    timestamptz created_at
  }
  workflow_discovery_stats {
    uuid workflow_id PK,FK "ON DELETE CASCADE; one row per catalogue workflow, removed when it leaves the catalogue"
    integer runners_7d "CHECK >= 0; distinct non-owner members who started a workflow run (child runs excluded) in the last 7 days"
    integer saves_7d "CHECK >= 0; non-owner bookmarks created in the last 7 days"
    integer members_30d "CHECK >= 0; distinct non-owner members with a completed run (child runs excluded) in the last 30 days"
    integer trending_score "CHECK >= 0; 3 per runner + 5 per save, saturating at the integer maximum"
    timestamptz computed_at "stamped by the discovery stats job"
  }
  workflow_rating_total {
    uuid workflow_id PK,FK "ON DELETE CASCADE"
    integer rating_count "CHECK >= 0; moved by the review write that changes it, never recomputed by a job"
    integer rating_sum "CHECK >= 0; sum of the stars, so average = sum / count"
  }
  workflow_report {
    uuid id PK
    uuid workflow_id FK "UNIQUE (workflow_id, reporter_id) — one report per member"
    uuid reporter_id "no FK"
    varchar reason "spam | harmful | scam | inappropriate | copyright | pii_data_leak | misleading | other"
    varchar details "up to 1000"
    varchar status "pending | dismissed | resolved | hidden | removed"
    varchar resolution "dismiss | resolve | hide | remove | restore; NULL while pending"
    uuid reviewer_id "no FK; NULL exactly while pending, with reviewed_at and resolution"
    timestamptz reviewed_at
    varchar internal_note "staff only, up to 1000"
    timestamptz created_at
  }
  workflow_moderation_action {
    uuid id PK
    uuid workflow_id FK
    uuid report_id FK "NULL for a direct action, and after the report is deleted"
    varchar source "report | direct"
    varchar action "dismiss | resolve | hide | remove | restore; a direct action is hide, remove or restore"
    uuid moderator_id "no FK"
    varchar reason "required (non-blank) for hide, remove and restore"
    varchar internal_note "up to 1000"
    varchar moderation_status "the workflow status after the action"
    timestamptz created_at
  }
  event_publication {
    uuid id PK "Spring Modulith event publication registry (transactional outbox)"
    text listener_id
    text event_type
    text serialized_event "hash index — idempotency lookup"
    timestamptz publication_date
    timestamptz completion_date "index — recovery query on restart"
    text status
    integer completion_attempts
    timestamptz last_resubmission_date
  }
  memory_result {
    uuid id PK
    uuid space_id "UNIQUE (space_id, result_key)"
    uuid owner_id "no FK"
    uuid run_id "INDEX; no FK"
    uuid run_step_id "no FK"
    smallint step_order
    varchar result_key "run_step_id for text, run_step_id/outputName for media — stable across attempts"
    varchar kind "text | image | video | audio"
    varchar title
    varchar preview_text "text results, first 500 chars"
    varchar bucket "media results"
    varchar object_key "media results"
    varchar file_name
    varchar mime_type
    bigint size_bytes "text: UTF-8 byte length"
    timestamptz result_at "run finished_at"
    boolean pinned "member-owned, survives re-population"
    boolean hidden "member-owned, survives re-population"
    timestamptz created_at
    timestamptz updated_at
  }
  drive_backfill {
    uuid space_id PK
    uuid owner_id
    timestamptz migrated_at "NULL until an apply inserted an entry for the space"
    jsonb counts "{runs, results} inserted by applies"
    timestamptz reconciled_at
    boolean ok
    timestamptz updated_at
  }
```

Các chỉ mục gồm `idx_app_user_owner_id`, `idx_workflow_owner_id`, `idx_workflow_run_owner_id`,
`idx_workflow_run_workflow_id`, `idx_workflow_run_started_at` (`started_at DESC, id DESC` cho danh sách lượt chạy phía admin),
`idx_run_step_run_id`, `idx_run_step_running` (chỉ các hàng có `status = 'running'` để quét bước chạy),
`idx_review_task_run_id`, `idx_review_task_pending_expiry` (chỉ các hàng có `status = 'pending'` để quét tác vụ hết hạn),
`idx_script_revision_run`, `idx_step_up_proof_expires_at`, `idx_pat_user_live` (chỉ các hàng có `revoked_at IS NULL`), `idx_event_publication_serialized_event` (hash),
`idx_event_publication_completion_date`,
`idx_workflow_bookmark_page` (`user_id, created_at DESC, workflow_id DESC` cho danh sách đã lưu),
`idx_workflow_review_newest` (`workflow_id, created_at DESC, id DESC`), `idx_workflow_review_helpful`
(`workflow_id, helpful_count DESC, created_at DESC, id DESC`),
`idx_workflow_report_queue` (`created_at DESC, id DESC` — the report queue), `idx_workflow_report_status_queue`
(`status, created_at DESC, id DESC` — the queue filtered by status), `idx_workflow_report_reporter`
(`reporter_id, created_at DESC` — the per-reporter hourly bound), `idx_wma_workflow_history`
(`workflow_id, created_at DESC, id DESC` — a workflow's moderation history),
`idx_workflow_bookmark_created` (`created_at DESC` — the 7-day saves window of the discovery stats),
`idx_workflow_catalogue` (`created_at DESC, id DESC`, partial `WHERE deleted_at IS NULL AND status = 'published' AND visibility = 'public'` — the catalogue),
`idx_workflow_name_fold_trgm` (GIN `gin_trgm_ops` over `workflow_search_fold(name)` — Explore search).

`workflow_search_fold(text)` is an `IMMUTABLE` SQL function (NFC, `lower()`, Vietnamese letters mapped to ASCII
with `translate()`) that reuses the rule and constants of `app_user_search_fold`; Explore search folds both
the name and the typed terms with it, so case and accents do not matter. `workflow_rating_total` is
backfilled from `workflow_review` when the migration runs and is then kept equal to the reviews by every
review insert, replace and delete in the same transaction. `workflow_discovery_stats` is rewritten
periodically by a cluster job. Neither table has a user column, so neither needs the no-FK rule below.

Các cột `owner_id` cố ý không có khóa ngoại. Mô-đun user sở hữu `app_user`, còn mô-đun workflow sở hữu các bảng liên quan đến workflow, nên ranh giới mô-đun (ADR-0003) được giữ ngay ở mức schema. Quyền sở hữu do ứng dụng kiểm soát, không dựa vào ràng buộc giữa các mô-đun.

`run_step` chính là job media: `run_step.id` được dùng làm `jobId` trên broker, vì vậy không có bảng job riêng và cũng không có bảng upload. Một lần tải lên là một đối tượng nằm ở khóa do máy chủ xác định. Đối tượng không bao giờ nằm trong cơ sở dữ liệu: đối tượng tải lên ở bucket `flowcortex-uploads`, còn các đối tượng mà `outputs` tham chiếu ở bucket `flowcortex-media`. Worker trả `input_rejected` khi đối tượng tải lên bị thiếu hoặc vượt giới hạn kích thước.

Mỗi lần sửa kịch bản thêm một hàng vào `script_revision` và chuyển `review_task.current_revision_id` sang bản mới. Yêu cầu duyệt gửi mã bản sửa và `version` của tác vụ đã đọc. Phiên bản cũ nhận `409`. Bước `generate_speech` dùng nội dung của bản được duyệt.

## Cấu hình và ảnh hồ sơ (`V2026.11.11.090` – `V2026.11.11.091`)

```mermaid
erDiagram
  app_user ||--o{ username_hold : "user_id, ON DELETE CASCADE"
  app_user ||--o| account_preference : "user_id, ON DELETE CASCADE"
  app_user ||--o{ profile_image : "user_id (no FK)"

  username_hold {
    varchar username PK "one row per released name"
    uuid user_id FK "former owner; may take the name back"
    timestamptz expires_at "hold ends; an expired row is overwritten by the next hold"
    timestamptz created_at
  }
  account_preference {
    uuid user_id PK, FK
    varchar locale "vi | en | NULL = follow the device"
    jsonb ui "closed key set validated in Java"
    jsonb privacy "closed key set validated in Java"
    timestamptz updated_at
  }
  profile_image {
    uuid id PK
    uuid user_id "no FK: owned by the profile module"
    varchar slot "avatar | cover"
    varchar role "original (history) | current (shown)"
    varchar object_key UK
    varchar mime_type
    integer width
    integer height
    bigint bytes
    timestamptz created_at
  }
```

Chỉ mục duy nhất `uq_profile_image_current` áp dụng khi `role = 'current'`, bảo đảm mỗi thành viên chỉ có một ảnh hiển thị trên mỗi vị trí ngay cả khi lưu đồng thời. Chỉ mục `idx_profile_image_history` sắp ảnh gốc mới nhất trước với điều kiện `role = 'original'`.

`username_hold` và `account_preference` thuộc mô-đun user và được xóa dây chuyền theo `app_user`. `profile_image` thuộc mô-đun profile và cố ý không có khóa ngoại đến `app_user`, giống các bảng liên mô-đun khác: schema giữ ranh giới mô-đun tại quan hệ này, nên các hàng ảnh được giữ lại khi xóa tài khoản.

## Máy chủ ủy quyền MCP và kiểm soát yêu cầu qua token (`V2026.11.15.225` – `V2026.11.15.226`)

```mermaid
erDiagram
  oauth_client ||--o{ oauth_authorization_code : "client_id, ON DELETE CASCADE"
  oauth_client ||--o{ oauth_issued_token : "client_id, ON DELETE CASCADE"
  app_user ||--o{ oauth_authorization_code : "user_id, ON DELETE CASCADE"
  personal_access_token ||--o| oauth_issued_token : "token_id, ON DELETE CASCADE"

  oauth_client {
    varchar client_id PK "mcp_ + 24 hex"
    varchar client_secret_hash "SHA-256 hex; NULL for a public client (auth_method none)"
    varchar client_name "1-128 characters, shown on the consent page"
    jsonb redirect_uris "1-5 URIs validated in Java"
    varchar auth_method "client_secret_post | client_secret_basic | none"
    timestamptz created_at "index — unused-client purge"
  }
  oauth_authorization_code {
    varchar code_hash PK "SHA-256 hex of the code; the code itself is never stored"
    varchar client_id FK "ON DELETE CASCADE"
    uuid user_id FK "ON DELETE CASCADE"
    varchar redirect_uri "the exact URI the consent accepted"
    varchar code_challenge "PKCE S256"
    varchar scope
    timestamptz created_at
    timestamptz expires_at "5 minutes after consent; index — retention scan"
    timestamptz redeemed_at "set once by a conditional UPDATE; NULL = unspent"
    uuid issued_token_id "no FK: the token row may be purged before the code row"
  }
  oauth_issued_token {
    uuid token_id PK, FK "personal_access_token, ON DELETE CASCADE"
    varchar client_id FK "ON DELETE CASCADE; a client with a row here is never purged"
    timestamptz issued_at
  }
  api_token_call {
    uuid id PK
    uuid user_id "no FK: rows outlive tokens and accounts until retention"
    uuid token_id
    varchar method
    varchar route "normalized pattern, never the query or body"
    varchar outcome "ok | error | blocked | replayed"
    smallint http_status
    varchar error_code
    integer duration_ms
    timestamptz occurred_at "index — daily cap count and 90-day purge"
  }
  api_token_idempotency {
    uuid user_id PK "no FK"
    varchar idem_key PK "1-80 characters from the Idempotency-Key header"
    varchar fingerprint "SHA-256 hex of method, path, query and body"
    varchar state "running | done"
    timestamptz reserved_at "a running reservation older than 5 minutes is taken over"
    smallint http_status
    varchar content_type
    bytea response_body "the stored answer, at most 256 KiB"
    timestamptz expires_at "24 hours after the reservation; index — retention scan"
  }
```

Các chỉ mục gồm `idx_oauth_client_created_at`, `idx_oauth_code_expires_at`, `idx_oauth_issued_token_client`,
`idx_api_token_call_user_time` (`user_id, occurred_at`), `idx_api_token_call_occurred_at`,
`idx_api_token_idempotency_expires_at`.

`api_token_call` và `api_token_idempotency` cố ý không có khóa ngoại: lịch sử yêu cầu và phản hồi đã lưu tồn tại lâu hơn token và tài khoản cho đến khi job xóa chúng. Job `user.mcp-oauth-retention` xóa mã đã dùng, client không sử dụng, lịch sử yêu cầu cũ và lượt giữ chỗ đã kết thúc.

## Cấu hình runtime (`V2026.11.11.180`, `V2026.11.11.320`)

```mermaid
erDiagram
  app_setting {
    varchar key PK "declared in code; a row exists only while an admin value is stored"
    text value "canonical text; the type lives in the key's declaration"
    uuid updated_by "no FK — deleting an account keeps the history"
    timestamptz updated_at
  }
  app_setting_change {
    uuid id PK
    varchar key "no FK; index idx_app_setting_change_key_at (key, changed_at DESC, id DESC)"
    text previous_value "NULL = no stored value before"
    text new_value "NULL = the stored value was reset"
    uuid changed_by "no FK"
    timestamptz changed_at
    varchar reason "NULL; varchar(2000), trimmed, NULL when blank — written by the payment console only"
  }
```

`app_setting_change` là lịch sử chỉ thêm. Giao dịch lưu hoặc đặt lại giá trị ghi một hàng khi giá trị thay đổi.

## Giao diện đăng nhập theo mùa (`V2026.12.24.110`)

```mermaid
erDiagram
  auth_look_period {
    uuid id PK
    text look "christmas | tet; Mặc định không được lưu"
    timestamptz starts_at "khoảng nửa mở [starts_at, ends_at)"
    timestamptz ends_at "CHECK ends_at > starts_at"
    integer version "chặn ghi đè từ bản đọc cũ"
    uuid created_by "no FK"
    timestamptz created_at
    uuid updated_by "no FK"
    timestamptz updated_at
  }
```

Ràng buộc `auth_look_period_no_overlap` (`EXCLUDE USING gist` trên `tstzrange(starts_at, ends_at)`) không cho hai đợt chồng nhau; đợt sau được bắt đầu đúng lúc đợt trước kết thúc. Lịch sử thay đổi nằm trong `app_setting_change` với khóa `auth.look.schedule`: `previous_value` và `new_value` là JSON `{look, startsAt, endsAt}`, `previous_value` NULL là đợt mới, `new_value` NULL là đợt bị xóa.

## Batch runs (`V2026.11.26.505`)

```mermaid
erDiagram
  app_user ||--o{ batch_run : "owner_id (no FK)"
  workflow ||--o{ batch_run : "workflow_id"
  batch_run ||--o| batch_run : "parent_batch_id, ON DELETE SET NULL"
  batch_run ||--|{ batch_run_row : "batch_id, ON DELETE CASCADE"
  workflow_run ||--o| batch_run_row : "run_id, ON DELETE SET NULL"

  batch_run {
    uuid id PK
    uuid owner_id "no FK, like workflow_run.owner_id"
    uuid workflow_id FK
    uuid parent_batch_id FK "the batch a retry was made from; unique where set"
    varchar name "NULL = unnamed; varchar(200)"
    smallint concurrency "1-10"
    boolean acknowledge_cost
    boolean form_input "true = each row's input is form answers as a JSON object"
    varchar status "running | paused | completed | completed_with_errors | cancelled"
    varchar pause_reason "member | insufficientCredits | unavailable"
    varchar cancel_reason "member | workflowUnavailable | ownerInactive"
    integer total_rows
    timestamptz created_at
    timestamptz finished_at "set once no row is pending, starting or running"
    uuid lease_token "holder of the dispatch lease; every dispatcher write carries it"
    timestamptz lease_until
    timestamptz dispatched_at "last dispatch pass; oldest first, NULL first"
    timestamptz repeat_confirmed_at "NULL; a retry batch's agreement to send messages again, copied to its runs"
  }
  batch_run_row {
    uuid id PK
    uuid batch_id FK
    integer row_index "unique per batch"
    integer source_row_index "set on a retry batch's rows"
    uuid retry_of_run_id "NULL; the last run of the failed row this one retries, no FK"
    text input
    varchar status "pending | starting | running | completed | failed | cancelled; starting is internal, shown as pending"
    uuid run_id FK "NULL until the run is recorded, and after the run is removed"
    smallint start_failures
    boolean stop_requested
    varchar error_code
    varchar error_message "varchar(300)"
    timestamptz claimed_at "when the row was claimed for start"
    timestamptz started_at
    timestamptz finished_at
  }
```

Các chỉ mục gồm `idx_batch_run_owner_created` (`owner_id, created_at DESC, id DESC` cho danh sách của thành viên),
`idx_batch_run_open` (chỉ các hàng có `finished_at IS NULL`, `dispatched_at NULLS FIRST` để chọn lô cho bộ điều phối),
`uq_batch_run_parent` (duy nhất, chỉ các hàng có `parent_batch_id IS NOT NULL`, bảo đảm mỗi lô chỉ có một lần chạy lại),
`idx_batch_run_row_open` (chỉ các hàng có `status IN ('pending','starting','running')`, `batch_id, row_index`),
`idx_batch_run_row_status` (`batch_id, status, row_index` cho số lượng theo trạng thái và danh sách hàng).

`form_input` (`V2026.12.23.402`, có cả ở `workflow_schedule`) cho biết đầu vào đã lưu là câu trả lời của biểu mẫu; lượt chạy bị từ chối, không chạy như văn bản, khi workflow không còn biểu mẫu.

`batch_run` không lưu số lượng hàng. Số lượng được tính bằng một lần đọc có nhóm trên `idx_batch_run_row_status`.

## Two-factor sign-in (`V2026.12.03.460`)

```mermaid
erDiagram
  app_user ||--o| user_totp : "user_id, ON DELETE CASCADE"
  app_user ||--o{ user_recovery_code : "user_id, ON DELETE CASCADE"
  app_user ||--o{ login_challenge : "user_id, ON DELETE CASCADE"
  app_user ||--o{ refresh_token : "user_id, ON DELETE CASCADE"

  user_totp {
    uuid user_id PK, FK
    text secret_encrypted "AES-256-GCM, kid.iv.tag.ct, bound to the account id"
    timestamptz enabled_at "NULL = setup pending, not yet confirmed with a code"
    bigint last_used_step "highest accepted 30 s step; moved forward by a conditional UPDATE, so a code is accepted once"
    integer failed_attempts "CHECK >= 0; back to 0 when the account locks or a code is accepted"
    timestamptz locked_until "NULL = not locked"
    timestamptz created_at
    timestamptz updated_at
  }
  user_recovery_code {
    uuid id PK
    uuid user_id FK "ON DELETE CASCADE"
    varchar key_id "keyring id the hash was made under"
    char code_hash "UNIQUE (user_id, key_id, code_hash); hex HMAC-SHA256 of the normalized code"
    timestamptz created_at
  }
  login_challenge {
    uuid id PK
    uuid user_id FK "ON DELETE CASCADE; index idx_login_challenge_user"
    char token_hash UK "SHA-256 hex of the cookie value; the value itself is never stored"
    boolean remember_me "carried to the session the completed challenge opens"
    varchar origin "password | google | link, CHECK"
    integer failed_codes "CHECK >= 0; the limit is configuration, enforced in the statement"
    timestamptz expires_at "index idx_login_challenge_expires — retention scan"
    timestamptz spent_at "set once by a conditional UPDATE; NULL = unspent"
    timestamptz created_at
  }
  refresh_token {
    uuid id PK
    uuid user_id FK "ON DELETE CASCADE"
    uuid family_id "one family = one session"
    timestamptz mfa_verified_at "NULL = the session never passed the second factor; copied to every rotation"
  }
```

`refresh_token` shows only the columns this section touches; the rest are in `V2026.10.14.002`.

A recovery code is spent by deleting its row, so nothing reads a used code and no purge exists. A pending
setup is the one `user_totp` row of the account with `enabled_at` NULL, replaced in place by a new setup
without clearing `failed_attempts` and `locked_until`, so starting over does not lift a lock. Live
challenges of an account are deleted with its disable and reset; the auth retention job deletes the dead
ones.

## Space entities (`V2026.11.26.501`)

```mermaid
erDiagram
  space ||--o{ space_entity : "space_id (no FK)"
  space_asset ||--o{ space_entity_part : "asset_id (no FK)"
  workflow_run ||--o{ space_entity_run : "run_id (no FK)"
  space_entity ||--o{ space_entity_part : "entity_id, ON DELETE CASCADE"
  space_entity ||--o{ space_entity_tag : "entity_id, ON DELETE CASCADE"
  space_entity ||--|{ space_entity_version : "entity_id, ON DELETE CASCADE"
  space_entity ||--o{ space_entity_run : "entity_id, ON DELETE CASCADE"

  space_entity {
    uuid id PK
    uuid space_id "owning space, no FK; UNIQUE (space_id, handle) WHERE deleted_at IS NULL"
    varchar kind "brand | product | character | voice"
    varchar handle "2-48 of a-z 0-9 hyphen"
    text name "1-200 code points"
    text search_key "normalised key of name, computed in Java"
    jsonb fields "per-kind field values"
    varchar category_label "NULL = no category; NULL exactly when category_key is"
    text category_key
    integer version "current version, 1 on create"
    uuid created_by "no FK"
    timestamptz created_at
    timestamptz updated_at "INDEX (space_id, updated_at DESC, id) WHERE deleted_at IS NULL"
    timestamptz deleted_at "trash; NULL exactly when deleted_by is, frees the handle"
    uuid deleted_by "no FK"
  }
  space_entity_part {
    uuid id PK
    uuid entity_id FK "UNIQUE (entity_id, sort)"
    uuid asset_id "library asset, no FK; INDEX"
    varchar role "checked against the kind by the application"
    varchar label "optional, up to 60 code points; NULL exactly when label_key is"
    text label_key
    integer sort "0-19"
    timestamptz created_at
  }
  space_entity_tag {
    uuid entity_id PK,FK
    text tag_key PK "normalised key; INDEX"
    varchar tag_label "40 code points, the space's first spelling"
    timestamptz created_at
  }
  space_entity_version {
    uuid entity_id PK,FK
    integer version PK
    jsonb snapshot "name, handle, fields, category, tags, parts; no URL"
    jsonb changes "change codes of this version"
    timestamptz created_at
  }
  space_entity_run {
    uuid run_id PK "no FK"
    uuid entity_id PK,FK
    uuid space_id "no FK"
    integer version "entity version at the time of the run"
    uuid workflow_id "no FK"
    text workflow_name "copied at recording"
    timestamptz created_at
    timestamptz completed_at "NULL while the run is open; partial INDEX (entity_id, completed_at DESC, run_id)"
  }
```

Thực thể được đưa vào thùng rác bằng cách ghi `deleted_at` và `deleted_by`, không bị xóa hàng. Chỉ mục duy nhất theo
`handle` chỉ áp dụng cho các hàng chưa xóa, nên `handle` của thực thể trong thùng rác được dùng lại được.
`ON DELETE CASCADE` chỉ có tác dụng khi có thao tác xóa hẳn sau này.

## Trend taxonomy (`V2026.11.15.260`)

```mermaid
erDiagram
  trend_category {
    varchar key PK "derived from name_vi, 1-64 chars of a-z0-9 joined by single hyphens (CHECK); never changes after create"
    varchar name_vi "varchar(60)"
    varchar name_en "varchar(60)"
    int display_order "ties are read in key order"
    boolean visible "hidden categories stay stored"
    timestamptz created_at
    timestamptz updated_at
  }
  trend_tag {
    uuid id PK "generated in the application"
    varchar name_vi "varchar(30)"
    varchar name_en "varchar(30)"
    int display_order "ties are read in creation order"
    boolean visible
    timestamptz created_at
    timestamptz updated_at
  }
```

Chưa có quan hệ nào: bảng mẫu và khóa ngoại đến danh mục sẽ được thêm cùng thay đổi về mẫu. Migration khởi tạo
bốn danh mục (`nguoi`, `san-pham`, `thu-cung`, `nhay-chuyen-canh`) và hai khóa quyền `content.trend_template.*`.

## Tạm giữ credit cho tác tử (`V2026.12.12.100`)

```mermaid
erDiagram
  credit_wallet ||--o{ credit_ledger : "user_id (no FK)"
  credit_wallet ||--o{ credit_reservation : "user_id (no FK)"

  credit_ledger {
    uuid id PK
    uuid user_id "no FK"
    uuid run_id "NULL cho các debit không thuộc workflow run"
    uuid run_step_id "NULL cho các debit không thuộc workflow step"
    smallint attempt "DEFAULT 1, CHECK >= 1"
    varchar kind "grant | debit | refund | topup | adjustment | purchase | reversal"
    bigint amount "CHECK > 0; adjustment có dấu, âm là trừ; reversal luôn âm"
    varchar source_kind "NULL cho workflow cũ; vd teammate_turn — partial INDEX với created_at"
    uuid source_id "nguồn phát sinh ngoài workflow (vd turn_id), no FK"
    uuid scope_id "phạm vi phụ tùy chọn (vd bot_id), no FK"
    timestamptz created_at
  }
  credit_reservation {
    uuid id PK
    uuid user_id "no FK"
    varchar source_kind "vd teammate_turn; partial INDEX khi status = reserved"
    uuid source_id "no FK"
    uuid scope_id "tùy chọn (vd bot_id), no FK"
    bigint reserved_amount "CHECK > 0; trừ nguyên tử khỏi credit_wallet khi tạo"
    bigint settled_amount "NULL cho tới khi settle; CHECK >= 0 AND <= reserved_amount"
    varchar status "reserved | settled | released"
    timestamptz created_at
    timestamptz updated_at
  }
```

Đặt giữ credit (`reserve`) trừ trực tiếp `reserved_amount` khỏi `credit_wallet` và chèn một hàng `credit_reservation`
ở trạng thái `reserved` trong một câu SQL CTE nguyên tử. Khi `settle`, phần dư `reserved_amount - actual` được hoàn
về ví và chỉ ghi một dòng `debit` vào `credit_ledger` khi `actual > 0`. Khi `release`, toàn bộ `reserved_amount` được
hoàn về ví và không ghi dòng sổ cái nào.

## Điều chỉnh credit (`V2026.12.23.600`)

```mermaid
erDiagram
  credit_ledger ||--o| credit_adjustment : "id"

  credit_adjustment {
    uuid id PK "FK credit_ledger, kiểm tra khi commit"
    uuid user_id "ví được điều chỉnh, no FK"
    uuid actor_id "quản trị viên, no FK; UNIQUE cùng idempotency_key"
    bigint amount "CHECK <> 0; âm là trừ"
    varchar reason "tối đa 500 ký tự, chỉ quản trị viên đọc được"
    uuid idempotency_key
    timestamptz created_at
  }
```

Bản ghi này, số dư của `credit_wallet` và dòng `adjustment` trong `credit_ledger` được ghi trong một giao dịch. Xem
[Sổ credit và điều chỉnh credit](features/credits/README.md).

## Khoản thanh toán cần kiểm tra (`V2026.12.23.612`)

`payment_checkout_order` (`V2026.12.23.610`) và `credit_purchase_reversal` còn trong cơ sở dữ liệu nhưng không còn mã nào đọc hay ghi; một migration sau sẽ xóa.

```mermaid
erDiagram
  payment_transaction ||--o{ payment_review : "transaction_id"

  payment_review {
    uuid id PK
    uuid transaction_id "FK payment_transaction; UNIQUE cùng reason, event_key"
    text reason "paid_after_close, partial_refund, refund_before_payment, plan_not_applicable"
    text event_key "nhận diện một lần hoàn tiền; cố định với tiền đến muộn"
    text provider_result_code
    bigint stated_amount_vnd "số tiền nhà cung cấp báo"
    text evidence_ref "mã thông báo hoặc query:mã yêu cầu"
    timestamptz created_at
  }
```

Xem [Khoản cần kiểm tra](features/credit-topup/README.md#khoản-cần-kiểm-tra).

## Nạp credit bằng VietQR mô phỏng (`V2026.12.23.050`)

Sơ đồ chỉ liệt kê các cột liên quan đến đơn nạp; các bảng thanh toán còn nhiều cột khác. Ba bảng không có khóa ngoại
tới module khác.

```mermaid
erDiagram
  payment_transaction ||--o{ payment_webhook_event : "transaction_id (NULL khi không khớp đơn)"
  payment_transaction ||--o| credit_ledger : "source_id khi kind = topup (no FK)"

  payment_transaction {
    uuid id PK
    uuid user_id "no FK"
    text kind "plan_purchase | topup"
    text item_ref "topup:ID_goi cho đơn nạp"
    bigint amount_vnd "CHECK > 0"
    text provider "vietqr là mô phỏng"
    text status
    bigint credits "NULL; CHECK > 0; bắt buộc khi provider = vietqr"
    text transfer_code UK "NULL; 8-19 chữ hoa và số; bắt buộc khi provider = vietqr"
    timestamptz expires_at "NULL; bắt buộc khi provider = vietqr"
    timestamptz provider_status_at
    timestamptz succeeded_at
  }
  payment_webhook_event {
    uuid id PK
    text provider
    text provider_request_id "mã giao dịch ngân hàng"
    text disposition "accepted | rejected"
    uuid transaction_id "index idx_payment_webhook_event_transaction khi NOT NULL"
    bytea raw_payload
  }
  credit_ledger {
    uuid id PK
    uuid user_id
    varchar kind "topup"
    bigint amount
    varchar source_kind "payment"
    uuid source_id "payment_transaction.id"
  }
```

- `uq_payment_transaction_vietqr_open` — chỉ mục duy nhất `(user_id) WHERE provider = 'vietqr' AND status = 'pending'`:
  mỗi thành viên một đơn mở.
- `uq_payment_transaction_transfer_code` — mã chuyển khoản không trùng.
- `uq_credit_ledger_topup_source` — chỉ mục duy nhất `(source_id) WHERE kind = 'topup'`: một đơn chỉ được cộng credit
  một lần.

Migration cũng thêm ba gói vào `topup_package` và đặt `active = false` cho tám gói cũ. Phần đầu tệp migration ghi cách
hoàn tác.

## Giá khuyến mãi của gói tháng (`V2026.12.23.060`)

Giá khuyến mãi gắn với một phiên bản giá, thuộc một đợt có thời điểm bắt đầu và kết thúc (tính cả hai đầu).

```mermaid
erDiagram
  pricing_tier ||--o{ pricing_tier_version : "tier_id"
  pricing_tier_version ||--o{ pricing_sale_price : "version_id"
  price_campaign ||--o{ pricing_sale_price : "campaign_slug"

  pricing_tier_version {
    uuid id PK
    text tier_id FK
    text billing_cycle "monthly | yearly"
    bigint price_vnd "giá niêm yết"
    bigint included_credits_per_month
    timestamptz retired_at "NULL = đang bán"
  }
  price_campaign {
    text slug PK
    text name
    text name_en
    timestamptz starts_at
    timestamptz ends_at "sau starts_at"
  }
  pricing_sale_price {
    uuid version_id PK, FK
    text campaign_slug PK, FK
    bigint price_vnd "lớn hơn 0"
  }
```

Giá khuyến mãi không nhỏ hơn giá niêm yết thì bị bỏ qua khi đọc; hai đợt cùng chạy thì lấy giá thấp nhất, rồi theo
`slug`. Migration cũng cho ngừng bốn giá tháng cũ (không xóa), thêm bốn giá mới, đổi nội dung bốn gói, đánh dấu gói
Nâng cao là phổ biến và nạp đợt «Holiday Sale» (`hs2026`) cho ba gói trả phí.

## Mua và nâng cấp gói tháng (`V2026.12.23.960`)

```mermaid
erDiagram
  pricing_tier ||--o{ member_plan_period : "tier_id"
  payment_transaction ||--o| member_plan_period : "payment_id (no FK)"
  payment_transaction ||--o| plan_credit_grant : "payment_id (no FK)"

  member_plan_period {
    uuid id PK
    uuid user_id "no FK"
    text tier_id FK
    uuid payment_id "UNIQUE"
    uuid previous_payment_id "NULL; kỳ bị nâng cấp này kết thúc"
    timestamptz started_at
    timestamptz ends_at "sau started_at"
    timestamptz ended_early_at "NULL; đặt khi nâng cấp"
    timestamptz credited_at "NULL đến khi credit vào ví"
    timestamptz created_at
  }
  plan_credit_grant {
    uuid payment_id PK
    uuid user_id "no FK"
    bigint credits "CHECK > 0"
    bigint carried "chuyển tiếp từ gói cũ, >= 0"
    bigint expired "bị xóa, >= 0"
    timestamptz created_at
  }
```

- Kỳ đang chạy là dòng đã bắt đầu, chưa hết hạn và `ended_early_at` còn trống.
- Chỉ mục một phần `idx_member_plan_period_uncredited (started_at, id) WHERE credited_at IS NULL` phục vụ tác vụ cấp bù credit.
- `credit_wallet.plan_balance` (mặc định 0, `0 <= plan_balance <= balance`) là phần số dư đến từ gói.
- `credit_ledger.plan_amount` và `credit_reservation.plan_amount` (mặc định 0) ghi bao nhiêu của khoản phí hoặc tạm giữ lấy từ phần đó.
- `credit_ledger.kind` thêm `plan` (dương) và `expiry` (âm), cả hai cần `source_id`; chỉ mục duy nhất
  `uq_credit_ledger_plan (source_id, kind)`.
- `payment_review.reason` thêm `plan_not_applicable`.

Phần đầu tệp migration ghi cách hoàn tác (chỉ khi chưa có khoản mua gói nào).

## Teammate core (`V2026.12.12.200`)

```mermaid
erDiagram
  teammate_bot ||--o{ teammate_thread : "bot_id, ON DELETE SET NULL"
  teammate_thread ||--o{ teammate_thread_member : "thread_id, ON DELETE CASCADE"
  teammate_bot ||--o{ teammate_thread_member : "bot_id, ON DELETE CASCADE"
  teammate_thread ||--o{ teammate_message : "thread_id, ON DELETE CASCADE"
  teammate_bot ||--o{ teammate_message : "bot_id, ON DELETE SET NULL"
  teammate_thread ||--o{ teammate_turn : "thread_id, ON DELETE CASCADE"
  teammate_bot ||--o{ teammate_turn : "bot_id, ON DELETE CASCADE"
  teammate_turn ||--o{ teammate_turn : "parent_turn_id / root_turn_id, ON DELETE CASCADE"
  teammate_turn ||--o{ teammate_tool_call : "turn_id, ON DELETE CASCADE"
  teammate_thread ||--o{ teammate_artifact : "thread_id, ON DELETE CASCADE"
  teammate_turn ||--o{ teammate_artifact : "turn_id, ON DELETE SET NULL"
  teammate_bot ||--o{ teammate_lesson : "bot_id, ON DELETE CASCADE"
  teammate_turn ||--o{ teammate_lesson : "source_turn_id, ON DELETE SET NULL"
  teammate_bot ||--o{ teammate_routine : "bot_id, ON DELETE CASCADE"
  teammate_thread ||--o{ teammate_routine : "thread_id, ON DELETE CASCADE"
  teammate_thread ||--o{ teammate_deliverable_comment : "thread_id, ON DELETE CASCADE"
  teammate_message ||--o{ teammate_message_reaction : "message_id, ON DELETE CASCADE"

  teammate_bot {
    uuid id PK
    uuid owner_id "no FK"
    uuid space_id "no FK"
    varchar kind "preset | custom"
    varchar name "non-blank"
    varchar role_key
    varchar tone_hue
    varchar intelligence_tier "fast | standard | pro"
    text instructions
    bigint daily_credit_cap "CHECK > 0"
    boolean is_archived "DEFAULT false"
    timestamptz created_at
    timestamptz updated_at
  }
  teammate_thread {
    uuid id PK
    uuid owner_id "no FK"
    uuid space_id "no FK"
    uuid bot_id FK
    varchar kind "dm | group | routine"
    varchar title
    varchar visibility "private | space"
    bigint next_seq "DEFAULT 1, CHECK >= 1"
    bigint last_read_seq "DEFAULT 0, CHECK >= 0"
    timestamptz deleted_at
    timestamptz created_at
    timestamptz last_activity_at
  }
  teammate_thread_member {
    uuid thread_id PK,FK
    uuid bot_id PK,FK
  }
  teammate_message {
    uuid id PK
    uuid thread_id FK "UNIQUE (thread_id, seq)"
    bigint seq "CHECK >= 1"
    varchar author_kind "user | bot | system"
    uuid bot_id FK
    varchar kind "DEFAULT text"
    text body
    jsonb payload
    uuid turn_id
    varchar status "streaming | final | stopped | failed"
    timestamptz created_at
  }
  teammate_turn {
    uuid id PK
    uuid thread_id FK "partial UNIQUE khi parent_turn_id IS NULL và status đang chạy"
    uuid bot_id FK
    uuid owner_id "no FK"
    uuid parent_turn_id FK
    uuid root_turn_id FK
    uuid routine_id
    varchar status "queued | running | waiting_input | completed | stopped | failed"
    timestamptz deadline_at
    boolean stop_requested "DEFAULT false"
    jsonb turn_facts "DEFAULT []"
    timestamptz started_at
    timestamptz finished_at
  }
  teammate_tool_call {
    uuid id PK
    uuid turn_id FK "UNIQUE (turn_id, step_seq)"
    integer step_seq "CHECK >= 1"
    varchar tool_name
    varchar capability
    jsonb params_json
    uuid text_ref_id
    varchar status "queued | running | completed | failed | cancelled"
    bigint cost_credits "DEFAULT 0, CHECK >= 0"
    timestamptz started_at
    timestamptz finished_at
  }
  teammate_artifact {
    uuid id PK
    uuid owner_id "no FK"
    uuid thread_id FK
    uuid turn_id FK
    varchar kind
    varchar title
    varchar mime_type
    text content_text
    jsonb metadata
    uuid asset_id "media_asset, no FK"
    timestamptz created_at
  }
  teammate_lesson {
    uuid id PK
    uuid owner_id "no FK"
    uuid space_id "no FK"
    uuid bot_id FK
    varchar scope "global | space | bot"
    varchar lesson_key "UNIQUE cùng owner_id, scope, COALESCE(space_id), COALESCE(bot_id)"
    varchar label
    text value
    varchar status "pending | accepted | rejected | superseded"
    uuid source_turn_id FK
    timestamptz decided_at
    timestamptz updated_at
  }
  teammate_routine {
    uuid id PK
    uuid owner_id "no FK"
    uuid bot_id FK
    uuid thread_id FK
    varchar cron_expr
    varchar timezone "DEFAULT UTC"
    text prompt
    bigint per_run_cap "CHECK > 0"
    boolean enabled "DEFAULT true"
    timestamptz next_run_at "partial INDEX khi enabled = true"
    timestamptz created_at
    timestamptz updated_at
  }
  teammate_deliverable_comment {
    uuid id PK
    uuid thread_id FK
    uuid asset_id "media_asset, no FK"
    uuid author_id "app_user, no FK"
    text body "non-blank"
    timestamptz created_at
  }
  teammate_message_reaction {
    uuid id PK
    uuid message_id FK "UNIQUE (message_id, user_id, emoji)"
    uuid user_id "app_user, no FK"
    varchar emoji "non-blank"
    timestamptz created_at
  }
```

Không có khóa ngoại xuyên module tới `app_user`, `space` hay `media_asset`. Partial unique index
`uq_teammate_turn_active_root` bảo đảm mỗi luồng chỉ có tối đa một root turn đang hoạt động (`queued`, `running`,
`waiting_input`) trong khi vẫn cho phép child turn chạy song song dưới cùng root turn.

## Tin nhắn trò chuyện và đánh giá (`V2026.11.09.001`, `V2026.12.23.300` – `V2026.12.23.301`, `V2026.12.23.400`)

Sơ đồ chỉ gồm các bảng giữ luồng tin. Cột ghim, thư mục và lịch ghi nhớ của `chat_conversation` nằm trong `V2026.11.24.400` và `V2026.12.06.200`.

```mermaid
erDiagram
  app_user ||--o{ chat_conversation : "owner_id (no FK)"
  chat_conversation ||--o{ chat_message : "conversation_id, ON DELETE CASCADE"
  chat_message ||--o{ chat_message_feedback : "message_id, ON DELETE CASCADE"
  chat_conversation ||--o{ chat_log_read : "conversation_id, ON DELETE CASCADE"
  app_user ||--o{ chat_log_read : "reader_id, ON DELETE CASCADE"

  chat_conversation {
    uuid id PK
    uuid owner_id "app_user, no FK"
    varchar title "varchar(80)"
    int next_seq "hands out message numbers"
    timestamptz last_activity_at
  }
  chat_message {
    uuid id PK
    uuid conversation_id FK "UNIQUE (conversation_id, seq)"
    int seq
    varchar role "user | assistant"
    varchar kind "text | card | run | error"
    text body
    jsonb payload "attachments, a card or a run reference"
    varchar status "streaming | done | stopped | failed; one streaming row per conversation"
    timestamptz superseded_at "set when an edit replaced the row; NULL = live"
    timestamptz created_at
  }
  chat_message_feedback {
    uuid message_id PK, FK
    uuid member_id PK "app_user, no FK"
    varchar verdict "up | down"
    varchar reason "NULL = none; varchar(500)"
    timestamptz created_at
    timestamptz updated_at
  }
  chat_log_read {
    uuid id PK
    uuid reader_id FK "the admin who gave a reason"
    uuid conversation_id FK
    timestamptz opened_at "a page is served for one hour from here"
  }
```

`chat_log_read` là một lần đọc đã ghi audit của quản trị viên; mỗi trang nội dung chỉ được trả dưới một hàng ở đây.

Hàng có `superseded_at` được giữ lại nhưng bị bỏ qua khi đọc luồng tin, dòng xem trước, tìm kiếm, ngữ cảnh gửi cho mô hình và phần học để ghi nhớ.

## Chỉ dẫn và ghi nhớ của trò chuyện (`V2026.12.06.200`, `V2026.12.23.310` – `V2026.12.23.311`)

```mermaid
erDiagram
  app_user ||--o| chat_member_instructions : "owner_id (no FK)"
  app_user ||--o| chat_memory_setting : "owner_id (no FK)"
  app_user ||--o{ chat_memory_fact : "owner_id (no FK)"
  chat_memory_fact ||--o{ chat_memory_fact_version : "fact_id, ON DELETE CASCADE"

  chat_member_instructions {
    uuid owner_id PK "app_user, no FK"
    varchar body "varchar(1500), never empty; no row = none"
    timestamptz updated_at
  }
  chat_memory_setting {
    uuid owner_id PK "app_user, no FK"
    boolean enabled "no row = on"
    timestamptz updated_at
  }
  chat_memory_fact {
    uuid id PK
    uuid owner_id "app_user, no FK; UNIQUE (owner_id, fact_key)"
    varchar fact_key "the key the model addresses it by"
    varchar topic "brand | audience | style | content | work | other"
    varchar label "varchar(80)"
    varchar value "varchar(300)"
    varchar source "learned | member: who wrote the current text"
    timestamptz updated_at
  }
  chat_memory_fact_version {
    uuid fact_id PK, FK
    int version PK "from 1 per fact; the latest 20 are kept"
    varchar topic
    varchar label
    varchar value
    varchar source
    timestamptz written_at
    timestamptz replaced_at
  }
```

`chat_memory_fact_version` giữ nội dung cũ trước mỗi lần thay đổi; nội dung hiện tại chỉ nằm trong `chat_memory_fact`.

## Kho việc làm cho CV Checker (`V2026.12.03.470` – `V2026.12.03.471`, `V2026.12.16.200`)

```mermaid
erDiagram
  cv_job_postings {
    uuid id PK
    varchar source "UNIQUE (source, external_id, role_key)"
    varchar external_id "UNIQUE (source, external_id, role_key)"
    varchar role_key "DEFAULT '', INDEX (role_key, synced_at DESC)"
    varchar title
    varchar company
    varchar location
    varchar salary "DEFAULT ''"
    varchar work_mode "DEFAULT ''"
    text tags "DEFAULT ''"
    text description "DEFAULT ''"
    text apply_url
    timestamptz published_at "NULL"
    timestamptz synced_at "DEFAULT now(), INDEX (synced_at DESC)"
    real_array embedding "REAL[], NULL"
    varchar embedding_model "VARCHAR(64), NULL"
  }
```

Bảng đứng độc lập, không có khóa ngoại tới các module khác; cột `embedding` (`REAL[]`) lưu vector cho bước truy hồi ngữ nghĩa lai (hybrid RAG) khi gợi ý việc làm (768 chiều với `gemini-embedding-001`, 1024 với `ollama/bge-m3`). Cột `embedding_model` ghi model đã tạo vector; vector và model luôn được ghi cùng nhau, và vector của model khác model đang cấu hình bị bỏ qua cho tới khi job đồng bộ nhúng lại.

## Bản CV chỉnh sửa được (`V2026.12.24.140`)

```mermaid
erDiagram
  app_user ||--o{ cv_document : "owner_id (CASCADE)"
  cv_document ||--o{ cv_document_version : "document_id (CASCADE)"
  cv_document {
    uuid id PK
    uuid owner_id FK "UNIQUE (owner_id, run_id)"
    uuid run_id "không có khóa ngoại"
    varchar title "VARCHAR(200)"
    text content "JSON: mục, dòng, trạng thái đề xuất"
    text suggestions "JSON: đề xuất của báo cáo lúc mở"
    integer revision
    timestamptz created_at
    timestamptz updated_at
  }
  cv_document_version {
    bigint id PK "identity, thứ tự lưu"
    uuid document_id FK "INDEX (document_id, id DESC)"
    integer revision
    varchar reason "OPENED, AUTO, BEFORE_APPLY_ALL, BEFORE_OVERWRITE, BEFORE_RESTORE, CONFLICT"
    text content
    timestamptz created_at
  }
```

Hai bảng chứa dữ liệu cá nhân (nội dung CV, kể cả thông tin liên hệ). Xóa một dòng `cv_document` xóa luôn mọi phiên bản; `run_id` không có khóa ngoại để việc xóa lần chạy khỏi lịch sử không xóa CV.

## Mô hình chat và sổ sử dụng (`V2026.12.23.320` – `V2026.12.23.321`)

```mermaid
erDiagram
  chat_turn_usage {
    uuid turn_id PK "id tin nhắn trả lời"
    uuid member_id "INDEX (member_id, created_at)"
    uuid conversation_id
    text model_key "NULL khi không rõ"
    varchar outcome "done | stopped | failed | discarded"
    varchar error_code "NULL"
    varchar usage_state "known | partial | unknown"
    bigint input_tokens "NULL khi unknown"
    bigint output_tokens "NULL khi unknown"
    numeric cost_credits "NUMERIC(18,6), NULL khi unknown hoặc chưa có giá"
    timestamptz created_at "DEFAULT now(), INDEX"
  }
  llm_slot_chain {
    varchar slot PK "hiện chỉ có 'chat'"
    text_array models "1 đến 5 model theo thứ tự hỏi"
    timestamptz updated_at
  }
```

Hai bảng không có khóa ngoại: dòng sử dụng còn lại sau khi hội thoại bị xóa. Không có dòng `llm_slot_chain` nghĩa là chat dùng mô hình mặc định.

## Cộng đồng (`V2026.12.23.500` – `V2026.12.23.504`, `V2026.12.23.700`)

```mermaid
erDiagram
  app_user ||--o| community_profile : "bật trang"
  app_user ||--o{ community_follow : "theo dõi"
  app_user ||--o{ community_block : "chặn"
  app_user ||--o{ community_follow_notice : "được báo"
  app_user ||--o{ community_post : "đăng"
  community_post ||--o{ community_post_image : "có ảnh"
  community_post ||--o{ community_reply : "được trả lời"
  community_post ||--o{ community_post_like : "được thích"
  community_post ||--o{ community_post_save : "được lưu"
  community_post ||--o{ community_like_notice : "đã báo lượt thích"
  community_post |o--o{ community_report : "bị báo xấu"
  community_reply |o--o{ community_report : "bị báo xấu"
  app_user ||--o{ community_report : "báo xấu"
  community_profile {
    uuid user_id PK, FK
    boolean enabled "DEFAULT false"
    boolean open_to_visitors "DEFAULT false"
    varchar bio "varchar(300), DEFAULT ''"
    timestamptz updated_at
  }
  community_follow {
    uuid id PK
    uuid follower_id FK "UNIQUE (follower_id, member_id), CHECK khác member_id"
    uuid member_id FK
    timestamptz created_at
  }
  community_block {
    uuid id PK
    uuid blocker_id FK "UNIQUE (blocker_id, blocked_id), CHECK khác blocked_id"
    uuid blocked_id FK
    varchar username "bản chụp lúc chặn"
    text name "bản chụp lúc chặn"
    timestamptz created_at
  }
  community_follow_notice {
    uuid member_id PK, FK
    uuid follower_id PK, FK
    date day "ngày gần nhất đã báo cặp này"
  }
  community_post {
    uuid id PK
    uuid author_id FK
    varchar body "varchar(4000)"
    uuid workflow_id "không có khóa ngoại"
    varchar status "visible | hidden, DEFAULT visible"
    timestamptz created_at
    timestamptz edited_at
  }
  community_post_image {
    uuid id PK
    uuid post_id FK "UNIQUE (post_id, position)"
    smallint position "0 đến 3"
    varchar object_key
    varchar mime_type
    int width
    int height
  }
  community_reply {
    uuid id PK
    uuid post_id FK
    uuid author_id FK
    varchar body "varchar(1000)"
    varchar status "visible | hidden, DEFAULT visible"
    timestamptz created_at
  }
  community_post_like {
    uuid post_id PK, FK
    uuid user_id PK, FK
    timestamptz created_at
  }
  community_post_save {
    uuid post_id PK, FK
    uuid user_id PK, FK
    timestamptz created_at
  }
  community_like_notice {
    uuid post_id PK, FK
    uuid liker_id PK, FK
    date day "ngày gần nhất đã báo lượt thích này"
  }
  community_report {
    uuid id PK
    uuid post_id FK "UNIQUE (post_id, reporter_id)"
    uuid reply_id FK "UNIQUE (reply_id, reporter_id)"
    uuid reporter_id FK
    varchar reason "spam | harmful | scam | inappropriate | other"
    varchar details "varchar(1000), có thể NULL"
    varchar status "open | dismissed | hidden, DEFAULT open"
    timestamptz created_at
    uuid closed_by FK "ON DELETE SET NULL"
    timestamptz closed_at "NULL khi và chỉ khi open"
  }
```

Mọi khóa ngoại tới `app_user` là `ON DELETE CASCADE`, trừ `community_report.closed_by`. Mỗi dòng `community_report` có đúng một trong `post_id` và `reply_id`. View `community_member` là nơi duy nhất quyết định ai có trang hồ sơ (trang bật, có tên người dùng, tài khoản hoạt động, đã xác nhận email, không chờ xóa) kèm ba lựa chọn riêng tư từ `account_preference`. `V2026.12.23.501` thêm `notification.group_size` (`int`, mặc định 1) và `notification_preference.new_follower` (`boolean`, mặc định true). `V2026.12.23.502` thêm hàm `app_user_public_name(name, username, email)`, quy tắc duy nhất cho tên mà người khác đọc được (tên lấy từ email được thay bằng tên người dùng, `NULL` khi chưa có); tạo lại `community_member` theo hàm này, và thêm view `community_account` (mọi thành viên từng có trang, chỉ dùng để bỏ theo dõi và để tác giả thấy bài của chính mình). `community_post.workflow_id` không có khóa ngoại để quy trình đã xóa vẫn hiện là không còn khả dụng. `V2026.12.23.504` thêm `notification_preference.post_reply` và `post_like` (`boolean`, mặc định true).

## Xác thực email, số điện thoại, kiểm toán đăng nhập và xóa tài khoản (`V2026.10.14.001` – `V2026.11.26.504`)

```mermaid
erDiagram
  app_user ||--o{ auth_event : "user_id (no FK)"
  app_user ||--o{ email_confirmation_token : "user_id, ON DELETE CASCADE"
  app_user ||--o| user_phone : "user_id, ON DELETE CASCADE"
  app_user ||--o{ phone_challenge : "user_id, ON DELETE CASCADE"
  app_user ||--o{ phone_send_attempt : "user_id, ON DELETE CASCADE"
  app_user ||--o{ account_deletion_request : "user_id (no FK)"

  auth_event {
    uuid id PK
    uuid user_id "NULL khi không xác định được tài khoản"
    varchar type "sự kiện đăng nhập, khóa tài khoản, đổi mật khẩu"
    varchar ip
    varchar user_agent
    timestamptz occurred_at
    jsonb metadata "DEFAULT {}"
  }
  email_confirmation_token {
    uuid id PK
    uuid user_id FK "ON DELETE CASCADE"
    varchar token_hash UK
    varchar purpose "EMAIL_CONFIRM | PASSWORD_LINK | PASSWORD_SETUP | PASSWORD_RESET"
    timestamptz expires_at
    timestamptz used_at "NULL = chưa dùng"
    timestamptz created_at
  }
  user_phone {
    uuid user_id PK,FK "ON DELETE CASCADE"
    varchar phone_e164
    timestamptz verified_at
  }
  phone_challenge {
    uuid id PK
    uuid user_id FK "ON DELETE CASCADE"
    varchar phone_e164
    varchar code_hash
    integer attempts "DEFAULT 0"
    varchar purpose "verify | change"
    varchar prior_phone_e164 "khi đổi số điện thoại"
    timestamptz undo_until
    timestamptz reverted_at
    timestamptz expires_at
    timestamptz consumed_at
    timestamptz invalidated_at
    timestamptz created_at
  }
  phone_send_attempt {
    uuid id PK
    uuid user_id FK "ON DELETE CASCADE"
    char phone_hash "SHA-256"
    varchar ip
    varchar outcome
    timestamptz created_at
  }
  sms_outbox {
    uuid id PK
    varchar phone_e164
    text body
    timestamptz created_at
  }
  sms_provider_credential {
    varchar account PK
    text refresh_token_enc
    text access_token_enc
    timestamptz access_expires_at
    varchar state "active | reseed_required"
    char seed_fingerprint "64 hex"
    timestamptz last_renewed_at
    timestamptz updated_at
  }
  account_deletion_request {
    uuid id PK
    uuid user_id "no FK"
    text state "pending | cancelled"
    timestamptz requested_at
    timestamptz scheduled_at "CHECK > requested_at"
    timestamptz cancelled_at "NOT NULL khi state = cancelled"
    timestamptz created_at
  }
  deletion_block_condition {
    varchar key PK
    boolean enabled
    smallint sort_order "0..999"
    text message_vi
    text message_en
    uuid updated_by "no FK"
    timestamptz updated_at
  }
```

## Phân quyền RBAC và kiểm toán quản trị (`V2026.11.10.161`, `V2026.11.11.175`, `V2026.11.12.090`)

```mermaid
erDiagram
  role ||--o{ role_permission : "role_code, ON DELETE CASCADE"
  permission ||--o{ role_permission : "permission_key"
  app_user ||--o{ admin_audit_event : "actor_user_id (no FK)"

  role {
    varchar code PK "format ^[A-Z][A-Z0-9_]{0,19}$"
    varchar name
    varchar description
    boolean staff
    boolean super_admin
    boolean system
    int sort_order
    integer permissions_version "DEFAULT 0"
    timestamptz created_at
    timestamptz updated_at
  }
  permission {
    varchar key PK
    varchar module
    varchar feature
    varchar action
    boolean super_admin_only
    int sort_order
  }
  role_permission {
    varchar role_code PK,FK "ON DELETE CASCADE"
    varchar permission_key PK,FK
  }
  admin_audit_event {
    uuid id PK
    uuid actor_user_id "no FK"
    varchar actor_email
    varchar actor_name
    varchar action
    varchar resource_type
    varchar resource_id
    varchar resource_label
    jsonb change_summary
    varchar status "success | failed"
    varchar error_code
    varchar ip
    varchar user_agent
    varchar origin_source "http | system | unknown"
    timestamptz occurred_at
  }
```

## Không gian làm việc (`V2026.11.08.002`)

```mermaid
erDiagram
  app_user ||--o{ space : "owner_id (no FK)"
  space ||--o{ space_member : "space_id, ON DELETE CASCADE"
  app_user ||--o{ space_member : "user_id (no FK)"

  space {
    uuid id PK
    uuid owner_id "no FK"
    boolean is_default
    timestamptz created_at
  }
  space_member {
    uuid space_id PK,FK "ON DELETE CASCADE"
    uuid user_id PK "no FK"
    varchar role "manager | editor | viewer"
    timestamptz created_at
  }
```

## Phiên bản, chia sẻ, lịch chạy và dữ liệu mở rộng lượt chạy (`V2026.11.10.160` – `V2026.12.23.402`)

```mermaid
erDiagram
  workflow ||--o{ workflow_version : "workflow_id"
  workflow_version ||--o{ workflow_version_pin : "workflow_id, pinned_version"
  workflow ||--o{ workflow_link_grant : "workflow_id, ON DELETE CASCADE"
  workflow ||--o{ workflow_access_log : "workflow_id, ON DELETE CASCADE"
  workflow ||--o{ workflow_visibility_audit : "workflow_id, ON DELETE CASCADE"
  workflow ||--o{ workflow_schedule : "workflow_id"
  workflow ||--o{ workflow_schedule_fire : "workflow_id"
  workflow_schedule ||--o{ workflow_schedule_fire : "schedule_id, ON DELETE SET NULL"
  run_step ||--o{ run_step_audio_peaks : "run_step_id, ON DELETE CASCADE"
  run_step ||--o{ run_step_output_version : "run_step_id, ON DELETE CASCADE"

  workflow_version {
    uuid id PK
    uuid workflow_id FK "UNIQUE (workflow_id, version)"
    integer version "CHECK > 0"
    varchar changelog
    varchar source "manual | publish | rollback | hotfix"
    integer restored_from_version "NOT NULL khi source = rollback"
    jsonb snapshot
    uuid published_by "no FK"
    timestamptz published_at
    timestamptz released_at
  }
  workflow_version_pin {
    uuid user_id PK "no FK"
    uuid workflow_id PK,FK
    integer pinned_version FK
    varchar reason
    timestamptz pinned_at
  }
  workflow_link_grant {
    uuid workflow_id PK,FK "ON DELETE CASCADE"
    uuid user_id PK "no FK"
    timestamptz created_at
  }
  workflow_access_log {
    uuid id PK
    uuid workflow_id FK "ON DELETE CASCADE; UNIQUE (workflow_id, accessor_key, window_start)"
    uuid accessed_by "NULL với khách"
    varchar network
    varchar user_agent
    varchar accessor_key
    timestamptz window_start
    timestamptz created_at
  }
  workflow_visibility_audit {
    uuid id PK
    uuid workflow_id FK "ON DELETE CASCADE"
    uuid changed_by "no FK"
    varchar from_visibility
    varchar to_visibility
    varchar triggered_by "owner | admin | key_regenerated"
    varchar network
    varchar user_agent
    timestamptz created_at
  }
  workflow_import_review {
    uuid token PK
    uuid user_id "no FK"
    jsonb artifact "NULL sau khi đã import"
    jsonb review "NULL sau khi đã import"
    boolean outbound
    integer artifact_bytes "CHECK > 0"
    timestamptz created_at
    timestamptz expires_at
    uuid workflow_id "no FK; đặt cùng imported_at"
    timestamptz imported_at
  }
  workflow_schedule {
    uuid id PK
    uuid owner_id "no FK; UNIQUE (owner_id, workflow_id)"
    uuid workflow_id FK
    varchar frequency "daily | weekly | monthly"
    smallint day_of_week "1..7 khi weekly"
    smallint day_of_month "1..28 khi monthly"
    time local_time "bội số 15 phút"
    varchar time_zone
    varchar status "active | paused"
    varchar pause_reason "workflowUnavailable | workflowIncomplete | textInputOnly | connectorNotOwned | deliveryNotReady | ruleInvalid"
    timestamptz paused_at
    timestamptz next_run_at
    text input
    boolean form_input "DEFAULT false"
    boolean acknowledge_cost
    timestamptz created_at
    timestamptz updated_at
  }
  workflow_schedule_fire {
    uuid id PK
    uuid owner_id "no FK"
    uuid workflow_id FK
    uuid schedule_id FK "ON DELETE SET NULL"
    varchar trigger "manual | scheduled"
    timestamptz scheduled_at
    varchar status "starting | started | failed"
    text request_key
    varchar error_code
    varchar error_key
    jsonb error_args
    timestamptz created_at
  }
  run_step_audio_peaks {
    uuid run_step_id PK,FK "ON DELETE CASCADE"
    smallint attempt PK
    varchar output_name PK
    jsonb peaks
    timestamptz computed_at
  }
  run_step_output_version {
    uuid id PK
    uuid run_step_id FK "ON DELETE CASCADE; UNIQUE (run_step_id, version)"
    integer version "CHECK > 0"
    text content
    timestamptz created_at
  }
```

## Hộ chiếu video, quy tắc lồng tiếng và tác vụ nhà cung cấp (`V2026.11.10.110`, `V2026.12.23.950` – `V2026.12.23.951`)

```mermaid
erDiagram
  workflow_run ||--o| video_passport : "run_id, ON DELETE CASCADE"
  workflow_run ||--o| dub_rule_suggestion : "run_id, ON DELETE CASCADE"
  app_user ||--o{ dub_rule : "owner_id (no FK)"
  app_user ||--o{ vendor_task : "owner_id (no FK)"

  video_passport {
    uuid id PK
    uuid run_id FK,UK "ON DELETE CASCADE"
    varchar code UK "22 ký tự"
    jsonb snapshot
    varchar sha256
    bigint bytes
    boolean show_lines
    boolean enabled
    timestamptz created_at
  }
  dub_rule {
    uuid id PK
    uuid owner_id "no FK; UNIQUE (owner_id, zh, vi)"
    varchar zh "tối đa 12 ký tự"
    varchar vi "tối đa 40 ký tự"
    boolean declined
    timestamptz created_at
  }
  dub_rule_suggestion {
    uuid run_id PK,FK "ON DELETE CASCADE"
    boolean failed
    jsonb pairs
    timestamptz created_at
  }
  vendor_task {
    uuid id PK
    uuid owner_id "no FK"
    varchar capability
    char request_key "64 hex"
    char fingerprint "64 hex"
    varchar vendor "UNIQUE (vendor, vendor_job_id)"
    varchar model
    varchar vendor_job_id
    jsonb handle "DEFAULT {}"
    varchar status "running | succeeded | failed | expired | gone"
    timestamptz vendor_created_at
    uuid requested_by_step_id "no FK"
    uuid held_by_step_id "no FK"
    uuid consumed_by_step_id "no FK"
    timestamptz consumed_at
    timestamptz created_at
    timestamptz updated_at
  }
```

## Ví credit, bảng giá, hồ sơ hóa đơn, hoàn tiền và đối soát thanh toán (`V2026.10.18.003` – `V2026.12.23.960`)

```mermaid
erDiagram
  app_user ||--o| credit_wallet : "user_id (no FK)"
  app_user ||--o{ billing_profile : "user_id, ON DELETE CASCADE"
  payment_transaction ||--o{ payment_transaction_event : "transaction_id"
  payment_transaction ||--o{ payment_drift_record : "transaction_id"
  payment_transaction ||--o| payment_reconciliation_schedule : "transaction_id"
  payment_transaction ||--o{ refund_request : "transaction_id"

  credit_wallet {
    uuid user_id PK "no FK"
    bigint balance "CHECK >= 0"
    bigint plan_balance "DEFAULT 0; CHECK >= 0 AND <= balance"
  }
  pricing_tier {
    text id PK "format ^[a-z][a-z0-9_]{0,19}$"
    text name
    text name_en
    text tagline_vi
    text tagline_en
    jsonb marketing_features "vi/en"
    boolean popular "DEFAULT false"
    boolean is_active "DEFAULT true"
    integer sort_order "DEFAULT 0"
    timestamptz created_at
    timestamptz updated_at
  }
  topup_package {
    uuid id PK
    text name
    text name_en
    text description
    text description_en
    text eyebrow
    text eyebrow_en
    bigint price_vnd "CHECK > 0"
    bigint credits "CHECK > 0"
    text group_key
    boolean active "DEFAULT true"
    integer sort_order "DEFAULT 0"
    timestamptz created_at
    timestamptz updated_at
  }
  capability_pricing {
    text capability PK
    text estimator_kind "rate_card | free | mc"
    text rate_card_ref "bắt buộc khi rate_card"
    text pricing_unit "per_request | per_image | per_1k_chars | per_second_video | ..."
    text provider_key
    text_array quantity_params "DEFAULT {}"
  }
  rate_card {
    uuid id PK
    text rate_card_ref
    text pricing_unit
    text provider_key
    text model_key "bắt buộc khi rate_card_ref = text"
    jsonb dimensions
    numeric credits_per_unit "NUMERIC(14,6), CHECK >= 0"
    numeric markup_pct "NUMERIC(6,2), DEFAULT 0"
    timestamptz effective_from
    timestamptz effective_to "CHECK > effective_from"
    timestamptz created_at
  }
  vat_rate {
    uuid id PK
    text jurisdiction "VN; UNIQUE (jurisdiction, category, valid_from)"
    text category "it_services"
    integer rate_bps "0..10000"
    date valid_from
    date valid_to "CHECK > valid_from"
    text source_note
    timestamptz created_at
  }
  billing_profile {
    uuid id PK
    uuid user_id FK "ON DELETE CASCADE"
    text type "personal | business | household"
    text legal_name
    text tax_code "NULL khi personal"
    text personal_id_number "12 số, chỉ khi personal"
    text address
    text email
    boolean is_default "DEFAULT false"
    timestamptz created_at
    timestamptz updated_at
  }
  payment_transaction_event {
    uuid id PK
    uuid transaction_id FK
    text from_status "NULL khi reason = opened"
    text to_status "pending | succeeded | failed | expired | partially_refunded | refunded | disputed"
    text reason
    text provider_result_code
    text evidence_ref
    timestamptz provider_timestamp
    timestamptz occurred_at
  }
  payment_drift_record {
    uuid id PK
    uuid transaction_id FK "UNIQUE (transaction_id, evidence_ref)"
    text drift_class "missed_confirmation | false_positive | amount_mismatch | never_arrived"
    text pass "ageing | daily"
    text provider
    text our_status
    text provider_status
    text provider_result_code
    bigint our_amount_vnd
    bigint provider_amount_vnd
    text evidence_ref
    text resolution "corrected | superseded | refused"
    boolean needs_person
    timestamptz detected_at
  }
  payment_reconciliation_schedule {
    uuid id PK
    uuid transaction_id FK,UK
    timestamptz initiated_at
    integer attempts "DEFAULT 0"
    timestamptz last_swept_at
    timestamptz next_sweep_at "NULL khi đã đóng"
    timestamptz resolved_at
    timestamptz escalated_at
    text last_outcome "resolved | settled_elsewhere | still_processing | unchanged | superseded | discrepancy | query_failed | circuit_open | provider_unavailable | escalated"
    text escalation_reason "ceiling | discrepancy"
    timestamptz created_at
    timestamptz updated_at
  }
  refund_request {
    uuid id PK
    varchar code UK "tự sinh"
    uuid user_id "no FK"
    uuid transaction_id FK
    text reason
    text status "pending | auto_approved | approved | rejected | cancelled"
    timestamptz decided_at "NULL khi pending"
    uuid decided_by "no FK"
    text decision_note
    timestamptz created_at
    timestamptz updated_at
  }
```

## Mở rộng trò chuyện AI và danh mục mô hình LLM (`V2026.11.09.001` – `V2026.12.21.100`)

```mermaid
erDiagram
  app_user ||--o{ chat_folder : "owner_id (no FK)"
  capability_catalog ||--o{ model_catalog : "capability, ON DELETE RESTRICT"

  chat_folder {
    uuid id PK
    uuid owner_id "no FK"
    varchar name
    timestamptz created_at
    timestamptz updated_at
  }
  chat_idempotency {
    uuid owner_id PK "no FK"
    text key PK
    text request_hash
    uuid conversation_id
    uuid message_id
    timestamptz created_at
  }
  chat_quota_usage {
    varchar subject PK
    date day PK
    int count
  }
  chat_settings {
    smallint id PK "CHECK id = 1"
    boolean enabled
    uuid updated_by "no FK"
    timestamptz updated_at
  }
  capability_catalog {
    text capability PK
    text category "ingest | analyze | generate | transform | present | review | deliver | control"
    text ui_group "input | generate | edit | replace | analyze | deliver | control"
    text ui_icon
    boolean enabled "DEFAULT true"
    timestamptz created_at
    timestamptz updated_at
  }
  model_catalog {
    text capability PK,FK "ON DELETE RESTRICT"
    text model_key PK
    text provider_key
    text vendor_label
    text maker_label
    text mode "text | image | video | audio | transform | deliver | ingest | control"
    text tier "cheap | standard | premium | vn_native"
    boolean enabled "DEFAULT true"
    boolean not_implemented "DEFAULT false"
    timestamptz created_at
    timestamptz updated_at
  }
  llm_model {
    varchar model_key PK
    varchar provider_key
    varchar display_name
    integer max_output_tokens "1..8192, DEFAULT 4096"
    boolean supports_vision "DEFAULT false"
    boolean supports_audio "DEFAULT false"
    boolean active "DEFAULT true"
    smallint display_order "DEFAULT 0"
    timestamptz created_at
    timestamptz updated_at
  }
  llm_model_cooldown {
    text model_key PK
    text vendor "gemini | ark | ollama | tts"
    timestamptz window_started_at
    int failures "CHECK >= 1"
    timestamptz cooling_until
    text reason
    timestamptz updated_at
  }
  llm_ark_file_cleanup {
    text file_id PK
    timestamptz expire_at
    timestamptz created_at
  }
```

## Hạn mức Check CV (`V2026.12.03.472`)

```mermaid
erDiagram
  cv_check_quota_usage {
    varchar subject_key PK
    date day PK
    int count "CHECK >= 0"
  }
```

## Hỗ trợ khách hàng và trợ lý AI hỗ trợ (`V2026.11.08.001` – `V2026.11.15.231`)

```mermaid
erDiagram
  support_topic_group ||--o{ support_article : "group_id, ON DELETE RESTRICT"
  support_ai_conversation ||--o{ support_ai_message : "conversation_id, ON DELETE CASCADE"
  support_ai_conversation ||--o{ support_request : "ai_conversation_id, ON DELETE SET NULL"
  support_request ||--o{ support_message : "request_id, ON DELETE CASCADE"
  support_message ||--o{ support_attachment : "message_id, ON DELETE CASCADE"
  support_request ||--o{ support_mail_outbox : "request_id, ON DELETE CASCADE"
  support_message ||--o{ support_mail_outbox : "message_id, ON DELETE CASCADE"
  support_request ||--o{ support_sla_alert : "request_id, ON DELETE CASCADE"

  support_topic_group {
    uuid id PK
    text name UK
    integer position
    timestamptz created_at
    timestamptz updated_at
  }
  support_article {
    uuid id PK
    uuid group_id FK "ON DELETE RESTRICT"
    text slug UK
    text title
    text body
    text search_text
    text status "draft | published | archived"
    timestamptz published_at
    smallint featured_position "1..3; NULL khi archived"
    timestamptz created_at
    timestamptz updated_at
  }
  support_ai_conversation {
    uuid id PK
    uuid owner_user_id "độc quyền với guest_session_hash"
    text guest_session_hash
    timestamptz last_message_at
    timestamptz created_at
    timestamptz updated_at
  }
  support_ai_message {
    uuid id PK
    uuid conversation_id FK "ON DELETE CASCADE"
    text role "user | assistant"
    text text
    text outcome "answered | no_answer | blocked | handoff | sign_in"
    text_array cited_slugs "DEFAULT {}"
    timestamptz created_at
  }
  support_request {
    uuid id PK
    bigint number UK "IDENTITY"
    uuid requester_id "no FK"
    text type "account | credit | workflow | technical | other"
    text subject
    text status "new | in_progress | waiting_member | resolved | closed"
    uuid ai_conversation_id FK "ON DELETE SET NULL"
    boolean ai_conversation_linked "DEFAULT false"
    text locale "DEFAULT vi"
    boolean member_unread
    uuid assignee_id "đặt cùng assigned_at"
    timestamptz assigned_at
    timestamptz reply_mail_due_at "đặt cùng reply_mail_message_id"
    uuid reply_mail_message_id
    timestamptz last_activity_at
    timestamptz resolved_at
    timestamptz resolved_seen_at
    text closed_reason "cancelled | confirmed | auto | admin"
    timestamptz created_at
    timestamptz updated_at
  }
  support_message {
    uuid id PK
    uuid request_id FK "ON DELETE CASCADE"
    text author_kind "member | admin"
    uuid author_id "no FK"
    text body
    timestamptz created_at
  }
  support_attachment {
    uuid id PK
    uuid message_id FK "ON DELETE CASCADE; UNIQUE (message_id, position)"
    text bucket
    text object_key
    text content_type
    bigint size_bytes "1..5242880"
    smallint position "1..3"
    timestamptz created_at
  }
  support_mail_outbox {
    uuid id PK
    uuid request_id FK "ON DELETE CASCADE"
    uuid message_id FK "ON DELETE CASCADE"
    uuid recipient_user_id "no FK"
    smallint attempts "0..6"
    timestamptz next_attempt_at
    timestamptz sent_at
    text last_error
    timestamptz created_at
    timestamptz updated_at
  }
  support_sla_alert {
    uuid request_id FK "ON DELETE CASCADE; UNIQUE (request_id, level, cycle_at, assignee_id)"
    text level "due_soon | overdue"
    timestamptz cycle_at
    uuid assignee_id
    timestamptz created_at
  }
  support_idempotency {
    uuid requester_id PK "no FK"
    text idem_key PK
    text kind
    uuid target_id
    uuid result_id
    timestamptz created_at
  }
  support_quota_usage {
    text subject_key PK
    date day PK
    integer count "CHECK >= 0"
  }
  support_settings {
    smallint id PK "CHECK id = 1"
    boolean assistant_enabled
    uuid updated_by "no FK"
    timestamptz updated_at
  }
```

## Quản trị nội dung CMS và làm quen hệ thống (`V2026.11.10.111` – `V2026.11.12.101`)

```mermaid
erDiagram
  app_user ||--o| user_onboarding : "user_id (no FK)"
  app_user ||--o| first_result_report : "user_id (no FK)"

  content_document {
    uuid id PK
    varchar slug "UNIQUE (slug, status)"
    varchar status "draft | published"
    int version "CHECK >= 1"
    jsonb sections
    jsonb seo_meta
    timestamptz published_at "NOT NULL khi published"
    uuid updated_by "no FK"
    timestamptz created_at
    timestamptz updated_at
  }
  content_document_revision {
    uuid id PK
    varchar slug
    varchar kind "draft | publication"
    int version
    jsonb sections
    jsonb seo_meta
    uuid author_id "no FK"
    timestamptz created_at
  }
  content_media {
    uuid id PK
    varchar kind "image | video"
    varchar content_type
    bigint size_bytes "CHECK > 0"
    varchar bucket
    varchar object_key UK
    varchar file_name
    uuid uploaded_by "no FK"
    timestamptz created_at
  }
  user_onboarding {
    uuid user_id PK "no FK"
    jsonb purposes
    varchar source "facebook | tiktok | linkedin | google | referral | other"
    varchar ai_level "beginner | tried | automation | builder"
    jsonb industries
    jsonb content_types
    varchar usage_type "personal | team"
    timestamptz completed_at
    jsonb progress "DEFAULT {}"
    jsonb builder_state "DEFAULT {}"
    timestamptz builder_completed_at
    timestamptz created_at
    timestamptz updated_at
  }
  onboarding_sample {
    smallint id PK "CHECK id = 1"
    uuid workflow_id "đặt đồng bộ với sample_input và source_locale"
    text sample_input
    varchar source_locale "vi | en"
    uuid updated_by "no FK"
    timestamptz updated_at
  }
  onboarding_sample_translation {
    char source_hash PK "64 hex"
    varchar locale PK "vi | en"
    text input
    uuid updated_by "no FK"
    timestamptz updated_at
  }
  first_result_report {
    uuid user_id PK "no FK"
    uuid run_id "no FK"
    uuid workflow_id "no FK"
    varchar source "claim | backfill"
    timestamptz result_at
    timestamptz reported_at
  }
```

## Thông báo, hủy đăng ký email, kết nối dịch vụ ngoài và hạ tầng vận hành (`V2026.11.09.110` – `V2026.12.23.504`)

```mermaid
erDiagram
  app_user ||--o{ notification : "user_id (no FK)"
  app_user ||--o| notification_preference : "user_id (no FK)"
  app_user ||--o| mail_unsubscribe_link : "user_id (no FK)"
  app_user ||--o{ mail_unsubscribe_history : "user_id (no FK)"
  app_user ||--o{ connector_auth : "user_id (no FK)"

  notification {
    uuid id PK
    uuid user_id "no FK"
    varchar type
    varchar title_code
    varchar body_code
    jsonb args "DEFAULT []"
    varchar link
    int group_size "DEFAULT 1"
    timestamptz read_at
    timestamptz created_at
  }
  notification_preference {
    uuid user_id PK "no FK"
    boolean in_app "DEFAULT true"
    boolean new_follower "DEFAULT true"
    boolean post_reply "DEFAULT true"
    boolean post_like "DEFAULT true"
    timestamptz updated_at
  }
  mail_unsubscribe_link {
    uuid id PK
    uuid user_id UK "no FK"
    timestamptz care_unsubscribed_at
    timestamptz marketing_unsubscribed_at
    timestamptz created_at
  }
  mail_unsubscribe_history {
    uuid id PK
    uuid user_id "no FK"
    varchar list "care | marketing"
    varchar source "footer_link | one_click | preferences"
    varchar action "unsubscribe | resubscribe"
    varchar mail_key
    timestamptz created_at
  }
  connector_auth {
    uuid id PK
    uuid user_id "no FK; UNIQUE (user_id, provider)"
    varchar provider
    text access_token
    text refresh_token
    timestamptz expires_at
    text_array scopes "DEFAULT {}"
    jsonb metadata "DEFAULT {}"
    boolean is_active "DEFAULT true"
    boolean usage_enabled "DEFAULT true"
    timestamptz revoked_at
    timestamptz created_at
    timestamptz updated_at
  }
  scheduled_job {
    text name PK
    bigint interval_ms "CHECK > 0"
    timestamptz next_run_at
    uuid lease_token
    text lease_owner
    timestamptz lease_until
    timestamptz last_started_at
    timestamptz last_finished_at
    text last_outcome "succeeded | failed"
    text last_error
    timestamptz created_at
    timestamptz updated_at
  }
  rate_limit_bucket {
    varchar id PK
    bytea state
    bigint expires_at
  }
```

## Các bảng ngừng sử dụng (chờ xóa)

Các bảng dưới đây vẫn còn tồn tại trong lịch sử migration Flyway để giữ khả năng tương thích ngược trong lúc chuyển tiếp, nhưng **không còn mã nguồn nào đọc hoặc ghi** và không vẽ trong các sơ đồ đang hoạt động:

| Bảng | Migration tạo | Trạng thái |
|---|---|---|
| `drive_item` | `V2026.11.11.182` (ADR-0046) | Đã thay bằng `space_asset` và `memory_result`; giữ lại để bản cũ chạy an toàn trước khi migration xóa |
| `payment_checkout_order` | `V2026.12.23.610` | Không còn mã đọc/ghi sau khi chuyển sang luồng VietQR và đối soát hiện hành; chờ migration xóa |
| `credit_purchase_reversal` | `V2026.12.23.611` | Không còn mã đọc/ghi; chờ migration xóa cùng `payment_checkout_order` |

## Các bảng dự kiến

| Bảng | Mục đích | Hạng mục triển khai |
|---|---|---|
| `provider` | Danh mục nhà cung cấp và thứ tự dự phòng theo năng lực | Trang nhà cung cấp hoặc năng lực đầu tiên |
| `usage_event` | Mức sử dụng và chi phí nhà cung cấp theo bước | Nhà cung cấp trả phí đầu tiên |
| `audit_log` | Thao tác quản trị và dữ liệu trước/sau | Thao tác ghi đầu tiên ngoài quản lý người dùng |
| `channel_account` | Đích xuất bản và token mã hóa | Bước xuất bản |
