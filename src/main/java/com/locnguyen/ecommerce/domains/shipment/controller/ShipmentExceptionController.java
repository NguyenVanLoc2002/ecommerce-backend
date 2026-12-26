package com.locnguyen.ecommerce.domains.shipment.controller;

import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.shipment.service.ShipmentExceptionService;
import com.locnguyen.ecommerce.domains.shipment.dto.ShipmentExceptionModels.*;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Locale;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/shipment-exceptions")
@RequiredArgsConstructor
public class ShipmentExceptionController {

    private final ShipmentExceptionService service;

    @PreAuthorize("hasAuthority('staff-session')")
    @GetMapping("/capabilities")
    public ApiResponse<Capabilities> capabilities() {
        return ApiResponse.success(service.capabilities());
    }

    @PreAuthorize("hasAuthority('staff-session')")
    @GetMapping
    public ApiResponse<PagedResponse<Task>> list(@RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "20") int size,
                                                @RequestParam(required = false) SourceFamily sourceFamily,
                                                @RequestParam(required = false) SourceState sourceState,
                                                @RequestParam(required = false) TaskState taskState,
                                                @RequestParam(required = false) UUID assigneeId,
                                                @RequestParam(required = false) UUID warehouseId) {
        return ApiResponse.success(service.list(new Filters(sourceFamily, sourceState, taskState, assigneeId, warehouseId), page, size));
    }

    @PreAuthorize("hasAuthority('staff-session')")
    @GetMapping("/filters/warehouses")
    public ApiResponse<PagedResponse<Warehouse>> warehouseFilters(@RequestParam(defaultValue = "0") int page,
                                                                  @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(service.warehouseFilters(page, size));
    }

    @PreAuthorize("hasAuthority('staff-session')")
    @GetMapping("/filters/assignees")
    public ApiResponse<PagedResponse<Candidate>> assigneeFilters(@RequestParam(defaultValue = "0") int page,
                                                                 @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(service.assigneeFilters(page, size));
    }

    @PreAuthorize("hasAuthority('staff-session')")
    @GetMapping("/{id}")
    public ApiResponse<Task> detail(@PathVariable UUID id) {
        return ApiResponse.success(service.detail(id));
    }

    @PreAuthorize("hasAuthority('staff-session')")
    @GetMapping("/{id}/history")
    public ApiResponse<PagedResponse<History>> history(@PathVariable UUID id,
                                                       @RequestParam(defaultValue = "0") int page,
                                                       @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(service.history(id, page, size));
    }

    @PreAuthorize("hasAuthority('staff-session')")
    @GetMapping("/{id}/assignees")
    public ApiResponse<PagedResponse<Candidate>> assignees(@PathVariable UUID id,
                                                           @RequestParam(defaultValue = "0") int page,
                                                           @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(service.assignees(id, page, size));
    }

    @PreAuthorize("hasAuthority('staff-session')")
    @PostMapping("/{id}/{operation:assign|start|handoff|reopen|close}")
    public ApiResponse<Receipt> mutate(@PathVariable UUID id, @PathVariable String operation, @RequestBody Command command) {
        Action action;
        try {
            action = Action.valueOf(operation.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new AppException(ErrorCode.NOT_FOUND);
        }
        return ApiResponse.success(service.mutate(id, action, command));
    }
}
