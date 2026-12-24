# F11 Shipping Policy ACL — owner approved ACL-A/B/C/ACL-03

Scope: Backend #172, owner approved contract from PR #188 Rev 3. No changes to ETA, Calendar, VAT, checkout snapshots, Customer public policy or published/effective policy behavior. Do not deploy or enable publication during acceptance.

## Runtime contract
- GET /api/v1/admin/policies/shipping/{capabilities,version,version/history} and list: active staff-session plus effective GLOBAL shipping.policy.read; no editor/publisher allowlist needed. Unauthorized 403. Successful capabilities returns canRead=true, canEdit/canPublish only current effective shipping.policy.write + active ADMIN/SUPER_ADMIN + corresponding UUID allowlist; publicationEnabled is separate. Missing read does not gain read from write.
- Policy admin detail/mutation response adds boolean canPublishRevision, false for non-draft, flag OFF, missing verified draft history, same latest draft editor, or missing existing publish authority. No new actor identifiers beyond existing history projection.
- Publish: exact requested draft revision current row lock, immutable history actor for that revision locked; same actor gets 403 only after revision check; missing history and stale/status conflict 409. Conditional SQL includes revision/state/history actor mismatch. History and publication state commit atomically; false canPublishRevision is advisory, server guard definitive. No restriction added to archive beyond existing publisher authority, and archive remains available with publication OFF. Public /api/v1/policies/shipping and checkout snapshots unchanged.

## Permission migration V80 and preflight
Apply only with all Backend instances upgraded; old binaries do not understand per-account-only governance or maker/checker guard. No mixed-version writers. V80 does not seed STAFF role grant. It preserves ADMIN/SUPER_ADMIN original grants, eligible global ALLOW, all DENY, write permission and other catalog codes. It removes only previously ineligible ALLOW (non-global/invalid key or target with no ADMIN/SUPER_ADMIN role), plus previously invalid STAFF/CUSTOMER role grants. Every removed row gets an immutable system audit with old/new and scope, before ceiling change; policy revision bumps to invalidate cached grants. No automatic dormant ALLOW becomes valid on upgrade. New STAFF read is per-account GLOBAL by authorized SUPER_ADMIN only. ADMIN override and generic STAFF-wide grant are rejected server-side, independent of UI. EffectivePermissions defensively disregards malformed STAFF role-wide read grants in database. No warehouse-scoped read.

Before rollout inspect these counts and exact scope/role in deployment-owned environment (do not export users or credentials); verify expected audit after migration:
```sql
SELECT COUNT(*) FROM staff_permission_overrides r
WHERE r.permission_code='shipping.policy.read' AND r.effect='ALLOW'
AND (r.scope_type <> 'GLOBAL' OR r.scope_key <> '' OR NOT EXISTS (
 SELECT 1 FROM user_roles ur JOIN roles rr ON rr.id=ur.role_id
 WHERE ur.user_id=r.user_id AND rr.name IN ('ADMIN','SUPER_ADMIN')));
SELECT COUNT(*) FROM staff_role_permissions gp JOIN roles rr ON rr.id=gp.role_id
WHERE gp.permission_code='shipping.policy.read' AND rr.name NOT IN ('ADMIN','SUPER_ADMIN');
SELECT code,minimum_role,staff_delegable,warehouse_minimum_role FROM staff_permissions
WHERE code IN ('shipping.policy.read','shipping.policy.write');
SELECT revision FROM staff_permission_policy WHERE id=1;
```
After upgrade audit rows with details migration V80; confirm dormant invalid ALLOW count cleared, explicit DENY preserved, no STAFF role-wide grant, policy read minimum STAFF and delegable false, warehouse NULL, write minimum ADMIN unchanged. Audit and snapshot/backup reviewed before release.

## Acceptance
Isolated MariaDB 11.4 / Redis 7.2: upgrade V79 with dormant ALLOW, invalid STAFF grant and valid admin ALLOW + DENY; verify audit and policy revision; actual login STAFF A/B, grant A with root, B denied, ADMIN grant denied, generic role-wide and warehouse grants denied, revoked A loses access with existing token, STAFF write/publish/archive 403; ADMIN read without UUID allowlist positive. Actor with both editor/publisher UUID approvals cannot publish own exact draft; distinct publisher can; stale revision 409 before self decision; concurrent independent edit/publish one successful revision/history; history insertion failure rolls back publication. Flag OFF archive behavior and historical effective/public policy existing integration controls. No new publication enabled in production.

Keep Draft PR until exact CI and paired Admin QA approved.
