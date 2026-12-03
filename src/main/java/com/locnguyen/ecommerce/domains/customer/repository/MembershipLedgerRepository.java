package com.locnguyen.ecommerce.domains.customer.repository;

import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.LedgerEntry;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.LedgerFilter;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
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

    public Debit redemptionDebit(UUID redemptionId) {
        return jdbc.sql("""
                SELECT id, available_delta FROM customer_membership_ledger
                WHERE source_type = 'REDEMPTION_DEBIT' AND source_ref = :reference
                """).param("reference", redemptionId.toString())
                .query((rs, row) -> new Debit(rs.getLong("id"), rs.getLong("available_delta"))).single();
    }

    public void append(Entry entry) {
        jdbc.sql("""
                INSERT INTO customer_membership_ledger
                  (customer_id, order_id, policy_version, source_type, source_ref, available_delta,
                   qualifying_delta, recovery_delta, retained_net_amount, tier_before, tier_after, actor, occurred_at,
                   available_before, available_after, redemption_id, original_debit_id, document_type, document_ref, reason)
                VALUES
                  (:customer, :order, :version, :type, :reference, :available, :qualifying, :recovery,
                   :amount, :before, :after, :actor, UTC_TIMESTAMP(6), :balanceBefore, :balanceAfter,
                   :redemption, :debit, :documentType, :documentRef, :reason)
                """)
                .param("customer", entry.customerId().toString()).param("order", uuidText(entry.orderId()))
                .param("version", entry.version()).param("type", entry.source()).param("reference", entry.reference())
                .param("available", entry.availableDelta()).param("qualifying", entry.qualifyingDelta())
                .param("recovery", entry.recoveryDelta()).param("amount", entry.retainedNetAmount())
                .param("before", entry.tierBefore()).param("after", entry.tierAfter()).param("actor", entry.actor())
                .param("balanceBefore", entry.availableBefore()).param("balanceAfter", entry.availableAfter())
                .param("redemption", uuidText(entry.redemptionId())).param("debit", entry.originalDebitId())
                .param("documentType", entry.documentType()).param("documentRef", entry.documentRef())
                .param("reason", entry.reason()).update();
    }

    public Page<LedgerEntry> history(UUID customer, LedgerFilter filter, Pageable page, boolean includeActor) {
        var conditions = new StringBuilder(" WHERE customer_id = :customer");
        var params = new HashMap<String, Object>();
        params.put("customer", customer.toString());
        if (filter.type() != null) {
            conditions.append(" AND source_type = :type");
            params.put("type", filter.type());
        }
        if (filter.from() != null) {
            conditions.append(" AND occurred_at >= :from");
            params.put("from", LocalDateTime.ofInstant(filter.from(), ZoneOffset.UTC));
        }
        if (filter.to() != null) {
            conditions.append(" AND occurred_at < :to");
            params.put("to", LocalDateTime.ofInstant(filter.to(), ZoneOffset.UTC));
        }
        if (filter.documentRef() != null) {
            conditions.append(" AND document_ref = :document");
            params.put("document", filter.documentRef());
        }
        var entries = jdbc.sql("SELECT * FROM customer_membership_ledger" + conditions
                + " ORDER BY occurred_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params).param("limit", page.getPageSize()).param("offset", page.getOffset())
                .query((rs, row) -> ledgerRow(rs, includeActor)).list();
        long count = jdbc.sql("SELECT COUNT(*) FROM customer_membership_ledger" + conditions)
                .params(params).query(Long.class).single();
        return new PageImpl<>(entries, page, count);
    }

    private static LedgerEntry ledgerRow(ResultSet rs, boolean includeActor) throws SQLException {
        return new LedgerEntry(rs.getLong("id"), rs.getString("source_type"), rs.getString("source_ref"),
                rs.getString("policy_version"), uuid(rs.getString("order_id")), uuid(rs.getString("redemption_id")),
                rs.getObject("original_debit_id", Long.class), rs.getString("document_type"), rs.getString("document_ref"),
                rs.getLong("available_delta"), rs.getLong("qualifying_delta"), rs.getLong("recovery_delta"),
                rs.getObject("available_before", Long.class), rs.getObject("available_after", Long.class),
                rs.getString("tier_before"), rs.getString("tier_after"), includeActor ? rs.getString("actor") : null,
                includeActor ? rs.getString("reason") : null,
                rs.getObject("occurred_at", LocalDateTime.class).toInstant(ZoneOffset.UTC));
    }

    private static UUID uuid(String text) {
        return text == null ? null : UUID.fromString(text);
    }

    private static String uuidText(UUID id) {
        return id == null ? null : id.toString();
    }

    public record Debit(long id, long delta) {}

    public record Entry(UUID customerId, UUID orderId, String version, String source, String reference,
            long availableDelta, long qualifyingDelta, long recoveryDelta, BigDecimal retainedNetAmount,
            String tierBefore, String tierAfter, String actor, long availableBefore, long availableAfter,
            UUID redemptionId, Long originalDebitId, String documentType, String documentRef, String reason) {}
}
