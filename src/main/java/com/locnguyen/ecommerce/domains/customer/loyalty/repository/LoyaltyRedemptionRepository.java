package com.locnguyen.ecommerce.domains.customer.loyalty.repository;

import static com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyCatalogRepository.instant;
import static com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyCatalogRepository.utc;

import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class LoyaltyRedemptionRepository {
    private static final String OPEN_STATES = "('ACCEPTED', 'HANDOVER_PENDING', 'CLAIM_REQUESTED', 'REPLACEMENT_PENDING')";
    private final JdbcClient jdbc;

    public Optional<Row> find(UUID id, boolean lock) {
        return jdbc.sql("""
                SELECT r.*, c.loyalty_points FROM loyalty_redemptions r
                JOIN customers c ON c.id = r.customer_id WHERE r.id = :id
                """ + (lock ? " FOR UPDATE" : "")).param("id", id.toString())
                .query(LoyaltyRedemptionRepository::redemptionRow).optional();
    }

    public Page<Row> page(UUID customerId, Status status, Boolean reviewRequired, Instant reviewAt, Pageable page) {
        var filters = new StringBuilder(" WHERE 1 = 1");
        var params = new HashMap<String, Object>();
        if (customerId != null) {
            filters.append(" AND r.customer_id = :customer");
            params.put("customer", customerId.toString());
        }
        if (status != null) {
            filters.append(" AND r.status = :status");
            params.put("status", status.name());
        }
        if (reviewRequired != null) {
            filters.append(reviewRequired ? " AND (" : " AND NOT (")
                    .append("r.accepted_at <= :reviewAt AND r.status IN ").append(OPEN_STATES).append(")");
            params.put("reviewAt", utc(reviewAt));
        }
        var rows = jdbc.sql("""
                SELECT r.*, c.loyalty_points FROM loyalty_redemptions r
                JOIN customers c ON c.id = r.customer_id
                """ + filters + " ORDER BY r.accepted_at DESC, r.id DESC LIMIT :limit OFFSET :offset")
                .params(params).param("limit", page.getPageSize()).param("offset", page.getOffset())
                .query(LoyaltyRedemptionRepository::redemptionRow).list();
        long count = jdbc.sql("SELECT COUNT(*) FROM loyalty_redemptions r" + filters)
                .params(params).query(Long.class).single();
        return new PageImpl<>(rows, page, count);
    }

    public long quotaUsed(UUID customerId, Reward reward) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM loyalty_redemptions
                WHERE customer_id = :customer AND reward_id = :reward AND program_id = :program
                    AND status <> 'CANCELLED'
                """).param("customer", customerId.toString()).param("reward", reward.id().toString())
                .param("program", reward.programId().toString()).query(Long.class).single();
    }

    public void create(UUID id, UUID customerId, Reward reward, Instant accepted, Instant target, String address) {
        jdbc.sql("""
                INSERT INTO loyalty_redemptions (id, customer_id, reward_id, program_id, reward_name,
                    reward_version, program_version, points, status, accepted_at, target_at, delivery_address)
                VALUES (:id, :customer, :reward, :program, :name, :version, :programVersion,
                    :points, 'ACCEPTED', :accepted, :target, :address)
                """).param("id", id.toString()).param("customer", customerId.toString())
                .param("reward", reward.id().toString()).param("program", reward.programId().toString())
                .param("name", reward.name()).param("version", reward.version())
                .param("programVersion", reward.program().version()).param("points", reward.points())
                .param("accepted", utc(accepted)).param("target", utc(target)).param("address", address).update();
    }

    public void setStatus(UUID id, Status status, Instant receivedAt, boolean restockPending) {
        jdbc.sql("UPDATE loyalty_redemptions SET status = :status, received_at = :received, restock_pending = :restock WHERE id = :id")
                .param("id", id.toString()).param("status", status.name()).param("received", utc(receivedAt))
                .param("restock", restockPending).update();
    }

    public void appendEvent(UUID id, AuditEvent event) {
        jdbc.sql("""
                INSERT INTO loyalty_redemption_events (redemption_id, action, actor_id, reason, document_ref,
                    occurred_at, available_before, available_after)
                VALUES (:id, :action, :actor, :reason, :document, :occurred, :before, :after)
                """).param("id", id.toString()).param("action", event.action())
                .param("actor", event.actorId().toString()).param("reason", event.reason())
                .param("document", event.documentRef()).param("occurred", utc(event.occurredAt()))
                .param("before", event.availableBefore()).param("after", event.availableAfter()).update();
    }

    public List<AuditEvent> events(UUID id) {
        return jdbc.sql("""
                SELECT * FROM loyalty_redemption_events WHERE redemption_id = :id ORDER BY id
                """).param("id", id.toString()).query((rs, row) -> new AuditEvent(rs.getString("action"),
                UUID.fromString(rs.getString("actor_id")), rs.getString("reason"), rs.getString("document_ref"),
                instant(rs, "occurred_at"), rs.getLong("available_before"), rs.getLong("available_after"))).list();
    }

    private static Row redemptionRow(ResultSet rs, int row) throws SQLException {
        return new Row(UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("customer_id")),
                UUID.fromString(rs.getString("reward_id")), UUID.fromString(rs.getString("program_id")),
                rs.getString("reward_name"), rs.getLong("reward_version"), rs.getLong("program_version"),
                rs.getLong("points"), rs.getLong("loyalty_points"), Status.valueOf(rs.getString("status")),
                instant(rs, "accepted_at"), instant(rs, "target_at"), instant(rs, "received_at"),
                rs.getString("delivery_address"), rs.getBoolean("restock_pending"));
    }

    public record Row(UUID id, UUID customerId, UUID rewardId, UUID programId, String rewardName, long rewardVersion,
            long programVersion, long points, long availablePoints, Status status, Instant acceptedAt,
            Instant targetAt, Instant receivedAt, String deliveryJson, boolean restockPending) {}
}
