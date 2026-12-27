package com.locnguyen.ecommerce.domains.shippingpolicy.repository;

import com.locnguyen.ecommerce.domains.shippingpolicy.model.ShippingPolicyModels.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ShippingPolicyRepository {
    private final JdbcClient jdbc;

    public Optional<PublicPolicy> findPublished(Instant now) {
        return jdbc.sql("""
                SELECT version, title, content, status, effective_from, published_at
                FROM shipping_policy_versions
                WHERE effective_from <= :now AND published_at IS NOT NULL
                  AND (archived_at IS NULL OR archived_at >= effective_from)
                ORDER BY effective_from DESC, version DESC LIMIT 1
                """)
                .param("now", utc(now))
                .query((row, index) -> "PUBLISHED".equals(row.getString("status"))
                        ? new PublicPolicy(row.getLong("version"), row.getString("title"),
                            row.getString("content"), instant(row, "effective_from"), instant(row, "published_at"))
                        : null)
                .optional();
    }

    public List<Summary> findPage(int limit, long offset) {
        return jdbc.sql("""
                SELECT version, revision, title, status, effective_from, published_at
                FROM shipping_policy_versions ORDER BY version DESC LIMIT :limit OFFSET :offset
                """)
                .param("limit", limit)
                .param("offset", offset)
                .query((row, index) -> new Summary(row.getLong("version"), row.getInt("revision"),
                        row.getString("title"), Status.valueOf(row.getString("status")),
                        instant(row, "effective_from"), instant(row, "published_at")))
                .list();
    }

    public List<Change> findHistory(long version, int limit, long offset) {
        return jdbc.sql("""
                SELECT revision, title, content, status, effective_from, actor, changed_at
                FROM shipping_policy_history WHERE version = :version
                ORDER BY revision DESC LIMIT :limit OFFSET :offset
                """)
                .param("version", version)
                .param("limit", limit)
                .param("offset", offset)
                .query((row, index) -> new Change(row.getInt("revision"), row.getString("title"),
                        row.getString("content"), Status.valueOf(row.getString("status")),
                        instant(row, "effective_from"), UUID.fromString(row.getString("actor")),
                        instant(row, "changed_at")))
                .list();
    }

    public long insertDraft(Draft input) {
        var key = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO shipping_policy_versions (title, content, status, effective_from)
                VALUES (:title, :content, 'DRAFT', :effective)
                """)
                .param("title", input.title().strip())
                .param("content", input.content().strip())
                .param("effective", utc(input.effectiveFrom()))
                .update(key, "version");
        return key.getKey().longValue();
    }

    public int updateDraft(long version, int revision, Draft draft) {
        return jdbc.sql("""
                UPDATE shipping_policy_versions
                SET title = :title, content = :content, effective_from = :effective, revision = revision + 1
                WHERE version = :version AND revision = :revision AND status = 'DRAFT'
                """)
                .param("title", draft.title().strip())
                .param("content", draft.content().strip())
                .param("effective", utc(draft.effectiveFrom()))
                .param("version", version)
                .param("revision", revision)
                .update();
    }

    // Lock the exact draft row before reading actor history. This is a current
    // locking read even if an earlier permission lookup opened a read snapshot.
    public boolean lockDraftRevision(long version, int revision) {
        return jdbc.sql("""
                SELECT version FROM shipping_policy_versions
                WHERE version = :version AND revision = :revision AND status = 'DRAFT' FOR UPDATE
                """).param("version", version).param("revision", revision)
                .query(Long.class).optional().isPresent();
    }

    public Optional<UUID> draftEditor(long version, int revision, boolean lock) {
        String sql = """
                SELECT actor FROM shipping_policy_history
                WHERE version = :version AND revision = :revision AND status = 'DRAFT'
                """ + (lock ? " FOR UPDATE" : "");
        return jdbc.sql(sql).param("version", version).param("revision", revision)
                .query(String.class).optional().map(UUID::fromString);
    }

    public int publish(long version, int revision, Instant now, UUID actor) {
        return jdbc.sql("""
                UPDATE shipping_policy_versions
                SET status = 'PUBLISHED', revision = revision + 1, published_at = :now, published_by = :actor,
                    effective_from = GREATEST(effective_from, :now)
                WHERE version = :version AND revision = :revision AND status = 'DRAFT'
                  AND EXISTS (SELECT 1 FROM shipping_policy_history h
                    WHERE h.version = :version AND h.revision = :revision AND h.status = 'DRAFT'
                    AND h.actor <> :actor)
                """)
                .param("version", version)
                .param("revision", revision)
                .param("now", utc(now))
                .param("actor", actor.toString())
                .update();
    }

    public int archive(long version, int revision, Instant now) {
        return jdbc.sql("""
                UPDATE shipping_policy_versions
                SET status = 'ARCHIVED', revision = revision + 1, archived_at = :now
                WHERE version = :version AND revision = :revision AND status <> 'ARCHIVED'
                """)
                .param("version", version)
                .param("revision", revision)
                .param("now", utc(now))
                .update();
    }

    public void insertHistory(long version, UUID actor, Instant now) {
        jdbc.sql("""
                INSERT INTO shipping_policy_history
                (version, revision, title, content, status, effective_from, actor, changed_at)
                SELECT version, revision, title, content, status, effective_from, :actor, :now
                FROM shipping_policy_versions WHERE version = :version
                """)
                .param("version", version)
                .param("actor", actor.toString())
                .param("now", utc(now))
                .update();
    }

    public Optional<MutationReceipt> findReceipt(long version) {
        return jdbc.sql("SELECT version, revision, status FROM shipping_policy_versions WHERE version = :version")
                .param("version", version)
                .query((row, index) -> new MutationReceipt(row.getLong("version"), row.getInt("revision"),
                        Status.valueOf(row.getString("status"))))
                .optional();
    }

    public Optional<Policy> find(long version) {
        return jdbc.sql("SELECT * FROM shipping_policy_versions WHERE version = :version")
                .param("version", version)
                .query((row, index) -> {
                    String publisher = row.getString("published_by");
                    return new Policy(row.getLong("version"), row.getInt("revision"), row.getString("title"),
                            row.getString("content"), Status.valueOf(row.getString("status")),
                            instant(row, "effective_from"), instant(row, "published_at"),
                            publisher == null ? null : UUID.fromString(publisher), false);
                })
                .optional();
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        LocalDateTime value = row.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
