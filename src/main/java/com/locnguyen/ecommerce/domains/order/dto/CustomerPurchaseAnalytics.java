package com.locnguyen.ecommerce.domains.order.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.locnguyen.ecommerce.common.response.PagedResponse;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class CustomerPurchaseAnalytics {

    private CustomerPurchaseAnalytics() {}

    public enum Segment { NO_PURCHASE, NEW_CUSTOMER, FREQUENT, ACTIVE, AT_RISK, DORMANT }

    public enum Reason {
        NO_CONFIRMED_PURCHASE, FIRST_PURCHASE_RECENT, FREQUENCY_AND_RECENCY_MET,
        RECENT_PURCHASE, PURCHASE_OUTSIDE_ACTIVE_WINDOW, PURCHASE_OUTSIDE_RECENT_WINDOW
    }

    public enum SortKey { CUSTOMER_CREATED_AT, LAST_PURCHASE_AT, SUCCESSFUL_PURCHASES, NET_COLLECTED }

    public enum Direction { ASC, DESC }

    public enum PeriodType { MONTH, QUARTER, CUSTOM }

    public enum DataStatus { COMPLETE, PENDING_RECONCILIATION, OBSERVATION_IN_PROGRESS, NO_ELIGIBLE_CUSTOMERS, DATA_UNAVAILABLE }

    public record Filter(Segment segment, Boolean highValue, LocalDateTime lastPurchaseFrom, LocalDateTime lastPurchaseTo,
                         Long minSuccessfulPurchases, Long maxSuccessfulPurchases,
                         BigDecimal minNetCollected, BigDecimal maxNetCollected, SortKey sortBy, Direction direction,
                         int page, int size, Long minQualifyingPoints, Long maxQualifyingPoints) {}

    public record Metadata(OffsetDateTime calculatedAt, String timeZone, String policyVersion, String currency) {}

    public record Thresholds(int newCustomerDays, int activeDays, int purchaseWindowDays,
                             int frequentPurchases, BigDecimal highValueVnd) {}

    public record SegmentPage(Metadata metadata, OffsetDateTime windowStart, Thresholds thresholds,
                              PagedResponse<SegmentCustomer> customers) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record SegmentCustomer(UUID customerId, Segment segment, Reason reason, List<String> labels,
                                  long successfulPurchasesLifetime, OffsetDateTime lastPurchaseAt,
                                  Long daysSinceLastPurchase, BigDecimal netCollectedLifetime,
                                  long successfulPurchasesInWindow, BigDecimal netCollectedInWindow,
                                  DataStatus dataStatus) {}

    public record ReportPeriod(PeriodType type, LocalDate from, LocalDate to) {}

    public record RepeatPurchaseReport(Metadata metadata, ReportPeriod period, int observationDays,
                                       RepeatRate total, List<MonthCohort> cohorts) {}

    public record MonthCohort(String month, RepeatRate result) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record RepeatRate(long numerator, long denominator, long observing, BigDecimal ratePercent,
                             DataStatus dataStatus) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record OfferUsageReport(Metadata metadata, UUID programId, int observationDays, DataStatus dataStatus,
                                   Long numerator, Long denominator, BigDecimal ratePercent) {}
}
