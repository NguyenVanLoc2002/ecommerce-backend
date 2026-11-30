package com.locnguyen.ecommerce.domains.invoice.tax.repository;

import com.locnguyen.ecommerce.domains.invoice.tax.model.TaxInvoiceModels.*;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class TaxInvoiceRepository {
    private final JdbcClient jdbc;

    public void insertExternalRecord(UUID invoiceId, ExternalEvidence evidence, UUID operator) {
        jdbc.sql("""
                    INSERT INTO external_tax_invoice_records
                    (invoice_id,issuer_reference,series,invoice_number,external_reference,issued_at,recorded_at,recorded_by)
                    VALUES (:invoice,:issuer,:series,:number,:external,:issued,UTC_TIMESTAMP(6),:actor)
                    """).param("invoice", invoiceId.toString()).param("issuer", evidence.issuerReference())
                    .param("series", evidence.series()).param("number", evidence.invoiceNumber())
                    .param("external", evidence.externalReference())
                    .param("issued", LocalDateTime.ofInstant(evidence.issuedAt(), ZoneOffset.UTC))
                    .param("actor", operator.toString()).update();
    }

    public Optional<InvoiceReference> findInvoice(UUID id, boolean lock) {
        return jdbc.sql("SELECT id,invoice_code,order_id FROM invoices WHERE id=:invoice" + (lock ? " FOR UPDATE" : ""))
                .param("invoice", id.toString())
                .query((row, index) -> new InvoiceReference(id, row.getString("invoice_code"),
                        UUID.fromString(row.getString("order_id"))))
                .optional();
    }

    public Optional<ExternalRecord> findExternalRecord(UUID id, boolean lock) {
        return jdbc.sql("SELECT * FROM external_tax_invoice_records WHERE invoice_id=:invoice" + (lock ? " FOR UPDATE" : ""))
                .param("invoice", id.toString())
                .query((row, index) -> new ExternalRecord(new ExternalEvidence(row.getString("issuer_reference"),
                        row.getString("series"), row.getString("invoice_number"), row.getString("external_reference"),
                        row.getObject("issued_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)),
                        row.getObject("recorded_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                        UUID.fromString(row.getString("recorded_by"))))
                .optional();
    }
}
