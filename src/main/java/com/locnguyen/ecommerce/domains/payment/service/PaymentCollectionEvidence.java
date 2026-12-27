package com.locnguyen.ecommerce.domains.payment.service;

import com.locnguyen.ecommerce.domains.payment.repository.PaymentRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PaymentCollectionEvidence {
    private final PaymentRepository payments;

    // The caller holds the order lock and owns the transaction that records the award.
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean confirmedInFull(UUID orderId) {
        return payments.findFullCollectionEvidence(orderId.toString()).isPresent();
    }
}
