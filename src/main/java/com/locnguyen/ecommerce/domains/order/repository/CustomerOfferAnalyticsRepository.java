package com.locnguyen.ecommerce.domains.order.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static com.locnguyen.ecommerce.domains.order.repository.CustomerPurchaseSummaryRepository.PURCHASE_EVIDENCE;

@Repository
@RequiredArgsConstructor
public class CustomerOfferAnalyticsRepository {

    private static final String OFFER_USAGE = """
            WITH available_source AS (
                SELECT program_id FROM customer_offer_sources WHERE program_id = :programId AND available
            ), offer_windows AS (
                SELECT g.id, g.customer_id, g.voucher_id, g.received_at, g.revoked_at,
                       LEAST(g.expires_at, TIMESTAMPADD(DAY, :observationDays, g.received_at)) AS ends_at
                FROM available_source s
                JOIN customer_offer_grants g ON g.program_id = s.program_id
                JOIN customers c ON c.id = g.customer_id AND NOT c.is_deleted
                JOIN users u ON u.id = c.user_id AND NOT u.is_deleted
                WHERE g.received_at IS NOT NULL AND g.received_at <= :asOfUtc
                  AND (:receiptFrom IS NULL OR g.received_at >= :receiptFrom)
                  AND (:receiptTo IS NULL OR g.received_at < :receiptTo)
            ), mature_windows AS (
                SELECT * FROM offer_windows WHERE ends_at <= :asOfUtc
            ), attribution AS (
                SELECT DISTINCT w.customer_id, o.id AS order_id
                FROM mature_windows w
                JOIN voucher_usages v ON v.voucher_id = w.voucher_id AND v.customer_id = w.customer_id
                JOIN orders o ON o.id = v.order_id AND o.customer_id = w.customer_id
                WHERE o.replacement_for_order_id IS NULL
                  AND CONVERT_TZ(o.created_at, :storageZone, '+00:00') >= w.received_at
                  AND CONVERT_TZ(o.created_at, :storageZone, '+00:00') < w.ends_at
                  AND (w.revoked_at IS NULL OR CONVERT_TZ(o.created_at, :storageZone, '+00:00') < w.revoked_at)
            ), customer_orders AS (
                SELECT o.id, o.customer_id, o.status, o.created_at, o.total_amount, o.payment_method, o.payment_status
                FROM attribution a JOIN orders o ON o.id = a.order_id
            )
            """ + PURCHASE_EVIDENCE + """
            , reconciled AS (
                SELECT COUNT(DISTINCT CASE WHEN successful AND unverified IS NOT TRUE THEN customer_id END) AS numerator,
                       COALESCE(MAX(cod_awaiting OR unverified OR (collection_confirmed AND pending > 0)
                           OR (status = 'CANCELLED' AND net > 0)), 0) AS pending_reconciliation
                FROM purchases
            )
            SELECT r.numerator, r.pending_reconciliation,
                   (SELECT COUNT(DISTINCT customer_id) FROM mature_windows) AS denominator,
                   (SELECT COUNT(DISTINCT customer_id) FROM offer_windows WHERE ends_at > :asOfUtc) AS observing
            FROM available_source CROSS JOIN reconciled r
            """;

    private final JdbcClient jdbc;

    public Optional<Totals> report(UUID programId, LocalDateTime asOf, LocalDateTime asOfUtc,
                                   String storageZone, int observationDays,
                                   LocalDateTime receiptFrom, LocalDateTime receiptTo) {
        return jdbc.sql(OFFER_USAGE)
                .param("programId", programId.toString())
                .param("asOf", asOf)
                .param("asOfUtc", asOfUtc)
                .param("storageZone", storageZone)
                .param("observationDays", observationDays)
                .param("receiptFrom", receiptFrom).param("receiptTo", receiptTo)
                .query((row, index) -> new Totals(row.getLong("numerator"), row.getLong("denominator"),
                        row.getLong("observing"), row.getBoolean("pending_reconciliation"))).optional();
    }

    public record Totals(long numerator, long denominator, long observing, boolean pending) {}
}
