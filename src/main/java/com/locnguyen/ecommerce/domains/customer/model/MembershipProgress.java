package com.locnguyen.ecommerce.domains.customer.model;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record MembershipProgress(long availablePoints, long qualifyingPoints, Tier tier, Tier nextTier,
                                 long pointsToNextTier, int progressPercent) {
    public enum Tier { BRONZE, SILVER, GOLD, DIAMOND }
}
