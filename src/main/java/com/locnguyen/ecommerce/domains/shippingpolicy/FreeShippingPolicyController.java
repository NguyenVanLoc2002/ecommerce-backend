package com.locnguyen.ecommerce.domains.shippingpolicy;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.domains.shippingpolicy.FreeShippingPolicyService.Change;
import com.locnguyen.ecommerce.domains.shippingpolicy.FreeShippingPolicyService.Policy;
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
