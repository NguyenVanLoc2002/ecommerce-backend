package com.locnguyen.ecommerce.domains.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.util.ReflectionTestUtils.setField;

import com.locnguyen.ecommerce.common.config.MembershipProperties;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger.OrderDocument;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger.Source;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.order.entity.OrderItem;
import com.locnguyen.ecommerce.domains.order.enums.OrderStatus;
import com.locnguyen.ecommerce.domains.order.enums.PaymentMethod;
import com.locnguyen.ecommerce.domains.order.enums.PaymentStatus;
import com.locnguyen.ecommerce.domains.payment.service.PaymentCollectionEvidence;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OrderMembershipTest {
    private static final LocalDateTime CUTOVER_ICT = LocalDateTime.of(2026, 12, 1, 0, 0);
    private static final Instant CUTOVER = Instant.parse("2026-11-30T17:00:00Z");
    private final MembershipLedger ledger = mock(MembershipLedger.class);
    private final PaymentCollectionEvidence collection = mock(PaymentCollectionEvidence.class);

    @ParameterizedTest
    @CsvSource({"-1,false", "0,true", "1,true"})
    void snapshotsOnlyOnOrAfterCutoverUsingTheOrderCreationTimestamp(long offsetSeconds, boolean included) {
        Order order = order(CUTOVER.plusSeconds(offsetSeconds), "6000", "16000");

        membership("v1", 10_000).capture(order);

        if (included) {
            assertThat(order.getMembershipSnapshot().getEffectiveAtUtc()).isEqualTo("2026-11-30T17:00:00");
            assertThat(order.getMembershipSnapshot().getNetAmount()).isEqualByComparingTo("22000");
        } else {
            assertThat(order.getMembershipSnapshot()).isNull();
        }
    }

    @Test
    void awardsOnceFromTheOriginalNetMerchandiseAndRateAfterConfigurationChanges() {
        Order order = order(CUTOVER, "6000", "16000");
        membership("v1", 10_000).capture(order);
        var document = new OrderDocument("ORDER", order.getOrderCode(), null);
        when(collection.confirmedInFull(order.getId())).thenReturn(true);
        when(ledger.record(order.getCustomer(), order.getId(), "v1", Source.ORDER_COMPLETED,
                order.getId().toString(), 2, new BigDecimal("22000"), document)).thenReturn(true);

        var updated = membership("v2", 5000);
        updated.awardIfEligible(order);
        updated.awardIfEligible(order);

        assertThat(order.getMembershipSnapshot().getAwardedPoints()).isEqualTo(2);
        verify(ledger).record(order.getCustomer(), order.getId(), "v1", Source.ORDER_COMPLETED,
                order.getId().toString(), 2, new BigDecimal("22000"), document);
    }

    @Test
    void verifiedReturnBeforeOrderCompletionReducesTheFirstAward() {
        Order order = order(CUTOVER, "6000", "16000");
        var membership = membership("v1", 10_000);
        membership.capture(order);
        order.setStatus(OrderStatus.DELIVERED);
        order.setPaymentStatus(PaymentStatus.PARTIALLY_REFUNDED);
        var refund = new OrderDocument("REFUND", "REF-1", null);
        when(ledger.record(order.getCustomer(), order.getId(), "v1", Source.REFUND_SETTLED,
                "REF-1", 0, new BigDecimal("16000"), refund)).thenReturn(true);
        membership.onRefundSettled(order, "REF-1", new BigDecimal("6000"), false);
        assertThat(order.getMembershipSnapshot().getAwardedPoints()).isZero();

        order.setStatus(OrderStatus.COMPLETED);
        when(collection.confirmedInFull(order.getId())).thenReturn(true);
        var award = new OrderDocument("ORDER", order.getOrderCode(), null);
        when(ledger.record(order.getCustomer(), order.getId(), "v1", Source.ORDER_COMPLETED,
                order.getId().toString(), 1, new BigDecimal("16000"), award)).thenReturn(true);
        membership.awardIfEligible(order);

        assertThat(order.getMembershipSnapshot().getAwardedPoints()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"9999,false", "0,false", "-1,true", "missing,true"})
    void zeroOrSmallAmountsEarnZeroAndInvalidLinesRequireReconciliation(String net, boolean reconciliation) {
        Order order = order(CUTOVER, net);

        membership("v1", 10_000).capture(order);

        assertThat(order.getMembershipSnapshot().eligiblePoints()).isZero();
        assertThat(order.getMembershipSnapshot().isNeedsReconciliation()).isEqualTo(reconciliation);
    }

    private OrderMembership membership(String version, int rate) {
        return new OrderMembership(new MembershipProperties(CUTOVER_ICT, version, rate, 500, 1500, 3000),
                ledger, collection);
    }

    private static Order order(Instant createdAt, String... netLines) {
        Order order = new Order();
        setField(order, "id", UUID.randomUUID());
        setField(order, "createdAt", LocalDateTime.ofInstant(createdAt, ZoneId.systemDefault()));
        order.setOrderCode("ORD-1");
        order.setCustomer(new Customer());
        order.setStatus(OrderStatus.COMPLETED);
        order.setPaymentMethod(PaymentMethod.COD);
        order.setPaymentStatus(PaymentStatus.PAID);
        order.setPaidAt(LocalDateTime.ofInstant(createdAt, ZoneId.systemDefault()));
        order.setShippingFee(new BigDecimal("40000"));
        for (String amount : netLines) {
            var item = new OrderItem();
            item.setNetLineAmount("missing".equals(amount) ? null : new BigDecimal(amount));
            order.getItems().add(item);
        }
        return order;
    }
}
