-- F09 account-and-scope exception queue. No role inherits any new permission.
INSERT INTO staff_permissions (code, minimum_role, staff_delegable, warehouse_minimum_role) VALUES
    ('shipment.exceptions.read', 'ADMIN', FALSE, 'STAFF'),
    ('shipment.exceptions.manage', 'ADMIN', FALSE, 'STAFF'),
    ('shipment.exceptions.close', 'ADMIN', FALSE, 'STAFF');
UPDATE staff_permission_policy SET revision = revision + 1 WHERE id = 1;

-- These references are historical evidence, not cascading foreign keys into mutable
-- source entities, warehouse assignments or user accounts.
CREATE TABLE shipment_exception_tasks (
    id CHAR(36) PRIMARY KEY,
    source_family VARCHAR(40) NOT NULL CHECK (source_family IN
        ('BOOKING_UNKNOWN','CANCELLATION_UNKNOWN','DELIVERY_FAILED','SHIPMENT_RETURNED')),
    source_id CHAR(36) NOT NULL,
    occurrence_id CHAR(36) NOT NULL,
    order_id CHAR(36) NOT NULL,
    shipment_id CHAR(36) NULL,
    source_state VARCHAR(40) NOT NULL,
    source_evidence_id CHAR(36) NULL,
    source_version BIGINT NULL,
    scope_status VARCHAR(16) NOT NULL CHECK (scope_status IN ('COMPLETE','INCOMPLETE')),
    scope_evidence JSON NOT NULL,
    handoff_source_version BIGINT NULL,
    task_state VARCHAR(32) NOT NULL CHECK (task_state IN ('OPEN','IN_PROGRESS','HANDOFF','RESOLVED')),
    assignee_id CHAR(36) NULL,
    priority VARCHAR(16) NULL,
    due_at DATETIME(6) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE KEY uk_shipment_exception_occurrence (source_family, source_id, occurrence_id),
    INDEX idx_shipment_exception_queue (task_state, updated_at, id),
    INDEX idx_shipment_exception_due (task_state, priority, due_at, id),
    INDEX idx_shipment_exception_source (source_family, source_state, updated_at, id),
    INDEX idx_shipment_exception_assignee (assignee_id, task_state, updated_at, id),
    INDEX idx_shipment_exception_order (order_id, id)
);

CREATE TABLE shipment_exception_task_warehouses (
    task_id CHAR(36) NOT NULL,
    warehouse_id CHAR(36) NOT NULL,
    PRIMARY KEY (task_id, warehouse_id),
    INDEX idx_shipment_exception_warehouse (warehouse_id, task_id),
    FOREIGN KEY (task_id) REFERENCES shipment_exception_tasks(id)
);

CREATE TABLE shipment_exception_task_history (
    id CHAR(36) PRIMARY KEY,
    task_id CHAR(36) NOT NULL,
    revision BIGINT NOT NULL,
    actor_id CHAR(36) NULL,
    action VARCHAR(40) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    before_state JSON NULL,
    after_state JSON NOT NULL,
    created_at DATETIME(6) NOT NULL,
    UNIQUE KEY uk_shipment_exception_revision (task_id, revision),
    FOREIGN KEY (task_id) REFERENCES shipment_exception_tasks(id)
);

CREATE TABLE shipment_exception_task_replays (
    actor_id CHAR(36) NOT NULL,
    task_id CHAR(36) NOT NULL,
    idempotency_key VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    request_hash CHAR(64) NOT NULL,
    response JSON NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (actor_id, task_id, idempotency_key),
    FOREIGN KEY (task_id) REFERENCES shipment_exception_tasks(id)
);
