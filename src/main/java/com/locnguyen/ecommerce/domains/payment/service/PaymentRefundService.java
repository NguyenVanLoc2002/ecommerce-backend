package com.locnguyen.ecommerce.domains.payment.service;

import com.locnguyen.ecommerce.domains.payment.dto.RefundRequest;
import com.locnguyen.ecommerce.domains.payment.dto.RefundResponse;

import com.locnguyen.ecommerce.domains.payment.dto.ReturnRefundAllocation;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

public interface PaymentRefundService {
    RefundResponse verifyPaypalReturnRefund(UUID orderId, UUID returnId, String reference);

    RefundResponse submitCodReturnRefundEvidence(UUID orderId, UUID returnId, String reference, String actor);

    RefundResponse confirmCodReturnRefund(UUID orderId, UUID returnId, String actor);


    Optional<RefundResponse> findReturnRefund(UUID returnId);

    List<ReturnRefundAllocation> getReservedReturnAllocations(UUID orderId);

    RefundResponse initiateReturnRefund(UUID orderId, UUID returnId,
                                        List<ReturnRefundAllocation> lines, BigDecimal shipping);

    RefundResponse initiateRefund(UUID paymentId, RefundRequest request);

    com.locnguyen.ecommerce.domains.payment.dto.IndependentRefundModels.Snapshot independentSnapshot(UUID paymentId);

    RefundResponse reserveIndependentRefund(UUID paymentId, RefundRequest request, UUID caseId);

    void changeIndependentReservation(UUID paymentId, UUID refundId, UUID caseId,
                                      com.locnguyen.ecommerce.domains.payment.enums.RefundStatus status);

    RefundResponse settleIndependentRefund(UUID paymentId, UUID refundId, UUID caseId, String reference);

    /**
     * Mark a PENDING refund as COMPLETED after the provider confirms the funds transfer.
     *
     * <p>Idempotent: if the refund is already COMPLETED, returns it silently.
     * Rejects any non-PENDING, non-COMPLETED status with {@code PAYMENT_REFUND_INVALID_STATUS}.
     *
     * @param refundCode      the refund's unique business code
     * @param providerRefundId the provider's own refund transaction reference (may be null)
     * @return updated refund record
     */
    RefundResponse completeRefund(String refundCode, String providerRefundId);

    List<RefundResponse> getRefundsForPayment(UUID paymentId);

    RefundResponse getRefundByCode(String refundCode);
}
