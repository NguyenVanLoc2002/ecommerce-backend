package com.locnguyen.ecommerce.domains.sizeguide.controller;

import com.locnguyen.ecommerce.domains.sizeguide.dto.SizeGuideModels.*;
import com.locnguyen.ecommerce.domains.sizeguide.service.SizeGuideService;
import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(AppConstants.API_V1 + "/admin/size-guides")
@RequiredArgsConstructor
@PreAuthorize("denyAll()")
public class AdminSizeGuideController {
    private final SizeGuideService service;

    @GetMapping
    @PreAuthorize("hasAuthority('permission:size.guide.read')")
    public ApiResponse<PagedResponse<Summary>> list(@RequestParam(defaultValue = "") String search,
                                                    @PageableDefault(size = 20) Pageable pageable) {
        return ApiResponse.success(service.list(search, pageable));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:size.guide.read')")
    public ApiResponse<Guide> get(@PathVariable UUID id) {
        return ApiResponse.success(service.get(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('permission:size.guide.write')")
    public ApiResponse<Guide> create(@RequestBody @Valid Input input) {
        return ApiResponse.success(service.create(input));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:size.guide.write')")
    public ApiResponse<Guide> update(@PathVariable UUID id, @RequestBody @Valid Input input) {
        return ApiResponse.success(service.update(id, input));
    }

    @PostMapping("/{id}/copy")
    @PreAuthorize("hasAuthority('permission:size.guide.write')")
    public ApiResponse<Guide> copy(@PathVariable UUID id) {
        return ApiResponse.success(service.copy(id));
    }

    @GetMapping("/{id}/assignments")
    @PreAuthorize("hasAuthority('permission:size.guide.read')")
    public ApiResponse<List<Assignment>> assignments(@PathVariable UUID id) {
        return ApiResponse.success(service.assignments(id));
    }

    @PutMapping("/{id}/assignments")
    @PreAuthorize("hasAuthority('permission:size.guide.write')")
    public ApiResponse<Void> assign(@PathVariable UUID id, @RequestBody @Valid AssignmentInput input) {
        service.assign(id, input);
        return ApiResponse.success(null);
    }

    @DeleteMapping("/{id}/assignments/{key}")
    @PreAuthorize("hasAuthority('permission:size.guide.write')")
    public ApiResponse<Void> unassign(@PathVariable UUID id, @PathVariable String key) {
        service.unassign(id, key);
        return ApiResponse.success(null);
    }
}
