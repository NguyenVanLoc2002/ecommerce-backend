# Cart shipping and VAT presentation

## Free shipping configuration

`GET /api/v1/admin/shipping/free-shipping-policy` returns the global policy with `enabled`, `threshold` (whole VND, nullable while disabled) and `revision`. An active Admin or Super Admin can send the same fields to `PUT`. An outdated revision returns 409. Writes record the actor and UTC update timestamp. The migration installs a disabled row without a threshold. An initial threshold of 1,000,000 VND is a deployment decision.

Checkout compares the merchandise subtotal after discounts to the configured threshold. The carrier is selected and quoted using the same checkout path. When the policy qualifies and the quote has a positive fee, the amount charged to the customer is zero. Preview checks eligibility, and order creation checks it again in the checkout transaction. The order snapshots the quote fee, eligible merchandise amount, threshold and policy revision when a fee is waived. Order detail exposes those values via optional `freeShippingSnapshot`. That quote fee is evidence of the waiver. Shipment/provider settlement continues to use its existing records. The order shipping amount remains the amount charged to the customer. Payment and invoice read the order's charged total; the existing cancellation and refund logic uses the charged amount, so a waived fee does not create a refund entitlement.

`CartResponse.freeShipping` is a pre-voucher estimate when enabled. Apply a voucher through the existing validate API and use the returned optional `freeShipping` for that voucher context. `OrderPreviewResponse.freeShipping` reflects the current voucher in the checkout request. The object contains `enabled`, `threshold`, `eligibleAmount`, `remainingAmount`, `qualified`, `currency` and `policyRevision`. An estimate does not reserve the policy or carrier quote. No carrier call is made by cart or voucher validation.

The configuration is read by primary key. There is no cache to invalidate and all app instances see saved changes on the next request. Cart response stock uses one aggregate across the requested variants and retains the established warehouse/variant/product filters. Single-variant mutation validation is unchanged.

## VAT information

`CartResponse.vatSummary` and `OrderPreviewResponse.vatSummary` are optional advisory metadata for merchandise, independent of shipping tax. The summary uses the #87 effective assignments and rates in two batched reads and never writes a snapshot. Configure `app.tax.storefront-vat-inclusive=true` only after confirming the storefront's VAT-inclusive price mode. Default is off. Missing or ambiguous rate coverage produces no summary. The kinds are:

- `INCLUDED_SINGLE_RATE` with `rateFraction`, including explicit 0%.
- `INCLUDED_MULTIPLE_RATES` for mixed rates or mixed taxable treatments, without a single fraction.
- `NOT_TAXABLE` when all merchandise is configured as non-taxable.

Display metadata does not alter checkout amounts, VAT estimate/final snapshot timing, or invoice contracts. Due to the tax and reconciliation implications, approval to enable this flag in a shared or production environment remains separate from implementation.
