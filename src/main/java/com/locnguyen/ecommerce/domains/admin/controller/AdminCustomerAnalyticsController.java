package com.locnguyen.ecommerce.domains.admin.controller;

import com.locnguyen.ecommerce.common.config.CustomerCarePolicy;
import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.domains.customer.model.MembershipProgress.Tier;
import com.locnguyen.ecommerce.domains.customer.service.MembershipPolicy;
import com.locnguyen.ecommerce.domains.customer.service.MembershipPolicy.QualifyingRange;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.Direction;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.Filter;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.OfferUsageReport;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.PeriodType;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.RepeatPurchaseReport;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.ReportPeriod;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.Segment;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.SegmentPage;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseAnalytics.SortKey;
import com.locnguyen.ecommerce.domains.order.service.OrderPurchaseAnalytics;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping(AppConstants.API_V1 + "/admin/customers/analytics")
@RequiredArgsConstructor
@PreAuthorize("denyAll()")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Admin - Customer Analytics")
@Validated
public class AdminCustomerAnalyticsController {

    private final OrderPurchaseAnalytics analytics;
    private final MembershipPolicy membershipPolicy;

    @GetMapping("/segments")
    @PreAuthorize("hasAuthority('permission:customer.read')")
    @Operation(summary = "List customer segments and the purchase evidence for each classification")
    public ResponseEntity<ApiResponse<SegmentPage>> segments(
            @RequestParam(required = false) Segment segment,
            @RequestParam(required = false) Boolean highValue,
            @RequestParam(required = false) Tier tier,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate lastPurchaseFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate lastPurchaseTo,
            @RequestParam(required = false) @PositiveOrZero Long minSuccessfulPurchases,
            @RequestParam(required = false) @PositiveOrZero Long maxSuccessfulPurchases,
            @RequestParam(required = false) @PositiveOrZero BigDecimal minNetCollected,
            @RequestParam(required = false) @PositiveOrZero BigDecimal maxNetCollected,
            @RequestParam(defaultValue = "CUSTOMER_CREATED_AT") SortKey sortBy,
            @RequestParam(defaultValue = "DESC") Direction direction,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(AppConstants.MAX_PAGE_SIZE) int size) {
        validateBounds(lastPurchaseFrom, lastPurchaseTo, minSuccessfulPurchases, maxSuccessfulPurchases,
                minNetCollected, maxNetCollected);
        var bounds = tier == null ? new QualifyingRange(null, null) : membershipPolicy.qualifyingRange(tier);
        var filter = new Filter(segment, highValue, OrderPurchaseAnalytics.startOfReportDay(lastPurchaseFrom),
                OrderPurchaseAnalytics.startOfReportDay(lastPurchaseTo), minSuccessfulPurchases, maxSuccessfulPurchases,
                minNetCollected, maxNetCollected, sortBy, direction, page, size, bounds.minInclusive(), bounds.maxExclusive());
        return privateResponse(analytics.segments(filter));
    }

    @GetMapping("/repeat-purchases")
    @PreAuthorize("hasAuthority('permission:customer.read')")
    @Operation(summary = "Report mature and still-observing first-purchase cohorts")
    public ResponseEntity<ApiResponse<RepeatPurchaseReport>> repeatPurchases(
            @RequestParam PeriodType period,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return privateResponse(analytics.repeatPurchases(reportPeriod(period, from, to)));
    }

    private ReportPeriod reportPeriod(PeriodType period, LocalDate from, LocalDate to) {
        if (period == null || from == null) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Supply both period and from");
        }
        validateDate(from);
        validateDate(to);
        if (period != PeriodType.CUSTOM && (to != null || from.getDayOfMonth() != 1
                || (period == PeriodType.QUARTER && (from.getMonthValue() - 1) % 3 != 0))) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Use the first day of the selected month or quarter without to");
        }
        LocalDate end = switch (period) {
            case MONTH -> from.plusMonths(1);
            case QUARTER -> from.plusMonths(3);
            case CUSTOM -> to;
        };
        if (end == null || !end.isAfter(from)) {
            throw new AppException(ErrorCode.BAD_REQUEST, "The report requires a non-empty date range");
        }
        validateDate(end);
        return new ReportPeriod(period, from, end);
    }

    @GetMapping("/offer-usage")
    @PreAuthorize("hasAuthority('permission:customer.read')")
    @Operation(summary = "Report the availability of the received-to-used rate for a promotion program")
    public ResponseEntity<ApiResponse<OfferUsageReport>> offerUsage(
            @RequestParam UUID programId,
            @RequestParam(required = false) PeriodType period,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        ReportPeriod receiptPeriod = period == null && from == null && to == null ? null : reportPeriod(period, from, to);
        return privateResponse(analytics.offerUsage(programId, receiptPeriod));
    }

    private void validateBounds(LocalDate from, LocalDate to, Long minPurchases, Long maxPurchases,
                                BigDecimal minNet, BigDecimal maxNet) {
        validateDate(from);
        validateDate(to);
        validateMoney(minNet);
        validateMoney(maxNet);
        if ((from != null && to != null && !to.isAfter(from))
                || (minPurchases != null && maxPurchases != null && minPurchases > maxPurchases)
                || (minNet != null && maxNet != null && minNet.compareTo(maxNet) > 0)) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Invalid purchase filter range");
        }
    }

    private void validateMoney(BigDecimal amount) {
        if (amount != null && !CustomerCarePolicy.supportsMoney(amount)) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Amount must have at most 38 integer digits and 2 decimal places");
        }
    }

    private void validateDate(LocalDate day) {
        if (day != null && (day.getYear() < 1000 || day.getYear() > 9999)) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Date is outside the supported database range");
        }
    }

    private <T> ResponseEntity<ApiResponse<T>> privateResponse(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(data));
    }
}
