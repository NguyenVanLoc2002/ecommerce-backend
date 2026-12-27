package com.locnguyen.ecommerce.common.config;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.membership")
public record MembershipProperties(
        LocalDateTime effectiveAt,
        @DefaultValue("v1") String version,
        @DefaultValue("10000") int vndPerPoint,
        @DefaultValue("500") long silverThreshold,
        @DefaultValue("1500") long goldThreshold,
        @DefaultValue("3000") long diamondThreshold) {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

    public MembershipProperties {
        if (version == null || !version.matches("[a-zA-Z0-9._-]{1,32}") || vndPerPoint < 1
                || silverThreshold < 1 || goldThreshold <= silverThreshold || diamondThreshold <= goldThreshold
                || diamondThreshold > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid membership policy version, rate or tier thresholds");
        }
    }

    public Instant effectiveInstant() {
        return effectiveAt == null ? null : effectiveAt.atZone(VIETNAM).toInstant();
    }
}
