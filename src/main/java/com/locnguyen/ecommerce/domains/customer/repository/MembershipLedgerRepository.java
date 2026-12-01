package com.locnguyen.ecommerce.domains.customer.repository;

import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class MembershipLedgerRepository {
    private final EntityManager entityManager;
    private final JdbcClient jdbc;

    public void lock(Customer customer) {
        entityManager.refresh(customer, LockModeType.PESSIMISTIC_WRITE);
    }

    public boolean exists(String source, String reference) {
        return jdbc.sql("SELECT id FROM customer_membership_ledger WHERE source_type = :type AND source_ref = :reference")
                .param("type", source).param("reference", reference).query(Long.class).optional().isPresent();
    }

    public void append(Entry entry) {
        jdbc.sql("""
                INSERT INTO customer_membership_ledger
                  (customer_id, order_id, policy_version, source_type, source_ref, available_delta,
                   qualifying_delta, recovery_delta, retained_net_amount, tier_before, tier_after, actor, occurred_at)
                VALUES
                  (:customer, :order, :version, :type, :reference, :available, :qualifying, :recovery,
                   :amount, :before, :after, :actor, UTC_TIMESTAMP(6))
                """)
                .param("customer", entry.customerId().toString()).param("order", entry.orderId().toString())
                .param("version", entry.version()).param("type", entry.source()).param("reference", entry.reference())
                .param("available", entry.availableDelta()).param("qualifying", entry.qualifyingDelta())
                .param("recovery", entry.recoveryDelta()).param("amount", entry.retainedNetAmount())
                .param("before", entry.tierBefore()).param("after", entry.tierAfter()).param("actor", entry.actor()).update();
    }

    public record Entry(UUID customerId, UUID orderId, String version, String source, String reference,
                        long availableDelta, long qualifyingDelta, long recoveryDelta, BigDecimal retainedNetAmount,
                        String tierBefore, String tierAfter, String actor) {}
}
