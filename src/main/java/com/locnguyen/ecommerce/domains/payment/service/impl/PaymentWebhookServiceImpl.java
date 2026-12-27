package com.locnguyen.ecommerce.domains.payment.service.impl;

import com.locnguyen.ecommerce.common.time.RecordedEventClock;
import com.locnguyen.ecommerce.common.time.RecordedEventSource;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.CodeGenerator;
import com.locnguyen.ecommerce.domains.order.enums.PaymentStatus;
import com.locnguyen.ecommerce.domains.order.repository.OrderRepository;
import com.locnguyen.ecommerce.domains.order.service.OrderHoldService;
import com.locnguyen.ecommerce.domains.payment.dto.PaymentResponse;
import com.locnguyen.ecommerce.domains.payment.dto.WebhookLogResponse;
import com.locnguyen.ecommerce.domains.payment.entity.Payment;
import com.locnguyen.ecommerce.domains.payment.entity.PaymentTransaction;
import com.locnguyen.ecommerce.domains.payment.entity.PaymentWebhookLog;
import com.locnguyen.ecommerce.domains.payment.enums.PaymentProviderType;
import com.locnguyen.ecommerce.domains.payment.enums.PaymentRecordStatus;
import com.locnguyen.ecommerce.domains.payment.enums.TransactionStatus;
import com.locnguyen.ecommerce.domains.payment.enums.WebhookLogStatus;
import com.locnguyen.ecommerce.domains.payment.mapper.PaymentMapper;
import com.locnguyen.ecommerce.domains.payment.mapper.PaymentWebhookLogMapper;
import com.locnguyen.ecommerce.domains.payment.provider.PaymentProvider;
import com.locnguyen.ecommerce.domains.payment.provider.PaymentProviderRegistry;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentRepository;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentTransactionRepository;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentWebhookLogRepository;
import com.locnguyen.ecommerce.domains.payment.service.PaymentWebhookService;
import com.locnguyen.ecommerce.domains.invoice.service.InvoiceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentWebhookServiceImpl implements PaymentWebhookService {

    private final RecordedEventClock recordedEventClock;
    private final PaymentWebhookLogRepository webhookLogRepository;
    private final PaymentWebhookLogMapper webhookLogMapper;
    private final PaymentWebhookLogPersister webhookLogPersister;
    private final PaymentProviderRegistry providerRegistry;
    private final OrderRepository orderRepository;
    private final OrderHoldService orderHoldService;
    private final PaymentRepository paymentRepository;
    private final PaymentTransactionRepository transactionRepository;
    private final PaymentMapper paymentMapper;
    private final InvoiceService invoiceService;

    // ─── Public API ──────────────────────────────────────────────────────────

    /**
     * Entry point for all inbound gateway webhooks.
     *
     * <p>The initial log is committed in its own transaction via {@link PaymentWebhookLogPersister}
     * so that a trace exists even if subsequent processing rolls back.
     */
    @Override
    @Transactional
    public PaymentResponse receiveWebhook(String provider, String rawBody, String signature) {
        // Committed immediately in its own transaction — survives outer rollback
        PaymentWebhookLog webhookLog = webhookLogPersister.createInitialLog(provider, rawBody, signature);

        try {
            return processWebhook(webhookLog, provider, rawBody, signature);
        } catch (AppException e) {
            updateLog(webhookLog, WebhookLogStatus.FAILED, e.getMessage());
            throw e;
        } catch (Exception e) {
            log.error("Unexpected error processing webhook: provider={} error={}", provider, e.getMessage(), e);
            updateLog(webhookLog, WebhookLogStatus.FAILED, "Internal error: " + e.getMessage());
            throw e;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<WebhookLogResponse> getLogsForPayment(UUID paymentId) {
        if (!paymentRepository.existsById(paymentId)) {
            throw new AppException(ErrorCode.PAYMENT_NOT_FOUND);
        }
        return webhookLogMapper.toResponses(
                webhookLogRepository.findByPaymentIdOrderByCreatedAtDesc(paymentId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<WebhookLogResponse> getLogsByProviderTxnId(String providerTxnId) {
        return webhookLogMapper.toResponses(
                webhookLogRepository.findByProviderTxnIdOrderByCreatedAtDesc(providerTxnId));
    }

    // ─── Internal processing ─────────────────────────────────────────────────

    private PaymentResponse processWebhook(PaymentWebhookLog webhookLog,
                                           String provider, String rawBody, String signature) {
        // Resolve the provider implementation from the registry
        Optional<PaymentProvider> providerOpt = providerRegistry.find(provider);
        if (providerOpt.isEmpty()) {
            log.warn("Webhook received for unregistered provider: {}", provider);
            updateLog(webhookLog, WebhookLogStatus.IGNORED,
                    "Provider not registered: " + provider);
            return null;
        }
        PaymentProvider paymentProvider = providerOpt.get();

        // Signature verification — must occur before any business mutation
        boolean signatureValid = paymentProvider.verifySignature(rawBody, signature);
        webhookLog.setSignatureValid(signatureValid);
        if (!signatureValid) {
            log.warn("Webhook signature verification failed: provider={}", provider);
            updateLog(webhookLog, WebhookLogStatus.FAILED, "Signature verification failed");
            throw new AppException(ErrorCode.PAYMENT_WEBHOOK_SIGNATURE_INVALID);
        }

        // Extract order and provider transaction identifiers from the payload
        String orderCode = paymentProvider.extractOrderCode(rawBody);
        String providerTxnId = paymentProvider.extractProviderTxnId(rawBody);
        webhookLog.setOrderCode(orderCode);
        webhookLog.setProviderTxnId(providerTxnId);

        // Idempotency guard on providerTxnId — duplicate webhooks are logged then ignored
        if (providerTxnId != null) {
            Optional<PaymentTransaction> existingTxn = transactionRepository.findByProviderTxnId(providerTxnId);
            if (existingTxn.isPresent()) {
                log.warn("Duplicate webhook ignored — providerTxnId already processed: {}", providerTxnId);
                updateLog(webhookLog, WebhookLogStatus.IGNORED,
                        "Duplicate providerTxnId: " + providerTxnId);
                return paymentMapper.toResponse(existingTxn.get().getPayment());
            }
        }

        // Null orderCode: provider cannot extract an order reference from this event type
        // (e.g., PayPal CHECKOUT.ORDER.APPROVED before capture). Log and skip.
        if (orderCode == null) {
            log.info("Webhook has no extractable orderCode: provider={} providerTxnId={} — ignoring",
                    provider, providerTxnId);
            updateLog(webhookLog, WebhookLogStatus.IGNORED, "No orderCode extractable from payload");
            return null;
        }

        // Find order and acquire a row-level lock on payment to prevent race conditions
        var order = orderRepository.findByOrderCodeWithLock(orderCode)
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_CALLBACK_INVALID,
                        "Order not found for orderCode: " + orderCode));

        Payment payment = paymentRepository.findByOrderIdWithLock(order.getId())
                .orElseThrow(() -> new AppException(ErrorCode.PAYMENT_NOT_FOUND));

        boolean success = paymentProvider.isSuccess(rawBody);
        if (!paymentProvider.matchesWebhookAmount(payment, rawBody, success)) {
            log.warn("Webhook amount could not be verified: provider={} paymentCode={}", provider, payment.getPaymentCode());
            updateLog(webhookLog, WebhookLogStatus.FAILED, "Payment amount could not be verified");
            throw new AppException(ErrorCode.PAYMENT_CALLBACK_INVALID,
                    "IPN amount or currency could not be verified");
        }

        // Guard: already PAID → idempotent return
        if (payment.getStatus() == PaymentRecordStatus.PAID) {
            log.warn("Webhook ignored — payment already PAID: code={}", payment.getPaymentCode());
            updateLog(webhookLog, WebhookLogStatus.IGNORED, "Payment already PAID");
            invoiceService.markPaidByOrderId(order.getId());
            return paymentMapper.toResponse(payment);
        }

        // Guard: refunded payments must not be overwritten
        if (payment.getStatus() == PaymentRecordStatus.REFUNDED
                || payment.getStatus() == PaymentRecordStatus.PARTIALLY_REFUNDED) {
            log.warn("Webhook ignored — payment has been refunded: code={}", payment.getPaymentCode());
            updateLog(webhookLog, WebhookLogStatus.IGNORED, "Payment already REFUNDED");
            return paymentMapper.toResponse(payment);
        }

        // Determine outcome and mutate payment + order status
        boolean lateSuccessAfterCancellation = success
                && !orderHoldService.acceptOnlineSuccess(order);

        if (success) {
            payment.recordCollection(recordedEventClock.now(), RecordedEventSource.PAYMENT_WEBHOOK_V1);
            payment.setStatus(PaymentRecordStatus.PAID);
            payment.setPaidAt(LocalDateTime.now());
            order.setPaymentStatus(PaymentStatus.PAID);
            order.setPaidAt(LocalDateTime.now());
        } else {
            payment.setStatus(PaymentRecordStatus.FAILED);
            order.setPaymentStatus(PaymentStatus.FAILED);
        }
        payment = paymentRepository.save(payment);
        orderRepository.save(order);
        if (success && !lateSuccessAfterCancellation) invoiceService.markPaidByOrderId(order.getId());

        // Append immutable transaction record to the payment audit trail
        PaymentTransaction txn = new PaymentTransaction();
        txn.setPayment(payment);
        txn.setTransactionCode(CodeGenerator.generatePaymentTransactionCode());
        txn.setStatus(success ? TransactionStatus.SUCCESS : TransactionStatus.FAILED);
        txn.setAmount(payment.getAmount());
        txn.setProviderAmount(payment.getProviderAmount());
        txn.setProviderCurrency(payment.getProviderCurrency());
        txn.setProviderExchangeRate(payment.getProviderExchangeRate());
        txn.setMethod(payment.getMethod());
        txn.setProvider(PaymentProviderType.fromValue(provider));
        txn.setProviderTxnId(providerTxnId);
        txn.setReferenceType(lateSuccessAfterCancellation
                ? "LATE_SUCCESS_AFTER_CANCEL" : "WEBHOOK");
        txn.setReferenceId(orderCode);
        txn.setPayload(rawBody);
        txn.setNote(lateSuccessAfterCancellation
                ? "Payment received after cancellation or hold expiry; reconciliation required; Admin refund required"
                : success ? "Payment confirmed via webhook" : "Payment rejected via webhook");
        transactionRepository.save(txn);

        if (lateSuccessAfterCancellation) {
            log.error("Late payment success requires reconciliation: orderCode={} paymentCode={}",
                    orderCode, payment.getPaymentCode());
        }

        // Link the log to the payment and mark it PROCESSED
        webhookLog.setPayment(payment);
        webhookLog.setProcessedAt(LocalDateTime.now());
        updateLog(webhookLog, WebhookLogStatus.PROCESSED, null);

        log.info("Webhook processed: provider={} orderCode={} paymentCode={} success={}",
                provider, orderCode, payment.getPaymentCode(), success);

        return paymentMapper.toResponse(payment);
    }

    private void updateLog(PaymentWebhookLog webhookLog, WebhookLogStatus status, String errorMessage) {
        webhookLog.setStatus(status);
        if (errorMessage != null) {
            webhookLog.setErrorMessage(errorMessage);
        }
        webhookLogRepository.save(webhookLog);
    }
}
