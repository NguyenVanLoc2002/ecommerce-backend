# F09 — shipment exception queue (Wave 7)

Business Owner approved EXC-A1/B1/C1 on 2026-12-25 14:18 ICT. Backend #170; Contract Rev3 Draft #188 remains independent. Base backend af6ce1717b3d2b0ce0ce11ef1a837f4840c6eac7. Draft implementation only; no rollout/merge approval.

## Scope and authoritative evidence

| Family | Committed producer | Occurrence / resolution |
| --- | --- | --- |
| BOOKING_UNKNOWN | ShipmentBookingCoordinator.markUnknown | one durable attempt, retry PENDING remains same task; complete SUCCEEDED proves ended |
| CANCELLATION_UNKNOWN | OrderCancellationService.start UNKNOWN or markUnknown | one operation per order, nullable internal shipment; confirm/reject/reconcile prove authoritative end |
| DELIVERY_FAILED | accepted distinct ShipmentServiceImpl manual status or explicit provider FAILED transition | one accepted occurrence per shipment; cancellation-confirmed FAILED and ambiguous CANCELLED/IN_RETURN/missing provider raw evidence excluded; no guessed recovery |
| SHIPMENT_RETURNED | accepted distinct manual/provider RETURNED transition | one terminal occurrence per shipment; separate from previous FAILED, no guessed recovery |

AhaMove COMPLETED/path evidence which is mapped to FAILED without a provably explicit failure origin is excluded conservatively. Raw timeline rows and status-only historical backfill are not authoritative. FAILED_FINAL has no proven producer; normal/new PENDING is not an exception and there is no time-based escalation. ETA, stale sync, fee, COD reconciliation deferred. No source lifecycle change: the same transaction writes source marker/version, task and history using durable source locks; rollback removes projection. No historical backfill, additional webhook/provider calls or synthetic events to manufacture closure.

Immutable scope proof compares historical ORDER holds by orderCode (all reservation states) and exact grouped variant quantity to all order items. COMPLETE requires nonempty evidence with every warehouse; otherwise INCOMPLETE and no warehouse facts exposed. Never derive from pickup configuration/current stock. Historical warehouse IDs remain immutable; scope rights depend on current active assignments and independent grants. Global explicit ADMIN/SUPER_ADMIN or all affected active warehouse IDs for STAFF. V81 creates three denied-by-default permission definitions and no role grants. Generic role grant API rejects positive grants for these codes, and effective decisions ignore malformed inherited grants. Only SUPER_ADMIN can grant/revoke per account through existing permission management API, existing active assignment and role ceilings apply; no self-grant. See existing staff permission API. Assignment is task metadata, not access.

## API

Base /api/v1/admin/shipment-exceptions, standard ApiResponse.
- GET /capabilities -> {canRead,canManage,canClose}, booleans reflect current staff scope.
- GET list: page/size (1–100), sourceFamily, sourceState, taskState, warehouseId, assigneeId. PagedResponse applies identical authorization and predicates before data/count. Stable updatedAt DESC/id, bounded page offset, joined projection and bulk warehouse query.
- GET /filters/warehouses, /filters/assignees: scoped paginated options only.
- GET /{id}, /{id}/history, /{id}/assignees: same scope; candidate page additionally requires manage. Candidate eligibility requires current effective READ+MANAGE, complete all affected warehouse scope or explicit global. SQL filters before paging/count; recheck under permission fence on assign.
- POST /{id}/assign|start|handoff|reopen|close: numeric writeVersion, idempotencyKey (≤100), reason (≤500), optional assigneeId only for assign (null clears). READ plus manage for assign/start/reopen or close for handoff/close. OPEN -> IN_PROGRESS; OPEN/IN_PROGRESS -> HANDOFF; HANDOFF -> OPEN only on newer committed UNKNOWN evidence than the handoff snapshot (no automatic reopening). HANDOFF remains visible and does not alter source; only verified SUCCEEDED or CONFIRMED/REJECTED evidence makes close eligible. RESOLVED task terminal; no manual source resolution. Priority/dueAt nullable (no approved SLA).
- Mutation receipt contains id, writeVersion, taskState, sourceState. Source marker ID/version and sourceResolved on task detail/list. No raw provider payload or credentials. 403 insufficient permissions; 404 outside authorized read scope; 409 stale version or conflicting replay. Identical committed retries recheck current permissions then replay receipt; no duplicate write. Actor permission fence precedes task lock; source writes lock source then task, task mutations do not lock/write source. Audit records actor/time/reason before/after & source evidence in immutable history, same transaction as task/replay.

## Tests and release gates

Isolated MariaDB 11.4/Redis 7.2; authentic service/HTTP lifecycle with controlled external carrier boundary. No provider calls. Scope test requires A+B and same-token revocation. Source rollback, task audit rollback and concurrent stale commands must prove actual persisted state. No unchecked claim of runtime PASS before exact candidate CI. SQL indexes and bounded queries added; measured workload EXPLAIN and staging deployment provenance still release gate. Existing F10/F11/Wave 6 technical/production exceptions and VAT FINAL #87 unchanged. No production deployment, no Preview, no F07/F08/F12 changes. Reviewer acceptance required before merge.
