package com.locnguyen.ecommerce.domains.customer.loyalty.service;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

public final class LoyaltyTime {
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    public static final Duration REVIEW_DELAY = Duration.ofDays(7);

    private LoyaltyTime() {}

    public static Instant target(Instant acceptedAt) {
        var local = acceptedAt.atZone(VIETNAM);
        for (int days = 0; days < 3;) {
            local = local.plusDays(1);
            if (local.getDayOfWeek() != DayOfWeek.SATURDAY && local.getDayOfWeek() != DayOfWeek.SUNDAY) {
                days++;
            }
        }
        return local.toInstant();
    }

    public static Instant claimDeadline(Instant receivedAt) {
        return receivedAt.atZone(VIETNAM).plusDays(14).toInstant();
    }
}
