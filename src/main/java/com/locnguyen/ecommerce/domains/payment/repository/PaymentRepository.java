package com.locnguyen.ecommerce.domains.payment.repository;

import com.locnguyen.ecommerce.domains.payment.entity.Payment;
import com.locnguyen.ecommerce.domains.payment.enums.PaymentRecordStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID>,
        JpaSpecificationExecutor<Payment> {

    Optional<Payment> findByOrderId(UUID orderId);

    @Query("SELECT p.order.id FROM Payment p WHERE p.id = :paymentId")
    Optional<UUID> findOrderIdByPaymentId(@Param("paymentId") UUID paymentId);

    Optional<Payment> findByPaymentCode(String paymentCode);

    Optional<Payment> findByProviderOrderId(String providerOrderId);

    boolean existsByOrderId(UUID orderId);

    // A locking read sees evidence committed by the previous holder of the order lock.
    @Query(value = """
            SELECT t.id
            FROM payments p
            JOIN orders o ON o.id = p.order_id
            JOIN payment_transactions t ON t.payment_id = p.id
            WHERE p.order_id = :orderId AND p.method = o.payment_method
              AND p.amount = o.total_amount AND p.paid_at IS NOT NULL
              AND p.status = o.payment_status AND p.status IN ('PAID', 'PARTIALLY_REFUNDED')
              AND t.status = 'SUCCESS' AND t.amount = p.amount AND t.method = p.method
              AND t.reference_id = o.order_code
              AND ((p.method = 'COD' AND t.reference_type = 'COD_COLLECTION')
                OR (p.method = 'ONLINE' AND t.reference_type IN ('CAPTURE', 'CALLBACK', 'WEBHOOK')))
            LIMIT 1 FOR UPDATE
            """, nativeQuery = true)
    Optional<String> findFullCollectionEvidence(@Param("orderId") String orderId);

    // F08 requires one exact canonical proof; multiple qualifying transactions are ambiguous.
    @Query(value = """
            SELECT t.id
            FROM payments p
            JOIN orders o ON o.id = p.order_id
            JOIN payment_transactions t ON t.payment_id = p.id
            WHERE p.order_id = :orderId AND p.method = o.payment_method
              AND p.amount = o.total_amount AND p.paid_at IS NOT NULL
              AND p.status = o.payment_status AND p.status IN ('PAID', 'PARTIALLY_REFUNDED')
              AND t.status = 'SUCCESS' AND t.amount = p.amount AND t.method = p.method
              AND t.reference_id = o.order_code
              AND ((p.method = 'COD' AND t.reference_type = 'COD_COLLECTION')
                OR (p.method = 'ONLINE' AND t.reference_type IN ('CAPTURE', 'CALLBACK', 'WEBHOOK')))
            ORDER BY t.id FOR UPDATE
            """, nativeQuery = true)
    List<String> findIndependentCollectionEvidence(@Param("orderId") String orderId);

    /**
     * Load payment by order with a PESSIMISTIC_WRITE (SELECT ... FOR UPDATE) lock.
     *
     * <p>Used by callback, capture, and COD collection flows after acquiring the
     * corresponding Order lock. Keeping the lock order as Order then Payment
     * serializes payment mutations with fulfillment and cancellation transitions.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.order.id = :orderId")
    Optional<Payment> findByOrderIdWithLock(@Param("orderId") UUID orderId);

    /**
     * Load a payment with a PESSIMISTIC_WRITE lock. Refund flows acquire the
     * owning Order lock first, then this Payment lock, matching other payment
     * mutations.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.id = :paymentId")
    Optional<Payment> findByIdWithLock(@Param("paymentId") UUID paymentId);

    /**
     * Find online payments that have passed their expiry deadline and are still
     * in an INITIATED or PENDING state. Used by the scheduler to auto-cancel
     * orders whose payment window has elapsed.
     */
    @Query("SELECT p FROM Payment p WHERE p.status = :status AND p.expiredAt < :now")
    List<Payment> findExpiredByStatus(
            @Param("status") PaymentRecordStatus status,
            @Param("now") LocalDateTime now);
}
