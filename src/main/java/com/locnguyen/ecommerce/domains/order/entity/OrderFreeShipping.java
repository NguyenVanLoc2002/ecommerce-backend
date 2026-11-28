package com.locnguyen.ecommerce.domains.order.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.math.BigDecimal;

@Embeddable
public record OrderFreeShipping(
        @Column(name = "free_shipping_revision") Integer policyRevision,
        @Column(name = "free_shipping_threshold", precision = 18, scale = 0) BigDecimal threshold,
        @Column(name = "free_shipping_eligible_amount", precision = 18, scale = 2) BigDecimal eligibleAmount,
        @Column(name = "free_shipping_quoted_fee", precision = 18, scale = 2) BigDecimal quotedFee
) {}
