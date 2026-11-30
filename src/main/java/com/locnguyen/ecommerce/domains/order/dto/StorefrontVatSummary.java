package com.locnguyen.ecommerce.domains.order.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record StorefrontVatSummary(Kind kind, BigDecimal rateFraction) {
    public enum Kind {
        INCLUDED_SINGLE_RATE,
        INCLUDED_MULTIPLE_RATES,
        NOT_TAXABLE
    }
}
