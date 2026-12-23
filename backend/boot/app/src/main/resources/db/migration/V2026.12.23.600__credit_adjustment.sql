-- An admin adds or removes a member's credit: a ledger kind of its own whose amount carries the sign, one
-- record per adjustment of who did it and why, and the permission to do it (granted to no role; the super
-- admin holds every key).

ALTER TABLE credit_ledger DROP CONSTRAINT credit_ledger_kind_check;
ALTER TABLE credit_ledger ADD CONSTRAINT credit_ledger_kind_check
    CHECK (kind IN ('grant', 'debit', 'refund', 'topup', 'adjustment'));
ALTER TABLE credit_ledger DROP CONSTRAINT credit_ledger_amount_check;
ALTER TABLE credit_ledger ADD CONSTRAINT credit_ledger_amount_check
    CHECK (amount > 0 OR (kind = 'adjustment' AND amount < 0));

-- Written in the transaction that moves the wallet. The key to the ledger is checked at commit because this
-- row goes first: its unique key is what stops a repeated request.
CREATE TABLE credit_adjustment (
    id               uuid          PRIMARY KEY
        REFERENCES credit_ledger (id) DEFERRABLE INITIALLY DEFERRED,
    user_id          uuid          NOT NULL,
    actor_id         uuid          NOT NULL,
    amount           bigint        NOT NULL CHECK (amount <> 0),
    reason           varchar(500)  NOT NULL,
    idempotency_key  uuid          NOT NULL,
    created_at       timestamptz   NOT NULL,
    CONSTRAINT uq_credit_adjustment_actor_key UNIQUE (actor_id, idempotency_key)
);

INSERT INTO permission (key, module, feature, action, super_admin_only, sort_order)
SELECT 'user.account.adjust_credit', 'user', 'account', 'adjust_credit', false, COALESCE(MAX(sort_order), 0) + 1
FROM permission;
