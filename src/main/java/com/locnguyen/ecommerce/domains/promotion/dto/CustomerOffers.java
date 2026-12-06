package com.locnguyen.ecommerce.domains.promotion.dto;

import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.UUID;

public final class CustomerOffers {

    private CustomerOffers() {}

    public enum GrantStatus { ISSUED, RECEIVED, EXPIRED, REVOKED }

    public record SourceRequest(@NotNull Boolean available) {}
    public record Source(UUID programId, boolean available) {}

    public record IssueRequest(@NotNull UUID customerId, @NotNull UUID voucherId) {}

    public record Grant(UUID id, UUID programId, UUID voucherId, UUID customerId,
                        Instant issuedAt, Instant receivedAt, Instant expiresAt, Instant revokedAt,
                        GrantStatus status) {}

    public record InboxItem(UUID id, UUID programId, String title, Instant issuedAt, Instant expiresAt,
                            GrantStatus status) {}

    public record Receipt(UUID id, String voucherCode, Instant receivedAt, Instant expiresAt) {}
}
