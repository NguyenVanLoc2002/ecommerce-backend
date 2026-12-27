package com.locnguyen.ecommerce.domains.admin.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.inventory.dto.*;
import com.locnguyen.ecommerce.domains.inventory.entity.InventoryReservation;
import com.locnguyen.ecommerce.domains.inventory.enums.StockMovementType;
import com.locnguyen.ecommerce.domains.inventory.service.InventoryService;
import com.locnguyen.ecommerce.domains.inventory.service.InventoryAdjustmentCommand;
import com.locnguyen.ecommerce.domains.order.dto.AdminReservationResponse;
import com.locnguyen.ecommerce.domains.order.service.AdminReservationQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import java.util.UUID;
/**
 * Admin inventory management API.
 *
 * <p>Read operations are accessible to STAFF and above.
 * Mutating operations (adjust stock, reserve, release) require ADMIN or above.
 *
 * <p>Warehouse management lives in {@link AdminWarehouseController}.
 */
@Tag(name = "Admin — Inventory", description = "Inventory management")
@RestController
@RequestMapping(AppConstants.API_V1 + "/admin/inventories")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("denyAll()")
public class AdminInventoryController {

    private final AdminReservationQuery reservationQuery;
    private final InventoryService inventoryService;
    private final InventoryAdjustmentCommand adjustmentCommand;

    // ─── Inventory view ───────────────────────────────────────────────────────

    @Operation(summary = "List inventories (paginated, filterable)")
    @GetMapping
    @PreAuthorize("hasAuthority('permission:inventory.read')")
    public ApiResponse<PagedResponse<InventoryListItemResponse>> getInventories(
            InventoryFilter filter,
            @PageableDefault(
                    size = AppConstants.DEFAULT_PAGE_SIZE,
                    sort = "updatedAt",
                    direction = Sort.Direction.DESC
            ) Pageable pageable) {
        return ApiResponse.success(inventoryService.getInventories(filter, pageable));
    }

    @Operation(summary = "Get inventory levels for a variant (all warehouses)")
    @GetMapping("/variant/{variantId}")
    @PreAuthorize("hasAuthority('permission:inventory.read')")
    public ApiResponse<List<InventoryResponse>> getInventoryByVariant(@PathVariable UUID variantId) {
        return ApiResponse.success(inventoryService.getInventoryByVariant(variantId));
    }

    @Operation(summary = "Get all inventory in a warehouse")
    @GetMapping("/warehouse/{warehouseId}")
    @PreAuthorize("hasAuthority('permission:inventory.read')")
    public ApiResponse<List<InventoryResponse>> getInventoryByWarehouse(@PathVariable UUID warehouseId) {
        return ApiResponse.success(inventoryService.getInventoryByWarehouse(warehouseId));
    }

    @Operation(summary = "Get inventory detail for a specific variant + warehouse combination")
    @GetMapping("/variant/{variantId}/warehouse/{warehouseId}")
    @PreAuthorize("hasAuthority('permission:inventory.read')")
    public ApiResponse<InventoryResponse> getInventoryDetail(
            @PathVariable UUID variantId,
            @PathVariable UUID warehouseId) {
        return ApiResponse.success(inventoryService.getInventoryDetail(variantId, warehouseId));
    }

    @Operation(summary = "List order reservations (filterable, paginated)")
    @GetMapping("/reservations")
    @PreAuthorize("hasAuthority('staff-session')")
    public ApiResponse<PagedResponse<AdminReservationResponse>> getReservations(
            @RequestParam(required = false) UUID orderId,
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) UUID variantId,
            @RequestParam(required = false) AdminReservationResponse.Status status,
            @PageableDefault(size = AppConstants.DEFAULT_PAGE_SIZE, sort = "createdAt",
                    direction = Sort.Direction.DESC) Pageable pageable) {
        return ApiResponse.success(reservationQuery.find(orderId, warehouseId, variantId, status, pageable));
    }

    @Operation(summary = "Get stock movement history (filterable, paginated)")
    @GetMapping("/movements")
    @PreAuthorize("hasAuthority('permission:inventory.read')")
    public ApiResponse<PagedResponse<StockMovementResponse>> getStockMovements(
            @Parameter(description = "Filter by variant ID") @RequestParam(required = false) UUID variantId,
            @Parameter(description = "Filter by warehouse ID") @RequestParam(required = false) UUID warehouseId,
            @Parameter(description = "Filter by movement type (IMPORT, EXPORT, ADJUST, RETURN, RESERVE, RELEASE)")
            @RequestParam(required = false) StockMovementType movementType,
            @PageableDefault(size = AppConstants.DEFAULT_PAGE_SIZE) Pageable pageable) {
        StockFilter filter = new StockFilter();
        filter.setVariantId(variantId);
        filter.setWarehouseId(warehouseId);
        filter.setMovementType(movementType);
        return ApiResponse.success(inventoryService.getStockMovements(filter, pageable));
    }

    // ─── Stock operations ─────────────────────────────────────────────────────

    @Operation(
            summary = "Adjust stock — import, export, manual adjustment or return",
            description = "Use a signed nonzero quantity for ADJUST, or a positive quantity for IMPORT, EXPORT and RETURN."
    )
    @PostMapping("/adjust")
    @PreAuthorize("hasAuthority('permission:inventory.write')")
    public ApiResponse<StockMovementResponse> adjustStock(
            @Valid @RequestBody AdjustStockRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.success(adjustmentCommand.execute(request, key));
    }

    @Operation(summary = "Manually reserve stock for an order")
    @PostMapping("/reserve")
    @PreAuthorize("hasAuthority('permission:inventory.write')")
    public ApiResponse<InventoryReservation> reserveStock(
            @Valid @RequestBody ReserveStockRequest request) {
        return ApiResponse.success(inventoryService.reserveStock(request));
    }

    @Operation(summary = "Release reserved stock by reference (order code)")
    @PostMapping("/release")
    @PreAuthorize("hasAuthority('permission:inventory.write')")
    public ApiResponse<Void> releaseStock(
            @RequestParam String referenceType,
            @RequestParam String referenceId) {
        inventoryService.releaseStock(referenceType, referenceId);
        return ApiResponse.noContent();
    }
}
