package com.locnguyen.ecommerce.domains.customer.loyalty.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.*;
import com.locnguyen.ecommerce.domains.customer.loyalty.service.LoyaltyMembership;
import com.locnguyen.ecommerce.domains.customer.loyalty.service.LoyaltyRedemptions;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping(AppConstants.API_V1 + "/loyalty")
@SecurityRequirement(name = "bearerAuth")
public class LoyaltyCustomerController {
    static final String KEY = "Idempotency-Key";
    private final LoyaltyRedemptions redemptions;
    private final LoyaltyMembership membership;

    @GetMapping("/rewards")
    public ApiResponse<Catalog> catalog(@RequestParam(required = false) UUID programId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(redemptions.catalog(programId, LoyaltyPages.request(page, size)));
    }

    @GetMapping("/redemptions")
    public ApiResponse<PagedResponse<Redemption>> list(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(redemptions.listMine(LoyaltyPages.request(page, size)));
    }

    @PostMapping("/redemptions")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Redemption> create(@RequestHeader(value = KEY, required = false) String key,
            @Valid @RequestBody CreateRedemption input) {
        return ApiResponse.created(redemptions.create(input, key));
    }

    @GetMapping("/redemptions/{redemptionId}")
    public ApiResponse<Redemption> get(@PathVariable UUID redemptionId) {
        return ApiResponse.success(redemptions.getMine(redemptionId));
    }

    @PostMapping("/redemptions/{redemptionId}/cancel")
    public ApiResponse<Redemption> cancel(@PathVariable UUID redemptionId,
            @RequestHeader(value = KEY, required = false) String key, @Valid @RequestBody Cancel input) {
        return ApiResponse.success(redemptions.cancel(redemptionId, input, key));
    }

    @PostMapping("/redemptions/{redemptionId}/claims")
    public ApiResponse<Redemption> claim(@PathVariable UUID redemptionId,
            @RequestHeader(value = KEY, required = false) String key, @Valid @RequestBody Claim input) {
        return ApiResponse.success(redemptions.claim(redemptionId, input, key));
    }

    @GetMapping("/ledger")
    public ApiResponse<PagedResponse<LedgerEntry>> ledger(@RequestParam(required = false) String type,
            @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
            @RequestParam(required = false) String documentRef, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(membership.myHistory(new LedgerFilter(type, from, to, documentRef),
                LoyaltyPages.request(page, size)));
    }
}
