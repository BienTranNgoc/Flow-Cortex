-- The end of a plan period: its unspent plan credits are removed under the period, not under a payment, and more
-- than once when credits of a failed run come back afterwards. Only the entries of a payment stay one of a kind.
--
-- To undo (revert the code too), in one transaction:
--   BEGIN;
--   DROP INDEX idx_credit_wallet_plan;
--   DROP INDEX uq_credit_ledger_plan;
--   CREATE UNIQUE INDEX uq_credit_ledger_plan ON credit_ledger (source_id, kind) WHERE kind IN ('plan', 'expiry');
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.24.150';
--   COMMIT;
-- The old index comes back only while no (source_id, kind) repeats: merge the removals of a period that has more
-- than one first.

DROP INDEX uq_credit_ledger_plan;
CREATE UNIQUE INDEX uq_credit_ledger_plan
    ON credit_ledger (source_id, kind) WHERE kind IN ('plan', 'expiry') AND source_kind = 'payment';

-- The wallets the job visits to remove what is left of an ended plan.
CREATE INDEX idx_credit_wallet_plan ON credit_wallet (user_id) WHERE plan_balance > 0;
