-- Credit bought with a payment, and credit taken back when that payment is reversed. source_id is the payment
-- id (no foreign key: payments belong to the billing module); the unique index is what adds the credit of one
-- payment once. A reversal is stored negative, like an adjustment that took credit.

ALTER TABLE credit_ledger DROP CONSTRAINT credit_ledger_kind_check;
ALTER TABLE credit_ledger ADD CONSTRAINT credit_ledger_kind_check
    CHECK (kind IN ('grant', 'debit', 'refund', 'topup', 'adjustment', 'purchase', 'reversal'));
ALTER TABLE credit_ledger DROP CONSTRAINT credit_ledger_amount_check;
ALTER TABLE credit_ledger ADD CONSTRAINT credit_ledger_amount_check
    CHECK (CASE kind WHEN 'adjustment' THEN amount <> 0 WHEN 'reversal' THEN amount < 0 ELSE amount > 0 END);
ALTER TABLE credit_ledger ADD CONSTRAINT credit_ledger_payment_check
    CHECK (kind NOT IN ('purchase', 'reversal') OR source_id IS NOT NULL);

CREATE UNIQUE INDEX uq_credit_ledger_payment
    ON credit_ledger (source_id, kind) WHERE kind IN ('purchase', 'reversal');

-- One row per reversed payment: what it had bought, what the wallet still held, and what could not be taken.
CREATE TABLE credit_purchase_reversal (
    payment_id  uuid         PRIMARY KEY,
    user_id     uuid         NOT NULL,
    credits     bigint       NOT NULL CHECK (credits > 0),
    taken       bigint       NOT NULL CHECK (taken >= 0),
    shortfall   bigint       NOT NULL CHECK (shortfall >= 0),
    created_at  timestamptz  NOT NULL,
    CONSTRAINT credit_purchase_reversal_sum_check CHECK (taken + shortfall = credits)
);

CREATE INDEX idx_credit_purchase_reversal_shortfall
    ON credit_purchase_reversal (created_at) WHERE shortfall > 0;
