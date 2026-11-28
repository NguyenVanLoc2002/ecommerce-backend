package com.locnguyen.ecommerce.domains.invoice.tax.config;

import java.util.Set;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.tax.invoices")
public record TaxInvoiceSettings(boolean recordingEnabled, Set<UUID> readers, Set<UUID> recorders) {
    public TaxInvoiceSettings {
        readers = readers == null ? Set.of() : Set.copyOf(readers);
        recorders = recorders == null ? Set.of() : Set.copyOf(recorders);
    }
}
