package com.locnguyen.ecommerce.domains.customer.loyalty.repository;

import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.Adjustment;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.AdjustmentInput;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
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
                .query((rs, row) -> {
                    String approver = rs.getString("approved_by");
                    return new Adjustment(id, customer, rs.getLong("available_delta"), rs.getLong("qualifying_delta"),
                            approver == null ? "PENDING" : "APPROVED", UUID.fromString(rs.getString("requested_by")),
                            approver == null ? null : UUID.fromString(approver), rs.getString("reason"),
                            rs.getString("document_ref"));
                }).optional();
    }

    public void approve(UUID id, UUID actor) {
        jdbc.sql("""
                UPDATE loyalty_adjustments SET approved_by = :actor, approved_at = UTC_TIMESTAMP(6)
                WHERE id = :id
                """).param("id", id.toString()).param("actor", actor.toString()).update();
    }
}
