CREATE TABLE teammate_bot (
    id                uuid         PRIMARY KEY,
    owner_id          uuid         NOT NULL,
    space_id          uuid         NULL,
    kind              varchar(24)  NOT NULL CHECK (kind IN ('preset', 'custom')),
    name              varchar(120) NOT NULL CHECK (char_length(btrim(name)) > 0),
    role_key          varchar(64)  NULL,
    tone_hue          varchar(32)  NULL,
    intelligence_tier varchar(24)  NOT NULL DEFAULT 'standard' CHECK (intelligence_tier IN ('fast', 'standard', 'pro')),
    instructions      text         NULL,
    daily_credit_cap  bigint       NULL CHECK (daily_credit_cap IS NULL OR daily_credit_cap > 0),
    is_archived       boolean      NOT NULL DEFAULT false,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    updated_at        timestamptz  NOT NULL DEFAULT now()
);

CREATE INDEX idx_teammate_bot_owner ON teammate_bot (owner_id, is_archived, updated_at DESC);
CREATE INDEX idx_teammate_bot_space ON teammate_bot (space_id) WHERE space_id IS NOT NULL;

CREATE TABLE teammate_thread (
    id               uuid         PRIMARY KEY,
    owner_id         uuid         NOT NULL,
    space_id         uuid         NULL,
    bot_id           uuid         NULL REFERENCES teammate_bot (id) ON DELETE SET NULL,
    kind             varchar(24)  NOT NULL CHECK (kind IN ('dm', 'group', 'routine')),
    title            varchar(200) NULL,
    visibility       varchar(24)  NOT NULL DEFAULT 'private' CHECK (visibility IN ('private', 'space')),
    next_seq         bigint       NOT NULL DEFAULT 1 CHECK (next_seq >= 1),
    last_read_seq    bigint       NOT NULL DEFAULT 0 CHECK (last_read_seq >= 0),
    deleted_at       timestamptz  NULL,
    created_at       timestamptz  NOT NULL DEFAULT now(),
    last_activity_at timestamptz  NOT NULL DEFAULT now()
);

CREATE INDEX idx_teammate_thread_owner ON teammate_thread (owner_id, last_activity_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX idx_teammate_thread_space ON teammate_thread (space_id, last_activity_at DESC)
    WHERE space_id IS NOT NULL AND deleted_at IS NULL;

CREATE TABLE teammate_thread_member (
    thread_id uuid NOT NULL REFERENCES teammate_thread (id) ON DELETE CASCADE,
    bot_id    uuid NOT NULL REFERENCES teammate_bot (id) ON DELETE CASCADE,
    PRIMARY KEY (thread_id, bot_id)
);

CREATE INDEX idx_teammate_thread_member_bot ON teammate_thread_member (bot_id);

CREATE TABLE teammate_message (
    id          uuid        PRIMARY KEY,
    thread_id   uuid        NOT NULL REFERENCES teammate_thread (id) ON DELETE CASCADE,
    seq         bigint      NOT NULL CHECK (seq >= 1),
    author_kind varchar(16) NOT NULL CHECK (author_kind IN ('user', 'bot', 'system')),
    bot_id      uuid        NULL REFERENCES teammate_bot (id) ON DELETE SET NULL,
    kind        varchar(32) NOT NULL DEFAULT 'text',
    body        text        NOT NULL DEFAULT '',
    payload     jsonb       NULL,
    turn_id     uuid        NULL,
    status      varchar(24) NOT NULL DEFAULT 'final' CHECK (status IN ('streaming', 'final', 'stopped', 'failed')),
    created_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (thread_id, seq)
);

CREATE INDEX idx_teammate_message_turn ON teammate_message (turn_id) WHERE turn_id IS NOT NULL;

CREATE TABLE teammate_turn (
    id             uuid        PRIMARY KEY,
    thread_id      uuid        NOT NULL REFERENCES teammate_thread (id) ON DELETE CASCADE,
    bot_id         uuid        NOT NULL REFERENCES teammate_bot (id) ON DELETE CASCADE,
    owner_id       uuid        NOT NULL,
    parent_turn_id uuid        NULL REFERENCES teammate_turn (id) ON DELETE CASCADE,
    root_turn_id   uuid        NULL REFERENCES teammate_turn (id) ON DELETE CASCADE,
    routine_id     uuid        NULL,
    status         varchar(24) NOT NULL CHECK (status IN ('queued', 'running', 'waiting_input', 'completed', 'stopped', 'failed')),
    deadline_at    timestamptz NULL,
    stop_requested boolean     NOT NULL DEFAULT false,
    turn_facts     jsonb       NOT NULL DEFAULT '[]'::jsonb,
    started_at     timestamptz NOT NULL DEFAULT now(),
    finished_at    timestamptz NULL
);

CREATE UNIQUE INDEX uq_teammate_turn_active_root
    ON teammate_turn (thread_id)
    WHERE parent_turn_id IS NULL AND status IN ('queued', 'running', 'waiting_input');

CREATE INDEX idx_teammate_turn_thread ON teammate_turn (thread_id, started_at DESC);
CREATE INDEX idx_teammate_turn_owner_active
    ON teammate_turn (owner_id, status)
    WHERE status IN ('queued', 'running', 'waiting_input');
CREATE INDEX idx_teammate_turn_parent ON teammate_turn (parent_turn_id) WHERE parent_turn_id IS NOT NULL;

CREATE TABLE teammate_tool_call (
    id           uuid         PRIMARY KEY,
    turn_id      uuid         NOT NULL REFERENCES teammate_turn (id) ON DELETE CASCADE,
    step_seq     integer      NOT NULL CHECK (step_seq >= 1),
    tool_name    varchar(128) NOT NULL,
    capability   varchar(64)  NULL,
    params_json  jsonb        NOT NULL DEFAULT '{}'::jsonb,
    text_ref_id  uuid         NULL,
    status       varchar(24)  NOT NULL CHECK (status IN ('queued', 'running', 'completed', 'failed', 'cancelled')),
    cost_credits bigint       NOT NULL DEFAULT 0 CHECK (cost_credits >= 0),
    started_at   timestamptz  NOT NULL DEFAULT now(),
    finished_at  timestamptz  NULL,
    UNIQUE (turn_id, step_seq)
);

CREATE TABLE teammate_artifact (
    id           uuid         PRIMARY KEY,
    owner_id     uuid         NOT NULL,
    thread_id    uuid         NOT NULL REFERENCES teammate_thread (id) ON DELETE CASCADE,
    turn_id      uuid         NULL REFERENCES teammate_turn (id) ON DELETE SET NULL,
    kind         varchar(32)  NOT NULL,
    title        varchar(200) NOT NULL,
    mime_type    varchar(128) NOT NULL,
    content_text text         NULL,
    metadata     jsonb        NOT NULL DEFAULT '{}'::jsonb,
    asset_id     uuid         NULL,
    created_at   timestamptz  NOT NULL DEFAULT now()
);

CREATE INDEX idx_teammate_artifact_thread ON teammate_artifact (thread_id, created_at DESC);
CREATE INDEX idx_teammate_artifact_owner ON teammate_artifact (owner_id, created_at DESC);

CREATE TABLE teammate_lesson (
    id             uuid         PRIMARY KEY,
    owner_id       uuid         NOT NULL,
    space_id       uuid         NULL,
    bot_id         uuid         NULL REFERENCES teammate_bot (id) ON DELETE CASCADE,
    scope          varchar(24)  NOT NULL CHECK (scope IN ('global', 'space', 'bot')),
    lesson_key     varchar(128) NOT NULL CHECK (char_length(btrim(lesson_key)) > 0),
    label          varchar(160) NOT NULL,
    value          text         NOT NULL,
    status         varchar(24)  NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'accepted', 'rejected', 'superseded')),
    source_turn_id uuid         NULL REFERENCES teammate_turn (id) ON DELETE SET NULL,
    decided_at     timestamptz  NULL,
    updated_at     timestamptz  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX uq_teammate_lesson_scope_key
    ON teammate_lesson (
        owner_id,
        scope,
        COALESCE(space_id, '00000000-0000-0000-0000-000000000000'::uuid),
        COALESCE(bot_id, '00000000-0000-0000-0000-000000000000'::uuid),
        lesson_key
    );

CREATE TABLE teammate_routine (
    id          uuid         PRIMARY KEY,
    owner_id    uuid         NOT NULL,
    bot_id      uuid         NOT NULL REFERENCES teammate_bot (id) ON DELETE CASCADE,
    thread_id   uuid         NOT NULL REFERENCES teammate_thread (id) ON DELETE CASCADE,
    cron_expr   varchar(128) NOT NULL,
    timezone    varchar(64)  NOT NULL DEFAULT 'UTC',
    prompt      text         NOT NULL,
    per_run_cap bigint       NULL CHECK (per_run_cap IS NULL OR per_run_cap > 0),
    enabled     boolean      NOT NULL DEFAULT true,
    next_run_at timestamptz  NULL,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    updated_at  timestamptz  NOT NULL DEFAULT now()
);

CREATE INDEX idx_teammate_routine_due
    ON teammate_routine (next_run_at)
    WHERE enabled = true AND next_run_at IS NOT NULL;
CREATE INDEX idx_teammate_routine_owner ON teammate_routine (owner_id, enabled);

CREATE TABLE teammate_deliverable_comment (
    id         uuid        PRIMARY KEY,
    thread_id  uuid        NOT NULL REFERENCES teammate_thread (id) ON DELETE CASCADE,
    asset_id   uuid        NOT NULL,
    author_id  uuid        NOT NULL,
    body       text        NOT NULL CHECK (char_length(btrim(body)) > 0),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_teammate_deliverable_comment_thread
    ON teammate_deliverable_comment (thread_id, asset_id, created_at ASC);

CREATE TABLE teammate_message_reaction (
    id         uuid        PRIMARY KEY,
    message_id uuid        NOT NULL REFERENCES teammate_message (id) ON DELETE CASCADE,
    user_id    uuid        NOT NULL,
    emoji      varchar(32) NOT NULL CHECK (char_length(btrim(emoji)) > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (message_id, user_id, emoji)
);
