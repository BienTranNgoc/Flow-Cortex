ALTER TABLE credit_ledger
    ADD COLUMN source_kind varchar(32) NULL,
    ADD COLUMN source_id   uuid        NULL,
    ADD COLUMN scope_id    uuid        NULL;

CREATE INDEX idx_credit_ledger_source_kind_created_at
    ON credit_ledger (source_kind, created_at DESC)
    WHERE source_kind IS NOT NULL;

CREATE INDEX idx_credit_ledger_user_source_kind_created_at
    ON credit_ledger (user_id, source_kind, created_at DESC)
    WHERE source_kind IS NOT NULL;

CREATE INDEX idx_credit_ledger_scope_source_kind_created_at
    ON credit_ledger (scope_id, source_kind, created_at DESC)
    WHERE scope_id IS NOT NULL;

CREATE TABLE credit_reservation (
    id              uuid         PRIMARY KEY,
    user_id         uuid         NOT NULL,
    source_kind     varchar(32)  NOT NULL,
    source_id       uuid         NOT NULL,
    scope_id        uuid         NULL,
    reserved_amount bigint       NOT NULL CHECK (reserved_amount > 0),
    settled_amount  bigint       NULL CHECK (settled_amount IS NULL OR (settled_amount >= 0 AND settled_amount <= reserved_amount)),
    status          varchar(16)  NOT NULL CHECK (status IN ('reserved', 'settled', 'released')),
    created_at      timestamptz  NOT NULL DEFAULT now(),
    updated_at      timestamptz  NOT NULL DEFAULT now()
);

CREATE INDEX idx_credit_reservation_active_source_kind
    ON credit_reservation (source_kind, created_at DESC)
    WHERE status = 'reserved';

CREATE INDEX idx_credit_reservation_active_user_source_kind
    ON credit_reservation (user_id, source_kind, created_at DESC)
    WHERE status = 'reserved';

CREATE INDEX idx_credit_reservation_active_scope_source_kind
    ON credit_reservation (scope_id, source_kind, created_at DESC)
    WHERE status = 'reserved' AND scope_id IS NOT NULL;
