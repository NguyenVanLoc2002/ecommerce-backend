package com.locnguyen.ecommerce.domains.carrier.estimate.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.domains.carrier.estimate.dto.DeliveryEstimateModels.*;
import com.locnguyen.ecommerce.domains.carrier.estimate.service.DeliveryEstimateRuleService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(AppConstants.API_V1 + "/admin/shipping/delivery-rules")
@RequiredArgsConstructor
@PreAuthorize("denyAll()")
public class DeliveryEstimateRuleController {
    private final DeliveryEstimateRuleService service;

    @GetMapping
    @PreAuthorize("hasAuthority('permission:shipping.estimate.read')")
    public ApiResponse<RulePage> list(@RequestParam UUID carrierId, @RequestParam(defaultValue = "0") @Min(0) int page) {
        return ApiResponse.success(service.list(carrierId, page));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:shipping.estimate.read')")
    public ApiResponse<Rule> get(@PathVariable UUID id) {
        return ApiResponse.success(service.get(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('permission:shipping.estimate.write')")
    public ApiResponse<Rule> create(@Valid @RequestBody Create input) {
        return ApiResponse.created(service.create(input));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:shipping.estimate.write')")
    public ApiResponse<Rule> edit(@PathVariable UUID id, @Valid @RequestBody Edit input) {
        return ApiResponse.success(service.edit(id, input));
    }

    @GetMapping("/{id}/history")
    @PreAuthorize("hasAuthority('permission:shipping.estimate.read')")
    public ApiResponse<HistoryPage> history(@PathVariable UUID id, @RequestParam(defaultValue = "0") @Min(0) int page) {
        return ApiResponse.success(service.history(id, page));
    }

    @GetMapping("/calendar-options")
    @PreAuthorize("hasAuthority('permission:shipping.estimate.read')")
    public ApiResponse<List<CalendarOption>> calendarOptions() {
        return ApiResponse.success(service.calendarOptions());
    }

    @PostMapping("/preview")
    @PreAuthorize("hasAuthority('permission:shipping.estimate.write')")
    public ApiResponse<EstimateResult> preview(@Valid @RequestBody Preview input) {
        return ApiResponse.success(new EstimateResult(service.preview(input).orElse(null)));
    }
}
