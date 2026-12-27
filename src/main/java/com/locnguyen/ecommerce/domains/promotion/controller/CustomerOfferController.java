package com.locnguyen.ecommerce.domains.promotion.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.promotion.dto.CustomerOffers.InboxItem;
import com.locnguyen.ecommerce.domains.promotion.dto.CustomerOffers.Receipt;
import com.locnguyen.ecommerce.domains.promotion.service.CustomerOfferService;
import com.locnguyen.ecommerce.domains.user.service.UserService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping(AppConstants.API_V1 + "/account/customer-offers")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Customer offers")
@RequiredArgsConstructor
@Validated
@PreAuthorize("hasRole('CUSTOMER')")
public class CustomerOfferController {

    private final CustomerOfferService offers;
    private final UserService users;

    @GetMapping
    public ResponseEntity<ApiResponse<PagedResponse<InboxItem>>> inbox(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(AppConstants.MAX_PAGE_SIZE) int size) {
        return privateResponse(offers.inbox(users.getCurrentCustomerId(), page, size));
    }

    @PutMapping("/{offerId}/receipt")
    public ResponseEntity<ApiResponse<Receipt>> acknowledge(@PathVariable UUID offerId) {
        return privateResponse(offers.acknowledge(users.getCurrentCustomerId(), offerId));
    }

    private <T> ResponseEntity<ApiResponse<T>> privateResponse(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(data));
    }
}
