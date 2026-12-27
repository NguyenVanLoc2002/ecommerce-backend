package com.locnguyen.ecommerce.domains.returns.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.domains.returns.dto.ReturnDecisionRequest;
import com.locnguyen.ecommerce.domains.returns.dto.ReturnResponse;
import com.locnguyen.ecommerce.domains.returns.enums.ReturnStatus;
import com.locnguyen.ecommerce.domains.returns.service.OrderReturnService;
import com.locnguyen.ecommerce.domains.payment.dto.RefundResponse;
import com.locnguyen.ecommerce.domains.returns.service.ReturnRefundService;
import jakarta.validation.Valid;
import com.locnguyen.ecommerce.domains.returns.dto.ReturnHandlingRequest;
import com.locnguyen.ecommerce.domains.returns.dto.ExchangeResponse;
import com.locnguyen.ecommerce.domains.returns.dto.ExchangeSelection;
import com.locnguyen.ecommerce.domains.returns.service.ExchangeService;
import java.security.Principal;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping(AppConstants.API_V1 + "/admin/orders/{orderId}/returns/{returnId}")
@PreAuthorize("denyAll()")
public class AdminReturnController {
    private final OrderReturnService returnService;
    private final ExchangeService exchangeService;
    private final ReturnRefundService returnRefundService;
    private final com.locnguyen.ecommerce.domains.payment.service.PaymentRefundService paymentRefundService;

    @PostMapping("/refund/paypal/verify")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<RefundResponse> verifyPaypalRefund(@PathVariable UUID orderId, @PathVariable UUID returnId,
            @Valid @RequestBody SettlementReference request) {
        return ApiResponse.success(paymentRefundService.verifyPaypalReturnRefund(orderId, returnId, request.reference().strip()));
    }

    @PostMapping("/refund/cod/evidence")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<RefundResponse> submitCodEvidence(@PathVariable UUID orderId, @PathVariable UUID returnId,
            @Valid @RequestBody SettlementReference request, Principal principal) {
        return ApiResponse.success(paymentRefundService.submitCodReturnRefundEvidence(
                orderId, returnId, request.reference().strip(), principal.getName()));
    }

    @PostMapping("/refund/cod/confirm")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<RefundResponse> confirmCodRefund(@PathVariable UUID orderId, @PathVariable UUID returnId,
            Principal principal) {
        return ApiResponse.success(paymentRefundService.confirmCodReturnRefund(orderId, returnId, principal.getName()));
    }

    public record SettlementReference(@jakarta.validation.constraints.NotBlank
                                      @jakarta.validation.constraints.Size(max = 180) String reference) {}

    @PostMapping("/refund")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<RefundResponse> prepareRefund(@PathVariable UUID orderId, @PathVariable UUID returnId) {
        return ApiResponse.success(returnRefundService.prepare(orderId, returnId));
    }

    @PostMapping("/exchanges")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<ExchangeResponse> reserveExchange(@PathVariable UUID orderId, @PathVariable UUID returnId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody ExchangeSelection selection, Principal principal) {
        return ApiResponse.success(exchangeService.reserve(orderId, returnId, key, principal.getName(), selection));
    }

    @PostMapping("/exchanges/{exchangeId}/replacement")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<ExchangeResponse> createReplacement(@PathVariable UUID orderId, @PathVariable UUID returnId,
            @PathVariable UUID exchangeId) {
        return ApiResponse.success(exchangeService.createReplacement(orderId, returnId, exchangeId));
    }

    @PostMapping("/exchanges/{exchangeId}/cancel")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<ExchangeResponse> cancelExchange(@PathVariable UUID orderId, @PathVariable UUID returnId,
            @PathVariable UUID exchangeId, Principal principal) {
        return ApiResponse.success(exchangeService.cancel(orderId, returnId, exchangeId, principal.getName()));
    }

    @PostMapping("/verify-delivery")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<ReturnResponse> verifyDelivery(@PathVariable UUID orderId, @PathVariable UUID returnId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody ReturnDecisionRequest request, Principal principal) {
        return decide(orderId, returnId, key, request, principal, ReturnStatus.REQUESTED);
    }

    @PostMapping("/approve")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<ReturnResponse> approve(@PathVariable UUID orderId, @PathVariable UUID returnId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody ReturnDecisionRequest request, Principal principal) {
        return decide(orderId, returnId, key, request, principal, ReturnStatus.APPROVED);
    }

    @PostMapping("/reject")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<ReturnResponse> reject(@PathVariable UUID orderId, @PathVariable UUID returnId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody ReturnDecisionRequest request, Principal principal) {
        return decide(orderId, returnId, key, request, principal, ReturnStatus.REJECTED);
    }

    @PostMapping("/receive")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<ReturnResponse> receive(@PathVariable UUID orderId, @PathVariable UUID returnId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody ReturnHandlingRequest request, Principal principal) {
        return ApiResponse.success(returnService.handle(orderId, returnId, key,
                principal.getName(), ReturnStatus.RECEIVED, request));
    }

    @PostMapping("/inspect")
    @PreAuthorize("hasAuthority('permission:return.write')")
    public ApiResponse<ReturnResponse> inspect(@PathVariable UUID orderId, @PathVariable UUID returnId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody ReturnHandlingRequest request, Principal principal) {
        return ApiResponse.success(returnService.handle(orderId, returnId, key,
                principal.getName(), ReturnStatus.INSPECTED, request));
    }

    private ApiResponse<ReturnResponse> decide(UUID orderId, UUID returnId, String key,
            ReturnDecisionRequest request, Principal principal, ReturnStatus next) {
        return ApiResponse.success(returnService.decide(orderId, returnId, key, principal.getName(), next, request));
    }
}
