CREATE TABLE staff_permissions (
    code VARCHAR(80) PRIMARY KEY,
    minimum_role VARCHAR(50) NOT NULL,
    staff_delegable BOOLEAN NOT NULL
);

CREATE TABLE staff_role_permissions (
    role_id CHAR(36) NOT NULL,
    permission_code VARCHAR(80) NOT NULL,
    PRIMARY KEY (role_id, permission_code),
    INDEX idx_staff_role_permissions_permission (permission_code, role_id),
    FOREIGN KEY (role_id) REFERENCES roles(id),
    FOREIGN KEY (permission_code) REFERENCES staff_permissions(code)
);

CREATE TABLE staff_permission_overrides (
    user_id CHAR(36) NOT NULL,
    permission_code VARCHAR(80) NOT NULL,
    scope_type VARCHAR(40) NOT NULL,
    scope_key VARCHAR(100) NOT NULL,
    effect VARCHAR(5) NOT NULL CHECK (effect IN ('ALLOW', 'DENY')),
    PRIMARY KEY (user_id, scope_type, scope_key, permission_code),
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (permission_code) REFERENCES staff_permissions(code)
);

CREATE TABLE staff_permission_policy (
    id TINYINT PRIMARY KEY CHECK (id = 1),
    revision BIGINT NOT NULL
);

CREATE TABLE staff_permission_revisions (
    user_id CHAR(36) PRIMARY KEY,
    revision BIGINT NOT NULL,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

INSERT INTO staff_permission_policy (id, revision) VALUES (1, 0);

INSERT INTO staff_permissions (code, minimum_role, staff_delegable) VALUES
    ('audit.read', 'STAFF', FALSE),
    ('brand.read', 'STAFF', TRUE),
    ('brand.write', 'STAFF', TRUE),
    ('carrier.read', 'STAFF', TRUE),
    ('carrier.write', 'STAFF', TRUE),
    ('catalog.upload.product', 'ADMIN', FALSE),
    ('catalog.upload.write', 'STAFF', TRUE),
    ('category.read', 'STAFF', TRUE),
    ('category.write', 'STAFF', TRUE),
    ('customer.address.read', 'STAFF', TRUE),
    ('customer.read', 'STAFF', TRUE),
    ('customer.write', 'STAFF', FALSE),
    ('inventory.export', 'ADMIN', FALSE),
    ('inventory.read', 'STAFF', TRUE),
    ('inventory.reservations', 'ADMIN', FALSE),
    ('inventory.write', 'ADMIN', FALSE),
    ('invoice.read', 'STAFF', TRUE),
    ('invoice.tax.read', 'ADMIN', FALSE),
    ('invoice.tax.write', 'ADMIN', FALSE),
    ('invoice.write', 'STAFF', TRUE),
    ('notification.write', 'STAFF', FALSE),
    ('order.read', 'STAFF', TRUE),
    ('order.tax.read', 'ADMIN', FALSE),
    ('order.tax.write', 'ADMIN', FALSE),
    ('order.write', 'STAFF', TRUE),
    ('order.write.restricted', 'STAFF', FALSE),
    ('payment.read', 'STAFF', TRUE),
    ('payment.write', 'STAFF', TRUE),
    ('payment.write.restricted', 'STAFF', FALSE),
    ('product.attribute.read', 'STAFF', FALSE),
    ('product.attribute.write', 'STAFF', FALSE),
    ('product.badge.read', 'STAFF', FALSE),
    ('product.badge.write', 'STAFF', FALSE),
    ('product.read', 'STAFF', FALSE),
    ('product.reindex', 'STAFF', FALSE),
    ('product.write', 'STAFF', FALSE),
    ('promotion.read', 'STAFF', FALSE),
    ('promotion.write', 'STAFF', FALSE),
    ('return.read', 'STAFF', FALSE),
    ('return.write', 'STAFF', FALSE),
    ('review.read', 'STAFF', TRUE),
    ('review.write', 'STAFF', TRUE),
    ('review.write.restricted', 'STAFF', FALSE),
    ('shipment.carrier.override', 'ADMIN', FALSE),
    ('shipment.read', 'STAFF', TRUE),
    ('shipment.write', 'STAFF', TRUE),
    ('shipment.write.restricted', 'STAFF', FALSE),
    ('shipping.calendar.read', 'ADMIN', FALSE),
    ('shipping.calendar.write', 'ADMIN', FALSE),
    ('shipping.estimate.read', 'ADMIN', FALSE),
    ('shipping.estimate.write', 'ADMIN', FALSE),
    ('shipping.free.read', 'STAFF', FALSE),
    ('shipping.free.write', 'STAFF', FALSE),
    ('shipping.policy.read', 'ADMIN', FALSE),
    ('shipping.policy.write', 'ADMIN', FALSE),
    ('size.guide.read', 'STAFF', FALSE),
    ('size.guide.write', 'STAFF', FALSE),
    ('staff.accounts.read', 'ADMIN', FALSE),
    ('staff.accounts.write', 'ADMIN', FALSE),
    ('voucher.read', 'STAFF', TRUE),
    ('voucher.write', 'STAFF', FALSE),
    ('warehouse.read', 'STAFF', TRUE),
    ('warehouse.write', 'ADMIN', FALSE);

INSERT INTO staff_role_permissions (role_id, permission_code)
SELECT r.id, p.code
FROM roles r CROSS JOIN staff_permissions p
WHERE r.name IN ('ADMIN', 'SUPER_ADMIN')
   OR (r.name = 'STAFF' AND p.staff_delegable = TRUE);
