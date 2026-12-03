package com.locnguyen.ecommerce.domains.review.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.review.dto.ReviewFilter;
import com.locnguyen.ecommerce.domains.review.dto.ReviewResponse;
import com.locnguyen.ecommerce.domains.review.dto.UpdateReviewStatusRequest;
import com.locnguyen.ecommerce.domains.review.service.ReviewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;
@Tag(name = "Admin — Reviews", description = "Review moderation (admin only)")
@RestController
@RequiredArgsConstructor
@RequestMapping(AppConstants.API_V1 + "/admin/reviews")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("denyAll()")
public class AdminReviewController {

    private final ReviewService reviewService;

    @Operation(summary = "List all reviews (paginated, filterable)")
    @GetMapping
    @PreAuthorize("hasAuthority('permission:review.read')")
    public ApiResponse<PagedResponse<ReviewResponse>> list(
            ReviewFilter filter,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sort,
            @RequestParam(defaultValue = "desc") String direction) {
        Sort.Direction dir = "asc".equalsIgnoreCase(direction)
                ? Sort.Direction.ASC : Sort.Direction.DESC;
        Pageable pageable = PageRequest.of(page, size, Sort.by(dir, sort));
        return ApiResponse.success(reviewService.listReviews(filter, pageable));
    }

    @Operation(summary = "Get a review by ID")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:review.read')")
    public ApiResponse<ReviewResponse> getById(@PathVariable UUID id) {
        return ApiResponse.success(reviewService.adminGetById(id));
    }

    @GetMapping("/{reviewId}/media/{assetId}")
    @PreAuthorize("hasAuthority('permission:review.read')")
    public ResponseEntity<byte[]> getImage(@PathVariable UUID reviewId, @PathVariable UUID assetId,
                                          @RequestParam(defaultValue = "false") boolean thumbnail) {
        return ReviewImageHttpResponse.of(reviewService.readModerationImage(reviewId, assetId, thumbnail));
    }

    @Operation(
            summary = "Approve or reject a review",
            description = "Only PENDING reviews can be moderated. " +
                    "The customer is notified automatically on either outcome."
    )
    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAuthority('permission:review.write')")
    public ApiResponse<ReviewResponse> moderate(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateReviewStatusRequest request) {
        return ApiResponse.success(reviewService.moderateReview(id, request));
    }
}
