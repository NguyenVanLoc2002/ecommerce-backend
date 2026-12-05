package com.locnguyen.ecommerce.domains.order.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class CustomerPurchaseSummaryRepository {

    private final JdbcClient jdbc;

    // Payments are one per order. Reduce refunds before joining and use a semijoin for collection evidence.
    // Both reports supply customer_orders and an evidence cutoff before evaluating these rules.
    static final String PURCHASE_EVIDENCE = """
                , refunds_by_payment AS (
                    SELECT r.payment_id,
                           SUM(CASE WHEN r.status = 'COMPLETED' AND r.refunded_at <= :asOf
                                    THEN r.amount ELSE 0 END) AS settled,
                           SUM(CASE WHEN r.status IN ('PENDING', 'PROCESSING')
                                    THEN r.amount ELSE 0 END) AS pending,
                           MAX(CASE WHEN r.status = 'COMPLETED' AND r.refunded_at IS NULL
                                    THEN 1 ELSE 0 END) AS missing_settlement
                    FROM customer_orders o
                    JOIN payments p ON p.order_id = o.id
                    JOIN payment_refunds r ON r.payment_id = p.id
                    WHERE r.created_at <= :asOf
                    GROUP BY r.payment_id
                ), evidence AS (
                    SELECT o.*,
                           p.amount AS payment_amount,
                           p.status AS recorded_status,
                           p.paid_at,
                           COALESCE(r.settled, 0) AS settled,
                           COALESCE(r.pending, 0) AS pending,
                           COALESCE(r.missing_settlement, 0) AS missing_settlement,
                           EXISTS (
                               SELECT 1
                               FROM payment_transactions t
                               WHERE t.payment_id = p.id
                                 AND t.status = 'SUCCESS' AND t.created_at <= :asOf
                                 AND t.method = p.method AND t.amount = p.amount
                                 AND (
                                     (p.method = 'COD' AND t.reference_type = 'COD_COLLECTION'
                                         AND (p.provider_currency IS NULL OR p.provider_currency = 'VND'))
                                     OR (p.method = 'ONLINE' AND (
                                         (t.provider IN ('MOMO', 'MOCK')
                                             AND (p.provider_currency IS NULL OR p.provider_currency = 'VND')
                                             AND (t.provider_currency IS NULL OR t.provider_currency = 'VND'))
                                         OR (t.provider = 'PAYPAL'
                                             AND p.provider_currency REGEXP '^[A-Z]{3}$'
                                             AND p.provider_amount > 0 AND p.provider_exchange_rate > 0
                                             AND p.provider_amount = ROUND(
                                                 CAST(p.amount AS DECIMAL(32, 12))
                                                     / NULLIF(p.provider_exchange_rate, 0), 2))
                                     ))
                                 )
                           ) AND p.paid_at <= :asOf AND p.amount >= 0
                             AND p.method = o.payment_method AS collection_confirmed
                    FROM customer_orders o
                    LEFT JOIN payments p ON p.order_id = o.id
                    LEFT JOIN refunds_by_payment r ON r.payment_id = p.id
                ), balances AS (
                    SELECT *,
                           CASE WHEN collection_confirmed AND missing_settlement = 0
                                     AND settled BETWEEN 0 AND payment_amount
                                THEN payment_amount - settled ELSE 0 END AS net,
                           payment_method = 'COD' AND status IN ('DELIVERED', 'COMPLETED')
                               AND total_amount > 0 AND collection_confirmed IS NOT TRUE AS cod_awaiting,
                           CASE
                               WHEN collection_confirmed THEN
                                   payment_amount <> total_amount OR missing_settlement = 1
                                   OR settled < 0 OR settled > payment_amount
                                   OR pending + settled > payment_amount
                                   OR payment_status <> recorded_status
                                   OR recorded_status <> CASE
                                       WHEN settled = 0 THEN 'PAID'
                                       WHEN settled = payment_amount THEN 'REFUNDED'
                                       ELSE 'PARTIALLY_REFUNDED' END
                               ELSE paid_at IS NOT NULL OR missing_settlement = 1 OR settled <> 0 OR pending <> 0
                                   OR COALESCE(recorded_status IN ('PAID', 'PARTIALLY_REFUNDED', 'REFUNDED'), FALSE)
                                   OR payment_status IN ('PAID', 'PARTIALLY_REFUNDED', 'REFUNDED')
                                   OR (payment_method = 'ONLINE' AND status IN ('DELIVERED', 'COMPLETED')
                                       AND total_amount > 0)
                           END AS unverified
                    FROM evidence
                ), purchases AS (
                    SELECT *, status = 'COMPLETED' AND payment_amount = total_amount AND net > 0 AS successful
                    FROM balances
                )
            """;

    public Totals summarize(UUID customerId, LocalDateTime asOf) {
        return jdbc.sql("""
                WITH customer_orders AS (
                    SELECT id, status, created_at, total_amount, payment_method, payment_status
                    FROM orders
                    WHERE customer_id = :customerId AND created_at <= :asOf
                      AND replacement_for_order_id IS NULL
                )
                """ + PURCHASE_EVIDENCE + """
                SELECT COUNT(*) AS orders_created,
                       COUNT(CASE WHEN successful THEN 1 END) AS successful_purchases,
                       MAX(CASE WHEN successful THEN created_at END) AS last_purchase_at,
                       COALESCE(SUM(net), 0) AS net_collected,
                       COUNT(CASE WHEN cod_awaiting THEN 1 END) AS orders_awaiting_cod,
                       COALESCE(SUM(CASE WHEN cod_awaiting THEN total_amount END), 0) AS cod_awaiting_amount,
                       COALESCE(SUM(CASE WHEN collection_confirmed THEN pending END), 0) AS pending_refunds,
                       COALESCE(SUM(CASE WHEN status = 'CANCELLED' THEN net END), 0) AS cancelled_unrefunded,
                       COUNT(CASE WHEN unverified THEN 1 END) AS unverified_orders
                FROM purchases
                """)
                .param("customerId", customerId.toString())
                .param("asOf", asOf)
                .query((row, index) -> new Totals(
                        row.getLong("orders_created"),
                        row.getLong("successful_purchases"),
                        row.getObject("last_purchase_at", LocalDateTime.class),
                        row.getBigDecimal("net_collected"),
                        row.getLong("orders_awaiting_cod"),
                        row.getBigDecimal("cod_awaiting_amount"),
                        row.getBigDecimal("pending_refunds"),
                        row.getBigDecimal("cancelled_unrefunded"),
                        row.getLong("unverified_orders")))
                .single();
    }

    public record Totals(
            long ordersCreated,
            long successfulPurchases,
            LocalDateTime lastPurchaseAt,
            BigDecimal netCollected,
            long ordersAwaitingCodCollection,
            BigDecimal codAwaitingCollectionAmount,
            BigDecimal pendingRefundAmount,
            BigDecimal cancelledUnrefundedAmount,
            long unverifiedOrderCount) {}
}
