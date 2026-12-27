CREATE TABLE loyalty_programs (
    id CHAR(36) PRIMARY KEY,
    name VARCHAR(150) NOT NULL,
    description VARCHAR(1000),
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NOT NULL,
    province_codes TEXT NOT NULL,
    published BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_loyalty_program_window CHECK (ends_at > starts_at)
);

CREATE TABLE loyalty_rewards (
    id CHAR(36) PRIMARY KEY,
    program_id CHAR(36) NOT NULL,
    name VARCHAR(150) NOT NULL,
    description VARCHAR(1000),
    image_url VARCHAR(500),
    points BIGINT NOT NULL,
    available_stock BIGINT NOT NULL,
    customer_limit BIGINT NOT NULL DEFAULT 1,
    published BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 0,
    configuration_version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_loyalty_reward_program FOREIGN KEY (program_id) REFERENCES loyalty_programs(id),
    CONSTRAINT ck_loyalty_reward_amounts CHECK (points > 0 AND available_stock >= 0 AND customer_limit > 0)
);

CREATE TABLE loyalty_redemptions (
    id CHAR(36) PRIMARY KEY,
    customer_id CHAR(36) NOT NULL,
    reward_id CHAR(36) NOT NULL,
    program_id CHAR(36) NOT NULL,
    reward_name VARCHAR(150) NOT NULL,
    reward_version BIGINT NOT NULL,
    program_version BIGINT NOT NULL,
    points BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL,
    accepted_at DATETIME(6) NOT NULL,
    target_at DATETIME(6) NOT NULL,
    received_at DATETIME(6),
    delivery_address JSON NOT NULL,
    restock_pending BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT ck_loyalty_redemption_points CHECK (points > 0),
    CONSTRAINT fk_loyalty_redemption_customer FOREIGN KEY (customer_id) REFERENCES customers(id),
    CONSTRAINT fk_loyalty_redemption_reward FOREIGN KEY (reward_id) REFERENCES loyalty_rewards(id),
    CONSTRAINT fk_loyalty_redemption_program FOREIGN KEY (program_id) REFERENCES loyalty_programs(id),
    INDEX idx_loyalty_redemption_quota (customer_id, reward_id, program_id, status),
    INDEX idx_loyalty_redemption_customer (customer_id, accepted_at, id),
    INDEX idx_loyalty_redemption_admin (accepted_at, id)
);

CREATE TABLE loyalty_redemption_events (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    redemption_id CHAR(36) NOT NULL,
    action VARCHAR(32) NOT NULL,
    actor_id CHAR(36) NOT NULL,
    reason VARCHAR(500),
    document_ref VARCHAR(100),
    occurred_at DATETIME(6) NOT NULL,
    available_before BIGINT NOT NULL,
    available_after BIGINT NOT NULL,
    CONSTRAINT fk_loyalty_event_redemption FOREIGN KEY (redemption_id) REFERENCES loyalty_redemptions(id),
    INDEX idx_loyalty_event_redemption (redemption_id, id)
);

CREATE TABLE loyalty_commands (
    actor_id CHAR(36) NOT NULL,
    action VARCHAR(32) NOT NULL,
    command_key VARBINARY(400) NOT NULL,
    payload_hash BINARY(32) NOT NULL,
    response JSON,
    error_code VARCHAR(64),
    error_message VARCHAR(500),
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (actor_id, action, command_key)
);

CREATE TABLE loyalty_adjustments (
    id CHAR(36) PRIMARY KEY,
    customer_id CHAR(36) NOT NULL,
    available_delta BIGINT NOT NULL,
    qualifying_delta BIGINT NOT NULL,
    requested_by CHAR(36) NOT NULL,
    approved_by CHAR(36),
    reason VARCHAR(500) NOT NULL,
    document_ref VARCHAR(100) NOT NULL,
    requested_at DATETIME(6) NOT NULL,
    approved_at DATETIME(6),
    CONSTRAINT fk_loyalty_adjustment_customer FOREIGN KEY (customer_id) REFERENCES customers(id),
    INDEX idx_loyalty_adjustment_customer (customer_id, requested_at, id)
);

ALTER TABLE customer_membership_ledger
    MODIFY order_id CHAR(36) NULL,
    MODIFY retained_net_amount DECIMAL(18,2) NULL,
    ADD COLUMN redemption_id CHAR(36),
    ADD COLUMN original_debit_id BIGINT,
    ADD COLUMN document_type VARCHAR(32),
    ADD COLUMN document_ref VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin,
    ADD COLUMN reason VARCHAR(500),
    ADD COLUMN available_before BIGINT,
    ADD COLUMN available_after BIGINT,
    ADD CONSTRAINT fk_membership_ledger_redemption FOREIGN KEY (redemption_id) REFERENCES loyalty_redemptions(id),
    ADD CONSTRAINT fk_membership_ledger_original_debit FOREIGN KEY (original_debit_id) REFERENCES customer_membership_ledger(id),
    ADD CONSTRAINT ck_membership_ledger_origin CHECK (
        (source_type IN ('REDEMPTION_DEBIT', 'REDEMPTION_REVERSAL')
            AND redemption_id IS NOT NULL AND order_id IS NULL AND retained_net_amount IS NULL
            AND source_ref = redemption_id AND qualifying_delta = 0 AND recovery_delta = 0
            AND document_type IS NOT NULL AND document_ref IS NOT NULL
            AND available_before IS NOT NULL AND available_after IS NOT NULL
            AND ((source_type = 'REDEMPTION_DEBIT' AND available_delta < 0 AND original_debit_id IS NULL)
              OR (source_type = 'REDEMPTION_REVERSAL' AND available_delta > 0 AND original_debit_id IS NOT NULL)))
        OR (source_type = 'MANUAL_ADJUSTMENT' AND redemption_id IS NULL AND order_id IS NULL
            AND retained_net_amount IS NULL AND available_before IS NOT NULL AND available_after IS NOT NULL)
        OR (source_type NOT IN ('REDEMPTION_DEBIT', 'REDEMPTION_REVERSAL', 'MANUAL_ADJUSTMENT')
            AND redemption_id IS NULL AND order_id IS NOT NULL AND retained_net_amount IS NOT NULL)),
    ADD INDEX idx_membership_ledger_document (customer_id, document_ref);

CREATE TABLE loyalty_catalog_audit (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    target_id CHAR(36) NOT NULL,
    actor_id CHAR(36) NOT NULL,
    action VARCHAR(32) NOT NULL,
    previous_value JSON NOT NULL,
    current_value JSON NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    INDEX idx_loyalty_catalog_audit_target (target_id, id)
);
