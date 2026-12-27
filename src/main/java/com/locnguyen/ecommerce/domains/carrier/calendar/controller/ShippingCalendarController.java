package com.locnguyen.ecommerce.domains.carrier.calendar.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.domains.carrier.calendar.model.ShippingCalendarModels.*;
import com.locnguyen.ecommerce.domains.carrier.calendar.service.ShippingCalendarService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(AppConstants.API_V1 + "/admin/shipping/calendars")
@RequiredArgsConstructor
@PreAuthorize("denyAll()")
public class ShippingCalendarController {
    private final ShippingCalendarService service;

    @GetMapping
    @PreAuthorize("hasAuthority('permission:shipping.calendar.read')")
    public ApiResponse<CalendarPage> list(@RequestParam(defaultValue = "0") @Min(0) int page) {
        return ApiResponse.success(service.list(page));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:shipping.calendar.read')")
    public ApiResponse<Calendar> get(@PathVariable UUID id) {
        return ApiResponse.success(service.get(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('permission:shipping.calendar.write')")
    public ApiResponse<Calendar> create(@Valid @RequestBody Input input) {
        return ApiResponse.created(service.create(input));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:shipping.calendar.write')")
    public ApiResponse<Calendar> edit(@PathVariable UUID id, @Valid @RequestBody Edit input) {
        return ApiResponse.success(service.edit(id, input));
    }

    @GetMapping("/{id}/history")
    @PreAuthorize("hasAuthority('permission:shipping.calendar.read')")
    public ApiResponse<HistoryPage> history(@PathVariable UUID id, @RequestParam(defaultValue = "0") @Min(0) int page) {
        return ApiResponse.success(service.history(id, page));
    }

    @PostMapping("/{id}/preview-processing")
    @PreAuthorize("hasAuthority('permission:shipping.calendar.write')")
    public ApiResponse<ProcessingStart> previewProcessing(@PathVariable UUID id, @Valid @RequestBody ProcessingInput input) {
        return ApiResponse.success(service.previewProcessing(id, input));
    }

    @PostMapping("/{id}/preview-delivery")
    @PreAuthorize("hasAuthority('permission:shipping.calendar.write')")
    public ApiResponse<DeliveryWindow> previewDelivery(@PathVariable UUID id, @Valid @RequestBody DeliveryInput input) {
        return ApiResponse.success(service.previewDelivery(id, input));
    }
}
