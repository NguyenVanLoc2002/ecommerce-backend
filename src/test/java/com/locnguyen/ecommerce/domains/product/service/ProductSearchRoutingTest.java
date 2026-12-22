package com.locnguyen.ecommerce.domains.product.service;

import com.locnguyen.ecommerce.domains.auditlog.service.AuditLogService;
import com.locnguyen.ecommerce.domains.brand.mapper.BrandMapper;
import com.locnguyen.ecommerce.domains.brand.repository.BrandRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.domains.category.entity.Category;
import com.locnguyen.ecommerce.domains.category.mapper.CategoryMapper;
import com.locnguyen.ecommerce.domains.category.repository.CategoryRepository;
import com.locnguyen.ecommerce.domains.product.dto.ProductFilter;
import com.locnguyen.ecommerce.domains.product.dto.ProductDetailResponse;
import com.locnguyen.ecommerce.domains.product.dto.ProductListItemResponse;
import com.locnguyen.ecommerce.domains.product.entity.Product;
import com.locnguyen.ecommerce.domains.product.enums.ProductStatus;
import com.locnguyen.ecommerce.domains.productvariant.entity.ProductVariant;
import com.locnguyen.ecommerce.domains.product.mapper.ProductMapper;
import com.locnguyen.ecommerce.domains.product.mapper.ProductVariantMapper;
import com.locnguyen.ecommerce.domains.product.repository.ProductRepository;
import com.locnguyen.ecommerce.domains.product.service.impl.ProductServiceImpl;
import com.locnguyen.ecommerce.domains.productvariant.repository.ProductVariantRepository;
import com.locnguyen.ecommerce.domains.productvariant.enums.ProductVariantStatus;
import com.locnguyen.ecommerce.domains.returns.enums.ReturnPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifies that {@code ProductServiceImpl} routes list queries between the
 * Specification path (no keyword) and the FULLTEXT path (keyword present).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProductSearchRoutingTest {

    @Mock ProductRepository productRepository;
    @Mock ProductVariantRepository variantRepository;
    @Mock BrandRepository brandRepository;
    @Mock CategoryRepository categoryRepository;
    @Mock ProductMapper productMapper;
    @Mock BrandMapper brandMapper;
    @Mock CategoryMapper categoryMapper;
    @Mock ProductVariantMapper productVariantMapper;
    @Mock AuditLogService auditLogService;
    @Mock ProductSearchTextBuilder productSearchTextBuilder;

    @InjectMocks ProductServiceImpl service;

    private final Pageable pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt"));

    @Test
    void blank_keyword_uses_specification_path() {
        ProductFilter filter = ProductFilter.builder()
                .keyword("   ")
                .brandId(null)
                .build();

        Page<Product> empty = new PageImpl<>(List.of(), pageable, 0);
        when(productRepository.findAll(any(Specification.class), eq(pageable))).thenReturn(empty);
        when(productMapper.toListItem(any())).thenReturn(mock(ProductListItemResponse.class));

        service.getAllProducts(filter, pageable);

        verify(productRepository).findAll(any(Specification.class), eq(pageable));
        verify(productRepository, never()).searchByKeyword(any(), any(), any());
    }

    @Test
    void keyword_with_text_uses_fulltext_path() {
        ProductFilter filter = ProductFilter.builder()
                .keyword("Áo Thun")
                .build();

        when(productRepository.searchAdminByKeyword(any(), eq("Áo Thun"), eq("ao* thun*"), eq(filter), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(), pageable, 0));

        service.getAllProducts(filter, pageable);

        ArgumentCaptor<String> keywordCaptor = ArgumentCaptor.forClass(String.class);
        verify(productRepository).searchAdminByKeyword(keywordCaptor.capture(), eq("Áo Thun"), eq("ao* thun*"), eq(filter), eq(pageable));
        verify(productRepository, never()).findAll(any(Specification.class), any(Pageable.class));

        String booleanKeyword = keywordCaptor.getValue();
        assertThat(booleanKeyword)
                .as("normalized + boolean-mode keyword should be accent-stripped and prefix-matched")
                .contains("+ao*")
                .contains("+thun*");
    }

    @Test
    void admin_metadata_uses_page_ids_and_counts_only_non_deleted_variants() throws Exception {
        var deletedProduct = new Product();
        var emptyProduct = new Product();
        var deletedId = UUID.randomUUID();
        var emptyId = UUID.randomUUID();
        ReflectionTestUtils.setField(deletedProduct, "id", deletedId);
        ReflectionTestUtils.setField(emptyProduct, "id", emptyId);
        deletedProduct.setDeleted(true);
        var active = new ProductVariant();
        var inactive = new ProductVariant();
        inactive.setStatus(ProductVariantStatus.INACTIVE);
        var removed = new ProductVariant();
        removed.setDeleted(true);
        deletedProduct.getVariants().addAll(List.of(active, inactive, removed));
        var filter = ProductFilter.builder().includeDeleted(true).build();
        when(productRepository.findAll(any(Specification.class), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(deletedProduct, emptyProduct), pageable, 2));
        when(productMapper.toListItem(any())).thenAnswer(invocation -> {
            Product product = invocation.getArgument(0);
            return ProductListItemResponse.builder().id(product.getId()).build();
        });

        var items = service.getAllProducts(filter, pageable).getItems();
        assertThat(items).extracting(ProductListItemResponse::getId).containsExactly(deletedId, emptyId);
        assertThat(items.get(0).getVariantCount()).isEqualTo(2);
        assertThat(items.get(0).getActiveVariantCount()).isEqualTo(1);
        assertThat(items.get(0).getIsDeleted()).isTrue();
        assertThat(items.get(1).getVariantCount()).isZero();
        assertThat(items.get(1).getActiveVariantCount()).isZero();
        assertThat(items.get(1).getIsDeleted()).isFalse();
        var json = new ObjectMapper().valueToTree(items.get(0));
        assertThat(json.get("isDeleted").booleanValue()).isTrue();
        verify(productRepository).fetchAdminListVariants(List.of(deletedId, emptyId));
        verify(productRepository).fetchAdminListMedia(List.of(deletedId, emptyId));
    }

    @Test
    void published_endpoint_forces_status_published_and_uses_fulltext_when_keyword_present() {
        ProductFilter input = ProductFilter.builder()
                .keyword("Đầm")
                .minPrice(new BigDecimal("100000"))
                .build();

        when(productRepository.searchByKeyword(any(), any(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(), pageable, 0));

        service.getPublishedProducts(input, pageable);

        ArgumentCaptor<ProductFilter> filterCaptor = ArgumentCaptor.forClass(ProductFilter.class);
        verify(productRepository).searchByKeyword(any(), filterCaptor.capture(), eq(pageable));
        ProductFilter forwarded = filterCaptor.getValue();
        assertThat(forwarded.getStatus()).isEqualTo(ProductStatus.PUBLISHED);
        assertThat(forwarded.getMinPrice()).isEqualByComparingTo("100000");
    }

    @Test
    void product_slug_lookup_uses_direct_repository_query() {
        Product product = new Product();
        UUID productId = UUID.randomUUID();
        ReflectionTestUtils.setField(product, "id", productId);
        product.setName("Direct lookup product");
        product.setSlug("direct-lookup-product");
        product.setStatus(ProductStatus.PUBLISHED);

        when(productRepository.findDetailBySlug("direct-lookup-product")).thenReturn(Optional.of(product));

        ProductDetailResponse response = service.getProductBySlug("direct-lookup-product");

        assertThat(response.getId()).isEqualTo(productId);
        assertThat(response.getSlug()).isEqualTo("direct-lookup-product");
        verify(productRepository).findDetailBySlug("direct-lookup-product");
        verify(productRepository, never()).findAll(any(Specification.class), any(Pageable.class));
    }

    @Test
    void product_slug_lookup_derives_price_range_from_non_deleted_variants() {
        Product product = new Product();
        product.setName("Priced product");
        product.setSlug("priced-product");
        product.setStatus(ProductStatus.PUBLISHED);

        ProductVariant saleVariant = new ProductVariant();
        saleVariant.setBasePrice(new BigDecimal("300000"));
        saleVariant.setSalePrice(new BigDecimal("250000"));
        ProductVariant baseVariant = new ProductVariant();
        baseVariant.setBasePrice(new BigDecimal("320000"));
        product.getVariants().add(saleVariant);
        product.getVariants().add(baseVariant);

        when(productRepository.findDetailBySlug("priced-product")).thenReturn(Optional.of(product));

        ProductDetailResponse response = service.getProductBySlug("priced-product");

        assertThat(response.getMinPrice()).isEqualByComparingTo("250000");
        assertThat(response.getMaxPrice()).isEqualByComparingTo("320000");
    }

    @Test
    void publicDetail_returnsEffectiveReturnPolicyBySlugAndId() {
        Product product = new Product();
        UUID id = UUID.randomUUID();
        product.setSlug("policy-product");
        product.setStatus(ProductStatus.PUBLISHED);
        product.setReturnPolicy(ReturnPolicy.STANDARD);

        Category category = new Category();
        category.setReturnPolicy(ReturnPolicy.SEALED_ONLY);
        Category deletedCategory = new Category();
        deletedCategory.setReturnPolicy(ReturnPolicy.CUSTOMIZED_FINAL_SALE);
        deletedCategory.softDelete("test");
        product.getCategories().add(category);
        product.getCategories().add(deletedCategory);

        when(productRepository.findDetailBySlug(product.getSlug())).thenReturn(Optional.of(product));
        when(productRepository.findDetailById(id)).thenReturn(Optional.of(product));
        when(productMapper.resolveReturnPolicy(product)).thenCallRealMethod();

        ProductDetailResponse bySlug = service.getProductBySlug(product.getSlug());
        ProductDetailResponse byId = service.getProductById(id);
        assertThat(bySlug.getReturnPolicy()).isEqualTo(ReturnPolicy.SEALED_ONLY);
        assertThat(byId.getReturnPolicy()).isEqualTo(ReturnPolicy.SEALED_ONLY);
        assertThat(new ObjectMapper().valueToTree(bySlug).get("returnPolicy").textValue())
                .isEqualTo("SEALED_ONLY");
    }

    @Test
    void publicDetail_requiresReviewWhenPolicyIsUnconfigured() {
        Product product = new Product();
        product.setSlug("unconfigured-product");
        product.setStatus(ProductStatus.PUBLISHED);
        when(productRepository.findDetailBySlug(product.getSlug())).thenReturn(Optional.of(product));
        when(productMapper.resolveReturnPolicy(product)).thenCallRealMethod();

        assertThat(service.getProductBySlug(product.getSlug()).getReturnPolicy())
                .isEqualTo(ReturnPolicy.REVIEW_REQUIRED);
    }

    private static <T> T mock(Class<T> type) {
        return org.mockito.Mockito.mock(type);
    }
}
