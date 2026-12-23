-- What checkout pins to a payment it opened: the credit bought, where the payer pays and until when. A row is
-- the order a second attempt continues while closed_at is null, at most one per member and item.
--
-- fulfilled_status is the payment status whose credit effect is done; a paid or reversed payment whose status
-- differs from it is what the credit reconciliation looks for.
--
-- Rollback while checkout has never been on: drop table payment_checkout_order.
CREATE TABLE payment_checkout_order (
    transaction_id    UUID PRIMARY KEY REFERENCES payment_transaction (id),
    user_id           UUID        NOT NULL,
    item_ref          TEXT        NOT NULL,
    idempotency_key   UUID        NOT NULL,
    credits           BIGINT      NOT NULL,
    pay_url           TEXT,
    expires_at        TIMESTAMPTZ NOT NULL,
    closed_at         TIMESTAMPTZ,
    fulfilled_status  TEXT,
    created_at        TIMESTAMPTZ NOT NULL,
    CONSTRAINT payment_checkout_order_credits_check CHECK (credits > 0),
    CONSTRAINT payment_checkout_order_pay_url_check CHECK (char_length(pay_url) <= 2048),
    CONSTRAINT payment_checkout_order_expiry_check CHECK (expires_at > created_at),
    CONSTRAINT payment_checkout_order_fulfilled_check CHECK (fulfilled_status IS NULL OR fulfilled_status IN
        ('succeeded', 'partially_refunded', 'refunded', 'disputed')),
    CONSTRAINT payment_checkout_order_key_uq UNIQUE (user_id, idempotency_key)
);

CREATE UNIQUE INDEX payment_checkout_order_open_uq
    ON payment_checkout_order (user_id, item_ref) WHERE closed_at IS NULL;
