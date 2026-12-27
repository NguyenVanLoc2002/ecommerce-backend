package com.locnguyen.ecommerce.domains.admin.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.domains.inventory.dto.CreateWarehouseRequest;
import com.locnguyen.ecommerce.domains.inventory.dto.UpdateWarehouseRequest;
import com.locnguyen.ecommerce.domains.inventory.dto.WarehouseFilter;
import com.locnguyen.ecommerce.domains.inventory.dto.WarehouseResponse;
import com.locnguyen.ecommerce.domains.inventory.service.WarehouseService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import java.util.UUID;
/**
 * Admin warehouse management API.
 *
 * <p>Read operations are accessible to STAFF and above.
 * Mutating operations require ADMIN or above.
 */
@Tag(name = "Admin — Warehouse", description = "Warehouse management")
@RestController
@RequestMapping(AppConstants.API_V1 + "/admin/warehouses")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("denyAll()")
public class AdminWarehouseController {

    private final WarehouseService warehouseService;

    @Operation(summary = "List warehouses")
    @GetMapping
    @PreAuthorize("hasAuthority('permission:warehouse.read')")
    public ApiResponse<List<WarehouseResponse>> listWarehouses(WarehouseFilter filter) {
        return ApiResponse.success(warehouseService.getWarehouses(filter));
    }

    @Operation(summary = "Get warehouse by ID")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:warehouse.read')")
    public ApiResponse<WarehouseResponse> getWarehouse(@PathVariable UUID id) {
        return ApiResponse.success(warehouseService.getWarehouseById(id));
    }

    @Operation(summary = "Create warehouse")
    @PostMapping
    @PreAuthorize("hasAuthority('permission:warehouse.write')")
    public ApiResponse<WarehouseResponse> createWarehouse(
            @Valid @RequestBody CreateWarehouseRequest request) {
        return ApiResponse.created(warehouseService.createWarehouse(request));
    }

    @Operation(summary = "Update warehouse")
    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:warehouse.write')")
    public ApiResponse<WarehouseResponse> updateWarehouse(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateWarehouseRequest request) {
        return ApiResponse.success(warehouseService.updateWarehouse(id, request));
    }

    @Operation(summary = "Soft-delete warehouse")
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:warehouse.write')")
    public ApiResponse<Void> deleteWarehouse(@PathVariable UUID id) {
        warehouseService.deleteWarehouse(id);
        return ApiResponse.noContent();
    }
}
