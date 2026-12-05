package com.locnguyen.ecommerce.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.math.BigDecimal;

@ConfigurationProperties("app.customer-care")
public record CustomerCarePolicy(
        @DefaultValue("v1") String version,
        @DefaultValue("30") int newCustomerDays,
        @DefaultValue("90") int activeDays,
        @DefaultValue("180") int purchaseWindowDays,
        @DefaultValue("3") int frequentPurchases,
        @DefaultValue("3000000") BigDecimal highValueVnd,
        @DefaultValue("90") int repeatObservationDays,
        @DefaultValue("30") int offerObservationDays) {

    public static final int MAX_MONEY_INTEGER_DIGITS = 38;

    public CustomerCarePolicy {
        if (version == null || !version.matches("[a-zA-Z0-9._-]{1,32}") || newCustomerDays < 1
                || activeDays < newCustomerDays || purchaseWindowDays <= activeDays || frequentPurchases < 2
                || highValueVnd == null || highValueVnd.signum() <= 0 || !supportsMoney(highValueVnd)
                || repeatObservationDays < 1 || offerObservationDays < 1) {
            throw new IllegalArgumentException("Invalid customer care policy version, windows or thresholds");
        }
    }

    // Bound the plain decimal representation sent to the database.
    public static boolean supportsMoney(BigDecimal amount) {
        return amount.scale() <= 2 && (long) amount.precision() - amount.scale() <= MAX_MONEY_INTEGER_DIGITS;
    }
}
