package com.locnguyen.ecommerce.domains.shipment.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.shipment.entity.Shipment;
import com.locnguyen.ecommerce.domains.shipment.entity.ShipmentBookingAttempt;
import com.locnguyen.ecommerce.domains.shipment.entity.ShipmentCancellationOperation;
import com.locnguyen.ecommerce.domains.shipment.enums.ShipmentStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.Arrays;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Appends authoritative exception evidence in the source transaction, not from
 * tracking timeline scans. Never mutates the operational source itself.
 */
@Repository
@RequiredArgsConstructor
public class ShipmentExceptionSourceRepository {

    private final JdbcTemplate jdbc;
    private final EntityManager entityManager;
    private final ObjectMapper json;

    public void refreshShipment(Shipment shipment) {
        entityManager.refresh(shipment, LockModeType.PESSIMISTIC_WRITE);
    }

    public void refreshCancellation(ShipmentCancellationOperation operation) {
        entityManager.refresh(operation, LockModeType.PESSIMISTIC_WRITE);
    }

    public boolean blocksManualProgress(UUID orderId) {
        CancellationState cancellation = currentCancellation(orderId);
        return cancellation != null && !"REJECTED".equals(cancellation.status());
    }

    public void bookingChanged(ShipmentBookingAttempt attempt, UUID orderId) {
        String status = attempt.getStatus().name();
        if (!Set.of("UNKNOWN", "PENDING", "SUCCEEDED").contains(status)) return;
        entityManager.flush();
        SourceRow source = lockSource("shipment_booking_attempts", attempt.getId(), status);
        Shipment shipment = attempt.getShipment();
        project("BOOKING_UNKNOWN", attempt.getId(), attempt.getId(), orderId,
                shipment.getId(), status, attempt.getId(), source.version(), "BOOKING_TRANSITION",
                status.equals("UNKNOWN"));
    }

    public void cancellationChanged(ShipmentCancellationOperation operation) {
        String status = operation.getStatus().name();
        if (!Set.of("UNKNOWN", "CONFIRMED", "REJECTED").contains(status)) return;
        entityManager.flush();
        SourceRow source = lockSource("shipment_cancellation_operations", operation.getId(), status);
        UUID shipmentId = operation.getShipment() == null ? null : operation.getShipment().getId();
        project("CANCELLATION_UNKNOWN", operation.getId(), operation.getId(), operation.getOrderId(),
                shipmentId, status, operation.getId(), source.version(), "CANCELLATION_TRANSITION",
                status.equals("UNKNOWN"));
        if ("CONFIRMED".equals(status) || "REJECTED".equals(status)) {
            adjudicate(operation, source.version(), status);
        }
    }

    public void deliveryTransition(Shipment shipment, UUID orderId, ShipmentStatus previous, ShipmentStatus next,
                                   boolean manual, String providerStatus) {
        if (previous == next || (next != ShipmentStatus.FAILED && next != ShipmentStatus.RETURNED)) return;
        // A normalized FAILED can also mean cancellation or IN_RETURN (AhaMove).
        // Explicit accepted manual failure or raw provider FAILED is the supported evidence;
        // ambiguous raw statuses must not create an ordinary delivery-failure task.
        if (next == ShipmentStatus.FAILED && !manual
                && !"FAILED".equals(providerStatus == null ? "" : providerStatus.trim().toUpperCase(Locale.ROOT))) return;
        entityManager.flush();
        SourceRow source = lockSource("shipments", shipment.getId(), next.name());
        String family = next == ShipmentStatus.FAILED ? "DELIVERY_FAILED" : "SHIPMENT_RETURNED";
        // FAILED and RETURNED cannot recur in the approved shipment lifecycle.
        // The stable identity is per accepted source transition kind and shipment.
        UUID occurrenceId = UUID.nameUUIDFromBytes((family + ":" + shipment.getId())
                .getBytes(StandardCharsets.UTF_8));
        UUID evidenceId = UUID.randomUUID();
        String origin = (manual ? "MANUAL_" : "PROVIDER_") + previous.name() + "_TO_" + next.name();
        if (next == ShipmentStatus.FAILED) {
            CancellationState cancellation = currentCancellation(orderId);
            if (cancellation != null && "CONFIRMED".equals(cancellation.status())) return;
            if (cancellation != null && Set.of("PENDING", "UNKNOWN").contains(cancellation.status())) {
                if (!manual && shipment.getId().toString().equals(cancellation.shipmentId())) {
                    retainPendingFailure(shipment.getId(), occurrenceId, orderId,
                        evidenceId, source.version(), origin, cancellation.id());
                }
                return;
            }
        }
        project(family, shipment.getId(), occurrenceId, orderId, shipment.getId(),
                next.name(), evidenceId, source.version(), origin, true);
    }

    private SourceRow lockSource(String table, UUID id, String expectedState) {
        // Only called with compile-time table names above. Flush first so a stale JPA
        // transition fails before projection, and retain the source lock through commit.
        SourceRow row = jdbc.queryForObject("SELECT status, version FROM " + table + " WHERE id = ? FOR UPDATE",
                (rs, n) -> new SourceRow(rs.getString(1), rs.getLong(2)), id.toString());
        if (row == null || !expectedState.equals(row.state())) {
            throw new IllegalStateException("Exception source transition was not persisted");
        }
        return row;
    }

    private CancellationState currentCancellation(UUID orderId) {
        // All cancellation transitions and shipment status transitions hold the order
        // lock before accessing cancellation rows. This locking read sees current
        // committed state even when the enclosing transaction was started earlier.
        List<CancellationState> rows = jdbc.query("""
                SELECT id, status, shipment_id FROM shipment_cancellation_operations
                WHERE order_id = ? FOR UPDATE
                """, (rs, n) -> new CancellationState(rs.getString(1), rs.getString(2), rs.getString(3)), orderId.toString());
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void retainPendingFailure(UUID shipmentId, UUID occurrenceId, UUID orderId,
                                      UUID evidenceId, long sourceVersion, String origin, String cancellationId) {
        Scope scope = captureScope(orderId);
        jdbc.update("""
                INSERT INTO shipment_exception_pending_failures
                (shipment_id, order_id, occurrence_id, evidence_id, source_version,
                 scope_status, scope_evidence, warehouse_ids, actor_id, origin,
                 cancellation_operation_id, disposition, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', UTC_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE shipment_id = shipment_id
                """, shipmentId.toString(), orderId.toString(), occurrenceId.toString(),
                evidenceId.toString(), sourceVersion, scope.complete() ? "COMPLETE" : "INCOMPLETE",
                encode(scope.evidence()), encode(scope.complete() ? scope.warehouses() : Set.of()),
                actorId(), origin, cancellationId);
    }

    private void adjudicate(ShipmentCancellationOperation operation, long decisionVersion, String decisionState) {
        List<PendingFailure> rows = jdbc.query("""
                SELECT shipment_id, order_id, occurrence_id, evidence_id, source_version,
                       scope_status, scope_evidence, warehouse_ids, actor_id, origin
                FROM shipment_exception_pending_failures
                WHERE cancellation_operation_id = ? AND disposition = 'PENDING' FOR UPDATE
                """, (rs, n) -> new PendingFailure(rs.getString("shipment_id"), rs.getString("order_id"),
                rs.getString("occurrence_id"), rs.getString("evidence_id"), rs.getLong("source_version"),
                rs.getString("scope_status"), rs.getString("scope_evidence"), rs.getString("warehouse_ids"),
                rs.getString("actor_id"), rs.getString("origin")), operation.getId().toString());
        String decisionActor = actorId();
        for (PendingFailure pending : rows) {
            boolean matches = operation.getOrderId().toString().equals(pending.orderId())
                    && operation.getShipment() != null
                    && operation.getShipment().getId().toString().equals(pending.shipmentId());
            boolean admitted = matches && "REJECTED".equals(decisionState);
            String decisionReason = !matches ? "NONMATCHING_SOURCE"
                    : admitted ? "MATCHED_REJECTION" : "CONFIRMED_CANCELLATION";
            if (admitted) {
                var existing = jdbc.query("""
                        SELECT source_evidence_id, source_version FROM shipment_exception_tasks
                        WHERE source_family='DELIVERY_FAILED' AND source_id=? AND occurrence_id=? FOR UPDATE
                        """, (rs, n) -> new ExistingEvidence(rs.getString(1), rs.getLong(2)),
                        pending.shipmentId(), pending.occurrenceId());
                if (existing.isEmpty()) {
                    openTask("DELIVERY_FAILED", pending.shipmentId(), pending.occurrenceId(),
                            pending.orderId(), pending.shipmentId(), "FAILED", pending.evidenceId(),
                            pending.sourceVersion(), pending.origin(), pending.actorId(), pending.scopeStatus(),
                            pending.scopeEvidence(), decodeWarehouses(pending.warehouseIds()));
                } else if (!pending.evidenceId().equals(existing.get(0).id())
                        || pending.sourceVersion() != existing.get(0).version()) {
                    // Never overwrite an independently recorded occurrence with inconsistent evidence.
                    admitted = false;
                    decisionReason = "EXISTING_SOURCE_CONFLICT";
                }
            }
            int changed = jdbc.update("""
                    UPDATE shipment_exception_pending_failures
                    SET disposition = ?, decided_at = UTC_TIMESTAMP(6), decision_version = ?,
                        decision_actor_id = ?, decision_state = ?, decision_reason = ?
                    WHERE shipment_id = ? AND disposition = 'PENDING'
                    """, admitted ? "ADMITTED" : "SUPPRESSED", decisionVersion, decisionActor,
                    decisionState, decisionReason, pending.shipmentId());
            if (changed != 1) throw new IllegalStateException("Pending failure adjudication lost its state");
        }
    }

    private List<String> decodeWarehouses(String value) {
        try {
            return Arrays.asList(json.readValue(value, String[].class));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not decode original warehouse evidence", failure);
        }
    }

    private void project(String family, UUID sourceId, UUID occurrenceId, UUID orderId, UUID shipmentId,
                         String sourceState, UUID evidenceId, long sourceVersion, String reason,
                         boolean mayOpen) {
        List<Task> existing = jdbc.query("""
                SELECT id, source_state, source_evidence_id, source_version, task_state, assignee_id, version
                FROM shipment_exception_tasks
                WHERE source_family = ? AND source_id = ? AND occurrence_id = ?
                FOR UPDATE
                """, (rs, n) -> new Task(rs.getString("id"), rs.getString("source_state"),
                rs.getString("source_evidence_id"), rs.getLong("source_version"), rs.getString("task_state"),
                rs.getString("assignee_id"), rs.getLong("version")),
                family, sourceId.toString(), occurrenceId.toString());
        String actorId = actorId();
        if (existing.isEmpty()) {
            if (!mayOpen) return;
            Scope scope = captureScope(orderId);
            openTask(family, sourceId.toString(), occurrenceId.toString(), orderId.toString(),
                    shipmentId == null ? null : shipmentId.toString(), sourceState, evidenceId.toString(),
                    sourceVersion, reason, actorId, scope.complete() ? "COMPLETE" : "INCOMPLETE",
                    encode(scope.evidence()), scope.complete() ? scope.warehouses() : Set.of());
            return;
        }

        Task item = existing.get(0);
        // Status repeats are not new occurrences. Older source evidence cannot regress the queue.
        if (item.sourceState().equals(sourceState) || item.sourceVersion() >= sourceVersion) return;
        long nextRevision = item.version() + 1;
        // Source proof updates metadata only; task closure is separately authorized.
        int changed = jdbc.update("""
                UPDATE shipment_exception_tasks SET source_state = ?, source_evidence_id = ?,
                source_version = ?, version = ?, updated_at = UTC_TIMESTAMP(6)
                WHERE id = ? AND version = ?
                """, sourceState, evidenceId.toString(), sourceVersion, nextRevision, item.id(), item.version());
        if (changed != 1) throw new IllegalStateException("Exception source update lost its revision");
        appendHistory(item.id(), nextRevision, actorId, "SOURCE_STATUS_CHANGED", reason,
                snapshot(item.taskState(), item.assigneeId(), item.sourceState(), item.sourceEvidenceId(),
                        item.sourceVersion()),
                snapshot(item.taskState(), item.assigneeId(), sourceState, evidenceId.toString(), sourceVersion));
    }

    private void openTask(String family, String sourceId, String occurrenceId, String orderId,
                          String shipmentId, String sourceState, String evidenceId, long sourceVersion,
                          String reason, String actorId, String scopeStatus, String scopeEvidence,
                          Iterable<String> warehouses) {
        String taskId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO shipment_exception_tasks
                (id, source_family, source_id, occurrence_id, order_id, shipment_id,
                 source_state, source_evidence_id, source_version, scope_status, scope_evidence,
                 task_state, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'OPEN', 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, taskId, family, sourceId, occurrenceId, orderId, shipmentId, sourceState,
                evidenceId, sourceVersion, scopeStatus, scopeEvidence);
        if ("COMPLETE".equals(scopeStatus)) {
            for (String warehouseId : warehouses) {
                jdbc.update("INSERT INTO shipment_exception_task_warehouses (task_id, warehouse_id) VALUES (?, ?)",
                        taskId, warehouseId);
            }
        }
        appendHistory(taskId, 0, actorId, "SOURCE_OPENED", reason, null,
                snapshot("OPEN", null, sourceState, evidenceId, sourceVersion));
    }

    private Scope captureScope(UUID orderId) {
        // Compare every historical ORDER reservation, irrespective of release state,
        // against the complete set of ordered variant quantities. Never infer warehouses
        // from current inventory, carrier, default warehouse or a subset of holds.
        String orderCode = jdbc.queryForObject("SELECT order_code FROM orders WHERE id = ?",
                String.class, orderId.toString());
        List<Map<String, Object>> lines = jdbc.queryForList("""
                SELECT id AS line_id, variant_id, quantity
                FROM order_items WHERE order_id = ? ORDER BY id
                """, orderId.toString());
        List<Map<String, Object>> holds = jdbc.queryForList("""
                SELECT id AS reservation_id, variant_id, warehouse_id, quantity, status
                FROM inventory_reservations
                WHERE reference_type = 'ORDER' AND reference_id = ? ORDER BY id
                """, orderCode);
        Map<String, Long> lineQuantities = new LinkedHashMap<>();
        Map<String, Long> holdQuantities = new LinkedHashMap<>();
        Set<String> warehouses = new LinkedHashSet<>();
        boolean complete = !lines.isEmpty() && !holds.isEmpty();
        for (Map<String, Object> line : lines) complete &= accumulate(line, lineQuantities);
        for (Map<String, Object> hold : holds) {
            complete &= accumulate(hold, holdQuantities);
            Object warehouse = hold.get("warehouse_id");
            if (warehouse == null) complete = false;
            else warehouses.add(warehouse.toString());
        }
        complete &= !warehouses.isEmpty() && lineQuantities.equals(holdQuantities);
        return new Scope(complete, warehouses, Map.of("kind", "HISTORICAL_ORDER_RESERVATIONS",
                "lines", lines, "reservations", holds, "complete", complete));
    }

    private static boolean accumulate(Map<String, Object> row, Map<String, Long> quantities) {
        Object variant = row.get("variant_id");
        Object quantity = row.get("quantity");
        if (variant == null || !(quantity instanceof Number value) || value.longValue() <= 0) return false;
        quantities.merge(variant.toString(), value.longValue(), Math::addExact);
        return true;
    }

    private String actorId() {
        return SecurityUtils.getCurrentUsername().flatMap(username ->
                jdbc.query("SELECT id FROM users WHERE email = ?", (rs, n) -> rs.getString(1), username)
                        .stream().findFirst()).orElse(null);
    }

    private void appendHistory(String taskId, long revision, String actorId, String action, String reason,
                               Map<String, Object> before, Map<String, Object> after) {
        jdbc.update("""
                INSERT INTO shipment_exception_task_history
                (id, task_id, revision, actor_id, action, reason, before_state, after_state, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, UTC_TIMESTAMP(6))
                """, UUID.randomUUID().toString(), taskId, revision, actorId, action, reason,
                before == null ? null : encode(before), encode(after));
    }

    private static Map<String, Object> snapshot(String taskState, String assigneeId, String sourceState,
                                                String sourceEvidenceId, long sourceVersion) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("taskState", taskState);
        snapshot.put("assigneeId", assigneeId);
        snapshot.put("sourceState", sourceState);
        snapshot.put("sourceEvidenceId", sourceEvidenceId);
        snapshot.put("sourceVersion", sourceVersion);
        return snapshot;
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not encode exception evidence", failure);
        }
    }

    private record CancellationState(String id, String status, String shipmentId) {}
    private record PendingFailure(String shipmentId, String orderId, String occurrenceId, String evidenceId,
                                  long sourceVersion, String scopeStatus, String scopeEvidence,
                                  String warehouseIds, String actorId, String origin) {}
    private record ExistingEvidence(String id, long version) {}
    private record SourceRow(String state, long version) {}
    private record Task(String id, String sourceState, String sourceEvidenceId, long sourceVersion,
                        String taskState, String assigneeId, long version) {}
    private record Scope(boolean complete, Set<String> warehouses, Map<String, Object> evidence) {}
}
