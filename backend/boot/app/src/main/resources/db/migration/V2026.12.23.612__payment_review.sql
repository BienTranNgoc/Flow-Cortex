-- An order closed before any money arrived is withdrawn: it can no longer be paid, and money that still arrives
-- for it is not credited. closed_at alone cannot say so, because a paid order is closed too when the member
-- buys the same package again.
ALTER TABLE payment_checkout_order ADD COLUMN withdrawn_at TIMESTAMPTZ;

UPDATE payment_checkout_order o SET withdrawn_at = o.closed_at
FROM payment_transaction t
WHERE t.id = o.transaction_id AND o.closed_at IS NOT NULL AND t.status IN ('pending', 'failed', 'expired');

-- Money moved for the order before a payment was recorded in order (a refund came first), after it was withdrawn or
-- after it failed. A person decides; its credit is never added by itself.
ALTER TABLE payment_checkout_order ADD COLUMN held_at TIMESTAMPTZ;

-- What the ledger must not settle by itself, one row per event: event_key tells one refund from another and is
-- constant for late money. No credit moves because of a row.
--
-- Rollback: export payment_review first, it is the only list of money that waits for a person; then drop it,
-- the columns above and the permission below. Code without held_at would credit the held orders.
CREATE TABLE payment_review (
    id                    UUID PRIMARY KEY,
    transaction_id        UUID        NOT NULL REFERENCES payment_transaction (id),
    reason                TEXT        NOT NULL,
    event_key             TEXT        NOT NULL,
    provider_result_code  TEXT,
    stated_amount_vnd     BIGINT,
    evidence_ref          TEXT        NOT NULL,
    created_at            TIMESTAMPTZ NOT NULL,
    CONSTRAINT payment_review_reason_check CHECK (reason IN
        ('paid_after_close', 'partial_refund', 'refund_before_payment')),
    CONSTRAINT payment_review_event_uq UNIQUE (transaction_id, reason, event_key)
);

CREATE INDEX idx_payment_review_created ON payment_review (created_at DESC, id DESC);

-- Granted to no role; the super admin holds every key.
INSERT INTO permission (key, module, feature, action, super_admin_only, sort_order)
SELECT 'payment.review.view', 'payment', 'review', 'view', false, COALESCE(MAX(sort_order), 0) + 1
FROM permission;
