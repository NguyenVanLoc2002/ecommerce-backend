package com.locnguyen.ecommerce.domains.invoice.tax.model;

import com.locnguyen.ecommerce.domains.order.tax.model.OrderTaxSnapshots.FinalSnapshot;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class TaxInvoiceModels {
    private TaxInvoiceModels() {}

    public record InvoiceReference(UUID invoiceId, String invoiceCode, UUID orderId) {}

    public record ExternalEvidence(@NotBlank @Size(max = 100) String issuerReference,
                                   @NotBlank @Size(max = 40) String series,
                                   @NotBlank @Size(max = 80) String invoiceNumber,
                                   @NotBlank @Size(max = 160) String externalReference,
                                   @NotNull Instant issuedAt) {
        public ExternalEvidence normalized() {
            return new ExternalEvidence(issuerReference.strip(), series.strip(), invoiceNumber.strip(),
                    externalReference.strip(), issuedAt.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        }
    }

    public record ExternalRecord(ExternalEvidence evidence, Instant recordedAt, UUID recordedBy) {}

    public record Preparation(InvoiceReference invoice, FinalSnapshot snapshot,
                              ExternalRecord externalRecord, boolean canRecord) {}
}
