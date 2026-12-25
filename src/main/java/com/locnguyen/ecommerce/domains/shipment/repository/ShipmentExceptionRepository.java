package com.locnguyen.ecommerce.domains.shipment.repository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.shipment.dto.ShipmentExceptionModels.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Repository
@RequiredArgsConstructor
public class ShipmentExceptionRepository {
    private static final String READ = "shipment.exceptions.read";
    private static final String MANAGE = "shipment.exceptions.manage";
    private static final String FROM = " FROM shipment_exception_tasks t ";
    private static final String PROJECTION = """
            SELECT t.*, o.order_code, s.shipment_code, s.carrier,
                   TRIM(CONCAT_WS(' ', u.first_name, u.last_name)) AS assignee_name
            FROM shipment_exception_tasks t
            LEFT JOIN orders o ON o.id=t.order_id
            LEFT JOIN shipments s ON s.id=t.shipment_id
            LEFT JOIN users u ON u.id=t.assignee_id
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;

    private record ScopeSql(String predicate, MapSqlParameterSource params) {}
    public record StoredReplay(String hash, Receipt receipt) {}

    public PageImpl<Row> list(Filters filters, PageRequest pageable, boolean global, Set<UUID> warehouseIds) {
        ScopeSql scope = scope(global, warehouseIds);
        MapSqlParameterSource params = scope.params();
        StringBuilder where = new StringBuilder(" WHERE ").append(scope.predicate());
        addFilter(where, params, "t.source_family", "family", filters.sourceFamily());
        addFilter(where, params, "t.source_state", "sourceState", filters.sourceState());
        addFilter(where, params, "t.task_state", "taskState", filters.taskState());
        addFilter(where, params, "t.assignee_id", "assigneeId", filters.assigneeId());
        if (filters.warehouseId() != null) {
            where.append(" AND EXISTS (SELECT 1 FROM shipment_exception_task_warehouses w "
                    + "WHERE w.task_id=t.id AND w.warehouse_id=:filterWarehouse)");
            params.addValue("filterWarehouse", filters.warehouseId().toString());
        }
        long total = count("SELECT COUNT(*)" + FROM + where, params);
        List<Row> rows = jdbc.query(PROJECTION + where + " ORDER BY t.updated_at DESC, t.id LIMIT :limit OFFSET :offset",
                pageParams(params, pageable), this::row);
        return new PageImpl<>(rows, pageable, total);
    }

    public PageImpl<History> history(UUID id, PageRequest pageable) {
        MapSqlParameterSource params = new MapSqlParameterSource("id", id.toString());
        String where = " FROM shipment_exception_task_history WHERE task_id=:id";
        long total = count("SELECT COUNT(*)" + where, params);
        List<History> history = jdbc.query("SELECT *" + where
                + " ORDER BY revision DESC LIMIT :limit OFFSET :offset", pageParams(params, pageable),
                (rs, index) -> new History(uuid(rs, "id"), rs.getLong("revision"), uuid(rs, "actor_id"),
                        rs.getString("action"), rs.getString("reason"), parse(rs.getString("before_state")),
                        parse(rs.getString("after_state")), time(rs, "created_at")));
        return new PageImpl<>(history, pageable, total);
    }

    public PageImpl<Warehouse> warehouseFilters(PageRequest pageable, boolean global, Set<UUID> warehouseIds) {
        ScopeSql scope = scope(global, warehouseIds);
        String from = """
                FROM shipment_exception_tasks t JOIN shipment_exception_task_warehouses w ON w.task_id=t.id
                LEFT JOIN warehouses h ON h.id=w.warehouse_id WHERE
                """ + scope.predicate();
        long total = count("SELECT COUNT(DISTINCT w.warehouse_id) " + from, scope.params());
        List<Warehouse> result = jdbc.query("SELECT DISTINCT w.warehouse_id,h.name " + from
                + " ORDER BY h.name,w.warehouse_id LIMIT :limit OFFSET :offset", pageParams(scope.params(), pageable),
                (rs, index) -> new Warehouse(uuid(rs, "warehouse_id"), rs.getString("name")));
        return new PageImpl<>(result, pageable, total);
    }

    public PageImpl<Candidate> assigneeFilters(PageRequest pageable, boolean global, Set<UUID> warehouseIds) {
        ScopeSql scope = scope(global, warehouseIds);
        String from = """
                FROM shipment_exception_tasks t LEFT JOIN users u ON u.id=t.assignee_id
                WHERE t.assignee_id IS NOT NULL AND
                """ + scope.predicate();
        long total = count("SELECT COUNT(DISTINCT t.assignee_id) " + from, scope.params());
        List<Candidate> result = jdbc.query("""
                SELECT DISTINCT t.assignee_id,TRIM(CONCAT_WS(' ',u.first_name,u.last_name)) AS display_name
                """ + from + " ORDER BY display_name,t.assignee_id LIMIT :limit OFFSET :offset",
                pageParams(scope.params(), pageable),
                (rs, index) -> new Candidate(uuid(rs, "assignee_id"), rs.getString("display_name")));
        return new PageImpl<>(result, pageable, total);
    }

    public PageImpl<Candidate> assignees(UUID id, Row row, PageRequest pageable) {
        // Both independent action grants must be valid for the same full task scope.
        // Candidate filtering happens in SQL before count/paging; no all-account data leaves this endpoint.
        String where = """
                FROM users u WHERE u.is_deleted=FALSE AND u.status='ACTIVE'
                AND NOT EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id
                    WHERE ur.user_id=u.id AND r.name='CUSTOMER')
                AND (
                  (EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id
                      WHERE ur.user_id=u.id AND r.name IN ('ADMIN','SUPER_ADMIN'))
                   AND (SELECT COUNT(DISTINCT p.permission_code) FROM staff_permission_overrides p
                      WHERE p.user_id=u.id AND p.scope_type='GLOBAL' AND p.scope_key=''
                        AND p.effect='ALLOW' AND p.permission_code IN (:read,:manage))=2)
                  OR (:complete=TRUE
                      AND EXISTS (SELECT 1 FROM shipment_exception_task_warehouses w WHERE w.task_id=:task)
                      AND EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id
                          WHERE ur.user_id=u.id AND r.name='STAFF')
                      AND NOT EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id
                          WHERE ur.user_id=u.id AND r.name IN ('ADMIN','SUPER_ADMIN'))
                      AND NOT EXISTS (SELECT 1 FROM shipment_exception_task_warehouses w
                          WHERE w.task_id=:task AND NOT EXISTS (
                              SELECT 1 FROM staff_warehouse_assignments a
                              JOIN warehouses h ON h.id=a.warehouse_id
                              WHERE a.user_id=u.id AND a.kind='STAFF_ACCESS' AND a.warehouse_id=w.warehouse_id
                                AND h.is_deleted=FALSE AND h.status='ACTIVE'
                                AND (SELECT COUNT(DISTINCT p.permission_code) FROM staff_permission_overrides p
                                    WHERE p.user_id=u.id AND p.scope_type='WAREHOUSE' AND p.scope_key=w.warehouse_id
                                      AND p.effect='ALLOW' AND p.permission_code IN (:read,:manage))=2)))
                )
                """;
        MapSqlParameterSource params = new MapSqlParameterSource("task", id.toString())
                .addValue("complete", row.complete()).addValue("read", READ).addValue("manage", MANAGE);
        long total = count("SELECT COUNT(*) " + where, params);
        List<Candidate> candidates = jdbc.query("SELECT u.id, TRIM(CONCAT_WS(' ',u.first_name,u.last_name)) display_name "
                        + where + " ORDER BY display_name,u.id LIMIT :limit OFFSET :offset", pageParams(params, pageable),
                (rs, index) -> new Candidate(uuid(rs, "id"), rs.getString("display_name")));
        return new PageImpl<>(candidates, pageable, total);
    }

    public Optional<StoredReplay> replay(UUID id, UUID actorId, String key) {
        MapSqlParameterSource replayParams = new MapSqlParameterSource("actor", actorId.toString())
                .addValue("task", id.toString()).addValue("key", key);
        return jdbc.query("""
                SELECT request_hash,response FROM shipment_exception_task_replays
                WHERE actor_id=:actor AND task_id=:task AND idempotency_key=:key
                """, replayParams, (rs, index) -> new StoredReplay(rs.getString("request_hash"),
                decodeReceipt(rs.getString("response")))).stream().findFirst();
    }

    public Receipt save(Row before, UUID actorId, Action action, TaskState next, UUID assignee,
                        String reason, String key, String hash) {
        UUID id = before.id();
        long version = before.version() + 1;
        MapSqlParameterSource write = new MapSqlParameterSource("id", id.toString())
                .addValue("state", next.name()).addValue("assignee", assignee == null ? null : assignee.toString())
                .addValue("version", version).addValue("expected", before.version())
                .addValue("handoffVersion", action == Action.HANDOFF ? before.sourceVersion() : before.handoffSourceVersion());
        if (jdbc.update("""
                UPDATE shipment_exception_tasks SET task_state=:state,assignee_id=:assignee,version=:version,handoff_source_version=:handoffVersion,
                    updated_at=UTC_TIMESTAMP(6) WHERE id=:id AND version=:expected
                """, write) != 1) throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        jdbc.update("""
                INSERT INTO shipment_exception_task_history
                (id,task_id,revision,actor_id,action,reason,before_state,after_state,created_at)
                VALUES (:history,:task,:version,:actor,:action,:reason,:before,:after,UTC_TIMESTAMP(6))
                """, new MapSqlParameterSource("history", UUID.randomUUID().toString())
                .addValue("task", id.toString()).addValue("version", version).addValue("actor", actorId.toString())
                .addValue("action", action.name()).addValue("reason", reason)
                .addValue("before", snapshot(before, before.taskState(), before.assigneeId(), before.version()))
                .addValue("after", snapshot(before, next, assignee, version)));
        Receipt receipt = new Receipt(id, version, next, before.sourceState());
        MapSqlParameterSource replayParams = new MapSqlParameterSource("actor", actorId.toString())
                .addValue("task", id.toString()).addValue("key", key);
        jdbc.update("""
                INSERT INTO shipment_exception_task_replays
                  (actor_id,task_id,idempotency_key,request_hash,response,created_at)
                VALUES (:actor,:task,:key,:hash,:response,UTC_TIMESTAMP(6))
                """, replayParams.addValue("hash", hash).addValue("response", encode(receipt)));
        return receipt;
    }

    public Row scoped(UUID id, boolean global, Set<UUID> warehouseIds, boolean lock) {
        ScopeSql scope = scope(global, warehouseIds);
        // Lock only the task itself; authorization predicate is identical for direct and list reads.
        if (lock) {
            List<String> locks = jdbc.queryForList("SELECT t.id" + FROM + " WHERE t.id=:id AND " + scope.predicate()
                    + " FOR UPDATE", scope.params().addValue("id", id.toString()), String.class);
            if (locks.isEmpty()) throw new AppException(ErrorCode.NOT_FOUND);
        }
        return jdbc.query(PROJECTION + " WHERE t.id=:id AND " + scope.predicate(),
                scope.params().addValue("id", id.toString()), this::row).stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.NOT_FOUND));
    }

    private ScopeSql scope(boolean global, Set<UUID> warehouseIds) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        if (global) return new ScopeSql("1=1", params);
        if (warehouseIds.isEmpty()) return new ScopeSql("1=0", params);
        params.addValue("allowedWarehouses", warehouseIds.stream().map(UUID::toString).toList());
        return new ScopeSql("""
                t.scope_status='COMPLETE'
                AND EXISTS (SELECT 1 FROM shipment_exception_task_warehouses w WHERE w.task_id=t.id)
                AND NOT EXISTS (SELECT 1 FROM shipment_exception_task_warehouses w
                    WHERE w.task_id=t.id AND w.warehouse_id NOT IN (:allowedWarehouses))
                """, params);
    }

    public Map<UUID, List<Warehouse>> warehouses(List<Row> rows) {
        if (rows.isEmpty()) return Map.of();
        Map<UUID, List<Warehouse>> result = new HashMap<>();
        jdbc.query("""
                SELECT w.task_id,w.warehouse_id,h.name FROM shipment_exception_task_warehouses w
                LEFT JOIN warehouses h ON h.id=w.warehouse_id
                WHERE w.task_id IN (:ids) ORDER BY w.warehouse_id
                """, new MapSqlParameterSource("ids", rows.stream().map(row -> row.id().toString()).toList()),
                rs -> {
                    result.computeIfAbsent(uuid(rs, "task_id"), ignored -> new ArrayList<>())
                            .add(new Warehouse(uuid(rs, "warehouse_id"), rs.getString("name")));
                });
        return result;
    }

    private Row row(ResultSet rs, int index) throws SQLException {
        return new Row(uuid(rs, "id"), SourceFamily.valueOf(rs.getString("source_family")), uuid(rs, "source_id"),
                uuid(rs, "occurrence_id"), uuid(rs, "order_id"), rs.getString("order_code"), uuid(rs, "shipment_id"),
                rs.getString("shipment_code"), rs.getString("carrier"), SourceState.valueOf(rs.getString("source_state")),
                uuid(rs, "source_evidence_id"), rs.getObject("source_version", Long.class), rs.getString("scope_status"),
                rs.getObject("handoff_source_version", Long.class),
                TaskState.valueOf(rs.getString("task_state")), uuid(rs, "assignee_id"), rs.getString("assignee_name"),
                rs.getString("priority"), time(rs, "due_at"), rs.getLong("version"), time(rs, "created_at"), time(rs, "updated_at"));
    }

    private static UUID uuid(ResultSet rs, String column) throws SQLException {
        String value = rs.getString(column);
        return value == null ? null : UUID.fromString(value);
    }

    private static LocalDateTime time(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDateTime.class);
    }

    private static MapSqlParameterSource pageParams(MapSqlParameterSource params, PageRequest page) {
        return params.addValue("limit", page.getPageSize()).addValue("offset", page.getOffset());
    }

    private long count(String sql, MapSqlParameterSource params) {
        Long result = jdbc.queryForObject(sql, params, Long.class);
        return result == null ? 0 : result;
    }

    private static void addFilter(StringBuilder where, MapSqlParameterSource params, String column, String name, Object value) {
        if (value != null) {
            where.append(" AND ").append(column).append("=:").append(name);
            params.addValue(name, value.toString());
        }
    }

    private String snapshot(Row source, TaskState taskState, UUID assigneeId, long version) {
        var node = json.createObjectNode().put("taskState", taskState.name()).put("sourceState", source.sourceState().name())
                .put("writeVersion", version);
        if (source.sourceEvidenceId() == null) node.putNull("sourceEvidenceId");
        else node.put("sourceEvidenceId", source.sourceEvidenceId().toString());
        if (source.sourceVersion() == null) node.putNull("sourceVersion");
        else node.put("sourceVersion", source.sourceVersion());
        if (assigneeId == null) node.putNull("assigneeId"); else node.put("assigneeId", assigneeId.toString());
        return encode(node);
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException e) { throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR, e); }
    }

    private JsonNode parse(String value) {
        try { return value == null ? null : json.readTree(value); }
        catch (JsonProcessingException e) { throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR, e); }
    }

    private Receipt decodeReceipt(String value) {
        try { return json.readValue(value, Receipt.class); }
        catch (JsonProcessingException e) { throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR, e); }
    }

}
