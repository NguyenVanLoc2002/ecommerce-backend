package com.locnguyen.ecommerce.domains.promotion.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class CustomerOfferRepository {

    private static final String ACTIVE_TERMS = """
            AND NOT p.is_deleted AND p.is_active AND :localNow >= p.start_date AND :localNow < p.end_date
            AND NOT v.is_deleted AND v.is_active AND :localNow >= v.start_date AND :localNow < v.end_date
            """;

    private static final String ACTIVE_INBOX = """
            FROM customer_offer_grants g
            JOIN vouchers v ON v.id = g.voucher_id
            JOIN promotions p ON p.id = g.program_id
            WHERE g.customer_id = :customerId AND g.revoked_at IS NULL AND g.expires_at > :now
            """ + ACTIVE_TERMS;

    private final JdbcClient jdbc;

    public boolean programExists(UUID programId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM promotions WHERE id = :programId)")
                .param("programId", programId.toString()).query(Boolean.class).single();
    }

    public void setAvailable(UUID programId, boolean available, UUID actor, Instant now) {
        jdbc.sql("""
                INSERT INTO customer_offer_sources (program_id, available, updated_at, updated_by)
                VALUES (:programId, :available, :now, :actor)
                ON DUPLICATE KEY UPDATE
                    updated_at = IF(available <> VALUES(available), VALUES(updated_at), updated_at),
                    updated_by = IF(available <> VALUES(available), VALUES(updated_by), updated_by),
                    available = VALUES(available)
                """)
                .param("programId", programId.toString()).param("available", available)
                .param("now", utc(now)).param("actor", actor.toString()).update();
    }

    public void issue(UUID id, UUID programId, UUID voucherId, UUID customerId, UUID actor, Instant now,
                      LocalDateTime localNow, String storageZone) {
        jdbc.sql("""
                INSERT INTO customer_offer_grants
                    (id, program_id, voucher_id, customer_id, issued_at, issued_by, expires_at)
                SELECT :id, p.id, v.id, c.id, :now, :actor,
                       CONVERT_TZ(LEAST(v.end_date, p.end_date), :storageZone, '+00:00')
                FROM customer_offer_sources s
                JOIN promotions p ON p.id = s.program_id
                JOIN vouchers v ON v.promotion_id = p.id AND v.id = :voucherId
                JOIN customers c ON c.id = :customerId AND NOT c.is_deleted
                JOIN users u ON u.id = c.user_id AND NOT u.is_deleted
                WHERE s.program_id = :programId AND s.available
                """ + ACTIVE_TERMS + """
                AND CONVERT_TZ(LEAST(v.end_date, p.end_date), :storageZone, '+00:00') > :now
                ON DUPLICATE KEY UPDATE customer_offer_grants.id = customer_offer_grants.id
                """)
                .param("id", id.toString()).param("programId", programId.toString())
                .param("voucherId", voucherId.toString()).param("customerId", customerId.toString())
                .param("actor", actor.toString()).param("now", utc(now)).param("localNow", localNow)
                .param("storageZone", storageZone).update();
    }

    public Optional<GrantRow> lockIssued(UUID id) {
        return findLocked("g.id = :id", id, null);
    }

    public Optional<GrantRow> lockForProgram(UUID id, UUID programId) {
        return findLocked("g.id = :id AND g.program_id = :scope", id, programId);
    }

    public Optional<GrantRow> lockForCustomer(UUID id, UUID customerId) {
        return findLocked("g.id = :id AND g.customer_id = :scope", id, customerId);
    }

    private Optional<GrantRow> findLocked(String predicate, UUID id, UUID scope) {
        var query = jdbc.sql("""
                SELECT g.* FROM customer_offer_grants g WHERE
                """ + predicate + " FOR UPDATE").param("id", id.toString());
        if (scope != null) {
            query.param("scope", scope.toString());
        }
        return query.query((row, index) -> new GrantRow(
                UUID.fromString(row.getString("id")), UUID.fromString(row.getString("program_id")),
                UUID.fromString(row.getString("voucher_id")), UUID.fromString(row.getString("customer_id")),
                toInstant(row.getObject("issued_at", LocalDateTime.class)),
                toInstant(row.getObject("received_at", LocalDateTime.class)),
                toInstant(row.getObject("expires_at", LocalDateTime.class)),
                toInstant(row.getObject("revoked_at", LocalDateTime.class)))).optional();
    }

    public Optional<String> activeVoucherCode(UUID programId, UUID voucherId, LocalDateTime localNow) {
        return jdbc.sql("""
                SELECT v.code FROM vouchers v JOIN promotions p ON p.id = v.promotion_id
                WHERE p.id = :programId AND v.id = :voucherId
                """ + ACTIVE_TERMS)
                .param("programId", programId.toString()).param("voucherId", voucherId.toString())
                .param("localNow", localNow).query(String.class).optional();
    }

    public void acknowledge(UUID id, Instant receivedAt) {
        jdbc.sql("UPDATE customer_offer_grants SET received_at = :receivedAt WHERE id = :id")
                .param("id", id.toString()).param("receivedAt", utc(receivedAt)).update();
    }

    public void revoke(UUID id, UUID actor, Instant now) {
        jdbc.sql("UPDATE customer_offer_grants SET revoked_at = :now, revoked_by = :actor WHERE id = :id")
                .param("id", id.toString()).param("actor", actor.toString()).param("now", utc(now)).update();
    }

    public List<InboxRow> inbox(UUID customerId, Instant now, LocalDateTime localNow, long offset, int limit) {
        return inboxQuery("SELECT g.id, g.program_id, p.name, g.issued_at, g.expires_at, g.received_at", customerId,
                now, localNow, " ORDER BY g.issued_at DESC, g.id LIMIT :limit OFFSET :offset")
                .param("limit", limit).param("offset", offset)
                .query((row, index) -> new InboxRow(
                        UUID.fromString(row.getString("id")), UUID.fromString(row.getString("program_id")),
                        row.getString("name"), toInstant(row.getObject("issued_at", LocalDateTime.class)),
                        toInstant(row.getObject("expires_at", LocalDateTime.class)),
                        row.getObject("received_at", LocalDateTime.class) != null)).list();
    }

    public long inboxCount(UUID customerId, Instant now, LocalDateTime localNow) {
        return inboxQuery("SELECT COUNT(*)", customerId, now, localNow, "").query(Long.class).single();
    }

    private JdbcClient.StatementSpec inboxQuery(String projection, UUID customerId, Instant now,
                                                LocalDateTime localNow, String suffix) {
        return jdbc.sql(projection + " " + ACTIVE_INBOX + suffix)
                .param("customerId", customerId.toString()).param("now", utc(now)).param("localNow", localNow);
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static Instant toInstant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    public record GrantRow(UUID id, UUID programId, UUID voucherId, UUID customerId, Instant issuedAt,
                           Instant receivedAt, Instant expiresAt, Instant revokedAt) {}

    public record InboxRow(UUID id, UUID programId, String title, Instant issuedAt,
                           Instant expiresAt, boolean received) {}
}
