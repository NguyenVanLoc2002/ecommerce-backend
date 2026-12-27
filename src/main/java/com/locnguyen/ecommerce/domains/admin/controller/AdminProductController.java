package com.locnguyen.ecommerce.domains.admin.controller;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.response.ApiResponse;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.product.dto.*;
import com.locnguyen.ecommerce.domains.product.service.ProductSearchReindexService;
import com.locnguyen.ecommerce.domains.product.service.ProductSearchReindexService.ReindexResult;
import com.locnguyen.ecommerce.domains.product.service.ProductMediaService;
import com.locnguyen.ecommerce.domains.product.service.ProductService;
import com.locnguyen.ecommerce.domains.productvariant.service.ProductVariantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import java.util.UUID;
/**
 * Admin product management API.
 *
 * <p>All endpoints require ADMIN or SUPER_ADMIN role (enforced at URL level by SecurityConfig
 * and explicitly via {@code @PreAuthorize} for defence-in-depth).
 *
 * <p>Business logic stays in {@link ProductService} and {@link ProductVariantService};
 * this controller is a pure routing layer.
 */
@Tag(name = "Admin — Product", description = "Product and variant management for admins")
@RestController
@RequestMapping(AppConstants.API_V1 + "/admin/products")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("denyAll()")
public class AdminProductController {

    private final ProductService productService;
    private final ProductMediaService productMediaService;
    private final ProductVariantService variantService;
    private final ProductSearchReindexService productSearchReindexService;

    // ─── Product CRUD ─────────────────────────────────────────────────────────

    @Operation(summary = "List all products including drafts (filtered, paginated)")
    @GetMapping
    @PreAuthorize("hasAuthority('permission:product.read')")
    public ApiResponse<PagedResponse<ProductListItemResponse>> getAllProducts(
            ProductFilter filter,
            @PageableDefault(
                    size = AppConstants.DEFAULT_PAGE_SIZE,
                    sort = "createdAt",
                    direction = Sort.Direction.DESC
            ) Pageable pageable) {
        return ApiResponse.success(productService.getAllProducts(filter, pageable));
    }

    @Operation(summary = "Get any product detail by ID (no status filter)")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:product.read')")
    public ApiResponse<ProductDetailResponse> getProduct(@PathVariable UUID id) {
        return ApiResponse.success(productService.getProductDetailAdmin(id));
    }

    @Operation(summary = "Create product")
    @PostMapping
    @PreAuthorize("hasAuthority('permission:product.write')")
    public ApiResponse<ProductDetailResponse> createProduct(
            @Valid @RequestBody CreateProductRequest request) {
        return ApiResponse.created(productService.createProduct(request));
    }

    @Operation(summary = "Update product")
    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:product.write')")
    public ApiResponse<ProductDetailResponse> updateProduct(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateProductRequest request) {
        return ApiResponse.success(productService.updateProduct(id, request));
    }

    @PatchMapping("/{id}/quick-edit")
    @PreAuthorize("hasAuthority('permission:product.write')")
    public ApiResponse<ProductDetailResponse> quickEdit(@PathVariable UUID id,
                                                       @Valid @RequestBody ProductQuickEditRequest request) {
        return ApiResponse.success(productService.quickEdit(id, request));
    }

    @GetMapping("/{id}/return-policy/reset-preview")
    @PreAuthorize("hasAuthority('permission:product.read')")
    public ApiResponse<ProductReturnPolicyResetPreview> previewReset(@PathVariable UUID id) {
        return ApiResponse.success(productService.previewReturnPolicyReset(id));
    }

    @PostMapping("/{id}/return-policy/reset")
    @PreAuthorize("hasAuthority('permission:product.write')")
    public ApiResponse<ProductDetailResponse> resetPolicy(@PathVariable UUID id,
                                                         @Valid @RequestBody ProductReturnPolicyResetRequest request) {
        return ApiResponse.success(productService.resetReturnPolicy(id, request));
    }

    @Operation(summary = "Soft-delete product")
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('permission:product.write')")
    public ApiResponse<Void> deleteProduct(@PathVariable UUID id) {
        productService.deleteProduct(id);
        return ApiResponse.noContent();
    }

    @Operation(summary = "Add URL-based media to a product or variant")
    @PostMapping("/{productId}/media")
    @PreAuthorize("hasAuthority('permission:product.write')")
    public ApiResponse<MediaResponse> createMedia(
            @PathVariable UUID productId,
            @Valid @RequestBody CreateProductMediaRequest request) {
        return ApiResponse.created(productMediaService.createMedia(productId, request));
    }

    @Operation(summary = "Partially update product media")
    @PatchMapping("/{productId}/media/{mediaId}")
    @PreAuthorize("hasAuthority('permission:product.write')")
    public ApiResponse<MediaResponse> updateMedia(
            @PathVariable UUID productId,
            @PathVariable UUID mediaId,
            @Valid @RequestBody UpdateProductMediaRequest request) {
        return ApiResponse.success(productMediaService.updateMedia(productId, mediaId, request));
    }

    @Operation(summary = "Remove product media metadata without deleting the remote asset")
    @DeleteMapping("/{productId}/media/{mediaId}")
    @PreAuthorize("hasAuthority('permission:product.write')")
    public ApiResponse<Void> deleteMedia(@PathVariable UUID productId, @PathVariable UUID mediaId) {
        productMediaService.deleteMedia(productId, mediaId);
        return ApiResponse.noContent();
    }

    // ─── Variant management ───────────────────────────────────────────────────

    @Operation(summary = "List variants for a product")
    @GetMapping("/{productId}/variants")
    @PreAuthorize("hasAuthority('permission:product.read')")
    public ApiResponse<List<VariantResponse>> getVariants(@PathVariable UUID productId,
                                                          @RequestParam(required = false) Boolean isDeleted,
                                                          @RequestParam(required = false) Boolean includeDeleted) {
        return ApiResponse.success(variantService.getVariantsByProduct(productId, isDeleted, includeDeleted));
    }

    @Operation(summary = "Create variant for a product")
    @PostMapping("/{productId}/variants")
    @PreAuthorize("hasAuthority('permission:product.write')")
    public ApiResponse<VariantResponse> createVariant(
            @PathVariable UUID productId,
            @Valid @RequestBody CreateVariantRequest request) {
        return ApiResponse.created(variantService.createVariant(productId, request));
    }

    @Operation(summary = "Update variant")
    @PatchMapping("/{productId}/variants/{variantId}")
    @PreAuthorize("hasAuthority('permission:product.write')")
    public ApiResponse<VariantResponse> updateVariant(
            @PathVariable UUID productId,
            @PathVariable UUID variantId,
            @Valid @RequestBody UpdateVariantRequest request) {
        return ApiResponse.success(variantService.updateVariant(productId, variantId, request));
    }

    @Operation(summary = "Soft-delete variant")
    @DeleteMapping("/{productId}/variants/{variantId}")
    @PreAuthorize("hasAuthority('permission:product.write')")
    public ApiResponse<Void> deleteVariant(
            @PathVariable UUID productId,
            @PathVariable UUID variantId) {
        variantService.deleteVariant(productId, variantId);
        return ApiResponse.noContent();
    }

    // ─── Search index maintenance ─────────────────────────────────────────────

    @Operation(summary = "Rebuild products.search_text for FULLTEXT keyword search")
    @PostMapping("/search/reindex")
    @PreAuthorize("hasAuthority('permission:product.reindex')")
    public ApiResponse<ReindexResult> reindexSearchText() {
        return ApiResponse.success(productSearchReindexService.reindexAll());
    }
}
