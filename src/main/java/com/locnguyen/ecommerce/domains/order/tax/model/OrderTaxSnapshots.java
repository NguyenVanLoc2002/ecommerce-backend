package com.locnguyen.ecommerce.domains.order.tax.model;

import com.locnguyen.ecommerce.domains.order.tax.calculator.InclusiveVatCalculator.Treatment;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class OrderTaxSnapshots {
    private OrderTaxSnapshots() {}

    public record Estimate(Instant recordedAt, LocalDate taxDate, String currency, BigDecimal gross, BigDecimal net, BigDecimal vat,
                           List<SnapshotLine> lines) {}

    public record SnapshotLine(String lineKey, String categoryCode, int scheduleRevision,
                               LocalDate rateEffectiveFrom, Treatment treatment, BigDecimal rateFraction,
                               BigDecimal beforeDiscount, BigDecimal discount, BigDecimal gross,
                               BigDecimal net, BigDecimal vat) {}

    public record TransferEvidence(UUID eventId, Instant transferredAt, String reference) {}

    public record FinalSnapshot(TransferEvidence evidence, Estimate amounts) {}
}
