package com.locnguyen.ecommerce.domains.admin.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.promotion.dto.*;
import com.locnguyen.ecommerce.domains.promotion.service.VoucherService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;
/**
 * Admin voucher management API.
 *
 * <p>Voucher lifecycle (create, update, delete) is restricted to ADMIN and above —
 * STAFF can view but not mutate.
 *
 * <p>All business logic is delegated to {@link VoucherService}.
 */
@Tag(name = "Admin — Voucher", description = "Voucher management")
@RestController
@RequestMapping(AppConstants.API_V1 + "/admin/vouchers")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("denyAll()")
public class AdminVoucherController {

    private final VoucherService voucherService;

    // ─── Read operations ──────────────────────────────────────────────────────

    @Operation(summary = "Get voucher by ID")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:voucher.read')")
    public ApiResponse<VoucherResponse> getById(@PathVariable UUID id) {
        return ApiResponse.success(voucherService.getById(id));
    }

    @Operation(summary = "Get voucher by code")
    @GetMapping("/code/{code}")
    @PreAuthorize("hasAuthority('permission:voucher.read')")
    public ApiResponse<VoucherResponse> getByCode(@PathVariable String code) {
        return ApiResponse.success(voucherService.getByCode(code));
    }

    @Operation(summary = "List vouchers (filterable, paginated)")
    @GetMapping
    @PreAuthorize("hasAuthority('permission:voucher.read')")
    public ApiResponse<PagedResponse<VoucherResponse>> getVouchers(
            VoucherFilter filter,
            @PageableDefault(size = AppConstants.DEFAULT_PAGE_SIZE) Pageable pageable) {
        return ApiResponse.success(voucherService.getVouchers(filter, pageable));
    }

    @Operation(summary = "Get usage history for a voucher")
    @GetMapping("/{id}/usages")
    @PreAuthorize("hasAuthority('permission:voucher.read')")
    public ApiResponse<PagedResponse<VoucherUsageResponse>> getUsages(
            @PathVariable UUID id,
            @PageableDefault(size = AppConstants.DEFAULT_PAGE_SIZE) Pageable pageable) {
        return ApiResponse.success(voucherService.getUsages(id, pageable));
    }

    // ─── Mutating operations (ADMIN and above) ────────────────────────────────

    @Operation(summary = "Create a voucher for a promotion")
    @PostMapping
    @PreAuthorize("hasAuthority('permission:voucher.write')")
    public ApiResponse<VoucherResponse> create(@Valid @RequestBody CreateVoucherRequest request) {
        return ApiResponse.created(voucherService.createVoucher(request));
    }

    @Operation(summary = "Update a voucher")
    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:voucher.write')")
    public ApiResponse<VoucherResponse> update(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateVoucherRequest request) {
        return ApiResponse.success(voucherService.updateVoucher(id, request));
    }

    @Operation(summary = "Soft-delete a voucher")
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:voucher.write')")
    public ApiResponse<Void> delete(@PathVariable UUID id) {
        voucherService.deleteVoucher(id);
        return ApiResponse.noContent();
    }
}
