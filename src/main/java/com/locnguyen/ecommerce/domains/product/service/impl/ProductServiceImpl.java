package com.locnguyen.ecommerce.domains.product.service.impl;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.common.utils.SearchTextNormalizer;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.auditlog.enums.AuditAction;
import com.locnguyen.ecommerce.domains.auditlog.service.AuditLogService;
import com.locnguyen.ecommerce.domains.brand.entity.Brand;
import com.locnguyen.ecommerce.domains.brand.mapper.BrandMapper;
import com.locnguyen.ecommerce.domains.brand.repository.BrandRepository;
import com.locnguyen.ecommerce.domains.category.entity.Category;
import com.locnguyen.ecommerce.domains.category.mapper.CategoryMapper;
import com.locnguyen.ecommerce.domains.category.repository.CategoryRepository;
import com.locnguyen.ecommerce.domains.product.dto.*;
import com.locnguyen.ecommerce.domains.product.entity.Product;
import com.locnguyen.ecommerce.domains.product.entity.ProductMedia;
import com.locnguyen.ecommerce.domains.product.enums.ProductStatus;
import com.locnguyen.ecommerce.domains.product.mapper.ProductMapper;
import com.locnguyen.ecommerce.domains.product.mapper.ProductVariantMapper;
import com.locnguyen.ecommerce.domains.product.repository.ProductRepository;
import com.locnguyen.ecommerce.domains.product.service.ProductSearchTextBuilder;
import com.locnguyen.ecommerce.domains.product.service.ProductService;
import com.locnguyen.ecommerce.domains.product.service.ProductPolicySnapshot;
import com.locnguyen.ecommerce.domains.product.service.ProductPolicySnapshot.Dependency;
import com.locnguyen.ecommerce.domains.product.specification.ProductSpecification;
import com.locnguyen.ecommerce.domains.productvariant.repository.ProductVariantRepository;
import com.locnguyen.ecommerce.domains.productvariant.enums.ProductVariantStatus;
import com.locnguyen.ecommerce.domains.returns.enums.ReturnPolicy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Comparator;

import java.util.UUID;
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductServiceImpl implements ProductService {

    private final ProductRepository productRepository;
    private final ProductVariantRepository variantRepository;
    private final BrandRepository brandRepository;
    private final CategoryRepository categoryRepository;
    private final ProductMapper productMapper;
    private final BrandMapper brandMapper;
    private final CategoryMapper categoryMapper;
    private final ProductVariantMapper productVariantMapper;
    private final AuditLogService auditLogService;
    private final ProductSearchTextBuilder productSearchTextBuilder;

    // ─── Public ───────────────────────────────────────────────────────────────

    /**
     * List published products with dynamic filters and pagination.
     * Not cached — too many filter/page combinations would fill Redis with one-shot keys.
     * The DB query is optimised via {@code @EntityGraph} in the repository.
     */
    @Transactional(readOnly = true)
    public PagedResponse<ProductListItemResponse> getPublishedProducts(ProductFilter filter,
                                                                       Pageable pageable) {
        ProductFilter publicFilter = ProductFilter.builder()
                .keyword(filter.getKeyword())
                .categoryId(filter.getCategoryId())
                .brandId(filter.getBrandId())
                .status(ProductStatus.PUBLISHED)
                .featured(filter.getFeatured())
                .minPrice(filter.getMinPrice())
                .maxPrice(filter.getMaxPrice())
                .build();

        Page<Product> page = searchProducts(publicFilter, pageable, false);
        return PagedResponse.of(page.map(productMapper::toListItem));
    }

    /**
     * Get published product detail by ID.
     * Cached for 5 minutes under {@code product_detail::{id}}.
     * Evicted on any product mutation (create / update / delete).
     */
    @Cacheable(value = AppConstants.CACHE_PRODUCT_DETAIL, key = "#id")
    @Transactional(readOnly = true)
    public ProductDetailResponse getProductById(UUID id) {
        Product product = productRepository.findDetailById(id)
                .orElseThrow(() -> new AppException(ErrorCode.PRODUCT_NOT_FOUND));

        if (product.getStatus() != ProductStatus.PUBLISHED) {
            throw new AppException(ErrorCode.PRODUCT_INACTIVE);
        }

        return toDetailResponse(product, productMapper.resolveReturnPolicy(product));
    }

    /**
     * Get a published product by its public storefront slug without requiring
     * clients to page through the catalogue.
     */
    @Cacheable(value = AppConstants.CACHE_PRODUCT_DETAIL, key = "'slug:' + #slug")
    @Transactional(readOnly = true)
    public ProductDetailResponse getProductBySlug(String slug) {
        Product product = productRepository.findDetailBySlug(slug)
                .orElseThrow(() -> new AppException(ErrorCode.PRODUCT_NOT_FOUND));

        if (product.getStatus() != ProductStatus.PUBLISHED) {
            throw new AppException(ErrorCode.PRODUCT_INACTIVE);
        }

        return toDetailResponse(product, productMapper.resolveReturnPolicy(product));
    }

    // ─── Admin CRUD ────────────────────────────────────────────────────────────

    @Caching(evict = {
            @CacheEvict(value = AppConstants.CACHE_PRODUCT_DETAIL, allEntries = true),
            @CacheEvict(value = AppConstants.CACHE_PRODUCTS, allEntries = true)
    })
    @Transactional
    public ProductDetailResponse createProduct(CreateProductRequest request) {
        if (productRepository.existsBySlug(request.getSlug())) {
            throw new AppException(ErrorCode.SLUG_ALREADY_EXISTS);
        }

        Product product = new Product();
        applyProductFields(product, request);
        product.setStatus(request.getStatus() != null ? request.getStatus() : ProductStatus.DRAFT);
        product.setFeatured(Boolean.TRUE.equals(request.getFeatured()));

        if (request.getBrandId() != null) {
            Brand brand = brandRepository.findByIdAndDeletedFalse(request.getBrandId())
                    .orElseThrow(() -> new AppException(ErrorCode.BRAND_NOT_FOUND));
            product.setBrand(brand);
        }
        if (request.getCategoryIds() != null) {
            setCategories(product, request.getCategoryIds());
        }

        product.setSearchText(productSearchTextBuilder.build(product));
        product = productRepository.saveAndFlush(product);
        log.info("Product created: id={} name={}", product.getId(), product.getName());
        auditLogService.log(AuditAction.PRODUCT_CREATED, "PRODUCT",
                String.valueOf(product.getId()), "name=" + product.getName());
        return toAdminDetailResponse(product);
    }

    @Caching(evict = {
            @CacheEvict(value = AppConstants.CACHE_PRODUCT_DETAIL, allEntries = true),
            @CacheEvict(value = AppConstants.CACHE_PRODUCTS, allEntries = true)
    })
    @Transactional
    public ProductDetailResponse updateProduct(UUID id, UpdateProductRequest request) {
        Product product = findOrThrow(id);
        requireVersion(product, request.getWriteVersion());
        String before = product.getName() + "|" + product.isFeatured() + "|" + product.getReturnPolicy();
        Long previousVersion = product.getVersion();
        boolean searchableChanged = false;

        if (request.getReturnPolicy() != null) {
            product.setReturnPolicy(request.getReturnPolicy());
        }
        if (request.getName() != null) {
            product.setName(request.getName().trim());
            searchableChanged = true;
        }
        if (request.getShortDescription() != null) product.setShortDescription(request.getShortDescription().trim());
        if (request.getDescription() != null) product.setDescription(request.getDescription());
        if (request.getStatus() != null) {
            boolean publishing = request.getStatus() == ProductStatus.PUBLISHED
                    && product.getStatus() != ProductStatus.PUBLISHED;
            product.setStatus(request.getStatus());
            if (publishing) {
                auditLogService.logInTransaction(AuditAction.PRODUCT_PUBLISHED, "PRODUCT", String.valueOf(id), null);
            }
        }
        if (request.getFeatured() != null) product.setFeatured(request.getFeatured());

        if (request.getSlug() != null) {
            String newSlug = request.getSlug().trim();
            if (!newSlug.equals(product.getSlug()) && productRepository.existsBySlug(newSlug)) {
                throw new AppException(ErrorCode.SLUG_ALREADY_EXISTS);
            }
            product.setSlug(newSlug);
            searchableChanged = true;
        }

        if (request.getBrandId() != null) {
            Brand brand = brandRepository.findByIdAndDeletedFalse(request.getBrandId())
                    .orElseThrow(() -> new AppException(ErrorCode.BRAND_NOT_FOUND));
            product.setBrand(brand);
            searchableChanged = true;
        }

        if (request.getCategoryIds() != null) {
            setCategories(product, request.getCategoryIds());
            searchableChanged = true;
        }

        if (searchableChanged) {
            product.setSearchText(productSearchTextBuilder.build(product));
        }

        product = productRepository.saveAndFlush(product);
        log.info("Product updated: id={}", id);
        if (!java.util.Objects.equals(previousVersion, product.getVersion())) {
            auditLogService.logInTransaction(AuditAction.PRODUCT_UPDATED, "PRODUCT", String.valueOf(id),
                    "before=" + before + "; after=" + product.getName() + "|" + product.isFeatured() + "|" + product.getReturnPolicy());
        }
        return toAdminDetailResponse(product);
    }

    @Caching(evict = {
            @CacheEvict(value = AppConstants.CACHE_PRODUCT_DETAIL, allEntries = true),
            @CacheEvict(value = AppConstants.CACHE_PRODUCTS, allEntries = true)
    })
    @Transactional
    public ProductDetailResponse quickEdit(UUID id, ProductQuickEditRequest request) {
        if (!StringUtils.hasText(request.getWriteVersion()) ||
                (request.getName() == null && request.getFeatured() == null) ||
                (request.getName() != null && request.getName().isBlank())) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Version and a name or featured change are required");
        }
        UpdateProductRequest patch = new UpdateProductRequest();
        patch.setWriteVersion(request.getWriteVersion());
        patch.setName(request.getName());
        patch.setFeatured(request.getFeatured());
        // Same product version fence and search-index rebuild as legacy full edit.
        return updateProduct(id, patch);
    }

    @Transactional(readOnly = true)
    public ProductReturnPolicyResetPreview previewReturnPolicyReset(UUID id) {
        Product product = findOrThrow(id);
        var dependencies = policyDependencies(product);
        var current = ProductPolicySnapshot.resolve(product.getReturnPolicy(), dependencies);
        var reset = ProductPolicySnapshot.resolve(null, dependencies);
        return new ProductReturnPolicyResetPreview(String.valueOf(product.getVersion()),
                ProductPolicySnapshot.revision(id, dependencies), product.getReturnPolicy(),
                current.effective(), current.source(), current.categoryIds(),
                reset.effective(), reset.source(), reset.categoryIds());
    }

    @Caching(evict = {
            @CacheEvict(value = AppConstants.CACHE_PRODUCT_DETAIL, allEntries = true),
            @CacheEvict(value = AppConstants.CACHE_PRODUCTS, allEntries = true)
    })
    @Transactional
    public ProductDetailResponse resetReturnPolicy(UUID id, ProductReturnPolicyResetRequest request) {
        Product product = productRepository.lockForPolicyReset(id)
                .orElseThrow(() -> new AppException(ErrorCode.PRODUCT_NOT_FOUND));
        if (!StringUtils.hasText(request.writeVersion()) || !StringUtils.hasText(request.dependencyRevision())) {
            throw new AppException(ErrorCode.VALIDATION_ERROR);
        }
        requireVersion(product, request.writeVersion());
        var dependencies = productRepository.lockPolicyDependencies(id.toString()).stream()
                .filter(row -> row.getDeleted() == 0)
                .map(row -> new Dependency(UUID.fromString(row.getId()), row.getVersion(),
                        row.getPolicy() == null ? null : ReturnPolicy.valueOf(row.getPolicy())))
                .toList();
        if (!request.dependencyRevision().equals(ProductPolicySnapshot.revision(id, dependencies))) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        ReturnPolicy previous = product.getReturnPolicy();
        if (previous != null) {
            var before = ProductPolicySnapshot.resolve(previous, dependencies);
            var after = ProductPolicySnapshot.resolve(null, dependencies);
            product.setReturnPolicy(null);
            product = productRepository.saveAndFlush(product);
            auditLogService.logInTransaction(AuditAction.PRODUCT_UPDATED, "PRODUCT", id.toString(),
                    "RESET_TO_CATEGORY; raw_before=" + previous + "; effective_before=" + before.effective()
                            + "; raw_after=null; effective_after=" + after.effective()
                            + "; source_before=" + before.source() + "; source_after=" + after.source()
                            + "; governing_before=" + before.categoryIds() + "; governing_after=" + after.categoryIds());
        }
        return toAdminDetailResponse(product);
    }

    @Caching(evict = {
            @CacheEvict(value = AppConstants.CACHE_PRODUCT_DETAIL, allEntries = true),
            @CacheEvict(value = AppConstants.CACHE_PRODUCTS, allEntries = true)
    })
    @Transactional
    public void deleteProduct(UUID id) {
        Product product = findOrThrow(id);
        String actor = SecurityUtils.getCurrentUsernameOrSystem();
        product.softDelete(actor);
        productRepository.saveAndFlush(product);
        log.info("Product deleted: id={} by={}", id, actor);
        auditLogService.logInTransaction(AuditAction.PRODUCT_DELETED, "PRODUCT", String.valueOf(id), null);
    }

    @Transactional(readOnly = true)
    public PagedResponse<ProductListItemResponse> getAllProducts(ProductFilter filter,
                                                                 Pageable pageable) {
        Page<Product> page = searchProducts(filter, pageable, true);
        if (!page.isEmpty()) {
            List<UUID> ids = page.getContent().stream().map(Product::getId).toList();
            productRepository.fetchAdminListVariants(ids);
            productRepository.fetchAdminListMedia(ids);
        }
        return PagedResponse.of(page.map(product -> {
            long variantCount = 0;
            long activeVariantCount = 0;
            for (var variant : product.getVariants()) {
                if (variant.isDeleted()) continue;
                variantCount++;
                if (variant.getStatus() == ProductVariantStatus.ACTIVE) activeVariantCount++;
            }
            var dependencies = policyDependencies(product);
            var resolved = ProductPolicySnapshot.resolve(product.getReturnPolicy(), dependencies);
            return productMapper.toListItem(product).toBuilder()
                    .writeVersion(String.valueOf(product.getVersion()))
                    .dependencyRevision(ProductPolicySnapshot.revision(product.getId(), dependencies))
                    .rawReturnPolicy(product.getReturnPolicy())
                    .effectiveReturnPolicy(resolved.effective())
                    .returnPolicySource(resolved.source())
                    .returnPolicyCategoryIds(resolved.categoryIds())
                    .variantCount(variantCount)
                    .activeVariantCount(activeVariantCount)
                    .isDeleted(product.isDeleted())
                    .build();
        }));
    }

    /**
     * Routes product list queries:
     * <ul>
     *   <li>blank keyword → JPA Specification + EntityGraph (existing behavior).</li>
     *   <li>non-blank keyword → MariaDB FULLTEXT (relevance-ordered).</li>
     * </ul>
     * Public query params, pagination and response format are unchanged.
     */
    private Page<Product> searchProducts(ProductFilter filter, Pageable pageable, boolean admin) {
        if (filter == null || !StringUtils.hasText(filter.getKeyword())) {
            return productRepository.findAll(
                    ProductSpecification.withFilter(filter), pageable);
        }

        String normalized = SearchTextNormalizer.normalize(filter.getKeyword());
        if (normalized.isEmpty()) {
            return productRepository.findAll(
                    ProductSpecification.withFilter(filter), pageable);
        }

        String fulltext = toBooleanModeKeyword(normalized);
        if (admin) {
            String exact = filter.getKeyword().strip();
            String phrase = normalized.contains(" ") ? fulltext.replace("+", "") : null;
            return productRepository.searchAdminByKeyword(fulltext, exact, phrase, filter, pageable);
        }
        return productRepository.searchByKeyword(fulltext, filter, pageable);
    }

    /**
     * Convert a normalized keyword into a MariaDB BOOLEAN MODE expression:
     * each term becomes a {@code +term*} so that all terms must match and
     * prefix-matching is enabled. Reserved BOOLEAN MODE operators are stripped
     * to avoid syntax errors from raw user input.
     */
    private static String toBooleanModeKeyword(String normalized) {
        StringBuilder sb = new StringBuilder();
        for (String token : normalized.split("\\s+")) {
            String safe = token.replaceAll("[+\\-><()~*\"@]", "");
            if (safe.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append('+').append(safe).append('*');
        }
        return sb.toString();
    }

    @Transactional(readOnly = true)
    public ProductDetailResponse getProductDetailAdmin(UUID id) {
        return toAdminDetailResponse(findOrThrow(id));
    }

    // ─── Internal ────────────────────────────────────────────────────────────

    private Product findOrThrow(UUID id) {
        return productRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.PRODUCT_NOT_FOUND));
    }

    private void setCategories(Product product, List<UUID> categoryIds) {
        product.getCategories().clear();
        if (categoryIds != null && !categoryIds.isEmpty()) {
            List<UUID> uniqueIds = categoryIds.stream().distinct().toList();
            List<Category> categories = categoryRepository.findByIdInAndDeletedFalse(uniqueIds);
            if (categories.size() != uniqueIds.size()) {
                throw new AppException(ErrorCode.CATEGORY_NOT_FOUND);
            }
            product.getCategories().addAll(categories);
        }
    }

    private void applyProductFields(Product product, CreateProductRequest request) {
        product.setName(request.getName().trim());
        product.setReturnPolicy(request.getReturnPolicy());
        product.setSlug(request.getSlug().trim());
        product.setShortDescription(request.getShortDescription());
        product.setDescription(request.getDescription());
    }

    private List<Dependency> policyDependencies(Product product) {
        return product.getCategories().stream().filter(category -> !category.isDeleted())
                .map(category -> new Dependency(category.getId(), category.getVersion(), category.getReturnPolicy()))
                .sorted(Comparator.comparing(Dependency::id)).toList();
    }

    private void requireVersion(Product product, String expected) {
        if (expected != null && !expected.equals(String.valueOf(product.getVersion()))) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }

    private ProductDetailResponse toAdminDetailResponse(Product product) {
        var dependencies = policyDependencies(product);
        var resolved = ProductPolicySnapshot.resolve(product.getReturnPolicy(), dependencies);
        return toDetailResponse(product, null).toBuilder()
                .writeVersion(String.valueOf(product.getVersion()))
                .dependencyRevision(ProductPolicySnapshot.revision(product.getId(), dependencies))
                .rawReturnPolicy(product.getReturnPolicy())
                .effectiveReturnPolicy(resolved.effective())
                .returnPolicySource(resolved.source())
                .returnPolicyCategoryIds(resolved.categoryIds())
                .build();
    }

    private ProductDetailResponse toDetailResponse(Product product, ReturnPolicy returnPolicy) {
        return ProductDetailResponse.builder()
                .returnPolicy(returnPolicy)
                .id(product.getId())
                .name(product.getName())
                .slug(product.getSlug())
                .shortDescription(product.getShortDescription())
                .description(product.getDescription())
                .minPrice(product.getVariants().stream()
                        .filter(variant -> !variant.isDeleted())
                        .map(variant -> variant.getSalePrice() != null ? variant.getSalePrice() : variant.getBasePrice())
                        .min(java.math.BigDecimal::compareTo)
                        .orElse(null))
                .maxPrice(product.getVariants().stream()
                        .filter(variant -> !variant.isDeleted())
                        .map(variant -> variant.getSalePrice() != null ? variant.getSalePrice() : variant.getBasePrice())
                        .max(java.math.BigDecimal::compareTo)
                        .orElse(null))
                .status(product.getStatus())
                .featured(product.isFeatured())
                .createdAt(product.getCreatedAt())
                .updatedAt(product.getUpdatedAt())
                .brand(product.getBrand() != null && !product.getBrand().isDeleted()
                        ? brandMapper.toResponse(product.getBrand())
                        : null)
                .categories(product.getCategories().stream()
                        .filter(category -> !category.isDeleted())
                        .map(categoryMapper::toResponse)
                        .toList())
                .variants(product.getVariants().stream()
                        .filter(variant -> !variant.isDeleted())
                        .map(productVariantMapper::toResponse)
                        .toList())
                .media(product.getMedia().stream()
                        .sorted(Comparator
                                .comparing(ProductMedia::getSortOrder)
                                .thenComparing(ProductMedia::getId))
                        .map(m -> MediaResponse.builder()
                                .id(m.getId())
                                .mediaUrl(m.getMediaUrl())
                                .mediaType(m.getMediaType().name())
                                .sortOrder(m.getSortOrder())
                                .primary(m.isPrimary())
                                .variantId(m.getVariant() != null ? m.getVariant().getId() : null)
                                .build())
                        .toList())
                .build();
    }
}
