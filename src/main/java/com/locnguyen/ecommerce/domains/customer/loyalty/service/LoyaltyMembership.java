package com.locnguyen.ecommerce.domains.customer.loyalty.service;

import static com.locnguyen.ecommerce.domains.customer.loyalty.service.LoyaltyCommands.reject;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.*;
import com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyAdjustmentRepository;
import com.locnguyen.ecommerce.domains.customer.loyalty.service.LoyaltyAccess.Permission;
import com.locnguyen.ecommerce.domains.customer.repository.CustomerRepository;
import com.locnguyen.ecommerce.domains.customer.repository.MembershipLedgerRepository;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger.Document;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class LoyaltyMembership {
    private final LoyaltyAccess access;
    private final LoyaltyCommands commands;
    private final CustomerRepository customers;
    private final MembershipLedgerRepository accounts;
    private final LoyaltyAdjustmentRepository adjustments;
    private final MembershipLedger ledger;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PagedResponse<LedgerEntry> myHistory(LedgerFilter filter, Pageable page) {
        var actor = access.require(Permission.CUSTOMER);
        var customer = customers.findByUserIdAndDeletedFalse(actor.id())
                .orElseThrow(() -> new AppException(ErrorCode.CUSTOMER_NOT_FOUND));
        return history(customer.getId(), filter, page, false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PagedResponse<LedgerEntry> adminHistory(UUID id, LedgerFilter filter, Pageable page) {
        access.require(Permission.HISTORY);
        customers.findByIdAndDeletedFalse(id).orElseThrow(() -> new AppException(ErrorCode.CUSTOMER_NOT_FOUND));
        return history(id, filter, page, true);
    }

    public PagedResponse<Adjustment> adjustments(UUID customer, Pageable page) {
        access.require(Permission.ADJUST);
        customers.findByIdAndDeletedFalse(customer).orElseThrow(() -> new AppException(ErrorCode.CUSTOMER_NOT_FOUND));
        return PagedResponse.of(adjustments.page(customer, page));
    }

    public Adjustment propose(UUID customer, AdjustmentInput input, String key) {
        var actor = access.require(Permission.ADJUST);
        return commands.run(actor.id(), "ADJUSTMENT_PROPOSE", key, List.of(customer, input), Adjustment.class, () -> {
            customers.findByIdAndDeletedFalse(customer).orElseThrow(() -> reject(ErrorCode.CUSTOMER_NOT_FOUND));
            if (input.availableDelta() == 0 && input.qualifyingDelta() == 0) {
                throw reject(ErrorCode.VALIDATION_ERROR, "Provide at least one nonzero delta");
            }
            UUID id = UUID.randomUUID();
            adjustments.propose(id, customer, actor.id(), input);
            return adjustments.find(id, customer, false).orElseThrow();
        });
    }

    public Adjustment approve(UUID customer, UUID id, ApprovalInput input, String key) {
        var actor = access.require(Permission.APPROVE);
        return commands.run(actor.id(), "ADJUSTMENT_APPROVE", key, List.of(customer, id, input), Adjustment.class, () -> {
            var account = customers.findByIdAndDeletedFalse(customer)
                    .orElseThrow(() -> reject(ErrorCode.CUSTOMER_NOT_FOUND));
            accounts.lock(account);
            if (account.isDeleted()) {
                throw reject(ErrorCode.CUSTOMER_NOT_FOUND);
            }
            var request = adjustments.find(id, customer, true).orElseThrow(() -> reject(ErrorCode.NOT_FOUND));
            if (request.approvedBy() != null) {
                throw reject(ErrorCode.LOYALTY_INVALID_TRANSITION);
            }
            if (actor.id().equals(request.requestedBy())) {
                throw reject(ErrorCode.FORBIDDEN, "A separate approver is required");
            }
            requireBalance(account.getLoyaltyPoints(), request.availableDelta());
            requireBalance(account.getQualifyingPoints(), request.qualifyingDelta());
            ledger.adjust(account, id, request.availableDelta(), request.qualifyingDelta(),
                    new Document(actor.id(), "MANUAL_ADJUSTMENT", input.documentRef(), input.reason()));
            adjustments.approve(id, actor.id());
            return adjustments.find(id, customer, false).orElseThrow();
        });
    }

    private PagedResponse<LedgerEntry> history(UUID customer, LedgerFilter filter, Pageable page, boolean admin) {
        if (filter.type() != null && Arrays.stream(MembershipLedger.Source.values())
                .noneMatch(source -> source.name().equals(filter.type()))) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Unsupported ledger type");
        }
        if (filter.from() != null && filter.to() != null && !filter.from().isBefore(filter.to())) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "The ledger range start must precede the end");
        }
        return PagedResponse.of(accounts.history(customer, filter, page, admin));
    }

    private static void requireBalance(long balance, long delta) {
        try {
            if (Math.addExact(balance, delta) >= 0) {
                return;
            }
        } catch (ArithmeticException ignored) {
            throw reject(ErrorCode.VALIDATION_ERROR, "Points balance is out of range");
        }
        throw reject(ErrorCode.VALIDATION_ERROR, "Points balance cannot be negative");
    }
}
