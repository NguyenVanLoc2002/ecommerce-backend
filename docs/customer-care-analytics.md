# Customer care analytics

BE #120 provides three read-only endpoints under `/api/v1/admin/customers/analytics`. The reports require the effective GLOBAL permission `customer.read` and return `Cache-Control: no-store`. API results contain Customer profile IDs for linking to the authorized Admin detail route, purchase data, and aggregate metrics. The API carries no contact details and has no marketing delivery or export operation.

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

## Offer usage

`programId` is the Promotion ID. `GET /offer-usage?programId={uuid}` reports distinct customers across that program. To filter by receipt cohort, send the same `period` and `from` parameters as the repeat purchase report, with the exclusive `to` for custom ranges. Dates select receipts using Vietnam local time. Each receipt retains its own full observation window when it crosses a reporting period boundary. Omitting all period parameters preserves the program-wide report and response shape.

Promotion owns the first-party source. Operators opt a program into reporting after confirming that its internal grants provide complete receipt coverage. A program with no source, or a source marked unavailable, returns `DATA_UNAVAILABLE` with explicit nulls for all three metrics. Existing voucher applications alone cannot establish receipt. Operators can mark the source unavailable while coverage is lost or incomplete. Each report reads source state and evidence within the same database snapshot.

### First-party evidence

| API | Access and behavior |
| --- | --- |
| `PUT /api/v1/admin/promotions/{programId}/offer-source` | `promotion.write`. Body `{"available":true}` or `{"available":false}`. Changes reporting availability for this Promotion. |
| `PUT /api/v1/admin/promotions/{programId}/customer-offers/{offerId}` | `promotion.write` and `customer.read`. Body contains `voucherId` and Customer profile `customerId`. The active voucher must belong to the program. Supply one UUID per grant. Reusing it with the same identities returns the original issue evidence. Reusing it with different identities returns HTTP 409. |
| `PUT /api/v1/admin/promotions/{programId}/customer-offers/{offerId}/revocation` | `promotion.write` and `customer.read`. Records the first revocation time and staff actor. |
| `GET /api/v1/account/customer-offers` | Authenticated customer, own active grants only. Zero-based `page` and bounded `size`. Returns offer IDs and display metadata. |
| `PUT /api/v1/account/customer-offers/{offerId}/receipt` | Authenticated owner explicitly opens the offer and receives the voucher code. The server records the first acknowledgement time under a row lock. Retries preserve that time while the offer is active. An expired or revoked offer returns HTTP 409. An unknown or foreign offer returns HTTP 404. |

The grant stores the issue time and issuer, the expiry snapshot (the earlier voucher or promotion expiry), the first authenticated acknowledgement, and the revocation time and actor. `ISSUED`, `RECEIVED`, `EXPIRED`, and `REVOKED` are derived from those facts. In-app issuance and listing happen before evidence of receipt. The disclosure endpoint records receipt when the customer explicitly acknowledges their grant. Offer evidence carries Customer profile IDs and timestamps. Marketing consent and external handoff are tracked separately in [BE #141](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/141).

### Attribution and observation

A receipt counts toward the denominator when its window has closed. The window starts at the first recorded acknowledgement of that grant and ends at the earlier of 30 days or the recorded expiry. The end instant is exclusive for redemption and inclusive for maturity. Subsequent receipts of other offers have their own windows. The report counts one customer per program even if several of their receipts mature.

`REDEEMED` is a report result backed by a matching voucher usage on a recognized original purchase under BE #114. The order must belong to the same customer, fall within the mature receipt window and precede any revocation of that grant. Earlier redemptions and historic receipts remain attributable after revocation. Checkout retains its existing voucher rules. Redemption is recalculated as payment or refund evidence settles, so a fully refunded order can reduce the numerator. Cancelled orders, exchange replacements and unverified collection cannot count as purchases.

A ready source returns zero counts when no customers are eligible. The percentage is null with a zero denominator and returns `0%` when mature recipients made no qualifying redemption. Existing data statuses distinguish pending reconciliation, observation in progress, cohorts with no eligible customers and source unavailability. The rate always covers mature receipts. See [BE #142](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/142).

## Integration fixture

The `customerAnalytics*` cases in `MockPaymentCommerceLifecycleIntegrationTest` seed an isolated MariaDB and call the application over HTTP with actual JWT authorization and Redis. The segment fixture uses Vietnamese midnight at ages 30, 90, 91, 180 and 181 days. Its frequent buyer has three qualifying purchases with 3,000,000 VND net, a cancelled order, a replacement, a fully refunded order, and a 100,000 VND pending refund. On settlement, the buyer remains FREQUENT and loses the HIGH_VALUE label. Another buyer has only COD without proven collection and appears as NO_PURCHASE with pending reconciliation.

The cohort fixture uses three mature customers whose first confirmed order is at the start of the reporting day. One places multiple repeat orders, one places a second order exactly 90 days later, and one has a pending full refund on their first order. The initial result is 2/3. Settling the refund moves the third customer to a later cohort and changes the earlier result to 1/2. Additional rows cover a first order at the exclusive end date, an immature buyer, a mature buyer with zero repeats, and a month without customers.

```sh
bash ./mvnw -B -ntp -Dapi.version=1.44 '-Dtest=MockPaymentCommerceLifecycleIntegrationTest#customerAnalytics*+customerOffer*' test
```

The `customerOffer*` cases also test the production issue and acknowledgement routes, concurrent replay, source availability, receipt cohorts and voucher attribution against real HTTP, MariaDB and Redis.

See [OpenAPI](customer-care-openapi.yaml) and [Admin Web #72](https://github.com/NguyenVanLoc2002/ecommerce-admin-web/issues/72).
