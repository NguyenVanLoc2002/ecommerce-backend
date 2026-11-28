package com.locnguyen.ecommerce.domains.shippingpolicy.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.domains.shippingpolicy.model.FreeShippingModels.Change;
import com.locnguyen.ecommerce.domains.shippingpolicy.model.FreeShippingModels.Policy;
import com.locnguyen.ecommerce.domains.shippingpolicy.service.FreeShippingPolicyService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(AppConstants.API_V1 + "/admin/shipping/free-shipping-policy")
@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
@RequiredArgsConstructor
public class FreeShippingPolicyController {
    private final FreeShippingPolicyService service;

    @GetMapping
    public ApiResponse<Policy> get() {
        return ApiResponse.success(service.get());
    }

    @PutMapping
    public ApiResponse<Policy> update(@Valid @RequestBody Change change) {
        return ApiResponse.success(service.update(change));
    }
}
