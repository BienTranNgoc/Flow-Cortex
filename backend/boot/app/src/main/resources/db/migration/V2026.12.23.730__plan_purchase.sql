-- Buying and upgrading a monthly plan by a simulated VietQR transfer: the periods a member paid for, the
-- credits each plan payment granted, the part of a wallet that came from a plan, two ledger kinds and one more
-- reason a payment waits for a person.
--
-- Turning the simulation off stops selling without undoing anything. To undo the schema (revert the code too),
-- in one transaction, only while no plan payment exists:
--   BEGIN;
--   DROP TABLE plan_credit_grant, member_plan_period;
--   DROP INDEX uq_credit_ledger_plan;
--   ALTER TABLE credit_ledger DROP CONSTRAINT credit_ledger_kind_check,
--       DROP CONSTRAINT credit_ledger_amount_check, DROP CONSTRAINT credit_ledger_payment_check,
--       DROP COLUMN plan_amount;
--   ALTER TABLE credit_ledger ADD CONSTRAINT credit_ledger_kind_check
--           CHECK (kind IN ('grant', 'debit', 'refund', 'topup', 'adjustment', 'purchase', 'reversal')),
--       ADD CONSTRAINT credit_ledger_amount_check
--           CHECK (CASE kind WHEN 'adjustment' THEN amount <> 0 WHEN 'reversal' THEN amount < 0 ELSE amount > 0 END),
--       ADD CONSTRAINT credit_ledger_payment_check
--           CHECK (kind NOT IN ('purchase', 'reversal') OR source_id IS NOT NULL);
--   ALTER TABLE credit_reservation DROP COLUMN plan_amount;
--   ALTER TABLE credit_wallet DROP COLUMN plan_balance;
--   ALTER TABLE payment_review DROP CONSTRAINT payment_review_reason_check;
--   ALTER TABLE payment_review ADD CONSTRAINT payment_review_reason_check
--       CHECK (reason IN ('paid_after_close', 'partial_refund', 'refund_before_payment'));
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.23.730';
--   COMMIT;

-- One row per paid period. The running one has started, has not ended and was not ended early.
CREATE TABLE member_plan_period (
    id             uuid         PRIMARY KEY,
    user_id        uuid         NOT NULL,
    tier_id        text         NOT NULL REFERENCES pricing_tier (id),
    payment_id     uuid         NOT NULL,
    previous_payment_id uuid,
    started_at     timestamptz  NOT NULL,
    ends_at        timestamptz  NOT NULL,
    ended_early_at timestamptz,
    credited_at    timestamptz,
    created_at     timestamptz  NOT NULL,
    CONSTRAINT member_plan_period_payment_uq UNIQUE (payment_id),
    CONSTRAINT member_plan_period_length_check CHECK (ends_at > started_at)
);

CREATE INDEX idx_member_plan_period_user ON member_plan_period (user_id, ends_at);

-- The periods whose credits the reconciliation still has to grant.
CREATE INDEX idx_member_plan_period_uncredited ON member_plan_period (started_at, id) WHERE credited_at IS NULL;

-- What the credits of a plan payment did to the wallet; its key makes a repeated event change nothing.
CREATE TABLE plan_credit_grant (
    payment_id uuid         PRIMARY KEY,
    user_id    uuid         NOT NULL,
    credits    bigint       NOT NULL CHECK (credits > 0),
    carried    bigint       NOT NULL CHECK (carried >= 0),
    expired    bigint       NOT NULL CHECK (expired >= 0),
    created_at timestamptz  NOT NULL
);

ALTER TABLE credit_wallet ADD COLUMN plan_balance bigint NOT NULL DEFAULT 0;
ALTER TABLE credit_wallet ADD CONSTRAINT credit_wallet_plan_balance_check
    CHECK (plan_balance >= 0 AND plan_balance <= balance);

-- How much of a charge or a reservation came out of the plan part, so that it can go back there.
ALTER TABLE credit_ledger ADD COLUMN plan_amount bigint NOT NULL DEFAULT 0;
ALTER TABLE credit_ledger ADD CONSTRAINT credit_ledger_plan_amount_check
    CHECK (plan_amount >= 0 AND plan_amount <= abs(amount));
ALTER TABLE credit_reservation ADD COLUMN plan_amount bigint NOT NULL DEFAULT 0;
ALTER TABLE credit_reservation ADD CONSTRAINT credit_reservation_plan_amount_check
    CHECK (plan_amount >= 0 AND plan_amount <= reserved_amount);

ALTER TABLE credit_ledger DROP CONSTRAINT credit_ledger_kind_check;
ALTER TABLE credit_ledger ADD CONSTRAINT credit_ledger_kind_check
    CHECK (kind IN ('grant', 'debit', 'refund', 'topup', 'adjustment', 'purchase', 'reversal', 'plan', 'expiry'));
ALTER TABLE credit_ledger DROP CONSTRAINT credit_ledger_amount_check;
ALTER TABLE credit_ledger ADD CONSTRAINT credit_ledger_amount_check
    CHECK (CASE kind WHEN 'adjustment' THEN amount <> 0 WHEN 'reversal' THEN amount < 0
        WHEN 'expiry' THEN amount < 0 ELSE amount > 0 END);
ALTER TABLE credit_ledger DROP CONSTRAINT credit_ledger_payment_check;
ALTER TABLE credit_ledger ADD CONSTRAINT credit_ledger_payment_check
    CHECK (kind NOT IN ('purchase', 'reversal', 'plan', 'expiry') OR source_id IS NOT NULL);

CREATE UNIQUE INDEX uq_credit_ledger_plan
    ON credit_ledger (source_id, kind) WHERE kind IN ('plan', 'expiry');

ALTER TABLE payment_review DROP CONSTRAINT payment_review_reason_check;
ALTER TABLE payment_review ADD CONSTRAINT payment_review_reason_check
    CHECK (reason IN ('paid_after_close', 'partial_refund', 'refund_before_payment', 'plan_not_applicable'));
