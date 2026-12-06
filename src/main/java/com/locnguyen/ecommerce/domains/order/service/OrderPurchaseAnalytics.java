package com.locnguyen.ecommerce.domains.order.service;

import com.locnguyen.ecommerce.common.config.CustomerCarePolicy;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.DataStatus;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.Filter;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.Metadata;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.MonthCohort;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.OfferUsageReport;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.Reason;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.RepeatPurchaseReport;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.RepeatRate;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.ReportPeriod;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.SegmentCustomer;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.SegmentPage;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.Thresholds;
import com.locnguyen.ecommerce.domains.order.repository.CustomerOfferAnalyticsRepository;
import com.locnguyen.ecommerce.domains.order.repository.CustomerPurchaseAnalyticsRepository;
import com.locnguyen.ecommerce.domains.order.repository.CustomerPurchaseAnalyticsRepository.CohortRow;
import com.locnguyen.ecommerce.domains.order.repository.CustomerPurchaseAnalyticsRepository.SegmentRow;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OrderPurchaseAnalytics {

    private static final ZoneId REPORT_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final CustomerPurchaseAnalyticsRepository repository;
    private final CustomerOfferAnalyticsRepository offerRepository;
    private final CustomerCarePolicy policy;

    public static LocalDateTime startOfReportDay(LocalDate day) {
        return day == null ? null : storedTime(day.atStartOfDay(REPORT_ZONE));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SegmentPage segments(Filter filter) {
        ZonedDateTime now = ZonedDateTime.now(REPORT_ZONE);
        ZonedDateTime windowStart = now.minusDays(policy.purchaseWindowDays());
        var rows = repository.segments(filter, storedTime(now), storedTime(windowStart),
                now.toLocalDate(), storageZone(now), policy);
        var page = new PageImpl<>(rows.rows().stream().map(this::toCustomer).toList(),
                PageRequest.of(filter.page(), filter.size()), rows.total());
        var thresholds = new Thresholds(policy.newCustomerDays(), policy.activeDays(), policy.purchaseWindowDays(),
                policy.frequentPurchases(), policy.highValueVnd());
        return new SegmentPage(metadata(now), windowStart.toOffsetDateTime(), thresholds, PagedResponse.of(page));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RepeatPurchaseReport repeatPurchases(ReportPeriod period) {
        ZonedDateTime now = ZonedDateTime.now(REPORT_ZONE);
        String storageZone = storageZone(now);
        LocalDateTime asOf = storedTime(now);
        LocalDate until = period.to().isAfter(now.toLocalDate()) ? now.toLocalDate().plusDays(1) : period.to();
        LocalDateTime potentialUntil = startOfReportDay(until.plusDays(policy.repeatObservationDays()));
        var result = repository.cohorts(asOf, now.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime(),
                startOfReportDay(period.from()), startOfReportDay(period.to()), potentialUntil,
                storageZone, policy.repeatObservationDays());
        var rows = result.rows();
        var months = rows.stream().map(row -> new MonthCohort(row.month(),
                rate(row.numerator(), row.denominator(), row.observing(), row.pending()))).toList();
        long numerator = rows.stream().mapToLong(CohortRow::numerator).sum();
        long denominator = rows.stream().mapToLong(CohortRow::denominator).sum();
        long observing = rows.stream().mapToLong(CohortRow::observing).sum();
        boolean pending = rows.stream().anyMatch(CohortRow::pending)
                || result.pending();
        return new RepeatPurchaseReport(metadata(now), period, policy.repeatObservationDays(),
                rate(numerator, denominator, observing, pending), months);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OfferUsageReport offerUsage(UUID programId, ReportPeriod receiptPeriod) {
        ZonedDateTime now = ZonedDateTime.now(REPORT_ZONE);
        int observationDays = policy.offerObservationDays();
        return offerRepository.report(programId, storedTime(now), now.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime(),
                        storageZone(now), observationDays, utcStartOfReportDay(receiptPeriod == null ? null : receiptPeriod.from()),
                        utcStartOfReportDay(receiptPeriod == null ? null : receiptPeriod.to()))
                .map(totals -> {
                    var rate = rate(totals.numerator(), totals.denominator(), totals.observing(), totals.pending());
                    return new OfferUsageReport(metadata(now), programId, observationDays, rate.dataStatus(),
                            rate.numerator(), rate.denominator(), rate.ratePercent());
                })
                .orElseGet(() -> new OfferUsageReport(metadata(now), programId, observationDays,
                        DataStatus.DATA_UNAVAILABLE, null, null, null));
    }

    private static LocalDateTime utcStartOfReportDay(LocalDate day) {
        return day == null ? null
                : day.atStartOfDay(REPORT_ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private SegmentCustomer toCustomer(SegmentRow row) {
        Reason reason = switch (row.segment()) {
            case NO_PURCHASE -> Reason.NO_CONFIRMED_PURCHASE;
            case NEW_CUSTOMER -> Reason.FIRST_PURCHASE_RECENT;
            case FREQUENT -> Reason.FREQUENCY_AND_RECENCY_MET;
            case ACTIVE -> Reason.RECENT_PURCHASE;
            case AT_RISK -> Reason.PURCHASE_OUTSIDE_ACTIVE_WINDOW;
            case DORMANT -> Reason.PURCHASE_OUTSIDE_RECENT_WINDOW;
        };
        OffsetDateTime lastPurchaseAt = row.lastPurchaseAt() == null ? null : row.lastPurchaseAt()
                .atZone(ZoneId.systemDefault()).withZoneSameInstant(REPORT_ZONE).toOffsetDateTime();
        return new SegmentCustomer(row.id(), row.segment(), reason, row.highValue() ? List.of("HIGH_VALUE") : List.of(),
                row.lifetimePurchases(), lastPurchaseAt, row.daysSince(), row.netLifetime(),
                row.windowPurchases(), row.netInWindow(),
                row.pending() ? DataStatus.PENDING_RECONCILIATION : DataStatus.COMPLETE);
    }

    private RepeatRate rate(long numerator, long denominator, long observing, boolean pending) {
        BigDecimal percent = denominator == 0 ? null : BigDecimal.valueOf(numerator).movePointRight(2)
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
        DataStatus status = DataStatus.COMPLETE;
        if (pending) {
            status = DataStatus.PENDING_RECONCILIATION;
        } else if (observing > 0) {
            status = DataStatus.OBSERVATION_IN_PROGRESS;
        } else if (denominator == 0) {
            status = DataStatus.NO_ELIGIBLE_CUSTOMERS;
        }
        return new RepeatRate(numerator, denominator, observing, percent, status);
    }

    private Metadata metadata(ZonedDateTime now) {
        return new Metadata(now.toOffsetDateTime(), REPORT_ZONE.getId(), policy.version(), "VND");
    }

    private String storageZone(ZonedDateTime now) {
        ZoneId storageZone = ZoneId.systemDefault();
        if (storageZone.getRules().isFixedOffset()) {
            return now.withZoneSameInstant(storageZone).format(DateTimeFormatter.ofPattern("xxx"));
        }
        if (!repository.canConvertTimeZone(storageZone.getId())) {
            throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR, "Database timezone data is required for customer reporting");
        }
        return storageZone.getId();
    }

    private static LocalDateTime storedTime(ZonedDateTime time) {
        return time.withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
    }
}
