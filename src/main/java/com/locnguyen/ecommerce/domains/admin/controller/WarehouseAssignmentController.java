package com.locnguyen.ecommerce.domains.admin.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.domains.admin.service.WarehouseAssignmentManagement;
import com.locnguyen.ecommerce.domains.admin.service.WarehouseAssignmentManagement.View;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping(AppConstants.API_V1 + "/admin/users/{userId}/warehouse-assignments")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("denyAll()")
public class WarehouseAssignmentController {

    private final WarehouseAssignmentManagement management;

    @GetMapping
    @PreAuthorize("hasAuthority('permission:warehouse.assignments.manage') and hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<View> get(@PathVariable UUID userId) {
        return ApiResponse.success(management.get(userId));
    }

    @PutMapping("/{warehouseId}")
    @PreAuthorize("hasAuthority('permission:warehouse.assignments.manage') and hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<View> set(@PathVariable UUID userId, @PathVariable UUID warehouseId,
                                 @Valid @RequestBody AssignmentRequest request) {
        return ApiResponse.success(management.set(userId, warehouseId, request.assigned(),
                request.version(), request.reason()));
    }

    public record AssignmentRequest(@NotNull Boolean assigned,
                                    @NotBlank @Size(max = 45) String version, @NotBlank String reason) {}
}
