package com.locnguyen.ecommerce.domains.customer.service;

import com.locnguyen.ecommerce.common.config.MembershipProperties;
import com.locnguyen.ecommerce.domains.customer.model.MembershipProgress;
import com.locnguyen.ecommerce.domains.customer.model.MembershipProgress.Tier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class MembershipPolicy {
    private final MembershipProperties properties;

    public QualifyingRange qualifyingRange(Tier tier) {
        return switch (tier) {
            case BRONZE -> new QualifyingRange(null, properties.silverThreshold());
            case SILVER -> new QualifyingRange(properties.silverThreshold(), properties.goldThreshold());
            case GOLD -> new QualifyingRange(properties.goldThreshold(), properties.diamondThreshold());
            case DIAMOND -> new QualifyingRange(properties.diamondThreshold(), null);
        };
    }

    public MembershipProgress progress(long available, long qualifying) {
        if (qualifying >= properties.diamondThreshold()) {
            return new MembershipProgress(available, qualifying, Tier.DIAMOND, null, 0, 100);
        }
        if (qualifying >= properties.goldThreshold()) {
            return progress(available, qualifying, Tier.GOLD, Tier.DIAMOND,
                    properties.goldThreshold(), properties.diamondThreshold());
        }
        if (qualifying >= properties.silverThreshold()) {
            return progress(available, qualifying, Tier.SILVER, Tier.GOLD,
                    properties.silverThreshold(), properties.goldThreshold());
        }
        return progress(available, qualifying, Tier.BRONZE, Tier.SILVER, 0, properties.silverThreshold());
    }

    private MembershipProgress progress(long available, long qualifying, Tier tier, Tier next,
                                        long threshold, long nextThreshold) {
        int percent = (int) ((qualifying - threshold) * 100 / (nextThreshold - threshold));
        return new MembershipProgress(available, qualifying, tier, next, nextThreshold - qualifying, percent);
    }

    public record QualifyingRange(Long minInclusive, Long maxExclusive) {}
}
