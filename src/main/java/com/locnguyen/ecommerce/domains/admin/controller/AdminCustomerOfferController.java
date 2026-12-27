package com.locnguyen.ecommerce.domains.admin.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.domains.promotion.dto.CustomerOffers.Grant;
import com.locnguyen.ecommerce.domains.promotion.dto.CustomerOffers.IssueRequest;
import com.locnguyen.ecommerce.domains.promotion.dto.CustomerOffers.Source;
import com.locnguyen.ecommerce.domains.promotion.dto.CustomerOffers.SourceRequest;
import com.locnguyen.ecommerce.domains.promotion.service.CustomerOfferService;
import com.locnguyen.ecommerce.domains.user.service.UserService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping(AppConstants.API_V1 + "/admin/promotions/{programId}")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Admin - Customer offer evidence")
@RequiredArgsConstructor
@PreAuthorize("denyAll()")
public class AdminCustomerOfferController {

    private final CustomerOfferService offers;
    private final UserService users;

    @PutMapping("/offer-source")
    @PreAuthorize("hasAuthority('permission:promotion.write')")
    public ApiResponse<Source> setSource(@PathVariable UUID programId, @Valid @RequestBody SourceRequest request) {
        return ApiResponse.success(offers.setSource(programId, request.available(), users.getCurrentUserId()));
    }

    @PutMapping("/customer-offers/{offerId}")
    @PreAuthorize("hasAuthority('permission:promotion.write') and hasAuthority('permission:customer.read')")
    public ResponseEntity<ApiResponse<Grant>> issue(@PathVariable UUID programId, @PathVariable UUID offerId,
                                                    @Valid @RequestBody IssueRequest request) {
        return privateGrant(offers.issue(programId, offerId, request, users.getCurrentUserId()));
    }

    @PutMapping("/customer-offers/{offerId}/revocation")
    @PreAuthorize("hasAuthority('permission:promotion.write') and hasAuthority('permission:customer.read')")
    public ResponseEntity<ApiResponse<Grant>> revoke(@PathVariable UUID programId, @PathVariable UUID offerId) {
        return privateGrant(offers.revoke(programId, offerId, users.getCurrentUserId()));
    }

    private ResponseEntity<ApiResponse<Grant>> privateGrant(Grant grant) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(grant));
    }
}
