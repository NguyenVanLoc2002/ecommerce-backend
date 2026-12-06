package com.locnguyen.ecommerce.domains.customer.service;

import com.locnguyen.ecommerce.common.config.MembershipProperties;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.customer.model.MembershipProgress.Tier;
import com.locnguyen.ecommerce.domains.customer.repository.MembershipLedgerRepository;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger.OrderDocument;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger.Source;
import com.locnguyen.ecommerce.domains.order.model.OrderMembershipSnapshot;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MembershipPolicyTest {
    @Test
    void roundsOnceAfterDeductingVerifiedMerchandiseRefunds() {
        var snapshot = new OrderMembershipSnapshot("v1", LocalDateTime.of(2026, 1, 1, 0, 0), 10_000,
                new BigDecimal("30000.00"));
        assertThat(snapshot.eligiblePoints()).isEqualTo(3);
        snapshot.recordReturn(new BigDecimal("5000.01"));
        assertThat(snapshot.eligiblePoints()).isEqualTo(2);
        snapshot.recordReturn(new BigDecimal("5000.00"));
        assertThat(snapshot.eligiblePoints()).isEqualTo(1);
    }

    @Test
    void withholdsLaterEarningsUntilAnInsufficientBalanceIsRecovered() {
        var properties = new MembershipProperties(null, "v1", 10_000, 500, 1500, 3000);
        var repository = mock(MembershipLedgerRepository.class);
        var ledger = new MembershipLedger(repository, new MembershipPolicy(properties));
        var customer = new Customer();
        customer.setLoyaltyPoints(5);
        customer.setQualifyingPoints(510);
        UUID order = UUID.randomUUID();
        var refund = new OrderDocument("REFUND", "refund-test", null);

        assertThat(ledger.record(customer, order, "v1", Source.REFUND_SETTLED, "refund-test", -20,
                BigDecimal.ZERO, refund)).isTrue();
        assertThat(customer.getLoyaltyPoints()).isZero();
        assertThat(customer.getQualifyingPoints()).isEqualTo(490);
        assertThat(customer.getMembershipRecoveryPoints()).isEqualTo(15);
        verify(repository).lock(customer);

        when(repository.exists("REFUND_SETTLED", "refund-test")).thenReturn(true);
        assertThat(ledger.record(customer, order, "v1", Source.REFUND_SETTLED, "refund-test", -20,
                BigDecimal.ZERO, refund)).isFalse();

        assertThat(ledger.record(customer, UUID.randomUUID(), "v1", Source.ORDER_COMPLETED, "later-order", 20,
                new BigDecimal("200000"), new OrderDocument("ORDER", "later-order", null))).isTrue();
        assertThat(customer.getLoyaltyPoints()).isEqualTo(5);
        assertThat(customer.getQualifyingPoints()).isEqualTo(510);
        assertThat(customer.getMembershipRecoveryPoints()).isZero();
    }

    @Test
    void refundAfterManualQualifyingReductionRecordsActualDelta() {
        var properties = new MembershipProperties(null, "v1", 10_000, 500, 1500, 3000);
        var repository = mock(MembershipLedgerRepository.class);
        var ledger = new MembershipLedger(repository, new MembershipPolicy(properties));
        var customer = new Customer();
        customer.setLoyaltyPoints(5);
        customer.setQualifyingPoints(3);

        assertThat(ledger.record(customer, UUID.randomUUID(), "v1", Source.REFUND_SETTLED, "REF-1", -20,
                BigDecimal.ZERO, new OrderDocument("REFUND", "REF-1", null))).isTrue();
        assertThat(customer.getQualifyingPoints()).isZero();
        assertThat(customer.getMembershipRecoveryPoints()).isEqualTo(15);
        verify(repository).append(org.mockito.ArgumentMatchers.argThat(entry -> entry.qualifyingDelta() == -3
                && entry.recoveryDelta() == 15 && "REF-1".equals(entry.documentRef()) && entry.reason() != null));
    }

    @ParameterizedTest
    @CsvSource({
            "0,BRONZE,500", "499,BRONZE,1", "500,SILVER,1000", "1499,SILVER,1",
            "1500,GOLD,1500", "2999,GOLD,1", "3000,DIAMOND,0"
    })
    void usesQualifyingPointsForTierAndPreservesTheLegacyBalance(long qualifying, Tier tier, long remaining) {
        var properties = new MembershipProperties(LocalDateTime.of(2026, 12, 1, 0, 0),
                "v1", 10_000, 500, 1_500, 3_000);
        var progress = new MembershipPolicy(properties).progress(42, qualifying);
        assertThat(properties.effectiveInstant()).isEqualTo(Instant.parse("2026-11-30T17:00:00Z"));
        assertThat(progress.tier()).isEqualTo(tier);
        assertThat(progress.pointsToNextTier()).isEqualTo(remaining);
        assertThat(progress.availablePoints()).isEqualTo(42);
        if (tier == Tier.DIAMOND) {
            assertThat(progress.nextTier()).isNull();
            assertThat(progress.progressPercent()).isEqualTo(100);
        }
    }
}
