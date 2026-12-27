package com.locnguyen.ecommerce.domains.order.tax.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.domains.order.tax.dto.TaxInputs.*;
import com.locnguyen.ecommerce.domains.order.tax.model.OrderTaxSnapshots.Estimate;
import com.locnguyen.ecommerce.domains.order.tax.model.OrderTaxSnapshots.FinalSnapshot;
import com.locnguyen.ecommerce.domains.order.tax.service.OrderTaxEstimates;
import com.locnguyen.ecommerce.domains.order.tax.service.TaxConfigurationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(AppConstants.API_V1 + "/admin/tax")
@RequiredArgsConstructor
@PreAuthorize("denyAll()")
public class TaxConfigurationController {
    private final TaxConfigurationService service;
    private final OrderTaxEstimates estimates;

    @GetMapping("/categories")
    @PreAuthorize("hasAuthority('permission:order.tax.read')")
    public ApiResponse<List<Category>> list() {
        return ApiResponse.success(service.list());
    }

    @GetMapping("/categories/{code}")
    @PreAuthorize("hasAuthority('permission:order.tax.read')")
    public ApiResponse<Schedule> get(@PathVariable String code) {
        return ApiResponse.success(service.get(code));
    }

    @PostMapping("/categories")
    @PreAuthorize("hasAuthority('permission:order.tax.write')")
    public ApiResponse<Category> create(@RequestBody @Valid CategoryInput input) {
        return ApiResponse.created(service.create(input));
    }

    @PutMapping("/categories/{code}")
    @PreAuthorize("hasAuthority('permission:order.tax.write')")
    public ApiResponse<Category> update(@PathVariable String code, @RequestBody @Valid CategoryUpdate input) {
        return ApiResponse.success(service.update(code, input));
    }

    @PutMapping("/categories/{code}/schedule")
    @PreAuthorize("hasAuthority('permission:order.tax.write')")
    public ApiResponse<Schedule> configure(@PathVariable String code, @RequestBody @Valid ScheduleUpdate input) {
        return ApiResponse.success(service.configure(code, input));
    }

    @GetMapping("/assignments/{productId}")
    @PreAuthorize("hasAuthority('permission:order.tax.read')")
    public ApiResponse<Assignment> assignment(@PathVariable UUID productId) {
        return ApiResponse.success(service.assignment(productId));
    }

    @PutMapping("/assignments/{productId}")
    @PreAuthorize("hasAuthority('permission:order.tax.write')")
    public ApiResponse<Assignment> assign(@PathVariable UUID productId, @RequestBody @Valid Assignment input) {
        return ApiResponse.success(service.assign(productId, input));
    }

    @GetMapping("/audit/{subject}")
    @PreAuthorize("hasAuthority('permission:order.tax.read')")
    public ApiResponse<List<ConfigAudit>> audit(@PathVariable String subject,
                                               @RequestParam(defaultValue = "0") @Min(0) long before) {
        return ApiResponse.success(service.audit(subject, before));
    }

    @GetMapping("/orders/{orderId}/estimate")
    @PreAuthorize("hasAuthority('permission:order.tax.read')")
    public ApiResponse<Estimate> estimate(@PathVariable UUID orderId) {
        service.requireConfigurator();
        return ApiResponse.success(estimates.get(orderId));
    }

    @GetMapping("/orders/{orderId}/final")
    @PreAuthorize("hasAuthority('permission:order.tax.read')")
    public ApiResponse<FinalSnapshot> finalized(@PathVariable UUID orderId) {
        service.requireConfigurator();
        return ApiResponse.success(estimates.getFinal(orderId));
    }
}
