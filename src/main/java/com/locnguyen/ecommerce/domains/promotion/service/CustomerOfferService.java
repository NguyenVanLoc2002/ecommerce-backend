package com.locnguyen.ecommerce.domains.promotion.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.promotion.dto.CustomerOffers.Grant;
import com.locnguyen.ecommerce.domains.promotion.dto.CustomerOffers.GrantStatus;
import com.locnguyen.ecommerce.domains.promotion.dto.CustomerOffers.InboxItem;
import com.locnguyen.ecommerce.domains.promotion.dto.CustomerOffers.IssueRequest;
import com.locnguyen.ecommerce.domains.promotion.dto.CustomerOffers.Receipt;
import com.locnguyen.ecommerce.domains.promotion.dto.CustomerOffers.Source;
import com.locnguyen.ecommerce.domains.promotion.repository.CustomerOfferRepository;
import com.locnguyen.ecommerce.domains.promotion.repository.CustomerOfferRepository.GrantRow;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CustomerOfferService {

    private final CustomerOfferRepository repository;

    @Transactional
    public Source setSource(UUID programId, boolean available, UUID actor) {
        if (!repository.programExists(programId)) {
            throw new AppException(ErrorCode.PROMOTION_NOT_FOUND);
        }
        repository.setAvailable(programId, available, actor, now());
        return new Source(programId, available);
    }

    @Transactional
    public Grant issue(UUID programId, UUID offerId, IssueRequest request, UUID actor) {
        Instant now = now();
        var local = now.atZone(ZoneId.systemDefault());
        String storageZone = local.getZone().getRules().isFixedOffset()
                ? local.format(DateTimeFormatter.ofPattern("xxx")) : local.getZone().getId();
        repository.issue(offerId, programId, request.voucherId(), request.customerId(), actor, now,
                local.toLocalDateTime(), storageZone);
        GrantRow grant = repository.lockIssued(offerId)
                .orElseThrow(() -> new AppException(ErrorCode.BAD_REQUEST, "An available source, active offer and customer are required"));
        if (!programId.equals(grant.programId()) || !request.customerId().equals(grant.customerId())
                || !request.voucherId().equals(grant.voucherId())) {
            throw new AppException(ErrorCode.CONFLICT, "The offer ID has already been used for another grant");
        }
        return toGrant(grant, grant.revokedAt(), now());
    }

    @Transactional
    public Grant revoke(UUID programId, UUID offerId, UUID actor) {
        GrantRow grant = repository.lockForProgram(offerId, programId)
                .orElseThrow(() -> new AppException(ErrorCode.NOT_FOUND));
        Instant now = now();
        if (grant.revokedAt() != null) {
            return toGrant(grant, grant.revokedAt(), now);
        }
        if (!now.isBefore(grant.expiresAt())) {
            throw new AppException(ErrorCode.CONFLICT, "The offer has expired");
        }
        repository.revoke(offerId, actor, now);
        return toGrant(grant, now, now);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PagedResponse<InboxItem> inbox(UUID customerId, int page, int size) {
        var pagination = PageRequest.of(page, size);
        Instant now = now();
        var localNow = LocalDateTime.ofInstant(now, ZoneId.systemDefault());
        var items = repository.inbox(customerId, now, localNow, pagination.getOffset(), size).stream()
                .map(row -> new InboxItem(row.id(), row.programId(), row.title(), row.issuedAt(), row.expiresAt(),
                        row.received() ? GrantStatus.RECEIVED : GrantStatus.ISSUED))
                .toList();
        return PagedResponse.of(new PageImpl<>(items, pagination, repository.inboxCount(customerId, now, localNow)));
    }

    @Transactional
    public Receipt acknowledge(UUID customerId, UUID offerId) {
        GrantRow grant = repository.lockForCustomer(offerId, customerId)
                .orElseThrow(() -> new AppException(ErrorCode.NOT_FOUND));
        Instant now = now();
        if (grant.revokedAt() != null || !now.isBefore(grant.expiresAt())) {
            throw new AppException(ErrorCode.CONFLICT, "The offer has expired or been revoked");
        }
        var localNow = LocalDateTime.ofInstant(now, ZoneId.systemDefault());
        String code = repository.activeVoucherCode(grant.programId(), grant.voucherId(), localNow)
                .orElseThrow(() -> new AppException(ErrorCode.CONFLICT, "The offer is no longer active"));
        Instant receivedAt = grant.receivedAt();
        if (receivedAt == null) {
            receivedAt = now;
            repository.acknowledge(offerId, receivedAt);
        }
        return new Receipt(offerId, code, receivedAt, grant.expiresAt());
    }

    private static Grant toGrant(GrantRow row, Instant revokedAt, Instant now) {
        GrantStatus status = GrantStatus.ISSUED;
        if (revokedAt != null) {
            status = GrantStatus.REVOKED;
        } else if (!now.isBefore(row.expiresAt())) {
            status = GrantStatus.EXPIRED;
        } else if (row.receivedAt() != null) {
            status = GrantStatus.RECEIVED;
        }
        return new Grant(row.id(), row.programId(), row.voucherId(), row.customerId(), row.issuedAt(),
                row.receivedAt(), row.expiresAt(), revokedAt, status);
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
