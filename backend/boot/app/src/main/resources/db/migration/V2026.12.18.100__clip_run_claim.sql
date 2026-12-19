-- clip_run_claim: one place in a member's daily clip-run allowance. The start guard inserts it (run_id null) under a
-- per-member advisory lock; the run-started listener links it to the run it became. An unlinked claim older than five
-- minutes stops counting, so a start that was refused later or failed before its run was saved frees its place.
-- Runs are soft-deleted, so a deleted run keeps counting; the ON DELETE SET NULL covers only an administrator's hard delete.
CREATE TABLE clip_run_claim (
    id         uuid        PRIMARY KEY,
    owner_id   uuid        NOT NULL,
    claimed_at timestamptz NOT NULL,
    run_id     uuid        UNIQUE REFERENCES workflow_run (id) ON DELETE SET NULL
);

CREATE INDEX idx_clip_run_claim_owner_claimed ON clip_run_claim (owner_id, claimed_at);
