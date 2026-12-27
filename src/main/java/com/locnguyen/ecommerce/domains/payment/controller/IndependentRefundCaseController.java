package com.locnguyen.ecommerce.domains.payment.controller;

import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.payment.dto.IndependentRefundModels.*;
import com.locnguyen.ecommerce.domains.payment.service.IndependentRefundCaseService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/refund-cases")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('staff-session')")
public class IndependentRefundCaseController {
    private final IndependentRefundCaseService service;

    @PreAuthorize("hasAuthority('staff-session')")
    @GetMapping("/capabilities")
    public ApiResponse<Capabilities> capabilities() {
        return ApiResponse.success(service.capabilities());
    }
    @PreAuthorize("hasAuthority('permission:payment.refund.cases.read')")
    @GetMapping
    public ApiResponse<PagedResponse<Case>> list(@RequestParam(required=false) State state,
            @RequestParam(required=false) UUID paymentId, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size) {
        return ApiResponse.success(service.list(state,paymentId,page,size));
    }
    @PreAuthorize("hasAuthority('permission:payment.refund.cases.read')")
    @GetMapping("/{id}")
    public ApiResponse<Case> detail(@PathVariable UUID id) {
        return ApiResponse.success(service.detail(id));
    }
    @PreAuthorize("hasAuthority('permission:payment.refund.cases.read')")
    @GetMapping("/{id}/history")
    public ApiResponse<PagedResponse<History>> history(@PathVariable UUID id,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ApiResponse.success(service.history(id,page,size));
    }
    @PreAuthorize("hasAuthority('permission:payment.refund.cases.read')")
    @GetMapping("/payments/{paymentId}/eligibility")
    public ApiResponse<Eligibility> eligibility(@PathVariable UUID paymentId) {
        return ApiResponse.success(service.eligibility(paymentId));
    }
    @PreAuthorize("hasAuthority('permission:payment.refund.cases.read') and hasAuthority('permission:payment.refund.cases.request')")
    @PostMapping
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public ApiResponse<Case> create(@RequestBody Create command) {
        return ApiResponse.created(service.create(command));
    }
    @PreAuthorize("hasAuthority('permission:payment.refund.cases.read')")
    @PostMapping("/{id}/{action:approve|reject|cancel|begin|mark-unknown|submit-evidence|verify|release}")
    public ApiResponse<Case> mutate(@PathVariable UUID id,@PathVariable String action,@RequestBody Command command) {
        return ApiResponse.success(service.mutate(id,action,command));
    }
}
