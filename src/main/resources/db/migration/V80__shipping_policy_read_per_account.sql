-- No dormant grants may become active by lowering the minimum role.
-- Retire previously ineffective ALLOWs and invalid role grants with immutable audit.
-- Preserve DENY and eligible ADMIN/SUPER_ADMIN grants/overrides.
INSERT INTO audit_logs (id, action, entity_type, entity_id, actor, details, created_at)
SELECT UUID(), 'STAFF_PERMISSION_OVERRIDE_CHANGED', 'USER', r.user_id, 'system',
       JSON_OBJECT('migration','V80','code',r.permission_code,'scopeType',r.scope_type,'scopeKey',r.scope_key,
                   'before','ALLOW','after',NULL,'reason','Dormant grant removed before STAFF read eligibility'),
       UTC_TIMESTAMP()
FROM staff_permission_overrides r
WHERE r.permission_code = 'shipping.policy.read'
      AND r.effect = 'ALLOW'
      AND (r.scope_type <> 'GLOBAL' OR r.scope_key <> ''
        OR NOT EXISTS (SELECT 1 FROM user_roles ur JOIN roles rr ON rr.id = ur.role_id
                       WHERE ur.user_id = r.user_id AND rr.name IN ('ADMIN','SUPER_ADMIN')));

DELETE r FROM staff_permission_overrides r WHERE r.permission_code = 'shipping.policy.read'
      AND r.effect = 'ALLOW'
      AND (r.scope_type <> 'GLOBAL' OR r.scope_key <> ''
        OR NOT EXISTS (SELECT 1 FROM user_roles ur JOIN roles rr ON rr.id = ur.role_id
                       WHERE ur.user_id = r.user_id AND rr.name IN ('ADMIN','SUPER_ADMIN')));

INSERT INTO audit_logs (id, action, entity_type, entity_id, actor, details, created_at)
SELECT UUID(), 'STAFF_ROLE_PERMISSION_CHANGED', 'ROLE', rr.name, 'system',
       JSON_OBJECT('migration','V80','code',g.permission_code,'before',TRUE,'after',FALSE,
                   'reason','Invalid role-wide read grant removed before per-account eligibility'),
       UTC_TIMESTAMP()
FROM staff_role_permissions g JOIN roles rr ON rr.id = g.role_id
WHERE g.permission_code = 'shipping.policy.read' AND rr.name NOT IN ('ADMIN','SUPER_ADMIN');

DELETE g FROM staff_role_permissions g JOIN roles rr ON rr.id = g.role_id
WHERE g.permission_code = 'shipping.policy.read' AND rr.name NOT IN ('ADMIN','SUPER_ADMIN');

UPDATE staff_permissions SET minimum_role = 'STAFF', staff_delegable = FALSE, warehouse_minimum_role = NULL
WHERE code = 'shipping.policy.read';
UPDATE staff_permission_policy SET revision = revision + 1 WHERE id = 1;
