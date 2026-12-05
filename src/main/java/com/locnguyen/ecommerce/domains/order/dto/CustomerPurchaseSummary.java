package com.locnguyen.ecommerce.domains.order.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record CustomerPurchaseSummary(
        UUID customerId,
        Period period,
        String currency,
        long ordersCreated,
        long successfulPurchases,
        OffsetDateTime lastPurchaseAt,
        BigDecimal netCollected,
        Reconciliation reconciliation) {

    public record Period(String type, OffsetDateTime asOf, String timeZone) {}

    public record Reconciliation(
            Status status,
            long ordersAwaitingCodCollection,
            BigDecimal codAwaitingCollectionAmount,
            BigDecimal pendingRefundAmount,
            BigDecimal cancelledUnrefundedAmount,
            long unverifiedOrderCount) {}

    public enum Status { CLEAR, PENDING }
}
