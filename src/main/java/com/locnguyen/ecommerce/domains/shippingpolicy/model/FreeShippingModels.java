package com.locnguyen.ecommerce.domains.shippingpolicy.model;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

public final class FreeShippingModels {
    private FreeShippingModels() {}

    public record Policy(boolean enabled, BigDecimal threshold, int revision) {}

    public record Change(@NotNull Boolean enabled, @Positive @Digits(integer = 18, fraction = 0) BigDecimal threshold,
                         @NotNull @Min(0) Integer revision) {}

    public record Progress(boolean enabled, BigDecimal threshold, BigDecimal eligibleAmount,
                           BigDecimal remainingAmount, boolean qualified, String currency, int policyRevision) {}
}
