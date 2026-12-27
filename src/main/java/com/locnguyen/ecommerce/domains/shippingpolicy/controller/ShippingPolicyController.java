package com.locnguyen.ecommerce.domains.shippingpolicy.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.domains.shippingpolicy.model.ShippingPolicyModels.*;
import com.locnguyen.ecommerce.domains.shippingpolicy.service.ShippingPolicyService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(AppConstants.API_V1)
@RequiredArgsConstructor
public class ShippingPolicyController {
    private static final String ADMIN_PATH = "/admin/policies/shipping";
    private final ShippingPolicyService service;

    @GetMapping("/policies/shipping")
    public ApiResponse<PublicPolicy> published() {
        return ApiResponse.success(service.published());
    }

    @GetMapping(ADMIN_PATH + "/capabilities")
    @PreAuthorize("hasAuthority('permission:shipping.policy.read')")
    public ApiResponse<Capabilities> capabilities() {
        return ApiResponse.success(service.capabilities());
    }

    @GetMapping(ADMIN_PATH)
    @PreAuthorize("hasAuthority('permission:shipping.policy.read')")
    public ApiResponse<Page> list(@RequestParam(defaultValue = "0") @Min(0) int page) {
        return ApiResponse.success(service.list(page));
    }

    @GetMapping(ADMIN_PATH + "/{version}")
    @PreAuthorize("hasAuthority('permission:shipping.policy.read')")
    public ApiResponse<Policy> get(@PathVariable long version) {
        return ApiResponse.success(service.get(version));
    }

    @PostMapping(ADMIN_PATH)
    @PreAuthorize("hasAuthority('permission:shipping.policy.write')")
    public ApiResponse<MutationResult> create(@RequestBody @Valid Draft input) {
        return ApiResponse.created(service.create(input));
    }

    @PutMapping(ADMIN_PATH + "/{version}")
    @PreAuthorize("hasAuthority('permission:shipping.policy.write')")
    public ApiResponse<MutationResult> edit(@PathVariable long version, @RequestBody @Valid Edit input) {
        return ApiResponse.success(service.edit(version, input));
    }

    @PostMapping(ADMIN_PATH + "/{version}/publish")
    @PreAuthorize("hasAuthority('permission:shipping.policy.write')")
    public ApiResponse<MutationResult> publish(@PathVariable long version, @RequestBody @Valid Revision input) {
        return ApiResponse.success(service.publish(version, input.revision()));
    }

    @PostMapping(ADMIN_PATH + "/{version}/archive")
    @PreAuthorize("hasAuthority('permission:shipping.policy.write')")
    public ApiResponse<MutationResult> archive(@PathVariable long version, @RequestBody @Valid Revision input) {
        return ApiResponse.success(service.archive(version, input.revision()));
    }

    @GetMapping(ADMIN_PATH + "/{version}/history")
    @PreAuthorize("hasAuthority('permission:shipping.policy.read')")
    public ApiResponse<HistoryPage> history(@PathVariable long version,
                                           @RequestParam(defaultValue = "0") @Min(0) int page) {
        return ApiResponse.success(service.history(version, page));
    }
}
