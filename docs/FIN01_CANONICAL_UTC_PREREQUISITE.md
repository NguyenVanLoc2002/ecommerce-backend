# FIN-01 — Prospective canonical UTC recorded-event provenance (#193 / #168)

Owner approved only this technical prerequisite. Baseline Backend dev
`2890e80e616f67914e4a2df636db9e3b03981755`; diagnostic run 51953712519
proved legacy wall-clock provenance ambiguous. Finance reporting/UI is not implemented.

## Production writer inventory, audited on baseline

| Canonical entity | Production writer | Source value | Notes |
|---|---|---|---|
| Order | OrderServiceImpl.executeCheckout (CheckoutTransaction.execute) | ORDER_CHECKOUT_V1 | New Order persisted after validation; rollback of reservation, pricing, payment, or audit rolls back pair. |
| Order | OrderServiceImpl.createExchangeReplacement | ORDER_EXCHANGE_V1 | New replacement only after stock transfer; no payment for EXCHANGE. |
| Payment | PaymentServiceImpl.completeCodPayment | PAYMENT_COD_V1 | Inside PENDING -> PAID, after order/payment locks. |
| Payment | PaymentServiceImpl.captureOnlinePayment | PAYMENT_CAPTURE_V1 | Successful accepted provider result, including late reconciliation if present. |
| Payment | PaymentServiceImpl.processCallback | PAYMENT_CALLBACK_V1 | Successful authoritative callback, including late success after cancellation. MockPaymentCompletionController delegates here. |
| Payment | PaymentWebhookServiceImpl.processWebhook (receiveWebhook) | PAYMENT_WEBHOOK_V1 | Signature and amount validation, order/payment locks, success only. |
| PaymentRefund | PaymentRefundServiceImpl.finalizeRefund | REFUND_FINALIZE_V1 | Shared legacy completeRefund, COD Return confirm, PayPal Return verified completion, F08 settleIndependentRefund; transaction effects unchanged. |

Inventory from exact source `rg -n 'setPaidAt\(|setRefundedAt\(|new Order\(|Order\.builder|INSERT INTO orders|setStatus\(PaymentRecordStatus.PAID|setStatus\(RefundStatus.COMPLETED' src/main` and searches for native SQL writes and repository calls. CarrierServiceImpl.buildProbeOrder and checkout preview build transient draft, not saved; no creation event there. Other Order saves are updates. Refund finalizer can update Payment status to PAID, but does not create a new collection. No other production native insert/update writes found (historical migration V31 normalizes legacy enum, unchanged).

## Design and invariants

Each canonical existing row adds an internal `Instant`, mapped by explicit JPA converter to signed BIGINT UTC epoch microseconds, plus a nullable versioned enum with the path listed above. No DATETIME/session timezone conversion, database default, historical backfill, public API field, new money row, ledger or changed monetary business semantics. UTC server clock uses `Clock.systemUTC()`; normalization truncates submicrosecond fractions. Existing LocalDateTime fields and APIs are unchanged. Setter authority is limited to entity record methods, actual business writer invokes before legacy state/time update; terminal legacy replays persist no guessed time. V86 nullable CHECK pair constraints and per-row BEFORE UPDATE guards prevent changed/deleted or historical-populated provenance. Payment/refund initial creation rejects recorded completion fields; old writer NULL transition stays compatible. Order creation fields are ORM nonupdatable and DB fully immutable; no extra shared/global lock. Refund guards explicitly follow existing V83 guards; V83/V84/V85 unchanged.

## Rollout and rollback

1. Treat as additive schema prerequisite, not Finance release. Verify backups/schema V85 and V86 DDL privileges/check/trigger semantics on isolated MariaDB11.4, then approved environment only.
2. Apply V86 before starting new app. Old binary can remain running against new schema; it never writes unknown new columns. Canonical events it creates are still untrusted NULL pairs; do not infer cutover from app startup. Mixed-writer test keeps exact V85 context running while candidate migrates and writes on same DB, then executes old business/ORM updates and verifies known pairs remain unchanged.
3. Drain old writers before claiming prospective coverage; verify all canonical writer paths have new binary. Historical/old-writer records remain unknown; reporting coverage must disclose PARTIAL or NOT_AVAILABLE, never unknown = zero or assign unknown row to Vietnam day. Future FIN uses half-open UTC microsecond bounds corresponding to Vietnam dates.
4. Emergency downgrade of application keeps migrated schema/immutable values intact. Do not downgrade or drop columns/triggers, rewrite timezone or history, or release F08 holds. If older binary boots with a Flyway migration policy that rejects newer schema, disable automatic migration on that explicitly approved rollback instance and preserve database schema; do not silently change deployment config. Rerun same actual-writer checks after rollback/cutover before reporting readiness.
5. F08 flags remain OFF outside isolated fixtures. V83 contention, V85 rollout/legacy reconciliation, Admin #103/#105/#109, VAT FINAL #87 and deferred F09 constraints remain separate release gates. No deployment, flag enabling, production data, real provider calls, or Finance implementation.

Tests: targeted actual-writer integration in MockPaymentCommerceLifecycleIntegrationTest and IndependentRefundCaseIntegrationTest, explicit mixed writer harness CanonicalUtcMixedWriterProof (explicit dedicated job on external DB, deliberately not default Surefire discovery because two simultaneously live app versions are required; no required test skip allowlist changes), UtcEpochMicrosConverterTest, existing fresh Flyway integration, full Backend CI, exact trio. Evidence should record final SHA and runtime results separately; no unexecuted gate claimed PASS.
