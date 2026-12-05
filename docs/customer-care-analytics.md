# Customer care analytics

BE #120 provides three read-only endpoints under `/api/v1/admin/customers/analytics`. Each requires the effective GLOBAL permission `customer.read` and returns `Cache-Control: no-store`. API results contain Customer profile IDs for linking to the authorized Admin detail route, purchase data, and aggregate metrics. The API carries no contact details and has no marketing delivery or export operation.

## Purchase evidence and policy

The reports use the collection, accounting currency, refund and original-order rules from [BE #114](admin-api-contract.md#get-apiv1admincustomerscustomeridsummary). A completed order with missing or inconsistent collection evidence stays outside the confirmed purchase set. Pending refunds leave the confirmed purchase and collected amount in place until settlement. A settled partial refund reduces net collections. A wholly refunded order no longer qualifies as a purchase. Net collection includes cash still held for a cancelled order as in BE #114, and the report flags it for reconciliation. Replacement orders linked to an original exchange are excluded. Current exchange replacements do not have an independent purchase. Historic data is recalculated against the current settlement snapshot, so late reconciliation can change both a customer's segment and their first-purchase cohort.

All reporting dates are interpreted in `Asia/Ho_Chi_Minh`. Date ranges use an inclusive start and exclusive end. Existing `DATETIME` values use the same system-time interpretation as BE #114. Use UTC for the application runtime as recommended by the repository. A runtime using a named timezone with transitions requires the MariaDB timezone tables. Each report includes its calculation timestamp and policy version.

## Segments

`GET /segments` returns a paginated list, the configured thresholds, and the inclusive start of the rolling purchase window. The end of the window is `metadata.calculatedAt`, exclusive. Order and spend filters use this same window; the last purchase date and lifetime fields use all available history. Purchase age is the difference between local calendar dates.

| Segment | Criteria in evaluation order | Reason |
| --- | --- | --- |
| NO_PURCHASE | No confirmed purchase | NO_CONFIRMED_PURCHASE |
| NEW_CUSTOMER | Exactly one lifetime purchase, age at most 30 days | FIRST_PURCHASE_RECENT |
| FREQUENT | At least three purchases in the last 180 days and most recent purchase age at most 90 days | FREQUENCY_AND_RECENCY_MET |
| ACTIVE | Most recent purchase age at most 90 days, after evaluating the preceding rules | RECENT_PURCHASE |
| AT_RISK | Most recent purchase age 91–180 days | PURCHASE_OUTSIDE_ACTIVE_WINDOW |
| DORMANT | Most recent purchase age over 180 days | PURCHASE_OUTSIDE_RECENT_WINDOW |

The independent label `HIGH_VALUE` applies at or above 3,000,000 VND collected net in the window. The Backend binds the defaults in `app.customer-care`. Update the policy version when changing its configured values. Monetary filters accept up to 38 integer digits and 2 decimal places. Sorting by purchase count or net collection uses window values. The date sort puts missing last purchases last in either direction. Profile ID ascending breaks sorting ties. Profiles and linked accounts that were soft-deleted are excluded, including from cohort calculations. The optional Membership filter uses qualifying points and the current BE #85 thresholds before pagination. A zero amount with `PENDING_RECONCILIATION` is the confirmed amount available so far. A null last purchase date means the available evidence establishes no qualifying purchase.

## Repeat purchases

`GET /repeat-purchases` accepts `period=MONTH|QUARTER|CUSTOM`. Send `from` as the first day of the month or quarter for the first two options. For a custom period send `from` and the exclusive `to`. The response includes an overall result and monthly buckets for customers whose first qualifying order falls in the requested period. A partial calendar month can appear when a custom period cuts through it. Months without confirmed cohort members are omitted.

Each customer has one observation window starting at creation of the first qualifying order. It ends exactly 90 days later, excluding that endpoint. Both independent orders created at the same timestamp count as separate purchases. The denominator counts unique customers who have reached the end of the window. The numerator counts customers in that denominator with at least one other confirmed purchase in the window. `observing` counts customers still inside that window. `ratePercent` is null for a denominator of zero and otherwise rounded to two decimal places. A mature cohort with customers and no repeats returns zero. `PENDING_RECONCILIATION` flags a cohort whose eligible orders can still change, or a report that may gain customers from as yet unreconciled purchases. `OBSERVATION_IN_PROGRESS` signals immature customers when there is no pending reconciliation. Rates reflect the mature population under either status.

## Offer usage and consent

`GET /offer-usage?programId={uuid}` returns `DATA_UNAVAILABLE` and explicit nulls for `numerator`, `denominator`, and `ratePercent`. The UUID identifies the requested program. Availability does not confirm that the ID exists.

The intended source distinguishes ISSUED, RECEIVED, REDEEMED, EXPIRED and REVOKED. `voucher_usages` currently records applying a voucher at checkout and keeps that row after cancellation. The future denominator requires proof of receipt, and the numerator requires redemption on a confirmed purchase. Both are unique by customer within a program. The observation window closes 30 days after receipt or at expiry, whichever comes first. Only completed windows enter the official rate. See [offer tracking BE #142](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/142) and [channel consent BE #141](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/141).

## Integration fixture

The `customerAnalytics*` cases in `MockPaymentCommerceLifecycleIntegrationTest` seed an isolated MariaDB and call the application over HTTP with actual JWT authorization and Redis. The segment fixture uses Vietnamese midnight at ages 30, 90, 91, 180 and 181 days. Its frequent buyer has three qualifying purchases with 3,000,000 VND net, a cancelled order, a replacement, a fully refunded order, and a 100,000 VND pending refund. On settlement, the buyer remains FREQUENT and loses the HIGH_VALUE label. Another buyer has only COD without proven collection and appears as NO_PURCHASE with pending reconciliation.

The cohort fixture uses three mature customers whose first confirmed order is at the start of the reporting day. One places multiple repeat orders, one places a second order exactly 90 days later, and one has a pending full refund on their first order. The initial result is 2/3. Settling the refund moves the third customer to a later cohort and changes the earlier result to 1/2. Additional rows cover a first order at the exclusive end date, an immature buyer, a mature buyer with zero repeats, and a month without customers.

```sh
bash ./mvnw -B -ntp -Dapi.version=1.44 '-Dtest=MockPaymentCommerceLifecycleIntegrationTest#customerAnalytics*' test
```

See [OpenAPI](customer-care-openapi.yaml) and [Admin Web #72](https://github.com/NguyenVanLoc2002/ecommerce-admin-web/issues/72).
