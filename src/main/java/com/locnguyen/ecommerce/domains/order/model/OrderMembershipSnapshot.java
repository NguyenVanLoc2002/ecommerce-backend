package com.locnguyen.ecommerce.domains.order.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderMembershipSnapshot {
    @Column(name = "membership_policy_version", length = 32)
    private String version;

    @Column(name = "membership_effective_at_utc")
    private LocalDateTime effectiveAtUtc;

    @Column(name = "membership_vnd_per_point")
    private int vndPerPoint;

    @Column(name = "membership_net_amount", precision = 18, scale = 2)
    private BigDecimal netAmount;

    @Column(name = "membership_returned_net_amount", precision = 18, scale = 2)
    private BigDecimal returnedNetAmount;

    @Column(name = "membership_awarded_points")
    private long awardedPoints;

    @Column(name = "membership_needs_reconciliation")
    private boolean needsReconciliation;

    public OrderMembershipSnapshot(String version, LocalDateTime effectiveAtUtc, int vndPerPoint, BigDecimal netAmount) {
        this.version = version;
        this.effectiveAtUtc = effectiveAtUtc;
        this.vndPerPoint = vndPerPoint;
        this.netAmount = netAmount.max(BigDecimal.ZERO);
        this.returnedNetAmount = BigDecimal.ZERO;
    }

    public BigDecimal retainedNetAmount() {
        return netAmount.subtract(returnedNetAmount).max(BigDecimal.ZERO);
    }

    public long eligiblePoints() {
        return retainedNetAmount().divide(BigDecimal.valueOf(vndPerPoint), 0, RoundingMode.DOWN).longValueExact();
    }

    public void recordReturn(BigDecimal amount) {
        returnedNetAmount = returnedNetAmount.add(amount).min(netAmount);
    }

    public void recordFullReturn() {
        returnedNetAmount = netAmount;
        needsReconciliation = false;
    }

    public void recordAward(long total) {
        awardedPoints = total;
    }

    public void markForReconciliation() {
        needsReconciliation = true;
    }
}
