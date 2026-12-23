-- Credit top-up by a simulated VietQR transfer: the terms of an order on payment_transaction, the top-up
-- entry of the credit ledger, and the three packages on sale. The eight earlier packages stay stored.
--
-- Turning the feature off is the environment switch. To undo the schema (revert the code too), in one
-- transaction, only while no vietqr payment and no top-up ledger entry exists:
--   BEGIN;
--   DROP INDEX uq_credit_ledger_topup_source;
--   DROP INDEX idx_payment_webhook_event_transaction;
--   DROP INDEX uq_payment_transaction_vietqr_open;
--   ALTER TABLE credit_ledger DROP CONSTRAINT credit_ledger_kind_check;
--   ALTER TABLE credit_ledger ADD CONSTRAINT credit_ledger_kind_check CHECK (kind IN ('grant', 'debit', 'refund'));
--   ALTER TABLE payment_transaction DROP COLUMN credits, DROP COLUMN transfer_code, DROP COLUMN expires_at;
--   DELETE FROM topup_package WHERE id IN ('a1000000-0000-4000-8000-000000000009',
--       'a1000000-0000-4000-8000-000000000010', 'a1000000-0000-4000-8000-000000000011');
--   UPDATE topup_package SET active = true WHERE id BETWEEN 'a1000000-0000-4000-8000-000000000001'
--       AND 'a1000000-0000-4000-8000-000000000008';
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.23.050';
--   COMMIT;
ALTER TABLE payment_transaction
    ADD COLUMN credits       BIGINT,
    ADD COLUMN transfer_code TEXT,
    ADD COLUMN expires_at    TIMESTAMPTZ;

ALTER TABLE payment_transaction
    ADD CONSTRAINT payment_transaction_credits_check CHECK (credits > 0),
    ADD CONSTRAINT payment_transaction_transfer_code_check CHECK (transfer_code ~ '^[A-Z0-9]{8,19}$'),
    ADD CONSTRAINT payment_transaction_vietqr_terms_check CHECK (
        provider <> 'vietqr'
        OR (credits IS NOT NULL AND transfer_code IS NOT NULL AND expires_at IS NOT NULL));

CREATE UNIQUE INDEX uq_payment_transaction_transfer_code ON payment_transaction (transfer_code);

-- One open order per member.
CREATE UNIQUE INDEX uq_payment_transaction_vietqr_open
    ON payment_transaction (user_id) WHERE provider = 'vietqr' AND status = 'pending';

-- The notices of an order, which the payment screen asks for while it waits.
CREATE INDEX idx_payment_webhook_event_transaction
    ON payment_webhook_event (transaction_id) WHERE transaction_id IS NOT NULL;

ALTER TABLE credit_ledger DROP CONSTRAINT credit_ledger_kind_check;
ALTER TABLE credit_ledger
    ADD CONSTRAINT credit_ledger_kind_check CHECK (kind IN ('grant', 'debit', 'refund', 'topup'));

-- A payment is credited once.
CREATE UNIQUE INDEX uq_credit_ledger_topup_source ON credit_ledger (source_id) WHERE kind = 'topup';

UPDATE topup_package SET active = false, updated_at = now()
WHERE id IN ('a1000000-0000-4000-8000-000000000001', 'a1000000-0000-4000-8000-000000000002',
    'a1000000-0000-4000-8000-000000000003', 'a1000000-0000-4000-8000-000000000004',
    'a1000000-0000-4000-8000-000000000005', 'a1000000-0000-4000-8000-000000000006',
    'a1000000-0000-4000-8000-000000000007', 'a1000000-0000-4000-8000-000000000008');

INSERT INTO topup_package (id, name, name_en, description, description_en, eyebrow, eyebrow_en, price_vnd, credits,
    sort_order) VALUES
    ('a1000000-0000-4000-8000-000000000009', 'Nạp 10.000 credit', 'Top up 10,000 credits',
        'Đang chạy dở mà hết credit. Nạp xong dùng được ngay.',
        'Ran out of credits mid-run? Top up and keep going.',
        'KHI CẦN GẤP', 'WHEN YOU NEED IT FAST', 60000, 10000, 1),
    ('a1000000-0000-4000-8000-000000000010', 'Nạp 50.000 credit', 'Top up 50,000 credits',
        'Tháng này việc nhiều hơn dự tính, nạp thêm cho đủ dùng.',
        'Busier month than planned? Add what you need.',
        'KHI VƯỢT HẠN MỨC', 'WHEN YOU GO OVER YOUR LIMIT', 300000, 50000, 2),
    ('a1000000-0000-4000-8000-000000000011', 'Nạp 100.000 credit', 'Top up 100,000 credits',
        'Dành cho đợt chạy lớn hoặc nhiều khách cùng lúc.',
        'For big runs or many clients at once.',
        'KHI CẦN KHỐI LƯỢNG LỚN', 'WHEN YOU NEED HIGH VOLUME', 600000, 100000, 3);
