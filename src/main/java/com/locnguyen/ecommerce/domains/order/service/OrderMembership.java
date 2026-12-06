package com.locnguyen.ecommerce.domains.order.service;

import com.locnguyen.ecommerce.common.config.MembershipProperties;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger.OrderDocument;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger.Source;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.order.entity.OrderItem;
import com.locnguyen.ecommerce.domains.order.enums.OrderStatus;
import com.locnguyen.ecommerce.domains.order.enums.PaymentMethod;
import com.locnguyen.ecommerce.domains.order.enums.PaymentStatus;
import com.locnguyen.ecommerce.domains.order.model.OrderMembershipSnapshot;
import com.locnguyen.ecommerce.domains.payment.service.PaymentCollectionEvidence;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class OrderMembership {
    private final MembershipProperties properties;
    private final MembershipLedger ledger;
    private final PaymentCollectionEvidence collection;

    public void capture(Order order) {
        Instant effectiveAt = properties.effectiveInstant();
        if (effectiveAt == null || order.getPaymentMethod() == PaymentMethod.EXCHANGE
                || order.getReplacementForOrderId() != null
                || order.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().isBefore(effectiveAt)) {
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
        if (!collection.confirmedInFull(order.getId())) {
            record(order, Source.RECONCILIATION_REQUIRED, reference, 0,
                    new OrderDocument("ORDER", order.getOrderCode(), "Full collection evidence is missing or inconsistent"));
            return;
        }
        if (snapshot.isNeedsReconciliation()) {
            record(order, Source.RECONCILIATION_REQUIRED, reference, 0,
                    new OrderDocument("ORDER", order.getOrderCode(), "Merchandise basis requires reconciliation"));
            return;
        }
        long earned = snapshot.eligiblePoints();
        if (record(order, Source.ORDER_COMPLETED, reference, earned,
                new OrderDocument("ORDER", order.getOrderCode(), null))) {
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
            snapshot.recordFullReturn();
        } else if (merchandiseAmount == null || merchandiseAmount.signum() < 0
                || merchandiseAmount.compareTo(snapshot.retainedNetAmount()) > 0) {
            snapshot.markForReconciliation();
            record(order, Source.RECONCILIATION_REQUIRED, refundCode, 0,
                    new OrderDocument("REFUND", refundCode, "Verified merchandise allocation is missing or inconsistent"));
            return;
        } else {
            snapshot.recordReturn(merchandiseAmount);
        }
        long delta = Math.min(0, snapshot.eligiblePoints() - snapshot.getAwardedPoints());
        if (record(order, Source.REFUND_SETTLED, refundCode, delta,
                new OrderDocument("REFUND", refundCode, null))) {
            snapshot.recordAward(snapshot.getAwardedPoints() + delta);
        }
    }

    private boolean record(Order order, Source source, String reference, long pointsDelta, OrderDocument document) {
        var snapshot = order.getMembershipSnapshot();
        return ledger.record(order.getCustomer(), order.getId(), snapshot.getVersion(), source, reference,
                pointsDelta, snapshot.retainedNetAmount(), document);
    }

    private boolean eligible(Order order) {
        return order.getStatus() == OrderStatus.COMPLETED && order.getPaidAt() != null
                && (order.getPaymentStatus() == PaymentStatus.PAID || order.getPaymentStatus() == PaymentStatus.PARTIALLY_REFUNDED);
    }
}
