# Staff effective permissions

## Evaluation

Each authenticated request reads the current account, roles and permission revisions from MariaDB. A locked, inactive or deleted account gets HTTP 401 on protected routes. Staff sessions use the current explicit system roles to resolve functional permissions, so grants and revocations apply on the next protected request after commit. A customer-only token cannot enter the staff API. BE #113 governance also requires the explicit administrative role in the signed token and the active account. An administrator promoted during a session can use the new role's functional permissions immediately and must refresh the token before using its delegation authority.

The resolver checks account status and the operation's scope and minimum role before applying a matching user DENY, a matching user ALLOW, then the union of role grants. Absence of a grant means default deny. The role hierarchy remains in use for legacy authentication and governance checks. Migration V71 seeds explicit grants that reproduce the existing admin route access matrix for users without overrides.

`GLOBAL` is the scope for the function permission. Existing ownership, facility and configured actor checks still run in the domain use case. Reservations, inventory export and inventory and warehouse writes keep their ADMIN boundary. STAFF cannot be granted those operations through a GLOBAL override or role change. Warehouse assignments and resource-scoped grants are tracked in BE #135. The current API rejects every other scope and every non-empty GLOBAL key.

The request path reads one indexed account query. An in-process bounded cache keys the resolved authority set by account ID, explicit role set, account revision and policy revision. An override or account role/status change increments the account revision. A role mapping change increments the policy revision. Writers update data, revision and audit in one transaction, using the staff-write lock from BE #113 across application instances. A cache miss after a committed change reads the authoritative primary database. There is no TTL window that extends revoked access.

Admin bulk requests such as inventory export, notification broadcast and product reindex check the relevant function permission. Inventory count imports require `inventory.write` on all five routes. The preview worker resolves the submitting owner's current permission before processing a queued batch. Commit rechecks the owner after acquiring stock locks. Revoked permission marks a queued preview `FAILED` and prevents a stock write. Existing batch ownership and warehouse visibility checks also apply. Reservation expiration and asset cleanup run as the system.

## Admin API

Use the standard response envelope. UUIDs are strings. Send the version string verbatim.

| Method and path under `/api/v1/admin` | Request and response |
| --- | --- |
| `GET /permissions/me` | Current staff account's GLOBAL decisions. |
| `GET /users/{id}/permissions` | GLOBAL decisions for the target. ADMIN may inspect itself and STAFF targets. SUPER_ADMIN may inspect all system users. |
| `PUT /users/{id}/permissions/{code}/override` | Body with `scope`, `mode`, `version`, `reason`. Returns the updated user decisions and version. |
| `POST /users/{id}/permissions/preview` | Body with `roles`. Returns `version`, `changes` with `before` and `after`, and a list of permission codes under `reviewRequired`. |
| `GET /roles/{role}/permissions` | SUPER_ADMIN reads the catalog, direct grants for the requested role and policy version. |
| `PUT /roles/{role}/permissions/{code}` | SUPER_ADMIN changes one direct grant for STAFF or ADMIN using `granted`, `version` and `reason`. Returns the updated role grants and policy version. |

Example override body:

```json
{
  "scope": { "type": "GLOBAL", "key": "" },
  "mode": "DENY",
  "version": "0:2",
  "reason": "Temporarily remove access during reassignment"
}
```

Each effective-permission response includes `userId`, `active`, `roles`, `scope`, `version`, and `permissions`. Each permission row includes `code`, `allowed`, `source`, `inheritedFrom` (direct roles that grant it), `override` (`ALLOW`, `DENY` or null), and `reviewRequired`. Sources are `INACTIVE`, `OUTSIDE_SCOPE`, `ROLE_LIMIT`, `DENY`, `ALLOW`, `ROLE` and `DEFAULT_DENY`. Existing domain checks may further restrict the requested resource. Send `INHERIT` to remove the override row.

ADMIN may change overrides on another STAFF account for permissions in the seeded STAFF delegation ceiling. SUPER_ADMIN may change eligible overrides on another system account. Nobody may change their own override. A SUPER_ADMIN retains staff account administration so the last active administrator can recover other accounts. Permitted function access alone grants no delegation authority. The role mapping API preserves the SUPER_ADMIN baseline and rejects grants to roles outside the operation's minimum role and grants to a role also held by the actor.

After role preview, send its `version` as `permissionVersion` on the existing `PATCH /users/{id}` alongside the desired roles and reason. Legacy PATCH callers may omit this field. A persisted role change removes ALLOW overrides that fall outside the new role boundary and records them in the user audit. DENY overrides stay recorded. Preview reports overrides whose inheritance or eligibility changes.

A stale write returns `409 CONCURRENT_MODIFICATION`. Reload the target and review the change before retrying. Scope and delegation denials are `403 FORBIDDEN`. Unsupported scope values or unknown codes return `400 BAD_REQUEST`. Reasons must contain 1–500 characters after trimming. Changed overrides and role mappings record the actor, scope, permission, before and after values, reason and database audit timestamp.
