-- Finance read model only. New permission starts default-deny; no role or account ALLOW.
-- Defensively retire any orphan preprovisioned ALLOW (normally impossible by FK).
INSERT INTO audit_logs (id,action,entity_type,entity_id,actor,details,created_at)
SELECT UUID(),'STAFF_PERMISSION_OVERRIDE_CHANGED','USER',user_id,'system',
       JSON_OBJECT('migration','V87','code',permission_code,'scopeType',scope_type,'scopeKey',scope_key,
                   'before','ALLOW','after',NULL,'reason','Finance permission starts default deny'),UTC_TIMESTAMP()
FROM staff_permission_overrides WHERE permission_code='finance.read' AND effect='ALLOW';
DELETE FROM staff_permission_overrides WHERE permission_code='finance.read' AND effect='ALLOW';
INSERT INTO audit_logs (id,action,entity_type,entity_id,actor,details,created_at)
SELECT UUID(),'STAFF_ROLE_PERMISSION_CHANGED','ROLE',rr.name,'system',
       JSON_OBJECT('migration','V87','code',g.permission_code,'before',TRUE,'after',FALSE,
                   'reason','Finance permission per account only'),UTC_TIMESTAMP()
FROM staff_role_permissions g JOIN roles rr ON rr.id=g.role_id WHERE g.permission_code='finance.read';
DELETE FROM staff_role_permissions WHERE permission_code='finance.read';
INSERT INTO staff_permissions(code, minimum_role, staff_delegable, warehouse_minimum_role)
VALUES ('finance.read','ADMIN',FALSE,NULL);
UPDATE staff_permission_policy SET revision=revision+1 WHERE id=1;

CREATE INDEX ix_fin_order_recorded ON orders(creation_recorded_at_utc_us,id);
CREATE INDEX ix_fin_payment_recorded ON payments(collection_recorded_at_utc_us,id);
CREATE INDEX ix_fin_refund_recorded ON payment_refunds(completion_recorded_at_utc_us,id);
CREATE INDEX ix_fin_order_undated ON orders(creation_recorded_at_utc_us,payment_method,status,payment_status);
CREATE INDEX ix_fin_payment_undated ON payments(collection_recorded_at_utc_us,method,status,paid_at);
CREATE INDEX ix_fin_refund_undated ON payment_refunds(completion_recorded_at_utc_us,status,payment_id);
CREATE INDEX ix_fin_txn_evidence ON payment_transactions(payment_id,status,reference_type);
