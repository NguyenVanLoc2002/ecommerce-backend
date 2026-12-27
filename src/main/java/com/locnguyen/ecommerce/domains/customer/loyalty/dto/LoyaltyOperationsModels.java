package com.locnguyen.ecommerce.domains.customer.loyalty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class LoyaltyOperationsModels {
    private LoyaltyOperationsModels() {}

    public enum Preparation { NOT_STARTED, PREPARING, READY }
    public enum OperationAction { ASSIGN, UNASSIGN, PREPARE, READY, REOPEN }
    public enum Section { ACCEPTED, WORKLOAD, BACKLOG, LEDGER }

    public record Capabilities(boolean assignmentManage, boolean preparationWrite, boolean reportRead) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Metadata(UUID cycleId, UUID assigneeId, boolean assignmentKnown, Preparation preparation) {
        public static Metadata unknown() {
            return new Metadata(null, null, false, null);
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Operations(UUID redemptionId, long revision, UUID cycleId, UUID assigneeId,
            boolean assignmentKnown, boolean assigneeEligible, Preparation preparation, Set<OperationAction> allowedActions) {}

    public record Assignee(UUID id, String displayName) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Change(long revision, String action, UUID actorId, Instant occurredAt, String reason, String scope,
            Metadata before, Metadata after) {}

    public record AssignmentInput(@NotNull @PositiveOrZero @JsonDeserialize(using = LoyaltyDtos.IntegerInput.class) Long revision,
            @JsonProperty(value = "assigneeId", required = true) UUID assigneeId, @NotBlank @Size(max = 500) String reason) {}

    public record PreparationInput(@NotNull @PositiveOrZero @JsonDeserialize(using = LoyaltyDtos.IntegerInput.class) Long revision,
            @NotNull Preparation preparation, @NotBlank @Size(max = 500) String reason) {}

    public record ReportRequest(LocalDate fromDate, LocalDate toDate, UUID programId, UUID rewardId) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record ReportFilter(LocalDate fromDate, LocalDate toDate, UUID programId, UUID rewardId) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record ReportRow(String id, UUID redemptionId, UUID programId, UUID rewardId,
            Instant occurredAt, String action, String status, UUID assigneeId, boolean assignmentKnown,
            UUID cycleId, Long pointsDelta) {}

    public record Summary(long acceptedCount, long recordedWorkloadCount, long fulfilledCount,
            long replacementFulfilledCount, long backlogCount, long debitPoints, long reversalPoints,
            long netPoints, long ledgerEntryCount, long workloadAssignmentKnownCount, long workloadAssignmentUnknownCount,
            Map<String, Long> workloadByAction, Map<String, Long> backlogByStatus,
            Map<String, Long> backlogByAssignee, Map<String, Map<String,Long>> backlogByStatusAndAssignee) {}

    public record Snapshot(String token, Instant asOf, Instant expiresAt, ReportFilter filter, Summary summary) {}

    public record CachedReport(Snapshot snapshot, Map<Section, List<ReportRow>> rows) {}
}
