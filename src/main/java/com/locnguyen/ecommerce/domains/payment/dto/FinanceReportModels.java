package com.locnguyen.ecommerce.domains.payment.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class FinanceReportModels {
    private FinanceReportModels() {}
    public enum Method { ALL, COD, ONLINE }
    public enum MetricKey {
        RECORDED_COLLECTED, RECORDED_REFUNDED, NET_RECORDED, ORDER_GROSS,
        CANCELLED_VALUE, OUTSTANDING, COD_AWAITING_COLLECTION, COD_RECONCILIATION
    }
    public enum Coverage { AVAILABLE, PARTIAL, NOT_AVAILABLE }
    public enum Kind { COLLECTION, REFUND, ORDER }
    public record Filter(LocalDate fromDate, LocalDate toDate, Method method, long fromMicros, long toMicros) {}
    // The projected row contains only non-sensitive business references, canonical identity and marker.
    public record Row(Kind kind, String id, String orderCode, String paymentCode, String refundCode,
                      String method, long recordedMicros, String source, String sourceStatus,
                      Map<MetricKey, BigDecimal> amounts, Set<MetricKey> unresolved) {}
    public record Unknown(String method, Set<MetricKey> metrics) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Metric(Coverage coverage, String value, String knownSubtotal, long knownCount,
                         Long missingCount, boolean undatedEvidence, String reason, String basis) {}
    public record Series(LocalDate date, String method, Map<MetricKey, Metric> metrics) {}
    public record Summary(String reportToken, Instant expiresAt, Instant asOf, LocalDate fromDate,
                          LocalDate toDate, Instant fromInclusive, Instant toExclusive, String zone,
                          String currency, String basis, String scope, Method method,
                          Map<MetricKey, Metric> metrics, List<Series> series, List<Series> byMethod) {}
    public record Dataset(Instant asOf, Filter filter, List<Row> rows, List<Unknown> unbucketed) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record DetailRow(Kind kind, String id, String orderCode, String paymentCode, String refundCode,
                            String method, Instant recordedAt, String source, String sourceStatus,
                            String signedAmount, String metricContribution, Coverage coverage) {}
    public record Detail(String reportToken, MetricKey metricKey, Instant asOf, Metric metric,
                         int page, int size, int totalRows, List<DetailRow> rows) {}
    public record Snapshot(String actor, String revision, Summary summary, Dataset dataset) {}
}
