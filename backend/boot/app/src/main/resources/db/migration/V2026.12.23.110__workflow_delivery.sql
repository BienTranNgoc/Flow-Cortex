-- One row per attempt of a delivery step (telegram.deliver, email.deliver, slack.deliver) that reached the point of
-- sending, written before the message leaves. It keeps a retry from sending twice without saying so, and counts a
-- member's emails of the last 24 hours. No column holds the message or its recipient. The step, run and owner are
-- not foreign keys on purpose: deleting a run must not give its member a new daily allowance.
--
-- Rollback (revert the code too). Run in one transaction, including the history delete:
--   BEGIN;
--   DROP TABLE workflow_delivery;
--   DELETE FROM capability_pricing WHERE capability IN ('telegram.deliver', 'email.deliver', 'slack.deliver');
--   DELETE FROM capability_catalog WHERE capability IN ('telegram.deliver', 'email.deliver', 'slack.deliver');
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.23.110';
--   COMMIT;

CREATE TABLE workflow_delivery (
    id           UUID        PRIMARY KEY,
    run_step_id  UUID        NOT NULL,
    attempt      SMALLINT    NOT NULL,
    run_id       UUID        NOT NULL,
    owner_id     UUID        NOT NULL,
    channel      TEXT        NOT NULL,
    status       TEXT        NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL,
    finished_at  TIMESTAMPTZ,
    CONSTRAINT uq_workflow_delivery_step_attempt UNIQUE (run_step_id, attempt),
    CONSTRAINT ck_workflow_delivery_channel CHECK (channel IN ('telegram', 'email', 'slack')),
    CONSTRAINT ck_workflow_delivery_status CHECK (status IN ('sending', 'sent', 'unclear', 'failed'))
);

CREATE INDEX idx_workflow_delivery_owner_channel_created
    ON workflow_delivery (owner_id, channel, created_at);

-- Sending costs the application nothing per message, so each is free. Startup refuses a registered step type with no
-- price row.
INSERT INTO capability_pricing (capability, estimator_kind) VALUES
    ('telegram.deliver', 'free'),
    ('email.deliver', 'free'),
    ('slack.deliver', 'free');

-- The catalog row is what lets an admin switch the step type off.
INSERT INTO capability_catalog (capability, category, ui_group) VALUES
    ('telegram.deliver', 'deliver', 'deliver'),
    ('email.deliver', 'deliver', 'deliver'),
    ('slack.deliver', 'deliver', 'deliver');
