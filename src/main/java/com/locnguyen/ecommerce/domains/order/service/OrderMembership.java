package com.locnguyen.ecommerce.domains.order.service;

import com.locnguyen.ecommerce.common.config.MembershipProperties;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger.Source;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.order.entity.OrderItem;
import com.locnguyen.ecommerce.domains.order.enums.OrderStatus;
import com.locnguyen.ecommerce.domains.order.enums.PaymentMethod;
import com.locnguyen.ecommerce.domains.order.enums.PaymentStatus;
import com.locnguyen.ecommerce.domains.order.model.OrderMembershipSnapshot;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class OrderMembership {
    private final MembershipProperties properties;
    private final MembershipLedger ledger;

    public void capture(Order order, Instant createdAt) {
        Instant effectiveAt = properties.effectiveInstant();
        if (effectiveAt == null || createdAt.isBefore(effectiveAt)
                || order.getPaymentMethod() == PaymentMethod.EXCHANGE) {
            return;
        }
        var lines = order.getItems().stream().map(OrderItem::getNetLineAmount).toList();
        boolean missingSnapshot = lines.isEmpty() || lines.stream().anyMatch(amount -> amount == null || amount.signum() < 0);
        BigDecimal net = missingSnapshot ? BigDecimal.ZERO : lines.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        var snapshot = new OrderMembershipSnapshot(properties.version(), LocalDateTime.ofInstant(effectiveAt, ZoneOffset.UTC),
                properties.vndPerPoint(), net);
        if (missingSnapshot) {
            snapshot.markForReconciliation();
        }
        order.setMembershipSnapshot(snapshot);
    }

    public void awardIfEligible(Order order) {
        var snapshot = order.getMembershipSnapshot();
        if (snapshot == null || !eligible(order) || snapshot.getAwardedPoints() > 0) {
            return;
        }

        String reference = order.getId().toString();
        if (snapshot.isNeedsReconciliation()) {
            snapshot.markForReconciliation();
            record(order, Source.RECONCILIATION_REQUIRED, reference, 0);
            return;
        }
        long earned = snapshot.eligiblePoints();
        if (record(order, Source.ORDER_COMPLETED, reference, earned - snapshot.getAwardedPoints())) {
            snapshot.recordAward(earned);
        }
    }

    public void onRefundSettled(Order order, String refundCode, BigDecimal merchandiseAmount, boolean fullyRefunded) {
        var snapshot = order.getMembershipSnapshot();
        if (snapshot == null || ledger.alreadyRecorded(Source.REFUND_SETTLED, refundCode)
                || ledger.alreadyRecorded(Source.RECONCILIATION_REQUIRED, refundCode)) {
            return;
        }
        if (fullyRefunded) {
            snapshot.recordReturn(snapshot.getNetAmount());
        } else if (merchandiseAmount == null || merchandiseAmount.signum() < 0
                || merchandiseAmount.compareTo(snapshot.retainedNetAmount()) > 0) {
            snapshot.markForReconciliation();
            record(order, Source.RECONCILIATION_REQUIRED, refundCode, 0);
            return;
        } else {
            snapshot.recordReturn(merchandiseAmount);
        }
        if (snapshot.isNeedsReconciliation() && !fullyRefunded) {
            record(order, Source.RECONCILIATION_REQUIRED, refundCode, 0);
            return;
        }
        long delta = Math.min(0, snapshot.eligiblePoints() - snapshot.getAwardedPoints());
        if (record(order, Source.REFUND_SETTLED, refundCode, delta)) {
            snapshot.recordAward(snapshot.getAwardedPoints() + delta);
        }
    }

    private boolean record(Order order, Source source, String reference, long pointsDelta) {
        var snapshot = order.getMembershipSnapshot();
        return ledger.record(order.getCustomer(), order.getId(), snapshot.getVersion(), source, reference,
                pointsDelta, snapshot.retainedNetAmount());
    }

    private boolean eligible(Order order) {
        return order.getStatus() == OrderStatus.COMPLETED && order.getPaidAt() != null
                && (order.getPaymentStatus() == PaymentStatus.PAID || order.getPaymentStatus() == PaymentStatus.PARTIALLY_REFUNDED);
    }
}
