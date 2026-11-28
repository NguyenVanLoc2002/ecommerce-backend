package com.locnguyen.ecommerce.domains.payment.repository;

import com.locnguyen.ecommerce.domains.payment.entity.PaymentRefund;

public interface PaymentRefundLock {
    void refreshForUpdate(PaymentRefund refund);
}
