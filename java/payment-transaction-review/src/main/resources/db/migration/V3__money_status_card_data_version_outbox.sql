-- Fixes the schema from the review: money in minor units, status by name, no card data, a version
-- column for optimistic locking, constraints and indexes, the refund idempotency key and the outbox.
-- Nothing is live yet, so one migration is enough. On a live table each step would be its own release:
-- add the new column, write both, backfill, switch reads, then drop the old column.

-- Money: DOUBLE in major units -> BIGINT in minor units, using each currency's number of decimals.
UPDATE transactions SET
    amount          = ROUND(amount          * CASE WHEN currency IN ('JPY', 'KRW', 'VND', 'CLP', 'ISK') THEN 1 ELSE 100 END),
    fee             = ROUND(fee             * CASE WHEN currency IN ('JPY', 'KRW', 'VND', 'CLP', 'ISK') THEN 1 ELSE 100 END),
    captured_amount = ROUND(captured_amount * CASE WHEN currency IN ('JPY', 'KRW', 'VND', 'CLP', 'ISK') THEN 1 ELSE 100 END),
    refunded_amount = ROUND(refunded_amount * CASE WHEN currency IN ('JPY', 'KRW', 'VND', 'CLP', 'ISK') THEN 1 ELSE 100 END),
    settled_amount  = ROUND(settled_amount  * CASE WHEN currency IN ('JPY', 'KRW', 'VND', 'CLP', 'ISK') THEN 1 ELSE 100 END);
UPDATE refunds r SET amount = ROUND(r.amount *
    (SELECT CASE WHEN t.currency IN ('JPY', 'KRW', 'VND', 'CLP', 'ISK') THEN 1 ELSE 100 END
       FROM transactions t WHERE t.id = r.transaction_id));

ALTER TABLE transactions ALTER COLUMN amount          SET DATA TYPE BIGINT;
ALTER TABLE transactions ALTER COLUMN fee             SET DATA TYPE BIGINT;
ALTER TABLE transactions ALTER COLUMN captured_amount SET DATA TYPE BIGINT;
ALTER TABLE transactions ALTER COLUMN refunded_amount SET DATA TYPE BIGINT;
ALTER TABLE transactions ALTER COLUMN settled_amount  SET DATA TYPE BIGINT;
ALTER TABLE refunds      ALTER COLUMN amount          SET DATA TYPE BIGINT;

-- Status: the enum's ordinal -> its name, so reordering the enum can never change a stored status.
ALTER TABLE transactions ADD COLUMN status_name VARCHAR(32);
UPDATE transactions SET status_name = CASE status
    WHEN 0 THEN 'AUTHORIZED' WHEN 1 THEN 'CAPTURED' WHEN 2 THEN 'REFUNDED'
    WHEN 3 THEN 'VOIDED' WHEN 4 THEN 'FAILED' WHEN 5 THEN 'SETTLED' END;
ALTER TABLE transactions DROP COLUMN status;
ALTER TABLE transactions ALTER COLUMN status_name RENAME TO status;

-- Card data: the CVV may never be stored after authorisation, and the card number belongs in a vault.
-- Keep the vault's token and the last four digits. (A live migration would tokenise each row through
-- the vault before dropping the column.)
ALTER TABLE transactions ADD COLUMN card_token VARCHAR(64);
ALTER TABLE transactions ADD COLUMN card_last4 VARCHAR(4);
UPDATE transactions SET card_last4 = RIGHT(card_number, 4), card_token = CONCAT('legacy_', id);
ALTER TABLE transactions DROP COLUMN card_number;
ALTER TABLE transactions DROP COLUMN card_holder;
ALTER TABLE transactions DROP COLUMN cvv;

-- Times are instants (UTC), not local date-times.
ALTER TABLE transactions ALTER COLUMN created_at SET DATA TYPE TIMESTAMP WITH TIME ZONE;
ALTER TABLE refunds      ALTER COLUMN created_at SET DATA TYPE TIMESTAMP WITH TIME ZONE;

-- Optimistic locking: two concurrent changes to one transaction, only the first commits.
ALTER TABLE transactions ADD COLUMN version BIGINT DEFAULT 0 NOT NULL;

-- Constraints the code relies on.
ALTER TABLE transactions ALTER COLUMN currency SET DATA TYPE VARCHAR(3);
ALTER TABLE transactions ALTER COLUMN merchant_id     SET NOT NULL;
ALTER TABLE transactions ALTER COLUMN reference       SET NOT NULL;
ALTER TABLE transactions ALTER COLUMN amount          SET NOT NULL;
ALTER TABLE transactions ALTER COLUMN fee             SET NOT NULL;
ALTER TABLE transactions ALTER COLUMN currency        SET NOT NULL;
ALTER TABLE transactions ALTER COLUMN captured_amount SET NOT NULL;
ALTER TABLE transactions ALTER COLUMN refunded_amount SET NOT NULL;
ALTER TABLE transactions ALTER COLUMN settled_amount  SET NOT NULL;
ALTER TABLE transactions ALTER COLUMN status          SET NOT NULL;
ALTER TABLE transactions ALTER COLUMN created_at      SET NOT NULL;
ALTER TABLE transactions ADD CONSTRAINT ck_transactions_amounts CHECK (
    amount > 0 AND fee >= 0
    AND captured_amount BETWEEN 0 AND amount
    AND refunded_amount BETWEEN 0 AND captured_amount
    AND settled_amount BETWEEN 0 AND captured_amount);
ALTER TABLE transactions ADD CONSTRAINT ck_transactions_status CHECK (status IN
    ('AUTHORIZED', 'CAPTURED', 'PARTIALLY_REFUNDED', 'REFUNDED', 'VOIDED', 'FAILED', 'SETTLED'));
ALTER TABLE transactions ADD CONSTRAINT uq_transactions_merchant_reference UNIQUE (merchant_id, reference);
CREATE INDEX ix_transactions_merchant_created ON transactions (merchant_id, created_at, id);
CREATE INDEX ix_transactions_merchant_status_created ON transactions (merchant_id, status, created_at, id);

-- Refunds: owned by a transaction, positive, and an idempotency key unique per merchant.
ALTER TABLE refunds ADD COLUMN merchant_id VARCHAR(255);
ALTER TABLE refunds ADD COLUMN idempotency_key VARCHAR(255);
UPDATE refunds r SET merchant_id = (SELECT t.merchant_id FROM transactions t WHERE t.id = r.transaction_id);
ALTER TABLE refunds ALTER COLUMN transaction_id SET NOT NULL;
ALTER TABLE refunds ALTER COLUMN merchant_id    SET NOT NULL;
ALTER TABLE refunds ALTER COLUMN amount         SET NOT NULL;
ALTER TABLE refunds ALTER COLUMN created_at     SET NOT NULL;
ALTER TABLE refunds ADD CONSTRAINT fk_refunds_transaction FOREIGN KEY (transaction_id) REFERENCES transactions (id);
ALTER TABLE refunds ADD CONSTRAINT ck_refunds_amount CHECK (amount > 0);
ALTER TABLE refunds ADD CONSTRAINT uq_refunds_merchant_idempotency_key UNIQUE (merchant_id, idempotency_key);
CREATE INDEX ix_refunds_transaction ON refunds (transaction_id);

-- Transactional outbox: events written with the change they describe, relayed to Kafka afterwards.
CREATE TABLE outbox_events (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id     VARCHAR(36)   NOT NULL,
    topic        VARCHAR(255)  NOT NULL,
    message_key  VARCHAR(255)  NOT NULL,
    event_type   VARCHAR(64)   NOT NULL,
    payload      VARCHAR(4000) NOT NULL,
    created_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uq_outbox_events_event_id UNIQUE (event_id)
);
CREATE INDEX ix_outbox_events_unpublished ON outbox_events (published_at, id);
