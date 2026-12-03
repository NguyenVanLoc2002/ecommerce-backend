package com.locnguyen.ecommerce.domains.admin.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.shipment.dto.*;
import com.locnguyen.ecommerce.domains.shipment.service.ShipmentService;
import com.locnguyen.ecommerce.domains.shipment.service.OrderCancellationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;
@Tag(name = "Admin — Shipments", description = "Shipment management and tracking (admin only)")
@RestController
@RequiredArgsConstructor
@RequestMapping(AppConstants.API_V1 + "/admin/shipments")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("denyAll()")
public class AdminShipmentController {

    private final ShipmentService shipmentService;
    private final OrderCancellationService orderCancellationService;

    @Operation(
            summary = "Create a shipment for an order",
            description = "Order must be in PROCESSING status. Transitions the order to SHIPPED."
    )
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping
    @PreAuthorize("hasAuthority('permission:shipment.write')")
    public ApiResponse<ShipmentResponse> create(@Valid @RequestBody CreateShipmentRequest request) {
        return ApiResponse.created(shipmentService.createShipment(request));
    }

    @Operation(summary = "Reconcile an unknown carrier booking without blindly retrying")
    @PostMapping("/{id}/booking/reconcile")
    @PreAuthorize("hasAuthority('permission:shipment.write.restricted')")
    public ApiResponse<ShipmentResponse> reconcileBooking(@PathVariable UUID id) {
        return ApiResponse.success(shipmentService.reconcileBooking(id));
    }

    @Operation(summary = "Get a shipment by ID")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:shipment.read')")
    public ApiResponse<ShipmentResponse> getById(@PathVariable UUID id) {
        return ApiResponse.success(shipmentService.getById(id));
    }

    @Operation(summary = "Get a shipment by order ID")
    @GetMapping("/order/{orderId}")
    @PreAuthorize("hasAuthority('permission:shipment.read')")
    public ApiResponse<ShipmentResponse> getByOrderId(@PathVariable UUID orderId) {
        return ApiResponse.success(shipmentService.getByOrderId(orderId));
    }

    @Operation(summary = "List shipments (paginated, filterable)")
    @GetMapping
    @PreAuthorize("hasAuthority('permission:shipment.read')")
    public ApiResponse<PagedResponse<ShipmentResponse>> getShipments(
            ShipmentFilter filter,
            @PageableDefault(size = AppConstants.DEFAULT_PAGE_SIZE, sort = "createdAt") Pageable pageable) {
        return ApiResponse.success(shipmentService.getShipments(filter, pageable));
    }

    @Operation(summary = "Update shipment details (carrier, tracking number, dates, note)")
    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:shipment.write')")
    public ApiResponse<ShipmentResponse> update(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateShipmentRequest request) {
        return ApiResponse.success(shipmentService.updateShipment(id, request));
    }

    @Operation(
            summary = "Advance shipment status and record a tracking event",
            description = "Validates the status transition. On DELIVERED, transitions the order to DELIVERED."
    )
    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAuthority('permission:shipment.write')")
    public ApiResponse<ShipmentResponse> updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateShipmentStatusRequest request) {
        return ApiResponse.success(shipmentService.updateStatus(id, request));
    }

    @Operation(summary = "Sync shipment tracking from the carrier provider")
    @PostMapping("/{id}/provider/sync")
    @PreAuthorize("hasAuthority('permission:shipment.write')")
    public ApiResponse<ShipmentResponse> syncProviderTracking(@PathVariable UUID id) {
        return ApiResponse.success(shipmentService.syncProviderTracking(id));
    }

    @Operation(summary = "Cancel the provider shipment/order")
    @PostMapping("/{id}/provider/cancel")
    @PreAuthorize("hasAuthority('permission:shipment.write.restricted')")
    public ApiResponse<CancellationOperationResponse> cancelProviderShipment(
            @PathVariable UUID id,
            @Valid @RequestBody CancelProviderShipmentRequest request) {
        CancelOrderRequest cancellation = new CancelOrderRequest();
        cancellation.setReason(request.getReason());
        return ApiResponse.success(orderCancellationService.cancelShipment(id, cancellation));
    }
}
