-- A genuine accepted delivery failure may arrive while cancellation is unresolved.
-- Keep its original source/version/scope evidence, without opening an exception
-- until the cancellation operation is rejected. A confirmed cancellation suppresses it.
CREATE TABLE shipment_exception_pending_failures (
    shipment_id CHAR(36) PRIMARY KEY,
    order_id CHAR(36) NOT NULL,
    occurrence_id CHAR(36) NOT NULL,
    evidence_id CHAR(36) NOT NULL,
    source_version BIGINT NOT NULL,
    scope_status VARCHAR(16) NOT NULL CHECK (scope_status IN ('COMPLETE','INCOMPLETE')),
    scope_evidence JSON NOT NULL,
    warehouse_ids JSON NOT NULL,
    actor_id CHAR(36) NULL,
    origin VARCHAR(100) NOT NULL,
    cancellation_operation_id CHAR(36) NOT NULL,
    disposition VARCHAR(16) NOT NULL CHECK (disposition IN ('PENDING','ADMITTED','SUPPRESSED')),
    created_at DATETIME(6) NOT NULL,
    decided_at DATETIME(6) NULL,
    decision_version BIGINT NULL,
    decision_actor_id CHAR(36) NULL,
    decision_state VARCHAR(16) NULL,
    decision_reason VARCHAR(40) NULL,
    UNIQUE KEY uk_pending_failure_occurrence (occurrence_id),
    INDEX idx_pending_failure_cancellation (cancellation_operation_id, disposition)
);
