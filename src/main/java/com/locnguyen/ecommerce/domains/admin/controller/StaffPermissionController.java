package com.locnguyen.ecommerce.domains.admin.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.domains.admin.service.StaffPermissionManagement;
import com.locnguyen.ecommerce.domains.admin.service.StaffPermissionManagement.OverridePreview;
import com.locnguyen.ecommerce.domains.admin.service.StaffPermissionManagement.Preview;
import com.locnguyen.ecommerce.domains.admin.service.StaffPermissionManagement.RoleGrants;
import com.locnguyen.ecommerce.domains.admin.service.StaffPermissionManagement.View;
import com.locnguyen.ecommerce.domains.inventory.service.ReservationWarehouseAccess;
import com.locnguyen.ecommerce.domains.inventory.service.ReservationWarehouseAccess.Access;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Effect;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Scope;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping(AppConstants.API_V1 + "/admin")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class StaffPermissionController {

    private final StaffPermissionManagement management;
    private final ReservationWarehouseAccess reservationWarehouseAccess;

    @GetMapping("/permissions/me/reservation-warehouses")
    @PreAuthorize("hasAuthority('staff-session')")
    public ApiResponse<Access> reservationWarehouses() {
        return ApiResponse.success(reservationWarehouseAccess.currentWarehouseOptions());
    }

    @GetMapping("/permissions/me")
    @PreAuthorize("hasAuthority('staff-session')")
    public ApiResponse<View> own() {
        return ApiResponse.success(management.getOwn());
    }

    @GetMapping("/users/{id}/permissions")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<View> get(@PathVariable UUID id, @RequestParam(required = false) UUID warehouseId) {
        return ApiResponse.success(management.get(id, warehouseId));
    }

    @PostMapping("/users/{id}/permissions/preview")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<Preview> preview(@PathVariable UUID id, @Valid @RequestBody PreviewRequest request) {
        return ApiResponse.success(management.preview(id, request.roles()));
    }

    @PostMapping("/users/{id}/permissions/{code}/override/preview")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<OverridePreview> previewOverride(@PathVariable UUID id, @PathVariable String code,
                                                        @Valid @RequestBody OverridePreviewRequest request) {
        return ApiResponse.success(management.previewOverride(id, request.scope(), code,
                request.mode().effect(), request.version()));
    }

    @PutMapping("/users/{id}/permissions/{code}/override")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public ApiResponse<View> update(@PathVariable UUID id, @PathVariable String code,
                                    @Valid @RequestBody OverrideRequest request) {
        return ApiResponse.success(management.override(id, request.scope(), code,
                request.mode().effect(), request.version(), request.reason()));
    }

    @GetMapping("/roles/{role}/permissions")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public ApiResponse<RoleGrants> getRole(@PathVariable RoleName role) {
        return ApiResponse.success(management.getRole(role));
    }

    @PutMapping("/roles/{role}/permissions/{code}")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public ApiResponse<RoleGrants> setRole(@PathVariable RoleName role, @PathVariable String code,
                                          @RequestParam(defaultValue = "GLOBAL") String scope,
                                          @Valid @RequestBody RoleGrantRequest request) {
        return ApiResponse.success(management.changeRole(role, code, request.granted(), scope, request.version(),
                request.reason()));
    }

    public record PreviewRequest(@NotEmpty Set<@NotNull RoleName> roles) {}

    public record OverridePreviewRequest(@NotNull Scope scope, @NotNull Mode mode,
                                         @NotBlank @Size(max = 45) String version) {}

    public record OverrideRequest(@NotNull Scope scope, @NotNull Mode mode,
                                  @NotBlank @Size(max = 45) String version, @NotBlank String reason) {}

    public enum Mode {
        INHERIT, ALLOW, DENY;

        Effect effect() {
            return switch (this) {
                case INHERIT -> null;
                case ALLOW -> Effect.ALLOW;
                case DENY -> Effect.DENY;
            };
        }
    }

    public record RoleGrantRequest(@NotNull Boolean granted, @NotBlank @Size(max = 20) String version,
                                   @NotBlank String reason) {}
}
