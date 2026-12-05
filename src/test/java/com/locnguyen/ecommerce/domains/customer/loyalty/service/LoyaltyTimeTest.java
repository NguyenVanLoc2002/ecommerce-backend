package com.locnguyen.ecommerce.domains.customer.loyalty.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class LoyaltyTimeTest {
    @Test
    void targetCountsVietnamBusinessDaysAndPreservesLocalTime() {
        var fridayEvening = Instant.parse("2026-12-04T14:30:00Z");
        assertThat(LoyaltyTime.target(fridayEvening)).isEqualTo(Instant.parse("2026-12-09T14:30:00Z"));
    }

    @Test
    void claimDeadlineUsesTheVerifiedReceiptTime() {
        var received = Instant.parse("2026-12-03T18:45:00Z");
        assertThat(LoyaltyTime.claimDeadline(received)).isEqualTo(Instant.parse("2026-12-17T18:45:00Z"));
    }
}
