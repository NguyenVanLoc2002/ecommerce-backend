# Checkout financial confirmation and replay

## Create Order

The unique constraint on customer, action and key already exists. The previous implementation flushed the duplicate insert and reloaded from the same failed JPA transaction. The first claim and duplicate recovery now use independent persistence contexts. During business execution the claim row stays locked through commit. An expired checkout claim can be replaced after a crashed worker. The old worker is fenced by its claim ID.

Checkout saves Order, initial COD Payment, inventory reservations, voucher usage, financial snapshots, the order-created audit and the successful idempotency reference in one transaction. The cart lock and existing stock validation remain in place. A confirmed retry returns that customer's order by ID, including when the original cart is gone. An in-progress retry can wait for the lock and replay after commit or receive IDEMPOTENCY_REQUEST_IN_PROGRESS. The existing key retention window remains in force (default 24 hours).

Online payment initiation stays a separate endpoint and action. The shared claim recovery applies to it. A stale PROCESSING online payment is not automatically reissued because provider state may be uncertain. Existing provider retry behavior for FAILED remains subject to its own contract. Mock lifecycle coverage does not certify reconciliation against an external provider.

## Pricing confirmation

Preview derives a stateless HMAC from the customer, checkout selection, variant quantities, normalized financial values, line discounts, shipping payable and qualifying benefit, plus effective VAT treatment/rates. It does not reserve inventory or capacity and does not write the token or tax snapshots. A policy revision change by itself leaves the signature unchanged. A change to tax treatment or tax rate invalidates confirmation even when the payable total is unchanged.

Create recomputes from server data and obtains a current shipping quote when a carrier is selected. It verifies the token before order creation, then checks the result again after locked voucher redemption in the same transaction. A financial mismatch or voucher becoming invalid returns CHECKOUT_PRICE_CHANGED and rolls back any tentative database changes. Customer Web fetches the current Cart and Preview, displays the new values or voucher error, and requires another explicit confirmation with a new key. Uncertain submissions reuse the same body, token and key inside the active checkout review session.

Deploy Backend token support followed by Customer Web. Existing Create clients can still omit the optional token while app.checkout.confirmation-required is false. Set app.checkout.confirmation-required=true in runtime configuration only after validating all active Create clients against the token contract. Any supplied token is verified during the rollout. Expiring older JWT signing material also invalidates unsubmitted confirmation tokens. Retrying a completed operation with its original payload still uses the stored idempotency result. No P0 migration is required.

## Scope

Shipping vouchers remain unsupported by the current calculator. When they are added under Issue #94, feed their per-fee effect and selected program into the confirmation terms and extend the snapshot and expiry tests. Existing V64 policies and financial snapshots remain in place.
