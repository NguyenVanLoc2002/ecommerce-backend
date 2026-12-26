package com.locnguyen.ecommerce.domains.payment.service.impl;

import com.locnguyen.ecommerce.common.time.RecordedEventClock;
import com.locnguyen.ecommerce.common.time.RecordedEventSource;
import com.locnguyen.ecommerce.domains.order.service.OrderMembership;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.CodeGenerator;
import com.locnguyen.ecommerce.domains.invoice.service.InvoiceService;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.order.enums.PaymentMethod;
import com.locnguyen.ecommerce.domains.order.enums.PaymentStatus;
import com.locnguyen.ecommerce.domains.order.repository.OrderRepository;
import com.locnguyen.ecommerce.domains.payment.dto.RefundRequest;
import com.locnguyen.ecommerce.domains.payment.dto.RefundResponse;
import com.locnguyen.ecommerce.domains.payment.dto.ReturnRefundAllocation;
import com.locnguyen.ecommerce.domains.payment.entity.Payment;
import com.locnguyen.ecommerce.domains.payment.entity.PaymentRefund;
import com.locnguyen.ecommerce.domains.payment.entity.PaymentTransaction;
import com.locnguyen.ecommerce.domains.payment.enums.PaymentProviderType;
import com.locnguyen.ecommerce.domains.payment.enums.PaymentRecordStatus;
import com.locnguyen.ecommerce.domains.payment.enums.RefundStatus;
import com.locnguyen.ecommerce.domains.payment.enums.TransactionStatus;
import com.locnguyen.ecommerce.domains.payment.mapper.PaymentRefundMapper;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentRefundRepository;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentRepository;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentTransactionRepository;
import com.locnguyen.ecommerce.domains.payment.service.PaymentRefundService;
import com.locnguyen.ecommerce.infrastructure.payment.paypal.PaypalClient;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PaymentRefundServiceImpl implements PaymentRefundService {

    private final RecordedEventClock recordedEventClock;
    private final PaymentRepository paymentRepository;
    private final PaymentRefundRepository refundRepository;
    private final PaymentTransactionRepository transactionRepository;
    private final OrderRepository orderRepository;
    private final PaymentRefundMapper refundMapper;
    private final InvoiceService invoiceService;
    private final PaypalClient paypalClient;
    private final OrderMembership membership;

    @Override
    @Transactional
    public RefundResponse initiateRefund(UUID paymentId, RefundRequest request) {
        return initiateRefund(paymentId, request, null, null, null, null);
    }

    @Override
    public Optional<RefundResponse> findReturnRefund(UUID returnId) {
        return refundRepository.findByReturnId(returnId).map(refundMapper::toResponse);
    }

    @Override
    @Transactional
    public List<ReturnRefundAllocation> getReservedReturnAllocations(UUID orderId) {
        var payment = paymentRepository.findByOrderIdWithLock(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        var reserved = refundRepository.findByPaymentIdAndStatusIn(payment.getId(),
                List.of(RefundStatus.PENDING, RefundStatus.PROCESSING, RefundStatus.COMPLETED));
        if (reserved.stream().anyMatch(refund -> refund.getReturnId() == null || refund.getReturnLineAllocations() == null)) {
            throw new AppException(ErrorCode.RETURN_REFUND_REVIEW_REQUIRED);
        }
        return reserved.stream().flatMap(refund -> refund.getReturnLineAllocations().stream()).toList();
    }

    @Override
    @Transactional
    public RefundResponse initiateReturnRefund(UUID orderId, UUID returnId,
                                                List<ReturnRefundAllocation> lines, BigDecimal shipping) {
        BigDecimal amount = lines.stream().map(ReturnRefundAllocation::amount).reduce(shipping, BigDecimal::add);
        if (amount.signum() <= 0) {
            throw new AppException(ErrorCode.PAYMENT_REFUND_INVALID_STATUS, "No refundable balance on the returned lines");
        }
        UUID paymentId = paymentRepository.findByOrderId(orderId).map(Payment::getId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        return initiateRefund(paymentId, new RefundRequest(amount, "Return settlement", null), returnId, lines, shipping, null);
    }

    private RefundResponse initiateRefund(UUID paymentId, RefundRequest request, UUID returnId,
                                          List<ReturnRefundAllocation> lines, BigDecimal shipping, UUID independentCaseId) {
        UUID orderId = paymentRepository.findOrderIdByPaymentId(paymentId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        Order lockedOrder = orderRepository.findByIdWithLock(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        Payment payment = paymentRepository.findByIdWithLock(paymentId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        payment.setOrder(lockedOrder);
        if (returnId == null && independentCaseId == null && refundRepository.isIndependentWriterFenced()) {
            throw new AppException(ErrorCode.CONFLICT, "Legacy refund writer is fenced");
        }
        if (request.amount() == null || request.amount().signum() <= 0) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Refund amount must be positive");
        }

        if (payment.getStatus() != PaymentRecordStatus.PAID
                && payment.getStatus() != PaymentRecordStatus.PARTIALLY_REFUNDED) {
            throw new AppException(ErrorCode.PAYMENT_REFUND_INVALID_STATUS,
                    "Payment must be PAID or PARTIALLY_REFUNDED to initiate a refund, current status: "
                            + payment.getStatus());
        }

        // Pending and processing refunds reserve their amount against concurrent requests.
        List<PaymentRefund> reservingRefunds = refundRepository.findByPaymentIdAndStatusIn(
                paymentId, List.of(RefundStatus.COMPLETED, RefundStatus.PENDING, RefundStatus.PROCESSING));
        BigDecimal reservedAmount = reservingRefunds.stream()
                .map(PaymentRefund::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        if (reservedAmount.add(request.amount()).compareTo(payment.getAmount()) > 0) {
            throw new AppException(ErrorCode.PAYMENT_REFUND_AMOUNT_EXCEEDED,
                    "Refund of " + request.amount() + " would exceed the remaining refundable amount of "
                            + payment.getAmount().subtract(reservedAmount));
        }

        PaymentRefund refund = new PaymentRefund();
        refund.setPayment(payment);
        refund.setRefundCode(CodeGenerator.generateRefundCode());
        refund.setAmount(request.amount());
        refund.setReturnId(returnId);
        refund.setIndependentCaseId(independentCaseId);
        refund.setReturnLineAllocations(lines);
        refund.setReturnShippingAmount(shipping);
        refund.setReason(request.reason());
        refund.setNote(request.note());
        refund.setStatus(RefundStatus.PENDING);
        refund.setRequestedBy(resolveRequestedBy());
        refund = independentCaseId == null ? refundRepository.save(refund) : refundRepository.saveAndFlush(refund);

        // Initiation is only a request; record it as pending without changing settled payment state.
        PaymentTransaction txn = new PaymentTransaction();
        txn.setPayment(payment);
        txn.setTransactionCode(CodeGenerator.generatePaymentTransactionCode());
        txn.setStatus(TransactionStatus.INITIATED);
        txn.setAmount(request.amount());
        txn.setMethod(payment.getMethod());
        txn.setReferenceType("REFUND");
        txn.setReferenceId(refund.getRefundCode());
        txn.setNote("Refund requested: " + refund.getRefundCode());
        transactionRepository.save(txn);

        log.info("Refund initiated: refundCode={} paymentCode={} amount={} requestedBy={}",
                refund.getRefundCode(), payment.getPaymentCode(), request.amount(), refund.getRequestedBy());

        return refundMapper.toResponse(refund);
    }

    @Override
    @Transactional
    public RefundResponse submitCodReturnRefundEvidence(UUID orderId, UUID returnId, String reference, String actor) {
        var refund = lockReturnRefund(orderId, returnId);
        requireMethod(refund, PaymentMethod.COD);
        String key = "COD:" + reference;
        if (key.equals(refund.getSettlementReference()) && actor.equals(refund.getSettlementSubmittedBy())) {
            return refundMapper.toResponse(refund);
        }
        if (refund.getStatus() != RefundStatus.PENDING) throw invalidSettlement();
        requireNoIndependentClaim(reference);
        refund.setSettlementReference(key);
        refund.setSettlementSubmittedBy(actor);
        refund.setStatus(RefundStatus.PROCESSING);
        return refundMapper.toResponse(refundRepository.saveAndFlush(refund));
    }

    @Override
    @Transactional
    public RefundResponse confirmCodReturnRefund(UUID orderId, UUID returnId, String actor) {
        var refund = lockReturnRefund(orderId, returnId);
        requireMethod(refund, PaymentMethod.COD);
        String maker = refund.getSettlementSubmittedBy();
        if (maker == null || maker.equalsIgnoreCase(actor) || refund.getSettlementReference() == null) {
            throw invalidSettlement();
        }
        if (refund.getStatus() == RefundStatus.COMPLETED) return refundMapper.toResponse(refund);
        if (refund.getStatus() != RefundStatus.PROCESSING) throw invalidSettlement();
        return finalizeRefund(refund, refund.getPayment(), refund.getPayment().getOrder(), orderId,
                refund.getSettlementReference().substring("COD:".length()));
    }

    @Override
    @Transactional
    public RefundResponse verifyPaypalReturnRefund(UUID orderId, UUID returnId, String reference) {
        var refund = lockReturnRefund(orderId, returnId);
        requireMethod(refund, PaymentMethod.ONLINE);
        if (refund.getStatus() == RefundStatus.COMPLETED && reference.equals(refund.getProviderRefundId())) {
            return refundMapper.toResponse(refund);
        }
        if (refund.getStatus() != RefundStatus.PENDING || !reference.matches("[A-Za-z0-9-]{1,100}")) {
            throw invalidSettlement();
        }
        Payment payment = refund.getPayment();
        BigDecimal rate = payment.getProviderExchangeRate();
        if (rate == null || rate.signum() <= 0 || payment.getProviderCurrency() == null) {
            throw new AppException(ErrorCode.RETURN_REFUND_REVIEW_REQUIRED);
        }
        var captureIds = transactionRepository.findByPaymentIdOrderByCreatedAtDesc(payment.getId()).stream()
                .filter(txn -> txn.getProvider() == PaymentProviderType.PAYPAL && txn.getStatus() == TransactionStatus.SUCCESS
                        && ("CAPTURE".equals(txn.getReferenceType()) || "LATE_SUCCESS_AFTER_CANCEL".equals(txn.getReferenceType())))
                .map(PaymentTransaction::getProviderTxnId)
                .filter(id -> id != null && id.matches("[A-Za-z0-9-]+"))
                .distinct().toList();
        if (captureIds.size() != 1) throw new AppException(ErrorCode.RETURN_REFUND_REVIEW_REQUIRED);

        var verified = paypalClient.getRefund(reference);
        var expectedAmount = refund.getAmount().divide(rate, 2, RoundingMode.HALF_UP);
        String capturePath = "/v2/payments/captures/" + captureIds.get(0);
        if (!reference.equals(verified.id()) || !refund.getRefundCode().equals(verified.invoiceId())
                || verified.amount() == null || verified.amount().value() == null
                || expectedAmount.signum() <= 0 || expectedAmount.compareTo(verified.amount().value()) != 0
                || !payment.getProviderCurrency().equals(verified.amount().currency())
                || verified.links() == null || verified.links().stream().noneMatch(link ->
                        "up".equals(link.getRel()) && link.getHref() != null && link.getHref().endsWith(capturePath))) {
            throw invalidSettlement();
        }
        if (!"COMPLETED".equals(verified.status())) return refundMapper.toResponse(refund);

        refund.setSettlementReference("PAYPAL:" + reference);
        return finalizeRefund(refund, payment, payment.getOrder(), orderId, reference);
    }

    private PaymentRefund lockReturnRefund(UUID orderId, UUID returnId) {
        Order order = orderRepository.findByIdWithLock(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        Payment payment = paymentRepository.findByOrderIdWithLock(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        var refund = refundRepository.findByReturnId(returnId)
                .filter(row -> payment.getId().equals(row.getPayment().getId()))
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_REFUND_NOT_FOUND));
        refundRepository.refreshForUpdate(refund);
        refund.setPayment(payment);
        payment.setOrder(order);
        return refund;
    }

    private void requireMethod(PaymentRefund refund, PaymentMethod expected) {
        if (refund.getPayment().getMethod() != expected) throw invalidSettlement();
    }

    private AppException invalidSettlement() {
        return new AppException(ErrorCode.PAYMENT_REFUND_INVALID_STATUS, "Return refund settlement evidence is invalid or conflicts with its current state");
    }

    @Override
    @Transactional
    public RefundResponse completeRefund(String refundCode, String providerRefundId) {
        PaymentRefund refund = refundRepository.findByRefundCode(refundCode)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_REFUND_NOT_FOUND));

        UUID paymentId = refund.getPayment().getId();
        UUID orderId = paymentRepository.findOrderIdByPaymentId(paymentId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        Order lockedOrder = orderRepository.findByIdWithLock(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        Payment payment = paymentRepository.findByIdWithLock(paymentId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        payment.setOrder(lockedOrder);
        refundRepository.refreshForUpdate(refund);
        refund = refundRepository.findByRefundCode(refundCode)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_REFUND_NOT_FOUND));

        if (refund.getIndependentCaseId() != null || refundRepository.isIndependentWriterFenced()) {
            throw new AppException(ErrorCode.CONFLICT, "Use authorized independent refund case workflow");
        }
        if (refund.getReturnId() != null) {
            throw new AppException(ErrorCode.PAYMENT_REFUND_INVALID_STATUS,
                    "Return refunds require verified settlement");
        }

        // Idempotent: already completed
        if (refund.getStatus() == RefundStatus.COMPLETED) {
            log.warn("Refund already COMPLETED, returning existing: refundCode={}", refundCode);
            return refundMapper.toResponse(refund);
        }

        if (refund.getStatus() != RefundStatus.PENDING) {
            throw new AppException(ErrorCode.PAYMENT_REFUND_INVALID_STATUS,
                    "Refund can only be completed from PENDING status, current: " + refund.getStatus());
        }

        return finalizeRefund(refund, payment, lockedOrder, orderId, providerRefundId);
    }

    private RefundResponse finalizeRefund(PaymentRefund refund, Payment payment, Order lockedOrder,
                                          UUID orderId, String providerRefundId) {
        String refundCode = refund.getRefundCode();
        if (refund.getIndependentCaseId() == null) requireNoIndependentClaim(providerRefundId);
        List<PaymentRefund> completedRefunds = refundRepository.findByPaymentIdAndStatusIn(
                payment.getId(), List.of(RefundStatus.COMPLETED));
        if (providerRefundId != null && !providerRefundId.isBlank() && completedRefunds.stream()
                .anyMatch(row -> providerRefundId.equals(row.getProviderRefundId()))) {
            throw new AppException(ErrorCode.CONFLICT, "This refund reference was already settled");
        }
        BigDecimal completedAmount = completedRefunds.stream().map(PaymentRefund::getAmount)
                .reduce(refund.getAmount(), BigDecimal::add);

        if (completedAmount.compareTo(payment.getAmount()) > 0) {
            throw new AppException(ErrorCode.PAYMENT_REFUND_AMOUNT_EXCEEDED);
        }

        refund.recordCompletion(recordedEventClock.now(), RecordedEventSource.REFUND_FINALIZE_V1);
        refund.setStatus(RefundStatus.COMPLETED);
        refund.setProviderRefundId(providerRefundId);
        refund.setRefundedAt(LocalDateTime.now());
        refund = refundRepository.save(refund);

        if (completedAmount.compareTo(payment.getAmount()) >= 0) {
            payment.setStatus(PaymentRecordStatus.REFUNDED);
            lockedOrder.setPaymentStatus(PaymentStatus.REFUNDED);
        } else if (completedAmount.signum() > 0) {
            payment.setStatus(PaymentRecordStatus.PARTIALLY_REFUNDED);
            lockedOrder.setPaymentStatus(PaymentStatus.PARTIALLY_REFUNDED);
        } else {
            payment.setStatus(PaymentRecordStatus.PAID);
            lockedOrder.setPaymentStatus(PaymentStatus.PAID);
        }
        orderRepository.save(lockedOrder);
        paymentRepository.save(payment);
        invoiceService.recordRefundByOrderId(orderId, completedAmount, payment.getAmount());
        var lines = refund.getReturnLineAllocations();
        BigDecimal merchandiseAmount = lines == null || lines.isEmpty() ? null
                : lines.stream().map(ReturnRefundAllocation::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean fullyRefunded = completedAmount.compareTo(lockedOrder.getTotalAmount()) == 0
                && payment.getAmount().compareTo(lockedOrder.getTotalAmount()) == 0;
        membership.onRefundSettled(lockedOrder, refundCode, merchandiseAmount, fullyRefunded);

        PaymentTransaction txn = new PaymentTransaction();
        txn.setPayment(payment);
        txn.setTransactionCode(CodeGenerator.generatePaymentTransactionCode());
        txn.setStatus(TransactionStatus.REFUNDED);
        txn.setAmount(refund.getAmount());
        txn.setMethod(payment.getMethod());
        txn.setReferenceType("REFUND");
        txn.setReferenceId(refund.getRefundCode());
        txn.setProviderTxnId(providerRefundId);
        txn.setNote("Refund confirmed: " + refund.getRefundCode());
        transactionRepository.save(txn);

        log.info("Refund completed: refundCode={}", refundCode);
        return refundMapper.toResponse(refund);
    }

    @Override
    @Transactional
    public com.locnguyen.ecommerce.domains.payment.dto.IndependentRefundModels.Snapshot independentSnapshot(UUID paymentId) {
        UUID orderId = paymentRepository.findOrderIdByPaymentId(paymentId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        Order order = orderRepository.findByIdWithLock(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        Payment payment = paymentRepository.findByIdWithLock(paymentId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        payment.setOrder(order);
        var rows = refundRepository.findByPaymentIdAndStatusIn(paymentId,
                List.of(RefundStatus.PENDING, RefundStatus.PROCESSING, RefundStatus.COMPLETED));
        BigDecimal held = rows.stream().filter(row -> row.getStatus() != RefundStatus.COMPLETED)
                .map(PaymentRefund::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal settled = rows.stream().filter(row -> row.getStatus() == RefundStatus.COMPLETED)
                .map(PaymentRefund::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal remaining = payment.getAmount().subtract(held).subtract(settled).max(BigDecimal.ZERO);
        var proofs = paymentRepository.findIndependentCollectionEvidence(orderId.toString());
        UUID evidence = proofs.size() == 1 ? UUID.fromString(proofs.get(0)) : null;
        String currency = payment.getProviderCurrency();
        boolean completeRate = currency == null && payment.getProviderAmount() == null
                && payment.getProviderExchangeRate() == null
                || "VND".equals(currency) && payment.getProviderAmount() != null
                && payment.getProviderAmount().compareTo(payment.getAmount()) == 0
                && (payment.getProviderExchangeRate() == null || payment.getProviderExchangeRate().compareTo(BigDecimal.ONE) == 0)
                || currency != null && !currency.equals("VND") && payment.getProviderAmount() != null
                && payment.getProviderAmount().signum() > 0 && payment.getProviderExchangeRate() != null
                && payment.getProviderExchangeRate().signum() > 0;
        if (evidence != null) {
            var collection = transactionRepository.findById(evidence).orElse(null);
            completeRate = completeRate && collection != null && java.util.Objects.equals(currency, collection.getProviderCurrency())
                    && sameDecimal(payment.getProviderAmount(), collection.getProviderAmount())
                    && sameDecimal(payment.getProviderExchangeRate(), collection.getProviderExchangeRate());
        }
        if (currency != null && !"VND".equals(currency)) {
            // Legacy/Return rows do not record independently provable original-currency
            // allocation in this contract. Do not infer their provider-currency cap.
            completeRate = completeRate && payment.getProviderAmount() != null
                    && payment.getProviderExchangeRate() != null
                    && payment.getProviderAmount().multiply(payment.getProviderExchangeRate()).compareTo(payment.getAmount()) == 0
                    && rows.stream().noneMatch(row -> row.getIndependentCaseId() == null);
        }
        String reason = evidence == null ? "COLLECTION_EVIDENCE_REQUIRED" : !completeRate ? "CURRENCY_EVIDENCE_REQUIRED"
                : remaining.signum() <= 0 ? "NO_REMAINING" : "READY";
        var eligibility = new com.locnguyen.ecommerce.domains.payment.dto.IndependentRefundModels.Eligibility(
                paymentId, payment.getPaymentCode(), orderId, order.getOrderCode(), payment.getAmount(), held,
                settled, remaining, "VND", currency == null ? "VND" : currency, "READY".equals(reason), reason, evidence);
        return new com.locnguyen.ecommerce.domains.payment.dto.IndependentRefundModels.Snapshot(
                eligibility, currency, payment.getProviderAmount(), payment.getProviderExchangeRate(),
                payment.getMethod().name(), order.getStatus().name());
    }

    private static boolean sameDecimal(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    @Override
    @Transactional
    public RefundResponse reserveIndependentRefund(UUID paymentId, RefundRequest request, UUID caseId) {
        return initiateRefund(paymentId, request, null, null, null, caseId);
    }

    private PaymentRefund lockIndependentReservation(UUID paymentId, UUID refundId, UUID caseId) {
        UUID orderId = paymentRepository.findOrderIdByPaymentId(paymentId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        Order order = orderRepository.findByIdWithLock(orderId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        Payment payment = paymentRepository.findByIdWithLock(paymentId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));
        PaymentRefund refund = refundRepository.findById(refundId)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_REFUND_NOT_FOUND));
        refundRepository.refreshForUpdate(refund);
        if (!caseId.equals(refund.getIndependentCaseId()) || !paymentId.equals(refund.getPayment().getId())
                || refund.getReturnId() != null) {
            throw new AppException(ErrorCode.CONFLICT, "Refund reservation ownership changed");
        }
        payment.setOrder(order);
        refund.setPayment(payment);
        return refund;
    }

    @Override
    @Transactional
    public void changeIndependentReservation(UUID paymentId, UUID refundId, UUID caseId, RefundStatus status) {
        PaymentRefund refund = lockIndependentReservation(paymentId, refundId, caseId);
        if (refund.getStatus() != RefundStatus.PENDING && refund.getStatus() != RefundStatus.PROCESSING
                || status != RefundStatus.PROCESSING && status != RefundStatus.CANCELLED) {
            throw new AppException(ErrorCode.CONFLICT, "Refund reservation state changed");
        }
        if (refund.getStatus() != status) {
            refund.setStatus(status);
            refundRepository.saveAndFlush(refund);
        }
    }

    @Override
    @Transactional
    public RefundResponse settleIndependentRefund(UUID paymentId, UUID refundId, UUID caseId, String reference) {
        PaymentRefund refund = lockIndependentReservation(paymentId, refundId, caseId);
        Payment payment = refund.getPayment();
        if (refund.getStatus() != RefundStatus.PROCESSING
                || payment.getStatus() != PaymentRecordStatus.PAID && payment.getStatus() != PaymentRecordStatus.PARTIALLY_REFUNDED) {
            throw new AppException(ErrorCode.CONFLICT, "Independent reservation cannot settle");
        }
        return finalizeRefund(refund, payment, payment.getOrder(), payment.getOrder().getId(), reference);
    }

    @Override
    public List<RefundResponse> getRefundsForPayment(UUID paymentId) {
        if (!paymentRepository.existsById(paymentId)) {
            throw new AppException(ErrorCode.PAYMENT_NOT_FOUND);
        }
        return refundMapper.toResponses(
                refundRepository.findByPaymentIdOrderByCreatedAtDesc(paymentId));
    }

    @Override
    public RefundResponse getRefundByCode(String refundCode) {
        return refundMapper.toResponse(
                refundRepository.findByRefundCode(refundCode)
                        .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_REFUND_NOT_FOUND)));
    }

    private void requireNoIndependentClaim(String actualReference) {
        if (actualReference == null || actualReference.isBlank()) return;
        refundRepository.lockIndependentWriterFence();
        if (refundRepository.countIndependentSettlementReference(actualReference.strip().toLowerCase(java.util.Locale.ROOT)) > 0) {
            throw new AppException(ErrorCode.CONFLICT, "Actual transfer already belongs to an independent refund");
        }
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    private String resolveRequestedBy() {
        try {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated()) {
                return auth.getName();
            }
        } catch (Exception ignored) {
            // Non-fatal: SecurityContext unavailable in async/scheduled context
        }
        return "system";
    }
}
