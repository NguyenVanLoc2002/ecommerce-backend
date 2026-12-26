package com.locnguyen.ecommerce.domains.payment.repository;

import com.locnguyen.ecommerce.domains.payment.entity.PaymentRefund;
import com.locnguyen.ecommerce.domains.payment.enums.RefundStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRefundRepository extends JpaRepository<PaymentRefund, UUID>, PaymentRefundLock {

    @org.springframework.data.jpa.repository.Query(value = "SELECT enabled FROM independent_refund_control WHERE id = 1", nativeQuery = true)
    boolean isIndependentWriterFenced();

    List<PaymentRefund> findByPaymentIdOrderByCreatedAtDesc(UUID paymentId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<PaymentRefund> findByPaymentIdAndStatusIn(UUID paymentId, List<RefundStatus> statuses);

    Optional<PaymentRefund> findByReturnId(UUID returnId);

    Optional<PaymentRefund> findByRefundCode(String refundCode);

    boolean existsByPaymentIdAndStatus(UUID paymentId, RefundStatus status);
}
