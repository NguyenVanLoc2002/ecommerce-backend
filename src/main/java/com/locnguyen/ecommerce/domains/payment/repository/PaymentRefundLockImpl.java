package com.locnguyen.ecommerce.domains.payment.repository;

import com.locnguyen.ecommerce.domains.payment.entity.PaymentRefund;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
class PaymentRefundLockImpl implements PaymentRefundLock {
    private final EntityManager entityManager;

    @Override
    public void refreshForUpdate(PaymentRefund refund) {
        // Reload the managed refund after locking its order and payment.
        entityManager.refresh(refund, LockModeType.PESSIMISTIC_WRITE);
    }
}
