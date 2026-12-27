package com.locnguyen.ecommerce.domains.payment.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;

public final class IndependentRefundModels {
    private IndependentRefundModels() {}

    public enum State { REQUESTED, APPROVED, EXECUTING, UNKNOWN, VERIFY_PENDING, SETTLED, CANCELLED }
    public enum ReasonCategory { PREPAID_CANCELLED, PREPAID_ERROR, COD_PAID }

    public record Capabilities(boolean enabled, boolean canRead, boolean canRequest, boolean canApprove,
                               boolean canExecute, boolean canVerify) {}
    public record Create(UUID paymentId, BigDecimal amount, ReasonCategory reasonCategory, String reason,
                         String idempotencyKey) {}
    public record Command(String writeVersion, String idempotencyKey, String reason, String settlementAccount,
                          String settlementReference, String settlementCurrency, BigDecimal settlementAmount,
                          String evidenceRef, String evidenceKind, Boolean confirmedSingleTransfer, Boolean confirmedNoDebit,
                          String evidenceSource, String actualTransferAt, Boolean confirmedCollectionBeforeTransfer) {}
    public record Eligibility(UUID paymentId, String paymentCode, UUID orderId, String orderCode,
                              @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal amount,
                              @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal heldAmount,
                              @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal refundedAmount,
                              @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal remainingAmount, String currency, String settlementCurrency,
                              boolean eligible, String reason, UUID collectionEvidenceId) {}
    public record Snapshot(Eligibility eligibility, String providerCurrency, BigDecimal providerAmount,
                           BigDecimal exchangeRate, String method, String orderState) {}
    public record Case(UUID id, UUID paymentId, String paymentCode, UUID orderId, String orderCode,
                      UUID refundId, String refundCode, @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal amount, String currency,
                      State state, String writeVersion, UUID makerId, UUID checkerId, UUID executorId,
                      UUID verifierId, ReasonCategory reasonCategory, String reason,
                      String settlementAccount, String settlementReference, String settlementCurrency,
                      @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal settlementAmount, String evidenceRef,
                      String evidenceSource, String actualTransferAt, String evidenceRecordedAt, String verifiedAt,
                      String evidenceRevision, String collectionObservedAt, String approvedAt,
                      Boolean confirmedCollectionBeforeTransfer, LocalDateTime createdAt,
                      LocalDateTime updatedAt, List<String> allowedActions) {
        @JsonProperty(access=JsonProperty.Access.READ_ONLY)
        public String collectionChronology() { return "DOCUMENTARY_CONFIRMATION_REQUIRED"; }
        @JsonProperty(access=JsonProperty.Access.READ_ONLY)
        public String chronologyStatus() {
            if (actualTransferAt==null) return "PENDING_TRANSFER_PROOF";
            if (collectionObservedAt==null || approvedAt==null || evidenceRecordedAt==null) return "MISSING_TRUSTED_MILESTONE";
            try {
                Instant observed=Instant.parse(collectionObservedAt), approved=Instant.parse(approvedAt);
                Instant actual=OffsetDateTime.parse(actualTransferAt).toInstant(), recorded=Instant.parse(evidenceRecordedAt);
                if (observed.isAfter(approved) || actual.isBefore(approved) || actual.isAfter(recorded)) return "CONTRADICTORY";
                return "DOCUMENTARY_CONFIRMATION_REQUIRED";
            } catch (DateTimeParseException ex) { return "MISSING_TRUSTED_MILESTONE"; }
        }
        public Case withActions(List<String> actions) {
            return new Case(id,paymentId,paymentCode,orderId,orderCode,refundId,refundCode,amount,currency,
                    state,writeVersion,makerId,checkerId,executorId,verifierId,reasonCategory,reason,
                    settlementAccount,settlementReference,settlementCurrency,settlementAmount,evidenceRef,evidenceSource,actualTransferAt,evidenceRecordedAt,verifiedAt,evidenceRevision,
                    collectionObservedAt,approvedAt,confirmedCollectionBeforeTransfer,createdAt,updatedAt,actions);
        }
    }
    public record Row(Case view, String providerCurrency, BigDecimal providerAmount, BigDecimal exchangeRate,
                      UUID collectionEvidenceId) {}
    public record History(long revision, UUID actorId, String action, String reason, State beforeState,
                          State afterState, String evidenceRef, String evidenceSource, String actualTransferAt,
                          String evidenceRecordedAt, String verifiedAt, String evidenceRevision, String collectionObservedAt, String approvedAt,
                          Boolean confirmedCollectionBeforeTransfer, LocalDateTime createdAt) {
        @JsonProperty(access=JsonProperty.Access.READ_ONLY)
        public String collectionChronology() { return "DOCUMENTARY_CONFIRMATION_REQUIRED"; }
    }
    public record Replay(String hash, Case receipt) {}
}
