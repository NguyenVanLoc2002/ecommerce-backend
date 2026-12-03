package com.locnguyen.ecommerce.domains.customer.loyalty.repository;

import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.Adjustment;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.AdjustmentInput;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class LoyaltyAdjustmentRepository {
    private final JdbcClient jdbc;

    public void propose(UUID id, UUID customer, UUID actor, AdjustmentInput input) {
        jdbc.sql("""
                INSERT INTO loyalty_adjustments (id, customer_id, available_delta, qualifying_delta,
                    requested_by, reason, document_ref, requested_at)
                VALUES (:id, :customer, :available, :qualifying, :actor, :reason, :document, UTC_TIMESTAMP(6))
                """).param("id", id.toString()).param("customer", customer.toString())
                .param("available", input.availableDelta()).param("qualifying", input.qualifyingDelta())
                .param("actor", actor.toString()).param("reason", input.reason())
                .param("document", input.documentRef()).update();
    }

    public Optional<Adjustment> find(UUID id, UUID customer, boolean lock) {
        return jdbc.sql("""
                SELECT * FROM loyalty_adjustments WHERE id = :id AND customer_id = :customer
                """ + (lock ? " FOR UPDATE" : "")).param("id", id.toString()).param("customer", customer.toString())
                .query(LoyaltyAdjustmentRepository::adjustment).optional();
    }

    public Page<Adjustment> page(UUID customer, Pageable page) {
        String sql = " FROM loyalty_adjustments WHERE customer_id = :customer";
        var rows = jdbc.sql("SELECT *" + sql + " ORDER BY requested_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .param("customer", customer.toString()).param("limit", page.getPageSize())
                .param("offset", page.getOffset()).query(LoyaltyAdjustmentRepository::adjustment).list();
        long count = jdbc.sql("SELECT COUNT(*)" + sql).param("customer", customer.toString()).query(Long.class).single();
        return new PageImpl<>(rows, page, count);
    }

    private static Adjustment adjustment(ResultSet rs, int row) throws SQLException {
        String approver = rs.getString("approved_by");
        return new Adjustment(UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("customer_id")),
                rs.getLong("available_delta"), rs.getLong("qualifying_delta"),
                approver == null ? "PENDING" : "APPROVED", UUID.fromString(rs.getString("requested_by")),
                approver == null ? null : UUID.fromString(approver), rs.getString("reason"), rs.getString("document_ref"));
    }

    public void approve(UUID id, UUID actor) {
        jdbc.sql("""
                UPDATE loyalty_adjustments SET approved_by = :actor, approved_at = UTC_TIMESTAMP(6)
                WHERE id = :id
                """).param("id", id.toString()).param("actor", actor.toString()).update();
    }
}
