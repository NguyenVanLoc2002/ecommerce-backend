package com.locnguyen.ecommerce.domains.review.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PrivateFileResponse;
import com.locnguyen.ecommerce.domains.review.service.ReviewService;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetDownload;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetUploadRequest;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetUploadResponse;
import com.locnguyen.ecommerce.domains.storedasset.dto.CompleteAssetUploadRequest;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetPurpose;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetScope;
import com.locnguyen.ecommerce.domains.storedasset.service.AssetUploads;
import com.locnguyen.ecommerce.domains.user.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(AppConstants.API_V1)
@RequiredArgsConstructor
public class ReviewVideoController {
    private static final String UPLOADS = "/reviews/order-items/{itemId}/video-uploads";
    private final UserService users;
    private final ReviewService reviews;
    private final AssetUploads uploads;

    @PostMapping(UPLOADS)
    @PreAuthorize("hasRole('CUSTOMER')")
    public ApiResponse<AssetUploadResponse> begin(@PathVariable UUID itemId, @Valid @RequestBody AssetUploadRequest body) {
        UUID customer = users.getCurrentCustomerId();
        return ApiResponse.created(uploads.begin(scope(customer, itemId), body,
                () -> reviews.requireVideoUpload(customer, itemId)));
    }

    @GetMapping(UPLOADS + "/{id}")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ApiResponse<AssetUploadResponse> status(@PathVariable UUID itemId, @PathVariable UUID id) {
        return ApiResponse.success(uploads.status(scope(users.getCurrentCustomerId(), itemId), id));
    }

    @PostMapping(UPLOADS + "/{id}/parts/{part}")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<ApiResponse<AssetUploadResponse.Target>> sign(@PathVariable UUID itemId,
            @PathVariable UUID id, @PathVariable int part) {
        UUID customer = users.getCurrentCustomerId();
        var target = uploads.sign(scope(customer, itemId), id, part,
                () -> reviews.requireVideoUpload(customer, itemId));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(target));
    }

    @PostMapping(UPLOADS + "/{id}/complete")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ApiResponse<AssetUploadResponse> complete(@PathVariable UUID itemId, @PathVariable UUID id,
            @Valid @RequestBody(required = false) CompleteAssetUploadRequest request) {
        UUID customer = users.getCurrentCustomerId();
        return ApiResponse.success(uploads.complete(scope(customer, itemId), id, request,
                () -> reviews.requireVideoUpload(customer, itemId)));
    }

    @DeleteMapping(UPLOADS + "/{id}")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ApiResponse<Void> abort(@PathVariable UUID itemId, @PathVariable UUID id) {
        uploads.abort(scope(users.getCurrentCustomerId(), itemId), id);
        return ApiResponse.noContent();
    }

    @GetMapping("/reviews/my/{reviewId}/videos/{assetId}")
    @PreAuthorize("hasRole('CUSTOMER')")
    public void own(@PathVariable UUID reviewId, @PathVariable UUID assetId,
                    HttpServletRequest request, HttpServletResponse response) throws IOException {
        write(reviews.ownVideo(users.getCurrentCustomerId(), reviewId, assetId), request, response);
    }

    @GetMapping("/reviews/product/{productId}/{reviewId}/videos/{assetId}")
    public void storefront(@PathVariable UUID productId, @PathVariable UUID reviewId, @PathVariable UUID assetId,
                           HttpServletRequest request, HttpServletResponse response) throws IOException {
        write(reviews.productVideo(productId, reviewId, assetId), request, response);
    }

    @GetMapping("/admin/reviews/{reviewId}/videos/{assetId}")
    @PreAuthorize("hasAuthority('permission:review.read')")
    public void moderation(@PathVariable UUID reviewId, @PathVariable UUID assetId,
                            HttpServletRequest request, HttpServletResponse response) throws IOException {
        write(reviews.moderationVideo(reviewId, assetId), request, response);
    }

    @GetMapping("/admin/reviews/{reviewId}/videos/{assetId}/poster")
    @PreAuthorize("hasAuthority('permission:review.read')")
    public void moderationPoster(@PathVariable UUID reviewId, @PathVariable UUID assetId,
                                 HttpServletRequest request, HttpServletResponse response) throws IOException {
        write(reviews.moderationVideoPoster(reviewId, assetId), request, response);
    }

    private static void write(AssetDownload download, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        var metadata = download.metadata();
        PrivateFileResponse.write(request, response, metadata.filename(), metadata.contentType(),
                metadata.sizeBytes(), true, download.stream()::open);
    }

    private static AssetScope scope(UUID customer, UUID item) {
        return new AssetScope(customer, AssetPurpose.REVIEW_VIDEO, item, false);
    }
}
