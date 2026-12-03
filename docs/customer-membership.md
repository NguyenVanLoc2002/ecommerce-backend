# Customer membership

[Backend #85](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/85) defines the policy. GET /api/v1/me and the Admin customer list and detail return a membership object. The compatibility field loyaltyPoints and its Admin filters still represent available points. qualifyingPoints determines the tier. The progress percentage covers the interval from the current tier threshold to the next. DIAMOND has nextTier null, zero points remaining, and progress of 100.

Set app.membership.effective-at to the approved local time in Asia/Ho_Chi_Minh. Leave it unset until cutover. Orders accepted before the effective instant retain their legacy behavior. Existing balances are preserved and qualifying balances start at zero. New orders store the policy version, rate, effective instant in UTC, and the order's net merchandise total after product and order discounts. The checkout currently has no points redemption. Shipping charges are excluded. Change the version when changing the rate. Tier thresholds are configured centrally.

An order earns once when complete and paid. The COD collection confirmation path and order completion path both check eligibility in the locked order transaction. Refund settlement adjusts points using verified merchandise allocations or a full payment reversal. A partial refund without merchandise evidence is marked for reconciliation. Replacement orders have no new paid merchandise basis. The same refund or award reference can be recorded only once. If reversal exceeds available points, the remaining amount is recorded as a recovery balance and deducted from later earnings.

Ledger entries record the source, account, order, policy version, actor, time, net amount, balance deltas, and tier before and after the change. Authorizing manual point adjustments and clearing events that need reconciliation requires a separate operation with explicit permissions and evidence. Customer Web and Admin Web can display balances and tier progress using the current read contracts.

## Loyalty Redemption

Xem [hợp đồng đổi quà và lịch sử điểm](loyalty-redemption-api.md) và [OpenAPI](loyalty-redemption-openapi.yaml).
