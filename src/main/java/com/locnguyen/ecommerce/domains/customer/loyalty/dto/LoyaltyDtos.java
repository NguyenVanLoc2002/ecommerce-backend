package com.locnguyen.ecommerce.domains.customer.loyalty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.io.IOException;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class LoyaltyDtos {
    private LoyaltyDtos() {}

    public enum Status {
        ACCEPTED, HANDOVER_PENDING, FULFILLED, CLAIM_REQUESTED, REPLACEMENT_PENDING, CANCELLED, REFUNDED
    }

    public enum ActionType {
        BEGIN_HANDOVER, FULFILL, CANCEL, SHOP_UNABLE, REFUND, EXCEPTIONAL_REFUND,
        REPLACE, FULFILL_REPLACEMENT, REJECT_CLAIM, REPLACEMENT_UNABLE, CONFIRM_RESTOCK
    }

    public enum ClaimType { DEFECTIVE, DAMAGED, WRONG_ITEM, FULFILLMENT_ERROR }

    public record ProgramInput(@NotBlank @Size(max = 150) String name, @Size(max = 1000) String description,
            @NotNull Instant startsAt, @NotNull Instant endsAt,
            @NotEmpty @Size(max = 100) Set<@NotNull @Pattern(regexp = "[0-9]{2}") String> provinceCodes,
            @PositiveOrZero @JsonDeserialize(using = IntegerInput.class) Long version) {}

    public record RewardInput(@NotNull UUID programId, @NotBlank @Size(max = 150) String name,
            @Size(max = 1000) String description, @Size(max = 500) String imageUrl,
            @NotNull @Positive @JsonDeserialize(using = IntegerInput.class) Long points, @NotNull @PositiveOrZero @JsonDeserialize(using = IntegerInput.class) Long availableStock,
            @Positive @JsonDeserialize(using = IntegerInput.class) Long customerLimit, @PositiveOrZero @JsonDeserialize(using = IntegerInput.class) Long version) {}

    public record Publication(@NotNull @PositiveOrZero @JsonDeserialize(using = IntegerInput.class) Long version, @NotNull Boolean published) {}

    public record Program(UUID id, String name, String description, Instant startsAt, Instant endsAt,
            Set<String> provinceCodes, boolean published, long version) {
        public boolean activeAt(Instant now) {
            return published && !now.isBefore(startsAt) && now.isBefore(endsAt);
        }
    }

    public record Reward(UUID id, UUID programId, String name, String description, String imageUrl, long points,
            long availableStock, long customerLimit, boolean published, long version,
            Program program) {}

    public record Catalog(long availablePoints, long recoveryPoints, PagedResponse<Reward> rewards) {}

    public record CreateRedemption(@NotNull UUID rewardId, @NotNull @PositiveOrZero @JsonDeserialize(using = IntegerInput.class) Long rewardVersion,
            @NotNull UUID addressId) {}

    public record Cancel(@NotBlank @Size(max = 500) String reason) {}

    public record Claim(@NotBlank @Size(max = 500) String reason, @NotNull ClaimType claimType,
            @NotBlank @Size(max = 100) String documentRef) {}

    public record Action(@NotNull ActionType action, @NotBlank @Size(max = 500) String reason,
            @NotBlank @Size(max = 100) String documentRef, Instant receivedAt, boolean restockConfirmed) {}

    public record Delivery(String receiverName, String phoneNumber, String fullAddress,
            String provinceCode, String wardCode) {}

    public record AuditEvent(String action, UUID actorId, String reason, String documentRef, Instant occurredAt,
            long availableBefore, long availableAfter) {}

    public record Redemption(UUID redemptionId, UUID customerId, UUID rewardId, UUID programId, String rewardName,
            long rewardVersion, long points, long availablePoints, Status status, Instant acceptedAt,
            Instant targetAt, Instant receivedAt, boolean reviewRequired, List<AuditEvent> events,
            @JsonInclude(JsonInclude.Include.NON_NULL) Delivery delivery,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean restockPending) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record LedgerEntry(long id, String type, String sourceRef, String policyVersion, UUID orderId,
            UUID redemptionId, Long originalDebitId, String documentType, String documentRef, long availableDelta,
            long qualifyingDelta, long recoveryDelta, Long availableBefore, Long availableAfter, String tierBefore,
            String tierAfter, String actor, String reason, Instant occurredAt) {}

    public record LedgerFilter(String type, Instant from, Instant to, String documentRef) {}

    public record AdjustmentInput(@NotNull @JsonDeserialize(using = IntegerInput.class) Long availableDelta, @NotNull @JsonDeserialize(using = IntegerInput.class) Long qualifyingDelta,
            @NotBlank @Size(max = 500) String reason, @NotBlank @Size(max = 100) String documentRef) {}

    public record ApprovalInput(@NotBlank @Size(max = 500) String reason,
            @NotBlank @Size(max = 100) String documentRef) {}

    public record Adjustment(UUID id, UUID customerId, long availableDelta, long qualifyingDelta, String status,
            UUID requestedBy, UUID approvedBy, String reason, String documentRef) {}
    public static final class IntegerInput extends JsonDeserializer<Long> {
        @Override
        public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return (Long) context.handleUnexpectedToken(Long.class, parser);
            }
            return parser.getLongValue();
        }
    }
}
