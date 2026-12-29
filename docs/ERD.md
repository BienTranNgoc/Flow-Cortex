# Sơ đồ thực thể và quan hệ — Flow-Cortex

Đối chiếu schema với [các migration Flyway](../backend/boot/app/src/main/resources/db/migration) theo ADR-0004. Hibernate dùng `ddl-auto: validate`. Cập nhật sơ đồ trong cùng PR khi migration thay đổi schema được mô tả. Chú thích cột bổ sung ý nghĩa và ràng buộc cần thiết.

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
  drive_item {
    uuid id PK "retired table (ADR-0046): nothing reads or writes it, kept so an older version can still run"
    uuid space_id "personal space of the owner, no FK; INDEX (space_id, created_at DESC, id DESC)"
    uuid owner_id "no FK"
    varchar name "1-160 chars, sent by the client"
    varchar content_type "text | image | video | audio"
    varchar semantic_role "role vocabulary checked by the application"
    text text_value "text items only"
    varchar source "text | upload | run_output — CHECK ck_drive_item_payload ties source to the columns that must be set or empty"
    varchar bucket "media items"
    varchar object_key "upload: drive/{spaceId}/{itemId}; run_output: the run's own output key"
    varchar file_name
    varchar mime_type
    bigint size_bytes
    uuid run_id "run_output only, no FK"
    smallint step_order "run_output only"
    timestamptz created_at
    timestamptz updated_at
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

- Kỳ đang chạy là dòng đã bắt đầu, chưa hết hạn và `ended_early_at` còn trống. Kỳ tiếp theo là một dòng bắt đầu
  đúng lúc kỳ đang chạy kết thúc (`started_at` ở tương lai); mỗi thành viên có nhiều nhất một kỳ đang chạy và một kỳ
  chờ. Kỳ được mua sẵn khi `started_at > created_at`. Tua thời gian để thử dời `started_at` và `ends_at` sớm lại.
- Chỉ mục một phần `idx_member_plan_period_uncredited (started_at, id) WHERE credited_at IS NULL` phục vụ tác vụ cấp bù credit.
- `credit_wallet.plan_balance` (mặc định 0, `0 <= plan_balance <= balance`) là phần số dư đến từ gói.
- `credit_ledger.plan_amount` và `credit_reservation.plan_amount` (mặc định 0) ghi bao nhiêu của khoản phí hoặc tạm giữ lấy từ phần đó.
- `credit_ledger.kind` thêm `plan` (dương) và `expiry` (âm), cả hai cần `source_id`; chỉ mục duy nhất
  `uq_credit_ledger_plan (source_id, kind)` (thu hẹp ở [hết kỳ gói](#hết-kỳ-gói-v20261224130)).
- `payment_review.reason` thêm `plan_not_applicable`.

Phần đầu tệp migration ghi cách hoàn tác (chỉ khi chưa có khoản mua gói nào).

## Hết kỳ gói (`V2026.12.24.150`)

Không có bảng hay cột mới.

- `uq_credit_ledger_plan (source_id, kind)` chỉ còn áp dụng cho bút toán `plan` và `expiry` có
  `source_kind = 'payment'`.
- Credit gói bị xóa khi hết kỳ là bút toán `expiry` với `source_kind = 'plan_period'` và `source_id` là
  `member_plan_period.id` của kỳ kết thúc gần nhất. Một kỳ có thể có nhiều dòng: credit của lượt chạy lỗi quay về ví
  thì bị xóa lần nữa.
- Chỉ mục một phần `idx_credit_wallet_plan (user_id) WHERE plan_balance > 0` để tác vụ mỗi phút tìm ví còn credit gói.

Phần đầu tệp migration ghi cách hoàn tác (gộp trước các dòng xóa của một kỳ có hơn một dòng).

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

## Xưởng phim (`V2026.12.24.191`)

```mermaid
erDiagram
  film ||--o{ film_character : "nhân vật"
  film ||--o{ film_place : "bối cảnh"
  film ||--o{ film_scene : "cảnh"
  film_place ||--o{ film_scene : "nơi diễn ra"
  film_scene ||--o{ film_line : "lời thoại"
  film_character |o--o{ film_line : "người nói"
  film ||--o{ film_take : "lần làm"
  film ||--o{ film_line_hearing : "nghe lại lời"
  film_take ||--o| film_line_hearing : "tiếng được nghe"
  film ||--o{ film_scene_check : "soát clip"
  film_take ||--o| film_scene_check : "clip được soát"
  film ||--o{ film_reference : "ảnh tham khảo"
  film_reference |o--o{ film_character : "vẽ theo"
  film_reference |o--o{ film_place : "vẽ theo"
  film_reference {
    uuid id PK "cũng là tên bản sao trong kho"
    uuid film_id FK "UNIQUE cùng number"
    smallint number "từ 1, như người viết kịch bản thấy"
    text name "chỉ nhân vật đã lưu"
    text description "chỉ nhân vật đã lưu"
  }
  film_people_confirmation {
    uuid film_id PK "không có khóa ngoại"
    uuid owner_id
    timestamptz confirmed_at
    varchar language "vi, en"
    text text "đúng câu đã hiện"
    jsonb picture_ids "các ảnh có người thật"
  }
  film {
    uuid id PK
    uuid owner_id "UNIQUE cùng request_key"
    varchar request_key
    varchar title
    jsonb given_input
    jsonb input
    jsonb models
    varchar script_state "writing, written, failed"
    bigint ceiling_credits
    bigint shoot_agreed_credits
    boolean moving "false: chờ chủ phim bấm"
    smallint script_attempts "tối đa 3"
    timestamptz swept_at
    timestamptz turn_since "chờ chỗ trong giới hạn chung từ lúc này"
    timestamptz turn_asked_at "lần hỏi chỗ gần nhất"
    varchar turn_lane "đang chờ loại việc nào: pictures, clips"
    varchar music_track "bản nhạc của bộ nhạc đã gán, rỗng: không có"
    uuid own_music "bản sao nhạc của thành viên, cũng là tên file trong kho"
    boolean own_music_gone "bản sao đó không còn lấy được"
    timestamptz deleted_at "đang ở Thùng rác từ lúc này"
    boolean title_given "chủ phim đã tự đặt tên"
    timestamptz sample_at "được đánh dấu làm phim mẫu"
    uuid sample_by "quản trị viên đánh dấu"
    varchar sample_name "tên phim lúc đánh dấu"
  }
  film_take {
    uuid id PK
    uuid film_id FK
    varchar item_kind
    uuid item_id
    int try_number
    varchar status
    uuid run_id
    boolean again "đã bấm làm thêm một lần sau lần này"
    jsonb made_with "lần này làm với lời, giọng hoặc ghi chú nào"
    jsonb asked "lần sau phải làm với gì, khi người dùng đổi"
    int chosen_over "chủ phim chọn lần này khi đã có tới số thứ tự đó"
  }
  film_scene {
    uuid id PK
    uuid film_id FK
    varchar card_text "chữ của cảnh chữ, NULL: cảnh có người"
  }
  film_line_hearing {
    uuid take_id PK "FK film_take: lần đọc đã tạo ra tiếng này"
    uuid film_id FK
    uuid run_id "không có khóa ngoại"
    timestamptz started_at
    timestamptz ended_at "NULL khi còn đang nghe"
    varchar failure_code
    jsonb heard "các từ nghe được kèm thời điểm"
  }
  film_scene_check {
    uuid take_id PK "FK film_take: lần quay đã tạo ra clip này"
    uuid film_id FK
    timestamptz asked_at "lần bấm gần nhất"
    smallint asks "đã hỏi mấy lần, tối đa 3"
    uuid run_id "lượt chạy lấy khung hình, không có khóa ngoại"
    uuid claim "máy chủ đang hỏi mô hình"
    timestamptz claimed_at
    smallint claims "đã hỏi mô hình mấy lần cho lần bấm này, tối đa 2"
    timestamptz ended_at "NULL khi còn đang soát"
    jsonb findings "[] là không thấy lỗi, NULL là chưa soát được"
    varchar unknown_code
    smallint rules "phiên bản câu hỏi đã dùng"
    varchar model
  }
```

`V2026.12.28.100` thêm `turn_since`, `turn_asked_at` và `again`. `V2026.12.28.200` thêm `made_with` và `asked`, và điền `made_with` cho các lần đọc lời thoại đã có. Dòng của lời thoại, nhân vật và cảnh không bị sửa khi làm lại: chúng giữ mô tả đầu tiên, còn giá trị đang dùng nằm trên lần làm. `made_with` của một hình còn giữ thay đổi đã xin cho mọi cảnh (`all`) và id các lần làm của nhân vật, bối cảnh mà hình được vẽ từ đó (`sources`). `V2026.12.28.300` thêm `turn_lane`: phim đã quay một phần có thể chờ vẽ lại hình, nên hàng chờ được ghi cùng lúc bắt đầu chờ thay vì suy từ việc phim đã quay hay chưa.

Phần hoàn thiện theo `film.recipe_version`: 2 có bốn loại `item_kind` là `track`, `join`, `mix`, `cut`; 1 (phim bắt đầu trước đó) chỉ có `track` và `cut`. `made_with.sources` của `track`, `join`, `mix` và `cut` giữ id các lần làm mà chúng được làm từ đó. `turn_lane` còn có giá trị `finish` cho hàng chờ nối, trộn và ghi phụ đề. Không thêm migration.

`V2026.12.28.400` thêm `film.music_track`: mã bản nhạc trong `film/music-tracks.json`, ghi một lần khi lưu kịch bản và chỉ bị xóa khi bản đó không còn lấy được.

`V2026.12.28.600` thêm `deleted_at`, `title_given`, `sample_at`, `sample_by` và `sample_name`, cùng quyền `content.film_sample.manage`.

`V2026.12.28.700` thêm `film_reference`, cột `reference_id` của `film_character` và `film_place` (rỗng: vẽ từ lời), và `film_people_confirmation`. Bảng xác nhận không có khóa ngoại tới `film` để xác nhận còn lại khi phim bị xóa vĩnh viễn. Migration cũng thêm quyền `content.film_confirmation.view`, chưa gán cho vai trò nào.

`V2026.12.28.800` thêm `name` và `description` của `film_reference`: tên và mô tả của nhân vật đã lưu lúc bắt đầu phim, rỗng với ảnh tải lên. Không có liên kết tới nhân vật trong thư viện, vì phim không đổi theo nhân vật đó.

`V2026.12.28.900` thêm `film.own_music` và `own_music_gone`. Phim có `own_music` không bao giờ được gán `music_track`. File mất thì chỉ `own_music_gone` đổi; mã bản sao được giữ để xóa vĩnh viễn phim còn trả bản sao về dạng tự hết hạn.

`V2026.12.28.910` thêm `film_take.chosen_over`, chỉ có trên lần quay được chủ phim chọn: số thứ tự lớn nhất đã được yêu cầu tới lúc chọn. Clip đang dùng là lần xong có số lớn nhất trên số đó, không có thì là lần được chọn; chưa chọn gì thì là lần xong mới nhất, như mọi phim đã lưu trước. Không gì được ghi khi một clip quay xong. `made_with` của một clip giữ chỉ dẫn (`note`) và id lần vẽ hình mà nó mở từ đó (`sources`); clip làm trước đó không có `sources` và được coi là mở từ hình mới nhất của cảnh. Một hình vẽ thử sau khi quay là lần vẽ của hình cảnh có `made_with.preview` là `true`, thay đổi ở `note` và các hình nó được vẽ từ đó ở `sources`; nó không bao giờ là hình đang dùng của cảnh. Các lần làm khác không có khóa `preview`. Không thêm migration.

`V2026.12.28.930` thêm `film_line_hearing`: mỗi tiếng đọc có nhiều nhất một dòng, vì tiếng không bao giờ đổi. Dòng đã có `ended_at` không được ghi lại. Có `heard` là đã nghe được (danh sách rỗng là không nghe thấy từ nào), có `failure_code` là chưa kiểm tra được. Kết luận đủ hay thiếu lời không được lưu: nó được tính lại mỗi lần đọc phim. Bảng này không phải một loại `film_take`, để không quy tắc nào của phim chờ nó.

`V2026.12.28.950` thêm `film_scene.card_text` (tối đa 60 ký tự, không trống): cảnh có giá trị là cảnh chữ, không có clip và được phim dùng bằng hình của nó. NULL là cảnh có người, như mọi cảnh đã lưu trước. Cột được ghi khi lưu kịch bản và khi thành viên sửa chữ trước lúc quay, luôn với chữ đã làm sạch; NULL không bao giờ đổi thành chữ hay ngược lại.

`V2026.12.28.960` thêm `film_scene_check` và `film_check_usage`. Mỗi clip có nhiều nhất một dòng, vì clip không bao giờ đổi; dòng đã có `findings` không được ghi lại, dòng kết thúc với `unknown_code` được hỏi lại khi chủ phim bấm. `take_id` cùng `asked_at` là một lần hỏi: kết quả của lần hỏi trước không ghi được vào lần sau. Chuyển phim vào Thùng rác xóa các dòng chưa kết thúc. Bảng này không phải một loại `film_take`, để không quy tắc nào của phim chờ nó.

`owner_id` và `run_id` không có khóa ngoại sang module khác; các bảng con xóa theo `film`. Người kể chuyện không phải nhân vật: dòng thoại của người kể có `speaker_id` rỗng. `film_take` là một lần làm một mục (nhân vật, bối cảnh, ảnh cảnh, lời thoại, clip, bản dựng); mỗi mục có nhiều nhất một lần đang mở và mỗi số thứ tự chỉ một lần.

### Số kịch bản mỗi ngày (`V2026.12.25.100`)

```mermaid
erDiagram
  film_script_usage {
    uuid owner_id PK
    date day PK "ngày theo giờ Việt Nam"
    int count
  }
```

`film_script_usage` đếm số kịch bản mỗi người đã yêu cầu trong ngày (bắt đầu phim, hoặc viết lại kịch bản hỏng), cho giới hạn `film.script.per_day`. Giới hạn số kịch bản viết cùng lúc đếm thẳng từ `film.script_state = 'writing'`.

### Số clip được soát mỗi ngày (`V2026.12.28.960`)

```mermaid
erDiagram
  film_check_usage {
    uuid owner_id PK
    date day PK "ngày theo giờ Việt Nam"
    int checks "số clip đã hỏi, cho giới hạn film.check.per_day"
    bigint input_tokens
    bigint output_tokens
    numeric credits "giá token lúc trả lời, công ty trả"
  }
```

`film_check_usage` không có khóa ngoại, để số token đã trả còn lại khi phim bị xóa vĩnh viễn. Không dòng nào ở đây là điểm trừ của thành viên.

### Số câu hỏi trợ lý phim mỗi ngày (`V2026.12.28.970`)

```mermaid
erDiagram
  film_assistant_usage {
    uuid owner_id PK
    date day PK "ngày theo giờ Việt Nam"
    int asks "số câu đã hỏi, cho giới hạn film.assistant.per_day"
    bigint input_tokens
    bigint output_tokens
    numeric credits "giá token lúc trả lời, công ty trả"
  }
```

Câu hỏi được đếm bằng một lệnh ghi có điều kiện trước khi hỏi mô hình, nên câu không có trả lời vẫn được đếm. Bảng không giữ mã phim hay chữ nào của câu hỏi và câu trả lời, và không dòng nào là điểm trừ của thành viên.

## Các bảng dự kiến

| Bảng | Mục đích | Hạng mục triển khai |
|---|---|---|
| `provider` | Danh mục nhà cung cấp và thứ tự dự phòng theo năng lực | Trang nhà cung cấp hoặc năng lực đầu tiên |
| `usage_event` | Mức sử dụng và chi phí nhà cung cấp theo bước | Nhà cung cấp trả phí đầu tiên |
| `audit_log` | Thao tác quản trị và dữ liệu trước/sau | Thao tác ghi đầu tiên ngoài quản lý người dùng |
| `channel_account` | Đích xuất bản và token mã hóa | Bước xuất bản |
