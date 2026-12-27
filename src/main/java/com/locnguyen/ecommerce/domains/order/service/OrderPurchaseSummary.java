package com.locnguyen.ecommerce.domains.order.service;

import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseSummary;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseSummary.Period;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseSummary.Reconciliation;
import com.locnguyen.ecommerce.domains.order.dto.CustomerPurchaseSummary.Status;
import com.locnguyen.ecommerce.domains.order.repository.CustomerPurchaseSummaryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.ZonedDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OrderPurchaseSummary {

    private final CustomerPurchaseSummaryRepository repository;

    public CustomerPurchaseSummary summarize(UUID customerId) {
        ZonedDateTime asOf = ZonedDateTime.now();
        var totals = repository.summarize(customerId, asOf.toLocalDateTime());
        var period = new Period("LIFETIME", asOf.toOffsetDateTime(), asOf.getZone().getId());
        var lastPurchaseAt = totals.lastPurchaseAt() == null ? null
                : totals.lastPurchaseAt().atZone(asOf.getZone()).toOffsetDateTime();
        boolean pending = totals.ordersAwaitingCodCollection() > 0
                || totals.pendingRefundAmount().signum() > 0
                || totals.cancelledUnrefundedAmount().signum() > 0
                || totals.unverifiedOrderCount() > 0;
        var reconciliation = new Reconciliation(
                pending ? Status.PENDING : Status.CLEAR,
                totals.ordersAwaitingCodCollection(), totals.codAwaitingCollectionAmount(),
                totals.pendingRefundAmount(), totals.cancelledUnrefundedAmount(), totals.unverifiedOrderCount());
        return new CustomerPurchaseSummary(customerId, period, "VND", totals.ordersCreated(),
                totals.successfulPurchases(), lastPurchaseAt, totals.netCollected(), reconciliation);
    }
}
