package com.locnguyen.ecommerce.domains.customer.loyalty.controller;

import static com.locnguyen.ecommerce.domains.customer.loyalty.controller.LoyaltyCustomerController.KEY;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.*;
import com.locnguyen.ecommerce.domains.customer.loyalty.service.LoyaltyMembership;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping(AppConstants.API_V1 + "/admin/customers/{customerId}/membership")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAuthority('staff-session')")
public class LoyaltyMembershipAdminController {
    private final LoyaltyMembership membership;

    @GetMapping("/ledger")
    public ApiResponse<PagedResponse<LedgerEntry>> history(@PathVariable UUID customerId,
            @RequestParam(required = false) String type, @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to, @RequestParam(required = false) String documentRef,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(membership.adminHistory(customerId, new LedgerFilter(type, from, to, documentRef),
                LoyaltyPages.request(page, size)));
    }

    @GetMapping("/adjustments")
    public ApiResponse<PagedResponse<Adjustment>> adjustments(@PathVariable UUID customerId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(membership.adjustments(customerId, LoyaltyPages.request(page, size)));
    }

    @PostMapping("/adjustments")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Adjustment> propose(@PathVariable UUID customerId,
            @RequestHeader(value = KEY, required = false) String key, @Valid @RequestBody AdjustmentInput input) {
        return ApiResponse.created(membership.propose(customerId, input, key));
    }

    @PostMapping("/adjustments/{adjustmentId}/approval")
    public ApiResponse<Adjustment> approve(@PathVariable UUID customerId, @PathVariable UUID adjustmentId,
            @RequestHeader(value = KEY, required = false) String key, @Valid @RequestBody ApprovalInput input) {
        return ApiResponse.success(membership.approve(customerId, adjustmentId, input, key));
    }
}
