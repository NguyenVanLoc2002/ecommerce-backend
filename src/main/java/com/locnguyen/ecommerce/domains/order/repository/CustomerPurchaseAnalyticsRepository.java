package com.locnguyen.ecommerce.domains.order.repository;

import com.locnguyen.ecommerce.common.config.CustomerCarePolicy;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.Filter;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.Segment;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.locnguyen.ecommerce.domains.order.repository.CustomerPurchaseSummaryRepository.PURCHASE_EVIDENCE;

@Repository
@RequiredArgsConstructor
public class CustomerPurchaseAnalyticsRepository {

    private static final String ELIGIBLE_PROFILES = """
            WITH eligible_profiles AS (
                SELECT c.id, c.created_at
                FROM customers c
                JOIN users u ON u.id = c.user_id
                WHERE c.is_deleted = FALSE AND u.is_deleted = FALSE
                  AND (:minQualifying IS NULL OR c.qualifying_points >= :minQualifying)
                  AND (:maxQualifying IS NULL OR c.qualifying_points < :maxQualifying)
            ), customer_orders AS (
                SELECT o.id, o.customer_id, o.status, o.created_at, o.total_amount, o.payment_method, o.payment_status
                FROM orders o
                JOIN eligible_profiles c ON c.id = o.customer_id
                WHERE o.created_at < :orderLimit AND o.replacement_for_order_id IS NULL
            )
            """ + PURCHASE_EVIDENCE + """
            , recognized_orders AS (
                SELECT *,
                       successful AND unverified IS NOT TRUE AS recognized,
                       cod_awaiting OR unverified OR (collection_confirmed AND pending > 0)
                           OR (status = 'CANCELLED' AND net > 0) AS needs_reconciliation
                FROM purchases
            )
            """;

    private static final String SEGMENTS = ELIGIBLE_PROFILES + """
            , customer_totals AS (
                SELECT customer_id,
                       COUNT(CASE WHEN recognized THEN 1 END) AS purchases_lifetime,
                       MAX(CASE WHEN recognized THEN created_at END) AS last_purchase_at,
                       SUM(net) AS net_lifetime,
                       COUNT(CASE WHEN recognized AND created_at >= :windowStart THEN 1 END) AS purchases_in_window,
                       SUM(CASE WHEN created_at >= :windowStart THEN net ELSE 0 END) AS net_in_window,
                       MAX(CASE WHEN needs_reconciliation THEN 1 ELSE 0 END) AS pending_reconciliation
                FROM recognized_orders
                GROUP BY customer_id
            ), facts AS (
                SELECT c.id, c.created_at, t.last_purchase_at,
                       DATEDIFF(:reportDate, CONVERT_TZ(t.last_purchase_at, :storageZone, '+07:00')) AS days_since,
                       COALESCE(t.purchases_lifetime, 0) AS purchases_lifetime,
                       COALESCE(t.net_lifetime, 0) AS net_lifetime,
                       COALESCE(t.purchases_in_window, 0) AS purchases_in_window,
                       COALESCE(t.net_in_window, 0) AS net_in_window,
                       COALESCE(t.pending_reconciliation, 0) AS pending_reconciliation
                FROM eligible_profiles c LEFT JOIN customer_totals t ON t.customer_id = c.id
            ), classified AS (
                SELECT *,
                       CASE
                           WHEN purchases_lifetime = 0 THEN 'NO_PURCHASE'
                           WHEN purchases_lifetime = 1 AND days_since <= :newDays THEN 'NEW_CUSTOMER'
                           WHEN purchases_in_window >= :frequentPurchases AND days_since <= :activeDays THEN 'FREQUENT'
                           WHEN days_since <= :activeDays THEN 'ACTIVE'
                           WHEN days_since <= :windowDays THEN 'AT_RISK'
                           ELSE 'DORMANT'
                       END AS segment,
                       net_in_window >= :highValueVnd AS high_value
                FROM facts
            ), filtered AS (
                SELECT * FROM classified
                WHERE (:segment IS NULL OR segment = :segment)
                  AND (:highValue IS NULL OR high_value = :highValue)
                  AND (:lastFrom IS NULL OR last_purchase_at >= :lastFrom)
                  AND (:lastTo IS NULL OR last_purchase_at < :lastTo)
                  AND (:minPurchases IS NULL OR purchases_in_window >= :minPurchases)
                  AND (:maxPurchases IS NULL OR purchases_in_window <= :maxPurchases)
                  AND (:minNet IS NULL OR net_in_window >= :minNet)
                  AND (:maxNet IS NULL OR net_in_window <= :maxNet)
            )
            """;

    private static final String COHORTS = ELIGIBLE_PROFILES + """
            , purchase_sequence AS (
                SELECT customer_id, created_at,
                       ROW_NUMBER() OVER (PARTITION BY customer_id ORDER BY created_at, id) AS purchase_number,
                       LEAD(created_at) OVER (PARTITION BY customer_id ORDER BY created_at, id) AS second_purchase_at
                FROM recognized_orders
                WHERE recognized
            ), windows AS (
                SELECT customer_id, created_at AS first_purchase_at,
                       CONVERT_TZ(second_purchase_at, :storageZone, '+00:00') AS second_purchase_utc,
                       TIMESTAMPADD(DAY, :observationDays, CONVERT_TZ(created_at, :storageZone, '+00:00')) AS ends_at_utc
                FROM purchase_sequence
                WHERE purchase_number = 1 AND created_at >= :from AND created_at < :to
            ), reconciliation_by_customer AS (
                SELECT customer_id, MIN(created_at) AS first_pending_at
                FROM recognized_orders
                WHERE needs_reconciliation
                GROUP BY customer_id
            ), observations AS (
                SELECT w.*,
                       DATE_FORMAT(CONVERT_TZ(first_purchase_at, :storageZone, '+07:00'), '%Y-%m') AS cohort_month,
                       CONVERT_TZ(r.first_pending_at, :storageZone, '+00:00') < w.ends_at_utc AS pending_reconciliation
                FROM windows w
                LEFT JOIN reconciliation_by_customer r ON r.customer_id = w.customer_id
            ), cohort_totals AS (
                SELECT cohort_month,
                       COUNT(CASE WHEN ends_at_utc <= :asOfUtc AND second_purchase_utc < ends_at_utc THEN 1 END) AS numerator,
                       COUNT(CASE WHEN ends_at_utc <= :asOfUtc THEN 1 END) AS denominator,
                       COUNT(CASE WHEN ends_at_utc > :asOfUtc THEN 1 END) AS observing,
                       MAX(pending_reconciliation) AS pending_reconciliation
                FROM observations
                GROUP BY cohort_month
            ), unresolved AS (
                SELECT EXISTS (
                    SELECT 1 FROM reconciliation_by_customer r
                    LEFT JOIN purchase_sequence p ON p.customer_id = r.customer_id AND p.purchase_number = 1
                    WHERE r.first_pending_at < :to AND (p.created_at IS NULL OR p.created_at >= :from)
                ) AS has_unassigned_pending
            )
            SELECT cohort_totals.*, unresolved.has_unassigned_pending
            FROM unresolved LEFT JOIN cohort_totals ON TRUE
            ORDER BY cohort_month
            """;

    private final JdbcClient jdbc;

    public SegmentRows segments(Filter filter, LocalDateTime asOf, LocalDateTime windowStart,
                                LocalDate reportDate, String storageZone, CustomerCarePolicy policy) {
        String sortColumn = switch (filter.sortBy()) {
            case CUSTOMER_CREATED_AT -> "created_at";
            case LAST_PURCHASE_AT -> "(last_purchase_at IS NULL) ASC, last_purchase_at";
            case SUCCESSFUL_PURCHASES -> "purchases_in_window";
            case NET_COLLECTED -> "net_in_window";
        };
        String query = SEGMENTS + "SELECT *, COUNT(*) OVER () AS total_rows FROM filtered ORDER BY "
                + sortColumn + " " + filter.direction().name() + ", id ASC LIMIT :limit OFFSET :offset";
        List<SegmentRow> rows = segmentsQuery(query, filter, asOf, windowStart, reportDate, storageZone, policy)
                .param("limit", filter.size())
                .param("offset", (long) filter.page() * filter.size())
                .query((rs, index) -> new SegmentRow(
                        UUID.fromString(rs.getString("id")), Segment.valueOf(rs.getString("segment")),
                        rs.getBoolean("high_value"), rs.getLong("purchases_lifetime"),
                        rs.getObject("last_purchase_at", LocalDateTime.class), rs.getObject("days_since", Long.class),
                        rs.getBigDecimal("net_lifetime"), rs.getLong("purchases_in_window"),
                        rs.getBigDecimal("net_in_window"), rs.getBoolean("pending_reconciliation"),
                        rs.getLong("total_rows")))
                .list();
        if (!rows.isEmpty()) {
            return new SegmentRows(rows, rows.get(0).totalRows());
        }
        long total = filter.page() == 0 ? 0 : segmentsQuery(SEGMENTS + "SELECT COUNT(*) FROM filtered",
                filter, asOf, windowStart, reportDate, storageZone, policy).query(Long.class).single();
        return new SegmentRows(rows, total);
    }

    private JdbcClient.StatementSpec segmentsQuery(String query, Filter filter, LocalDateTime asOf,
            LocalDateTime windowStart, LocalDate reportDate, String storageZone, CustomerCarePolicy policy) {
        return baseQuery(query, asOf, asOf, filter.minQualifyingPoints(), filter.maxQualifyingPoints())
                .param("windowStart", windowStart)
                .param("reportDate", reportDate)
                .param("storageZone", storageZone)
                .param("newDays", policy.newCustomerDays())
                .param("activeDays", policy.activeDays())
                .param("windowDays", policy.purchaseWindowDays())
                .param("frequentPurchases", policy.frequentPurchases())
                .param("highValueVnd", policy.highValueVnd())
                .param("segment", filter.segment() == null ? null : filter.segment().name())
                .param("highValue", filter.highValue())
                .param("lastFrom", filter.lastPurchaseFrom())
                .param("lastTo", filter.lastPurchaseTo())
                .param("minPurchases", filter.minSuccessfulPurchases())
                .param("maxPurchases", filter.maxSuccessfulPurchases())
                .param("minNet", filter.minNetCollected())
                .param("maxNet", filter.maxNetCollected());
    }

    public CohortRows cohorts(LocalDateTime asOf, LocalDateTime asOfUtc, LocalDateTime from,
                              LocalDateTime to, LocalDateTime potentialUntil, String storageZone, int observationDays) {
        LocalDateTime orderLimit = asOf.isBefore(potentialUntil) ? asOf : potentialUntil;
        return baseQuery(COHORTS, asOf, orderLimit, null, null)
                .param("asOfUtc", asOfUtc)
                .param("from", from)
                .param("to", to)
                .param("storageZone", storageZone)
                .param("observationDays", observationDays)
                .query(rs -> {
                    List<CohortRow> rows = new ArrayList<>();
                    boolean pending = false;
                    while (rs.next()) {
                        pending |= rs.getBoolean("has_unassigned_pending");
                        String month = rs.getString("cohort_month");
                        if (month != null) {
                            rows.add(new CohortRow(month, rs.getLong("numerator"), rs.getLong("denominator"),
                                    rs.getLong("observing"), rs.getBoolean("pending_reconciliation")));
                        }
                    }
                    return new CohortRows(rows, pending);
                });
    }

    public boolean canConvertTimeZone(String storageZone) {
        return jdbc.sql("SELECT CONVERT_TZ('2026-01-01 00:00:00', :zone, '+07:00') IS NOT NULL")
                .param("zone", storageZone).query(Boolean.class).single();
    }

    private JdbcClient.StatementSpec baseQuery(String query, LocalDateTime asOf, LocalDateTime orderLimit,
                                               Long minQualifying, Long maxQualifying) {
        return jdbc.sql(query)
                .param("asOf", asOf)
                .param("orderLimit", orderLimit)
                .param("minQualifying", minQualifying)
                .param("maxQualifying", maxQualifying);
    }

    public record SegmentRows(List<SegmentRow> rows, long total) {}

    public record SegmentRow(UUID id, Segment segment, boolean highValue, long lifetimePurchases,
                             LocalDateTime lastPurchaseAt, Long daysSince, BigDecimal netLifetime,
                             long windowPurchases, BigDecimal netInWindow, boolean pending, long totalRows) {}

    public record CohortRow(String month, long numerator, long denominator, long observing, boolean pending) {}

    public record CohortRows(List<CohortRow> rows, boolean pending) {}
}
