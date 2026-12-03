ALTER TABLE staff_permissions ADD COLUMN warehouse_minimum_role VARCHAR(50) NULL;

UPDATE staff_permissions
SET warehouse_minimum_role = 'STAFF'
WHERE code = 'inventory.reservations';

INSERT INTO staff_permissions (code, minimum_role, staff_delegable)
VALUES ('warehouse.assignments.manage', 'ADMIN', FALSE);

INSERT INTO staff_role_permissions (role_id, permission_code)
SELECT id, 'warehouse.assignments.manage' FROM roles WHERE name = 'SUPER_ADMIN'
UNION ALL
SELECT id, 'inventory.reservations' FROM roles WHERE name = 'STAFF';

UPDATE staff_permission_policy SET revision = revision + 1 WHERE id = 1;

CREATE TABLE staff_warehouse_assignments (
    user_id CHAR(36) NOT NULL,
    warehouse_id CHAR(36) NOT NULL,
    kind VARCHAR(24) NOT NULL CHECK (kind IN ('STAFF_ACCESS', 'ADMIN_DELEGATION')),
    PRIMARY KEY (user_id, warehouse_id),
    INDEX idx_staff_warehouse_assignments_warehouse (warehouse_id, user_id),
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (warehouse_id) REFERENCES warehouses(id)
);

-- The leading warehouse_id also supports the existing warehouse foreign key.
ALTER TABLE inventory_reservations
    ADD INDEX idx_inv_reservation_warehouse_order (warehouse_id, reference_type, created_at, id),
    DROP INDEX idx_inv_reservation_warehouse;
