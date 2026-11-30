package com.locnguyen.ecommerce.domains.invoice.tax.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.invoice.tax.config.TaxInvoiceSettings;
import com.locnguyen.ecommerce.domains.invoice.tax.model.TaxInvoiceModels.*;
import com.locnguyen.ecommerce.domains.invoice.tax.repository.TaxInvoiceRepository;
import com.locnguyen.ecommerce.domains.order.tax.service.OrderTaxEstimates;
import com.locnguyen.ecommerce.domains.user.service.AdminActorLookup;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(TaxInvoiceSettings.class)
public class TaxInvoiceDocuments {
    private final TaxInvoiceRepository repository;
    private final OrderTaxEstimates snapshots;
    private final TaxInvoiceSettings settings;
    private final AdminActorLookup actors;

    @Transactional(readOnly = true)
    public Preparation preparation(UUID invoiceId) {
        UUID operator = authorized();
        InvoiceReference invoice = invoice(invoiceId, false);
        return new Preparation(invoice, snapshots.getFinal(invoice.orderId()), recorded(invoiceId, false),
                settings.recordingEnabled() && settings.recorders().contains(operator));
    }

    @Transactional
    public ExternalRecord record(UUID invoiceId, ExternalEvidence request) {
        UUID operator = authorized();
        if (!settings.recorders().contains(operator) || !settings.recordingEnabled()) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        ExternalEvidence evidence = request.normalized();
        if (evidence.issuedAt().isAfter(Instant.now())) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Issued time must not be in the future");
        }
        InvoiceReference invoice = invoice(invoiceId, true);
        var existing = recorded(invoiceId, true);
        if (existing != null) {
            if (!existing.evidence().equals(evidence)) {
                throw new AppException(ErrorCode.CONFLICT, "External invoice evidence is already recorded");
            }
            return existing;
        }
        snapshots.getFinal(invoice.orderId());
        try {
            repository.insertExternalRecord(invoiceId, evidence, operator);
        } catch (DuplicateKeyException ex) {
            throw new AppException(ErrorCode.CONFLICT, "External invoice already recorded for this issuer and series");
        }
        return recorded(invoiceId, true);
    }

    @Transactional(readOnly = true)
    public String exportCsv(UUID invoiceId) {
        Preparation data = preparation(invoiceId);
        var amounts = data.snapshot().amounts();
        StringBuilder csv = new StringBuilder("invoice_code,order_id,tax_date,currency,line_key,category,treatment,rate_fraction,gross_before_discount,discount,gross,net,vat\r\n");
        for (var line : amounts.lines()) {
            List<String> values = List.of(data.invoice().invoiceCode(), data.invoice().orderId().toString(),
                    amounts.taxDate().toString(), amounts.currency(), line.lineKey(), line.categoryCode(),
                    line.treatment().name(), line.rateFraction().toPlainString(), line.beforeDiscount().toPlainString(),
                    line.discount().toPlainString(), line.gross().toPlainString(), line.net().toPlainString(),
                    line.vat().toPlainString());
            csv.append(String.join(",", values.stream().map(TaxInvoiceDocuments::csv).toList())).append("\r\n");
        }
        return csv.toString();
    }

    private InvoiceReference invoice(UUID id, boolean lock) {
        return repository.findInvoice(id, lock).orElseThrow(() -> new AppException(ErrorCode.INVOICE_NOT_FOUND));
    }

    private ExternalRecord recorded(UUID id, boolean lock) {
        return repository.findExternalRecord(id, lock).orElse(null);
    }

    private UUID authorized() {
        UUID actor = actors.requireActiveAdmin();
        if (!(settings.readers().contains(actor) || settings.recorders().contains(actor))) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return actor;
    }

    static String csv(String value) {
        String trimmed = value.stripLeading();
        String safe = !trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0)) >= 0 ? "'" + value : value;
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }
}
