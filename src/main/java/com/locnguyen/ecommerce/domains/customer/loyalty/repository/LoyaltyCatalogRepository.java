package com.locnguyen.ecommerce.domains.customer.loyalty.repository;

import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class LoyaltyCatalogRepository {
    private static final String REWARD_COLUMNS = """
            SELECT r.*, p.name AS p_name, p.description AS p_description, p.starts_at,
                p.ends_at, p.province_codes, p.published AS p_published, p.version AS p_version
            FROM loyalty_rewards r JOIN loyalty_programs p ON p.id = r.program_id
            """;

    private final JdbcClient jdbc;

    public Optional<Program> program(UUID id, boolean lock) {
        return jdbc.sql("SELECT * FROM loyalty_programs WHERE id = :id" + (lock ? " FOR UPDATE" : ""))
                .param("id", id.toString()).query((rs, row) -> programRow(rs, rs.getString("id"), "")).optional();
    }

    public Optional<Reward> reward(UUID id, boolean lock) {
        return jdbc.sql(REWARD_COLUMNS + " WHERE r.id = :id" + (lock ? " FOR UPDATE" : ""))
                .param("id", id.toString()).query(LoyaltyCatalogRepository::rewardRow).optional();
    }

    public Page<Program> programs(Pageable page) {
        var rows = jdbc.sql("SELECT * FROM loyalty_programs ORDER BY id LIMIT :limit OFFSET :offset")
                .param("limit", page.getPageSize()).param("offset", page.getOffset())
                .query((rs, row) -> programRow(rs, rs.getString("id"), "")).list();
        long count = jdbc.sql("SELECT COUNT(*) FROM loyalty_programs").query(Long.class).single();
        return new PageImpl<>(rows, page, count);
    }

    public Page<Reward> rewards(Pageable page, UUID programId, Instant activeAt) {
        var filters = new StringBuilder(" WHERE 1 = 1");
        var params = new HashMap<String, Object>();
        if (programId != null) {
            filters.append(" AND r.program_id = :program");
            params.put("program", programId.toString());
        }
        if (activeAt != null) {
            filters.append(" AND r.published AND p.published AND p.starts_at <= :now AND p.ends_at > :now");
            params.put("now", utc(activeAt));
        }

        var rows = jdbc.sql(REWARD_COLUMNS + filters + " ORDER BY r.id LIMIT :limit OFFSET :offset")
                .params(params).param("limit", page.getPageSize()).param("offset", page.getOffset())
                .query(LoyaltyCatalogRepository::rewardRow).list();
        long count = jdbc.sql("SELECT COUNT(*) FROM loyalty_rewards r JOIN loyalty_programs p ON p.id = r.program_id"
                + filters).params(params).query(Long.class).single();
        return new PageImpl<>(rows, page, count);
    }

    public void saveProgram(UUID id, ProgramInput input, boolean create) {
        String sql = create
                ? """
                  INSERT INTO loyalty_programs (id, name, description, starts_at, ends_at, province_codes)
                  VALUES (:id, :name, :description, :start, :end, :provinces)
                  """
                : """
                  UPDATE loyalty_programs SET name = :name, description = :description, starts_at = :start,
                      ends_at = :end, province_codes = :provinces, version = version + 1 WHERE id = :id
                  """;
        jdbc.sql(sql).param("id", id.toString()).param("name", input.name()).param("description", input.description())
                .param("start", utc(input.startsAt())).param("end", utc(input.endsAt()))
                .param("provinces", String.join(",", new TreeSet<>(input.provinceCodes()))).update();
    }

    public void saveReward(UUID id, RewardInput input, boolean create) {
        String sql = create
                ? """
                  INSERT INTO loyalty_rewards (id, program_id, name, description, image_url, points,
                      available_stock, customer_limit)
                  VALUES (:id, :program, :name, :description, :image, :points, :stock, :customerLimit)
                  """
                : """
                  UPDATE loyalty_rewards SET program_id = :program, name = :name, description = :description,
                      image_url = :image, points = :points, available_stock = :stock, customer_limit = :customerLimit,
                      configuration_version = version + 1, version = version + 1
                  WHERE id = :id
                  """;
        jdbc.sql(sql).param("id", id.toString()).param("program", input.programId().toString())
                .param("name", input.name()).param("description", input.description()).param("image", input.imageUrl())
                .param("points", input.points()).param("stock", input.availableStock())
                .param("customerLimit", input.customerLimit() == null ? 1L : input.customerLimit()).update();
    }

    public void publish(UUID id, boolean reward, boolean published) {
        String sql = reward
                ? "UPDATE loyalty_rewards SET published = :published, configuration_version = version + 1, version = version + 1 WHERE id = :id"
                : "UPDATE loyalty_programs SET published = :published, version = version + 1 WHERE id = :id";
        jdbc.sql(sql).param("id", id.toString()).param("published", published).update();
    }

    public long configurationVersion(UUID rewardId) {
        return jdbc.sql("SELECT configuration_version FROM loyalty_rewards WHERE id = :id")
                .param("id", rewardId.toString()).query(Long.class).single();
    }

    public void moveStock(UUID rewardId, long delta) {
        jdbc.sql("""
                UPDATE loyalty_rewards SET available_stock = available_stock + :delta, version = version + 1
                WHERE id = :id
                """).param("id", rewardId.toString()).param("delta", delta).update();
    }

    public void audit(UUID target, UUID actor, String action, String previous, String current) {
        jdbc.sql("""
                INSERT INTO loyalty_catalog_audit
                    (target_id, actor_id, action, previous_value, current_value, occurred_at)
                VALUES (:target, :actor, :action, :previous, :current, UTC_TIMESTAMP(6))
                """).param("target", target.toString()).param("actor", actor.toString())
                .param("action", action).param("previous", previous).param("current", current).update();
    }

    private static Program programRow(ResultSet rs, String id, String prefix) throws SQLException {
        return new Program(UUID.fromString(id), rs.getString(prefix + "name"), rs.getString(prefix + "description"),
                instant(rs, "starts_at"), instant(rs, "ends_at"),
                Set.of(rs.getString("province_codes").split(",")), rs.getBoolean(prefix + "published"),
                rs.getLong(prefix + "version"));
    }

    private static Reward rewardRow(ResultSet rs, int row) throws SQLException {
        String programId = rs.getString("program_id");
        return new Reward(UUID.fromString(rs.getString("id")), UUID.fromString(programId), rs.getString("name"),
                rs.getString("description"), rs.getString("image_url"), rs.getLong("points"),
                rs.getLong("available_stock"), rs.getLong("customer_limit"), rs.getBoolean("published"),
                rs.getLong("version"), programRow(rs, programId, "p_"));
    }

    static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        LocalDateTime value = rs.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
