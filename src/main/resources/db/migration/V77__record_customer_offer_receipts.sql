-- Promotion owns the first-party grant and acknowledgement evidence. Timestamps are UTC.
CREATE TABLE customer_offer_sources (
    program_id CHAR(36) PRIMARY KEY,
    available BOOLEAN NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by CHAR(36) NOT NULL,
    CONSTRAINT fk_offer_source_program FOREIGN KEY (program_id) REFERENCES promotions (id)
);

CREATE TABLE customer_offer_grants (
    id CHAR(36) PRIMARY KEY,
    program_id CHAR(36) NOT NULL,
    voucher_id CHAR(36) NOT NULL,
    customer_id CHAR(36) NOT NULL,
    issued_at DATETIME(6) NOT NULL,
    issued_by CHAR(36) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    received_at DATETIME(6) NULL,
    revoked_at DATETIME(6) NULL,
    revoked_by CHAR(36) NULL,
    CONSTRAINT fk_offer_grant_source FOREIGN KEY (program_id) REFERENCES customer_offer_sources (program_id),
    CONSTRAINT fk_offer_grant_voucher FOREIGN KEY (voucher_id) REFERENCES vouchers (id),
    CONSTRAINT fk_offer_grant_customer FOREIGN KEY (customer_id) REFERENCES customers (id),
    CONSTRAINT chk_offer_grant_expiry CHECK (expires_at > issued_at),
    CONSTRAINT chk_offer_grant_receipt CHECK (received_at IS NULL
        OR (received_at >= issued_at AND received_at < expires_at)),
    CONSTRAINT chk_offer_grant_revocation CHECK ((revoked_at IS NULL AND revoked_by IS NULL)
        OR (revoked_at IS NOT NULL AND revoked_by IS NOT NULL AND revoked_at >= issued_at
            AND (received_at IS NULL OR revoked_at >= received_at))),
    INDEX idx_offer_grants_program_receipt (program_id, received_at, customer_id),
    INDEX idx_offer_grants_customer_expiry (customer_id, expires_at, id)
);

CREATE INDEX idx_voucher_usage_offer_attribution ON voucher_usages (voucher_id, customer_id, order_id);
