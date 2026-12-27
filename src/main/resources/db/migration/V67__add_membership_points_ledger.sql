ALTER TABLE customers
    MODIFY loyalty_points BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN qualifying_points BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN membership_recovery_points BIGINT NOT NULL DEFAULT 0;

ALTER TABLE orders
    ADD COLUMN membership_policy_version VARCHAR(32) NULL,
    ADD COLUMN membership_effective_at_utc DATETIME(6) NULL,
    ADD COLUMN membership_vnd_per_point INT NULL,
    ADD COLUMN membership_net_amount DECIMAL(18,2) NULL,
    ADD COLUMN membership_returned_net_amount DECIMAL(18,2) NULL,
    ADD COLUMN membership_awarded_points BIGINT NULL,
    ADD COLUMN membership_needs_reconciliation BOOLEAN NULL;

CREATE TABLE customer_membership_ledger (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    customer_id CHAR(36) NOT NULL,
    order_id CHAR(36) NOT NULL,
    policy_version VARCHAR(32) NOT NULL,
    source_type VARCHAR(32) NOT NULL,
    source_ref VARCHAR(50) NOT NULL,
    available_delta BIGINT NOT NULL,
    qualifying_delta BIGINT NOT NULL,
    recovery_delta BIGINT NOT NULL,
    retained_net_amount DECIMAL(18,2) NOT NULL,
    tier_before VARCHAR(16) NOT NULL,
    tier_after VARCHAR(16) NOT NULL,
    actor VARCHAR(255) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    CONSTRAINT uq_membership_ledger_source UNIQUE (source_type, source_ref),
    INDEX idx_membership_ledger_customer (customer_id, occurred_at, id),
    CONSTRAINT fk_membership_ledger_customer FOREIGN KEY (customer_id) REFERENCES customers(id),
    CONSTRAINT fk_membership_ledger_order FOREIGN KEY (order_id) REFERENCES orders(id)
);
