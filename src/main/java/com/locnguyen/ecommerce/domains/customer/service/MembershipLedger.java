package com.locnguyen.ecommerce.domains.customer.service;

import com.locnguyen.ecommerce.common.utils.SecurityUtils;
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

    public enum Source { ORDER_COMPLETED, REFUND_SETTLED, RECONCILIATION_REQUIRED }

    public boolean alreadyRecorded(Source source, String reference) {
        return repository.exists(source.name(), reference);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean record(Customer customer, UUID orderId, String version, Source source, String reference,
                          long pointsDelta, BigDecimal retainedNetAmount) {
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

        long nextAvailable = Math.addExact(available, availableDelta);
        long nextQualifying = Math.addExact(qualifying, pointsDelta);
        long nextRecovery = Math.addExact(recovery, recoveryDelta);
        var oldTier = policy.progress(available, qualifying).tier();
        var newTier = policy.progress(nextAvailable, nextQualifying).tier();

        repository.append(new Entry(customer.getId(), orderId, version, source.name(), reference,
                availableDelta, pointsDelta, recoveryDelta, retainedNetAmount,
                oldTier.name(), newTier.name(), SecurityUtils.getCurrentUsernameOrSystem()));

        customer.setLoyaltyPoints(nextAvailable);
        customer.setQualifyingPoints(nextQualifying);
        customer.setMembershipRecoveryPoints(nextRecovery);
        return true;
    }
}
