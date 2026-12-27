# Customer membership

[Backend #85](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/85) defines the policy. GET /api/v1/me and the Admin customer list and detail return a membership object. The compatibility field loyaltyPoints and its Admin filters still represent available points. qualifyingPoints determines the tier. The progress percentage covers the interval from the current tier threshold to the next. DIAMOND has nextTier null, zero points remaining, and progress of 100.

Set `app.membership.effective-at` to the approved local time in `Asia/Ho_Chi_Minh`. Leave it unset until cutover. The persisted order creation time determines eligibility, including orders created exactly at the cutover. Existing available balances carry forward and qualifying balances start at zero. New orders store the policy version, VND per point, effective instant in UTC, and the sum of original merchandise line snapshots after merchandise discounts. The approved rate is 10,000 VND per point, rounded down once on the retained merchandise total. The basis excludes shipping and other non-merchandise charges. Checkout currently has no point tender. Change the version when changing the rate.

An order earns once when complete and paid in full. The COD confirmation and order completion paths both check for a successful transaction covering the original order total, including an explicit `COD_COLLECTION` record for COD. Online collection uses the verified capture or callback. Refund settlement adjusts the original order's points using settled merchandise allocations or a confirmed reversal of the full original payment. Insufficient evidence creates a zero-delta `RECONCILIATION_REQUIRED` entry identified by order code or refund code. Verified settlements can still reduce points while that flag is open. Full reversal establishes zero retained merchandise and clears the flag while preserving audit history. A same-price replacement carries the original purchase basis and earns zero new points. If the reversal exceeds available points, the remaining amount becomes a recovery balance that offsets later earnings. A qualifying reversal stops at zero if an earlier adjustment already reduced the qualifying balance. The ledger records the applied delta.

## Membership API

| Route | Purpose |
| --- | --- |
| `GET /api/v1/me` | Membership summary for the signed-in customer |
| `GET /api/v1/admin/customers` and `GET /api/v1/admin/customers/{customerId}` | Admin summaries with the legacy `loyaltyPoints` field and available balance filters |
| `GET /api/v1/loyalty/ledger` | Customer's own paginated ledger |
| `GET /api/v1/admin/customers/{customerId}/membership/ledger` | Paginated ledger for Admin and assigned Loyalty support |
| `GET` and `POST /api/v1/admin/customers/{customerId}/membership/adjustments` | History and proposals, for ADMIN and SUPER_ADMIN |
| `POST /api/v1/admin/customers/{customerId}/membership/adjustments/{adjustmentId}/approval` | Approval with a separate SUPER_ADMIN, audit reason and evidence |

Ledger routes take `page` (zero-based, default 0), `size` (default 20, maximum 100), `type`, inclusive `from`, exclusive `to`, and exact `documentRef`. Date filters use ISO 8601 instants. The response uses `ApiResponse<PagedResponse<LedgerEntry>>`, sorted by `occurredAt DESC, id DESC`. The entry includes `availableDelta`, `qualifyingDelta`, `recoveryDelta`, `availableBefore`, `availableAfter`, `tierBefore`, `tierAfter`, `policyVersion` and the source reference. New order entries use `documentType: ORDER` and the order code. Refund entries and refund reconciliation use `documentType: REFUND` and the refund code. Historical entries may have `null` balances and document metadata. Customer history returns `actor` and `reason` as `null`.

Adjustment writes require `Idempotency-Key`, a reason and a document reference. Use the ledger reconciliation row to locate the missing evidence in the order or refund record. Manual adjustments are audited account entries. The original order snapshot and reconciliation entries remain available for comparison with later refunds.

## Loyalty Redemption

Xem [hợp đồng đổi quà và lịch sử điểm](loyalty-redemption-api.md) và [OpenAPI](loyalty-redemption-openapi.yaml).
