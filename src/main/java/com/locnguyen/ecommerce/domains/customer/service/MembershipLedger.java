package com.locnguyen.ecommerce.domains.customer.service;

import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.customer.repository.MembershipLedgerRepository;
import com.locnguyen.ecommerce.domains.customer.repository.MembershipLedgerRepository.Entry;
import java.math.BigDecimal;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class MembershipLedger {
    private final MembershipLedgerRepository repository;
    private final MembershipPolicy policy;

    public enum Source {
        ORDER_COMPLETED, REFUND_SETTLED, RECONCILIATION_REQUIRED,
        REDEMPTION_DEBIT, REDEMPTION_REVERSAL, MANUAL_ADJUSTMENT
    }

    public boolean alreadyRecorded(Source source, String reference) {
        return repository.exists(source.name(), reference);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean record(Customer customer, UUID orderId, String version, Source source, String reference,
                          long pointsDelta, BigDecimal retainedNetAmount, OrderDocument document) {
        repository.lock(customer);
        if (alreadyRecorded(source, reference)) {
            return false;
        }

        long available = customer.getLoyaltyPoints();
        long qualifying = customer.getQualifyingPoints();
        long recovery = customer.getMembershipRecoveryPoints();
        long availableDelta;
        long recoveryDelta;

        if (pointsDelta >= 0) {
            long recovered = Math.min(pointsDelta, recovery);
            availableDelta = pointsDelta - recovered;
            recoveryDelta = -recovered;
        } else {
            long recovered = Math.min(-(pointsDelta), Math.max(0, available));
            availableDelta = -recovered;
            recoveryDelta = -pointsDelta - recovered;
        }

        long qualifyingDelta = Math.max(pointsDelta, -Math.max(0, qualifying));
        long nextAvailable = Math.addExact(available, availableDelta);
        long nextQualifying = Math.addExact(qualifying, qualifyingDelta);
        long nextRecovery = Math.addExact(recovery, recoveryDelta);
        var oldTier = policy.progress(available, qualifying).tier();
        var newTier = policy.progress(nextAvailable, nextQualifying).tier();

        repository.append(new Entry(customer.getId(), orderId, version, source.name(), reference,
                availableDelta, qualifyingDelta, recoveryDelta, retainedNetAmount,
                oldTier.name(), newTier.name(), SecurityUtils.getCurrentUsernameOrSystem(),
                available, nextAvailable, null, null, document.type(), document.reference(),
                qualifyingDelta == pointsDelta ? document.reason() : "Qualifying reversal limited to the current balance"));

        customer.setLoyaltyPoints(nextAvailable);
        customer.setQualifyingPoints(nextQualifying);
        customer.setMembershipRecoveryPoints(nextRecovery);
        return true;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long debitRedemption(Customer customer, UUID redemptionId, String version, long points, Document document) {
        return applyNonOrder(customer, Source.REDEMPTION_DEBIT, redemptionId, version, -points, 0,
                redemptionId, null, document);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long reverseRedemption(Customer customer, UUID redemptionId, String version, Document document) {
        var debit = repository.redemptionDebit(redemptionId);
        return applyNonOrder(customer, Source.REDEMPTION_REVERSAL, redemptionId, version, -debit.delta(), 0,
                redemptionId, debit.id(), document);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void adjust(Customer customer, UUID adjustmentId, long availableDelta, long qualifyingDelta,
                       Document document) {
        applyNonOrder(customer, Source.MANUAL_ADJUSTMENT, adjustmentId, "manual-v1", availableDelta,
                qualifyingDelta, null, null, document);
    }

    private long applyNonOrder(Customer customer, Source source, UUID reference, String version,
            long availableDelta, long qualifyingDelta, UUID redemptionId, Long debitId, Document document) {
        long available = customer.getLoyaltyPoints();
        long qualifying = customer.getQualifyingPoints();
        long nextAvailable = checkedBalance(available, availableDelta);
        long nextQualifying = checkedBalance(qualifying, qualifyingDelta);
        String oldTier = policy.progress(available, qualifying).tier().name();
        String newTier = policy.progress(nextAvailable, nextQualifying).tier().name();
        repository.append(new Entry(customer.getId(), null, version, source.name(), reference.toString(),
                availableDelta, qualifyingDelta, 0, null, oldTier, newTier, document.actorId().toString(),
                available, nextAvailable, redemptionId, debitId, document.type(), document.reference(), document.reason()));
        customer.setLoyaltyPoints(nextAvailable);
        if (qualifyingDelta != 0) {
            customer.setQualifyingPoints(nextQualifying);
        }
        return nextAvailable;
    }

    private static long checkedBalance(long balance, long delta) {
        try {
            long next = Math.addExact(balance, delta);
            if (next >= 0) {
                return next;
            }
        } catch (ArithmeticException ex) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Points balance is out of range");
        }
        throw new AppException(ErrorCode.VALIDATION_ERROR, "Points balance cannot be negative");
    }

    public record Document(UUID actorId, String type, String reference, String reason) {}

    public record OrderDocument(String type, String reference, String reason) {}
}
