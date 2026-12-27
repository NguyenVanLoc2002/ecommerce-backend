package com.locnguyen.ecommerce.domains.shipment.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public final class ShipmentExceptionModels {
    private ShipmentExceptionModels() {}

    public enum SourceFamily { BOOKING_UNKNOWN, CANCELLATION_UNKNOWN, DELIVERY_FAILED, SHIPMENT_RETURNED }
    public enum SourceState { UNKNOWN, PENDING, SUCCEEDED, CONFIRMED, REJECTED, FAILED, RETURNED }
    public enum TaskState { OPEN, IN_PROGRESS, HANDOFF, RESOLVED }
    public enum Action { ASSIGN, START, HANDOFF, REOPEN, CLOSE }

    public record Filters(SourceFamily sourceFamily, SourceState sourceState, TaskState taskState,
                          UUID assigneeId, UUID warehouseId) {}
    public record Capabilities(boolean canRead, boolean canManage, boolean canClose) {}
    public record Command(Long writeVersion, String idempotencyKey, String reason, UUID assigneeId) {}
    public record Receipt(UUID id, long writeVersion, TaskState taskState, SourceState sourceState) {}
    public record Candidate(UUID id, String displayName) {}
    public record Warehouse(UUID id, String name) {}
    public record History(UUID id, long revision, UUID actorId, String action, String reason,
                          JsonNode beforeState, JsonNode afterState, LocalDateTime createdAt) {}
    public record Task(UUID id, SourceFamily sourceFamily, UUID sourceId, UUID occurrenceId, UUID orderId,
                       String orderCode, UUID shipmentId, String shipmentCode, String carrier,
                       SourceState sourceState, UUID sourceEvidenceId, Long sourceVersion, boolean sourceResolved,
                       String scopeStatus, List<UUID> warehouseIds, List<Warehouse> warehouses,
                       TaskState taskState, UUID assigneeId, String assigneeName, String priority, LocalDateTime dueAt,
                       long writeVersion, LocalDateTime createdAt, LocalDateTime updatedAt,
                       boolean canManage, boolean canClose, boolean canReopen) {}
    public record Row(UUID id, SourceFamily sourceFamily, UUID sourceId, UUID occurrenceId, UUID orderId,
                       String orderCode, UUID shipmentId, String shipmentCode, String carrier,
                       SourceState sourceState, UUID sourceEvidenceId, Long sourceVersion,
                       String scopeStatus, Long handoffSourceVersion, TaskState taskState, UUID assigneeId, String assigneeName,
                       String priority, LocalDateTime dueAt, long version, LocalDateTime createdAt,
                       LocalDateTime updatedAt) {
        public boolean complete() { return "COMPLETE".equals(scopeStatus); }
        public boolean canReopen() {
            return taskState == TaskState.HANDOFF && sourceState == SourceState.UNKNOWN
                    && sourceEvidenceId != null && sourceVersion != null && handoffSourceVersion != null
                    && sourceVersion > handoffSourceVersion;
        }
        public boolean sourceResolved() {
            return sourceEvidenceId != null && sourceVersion != null
                    && ((sourceFamily == SourceFamily.BOOKING_UNKNOWN && sourceState == SourceState.SUCCEEDED)
                    || (sourceFamily == SourceFamily.CANCELLATION_UNKNOWN
                    && (sourceState == SourceState.CONFIRMED || sourceState == SourceState.REJECTED)));
        }
    }
}
