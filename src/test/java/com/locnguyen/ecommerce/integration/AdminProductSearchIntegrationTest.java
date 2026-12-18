package com.locnguyen.ecommerce.integration;

import com.locnguyen.ecommerce.domains.product.dto.ProductFilter;
import com.locnguyen.ecommerce.domains.product.dto.ProductListItemResponse;
import com.locnguyen.ecommerce.domains.product.enums.ProductStatus;
import com.locnguyen.ecommerce.domains.product.service.ProductService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "app.payment.paypal.enabled=false")
@ActiveProfiles("test")
@Testcontainers
class AdminProductSearchIntegrationTest {
    @Container
    static final MariaDBContainer<?> DB = new MariaDBContainer<>("mariadb:11.4");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired ProductService products;

    @Test
    void findsNamesPhrasesShortTokensAndSlugsThenAppliesFiltersAndPagination() {
        insert("Áo khoác An", "wave1-ao-khoac-an", "ao khoac an", false);
        insert("Áo khoác An mỏng", "wave1-ao-khoac-an-mong", "ao khoac an mong", false);
        insert("Áo khoác An", "deleted-test", "ao khoac an", true);
        insert("Áo", "two-letter-name", "ao", false);

        var first = products.getAllProducts(ProductFilter.builder().keyword("Áo khoác An").build(),
                PageRequest.of(0, 1, Sort.by("name").descending()));
        assertThat(first.getItems()).extracting(ProductListItemResponse::getSlug)
                .containsExactly("wave1-ao-khoac-an");
        assertThat(first.getTotalItems()).isEqualTo(2);
        var next = products.getAllProducts(ProductFilter.builder().keyword("Áo khoác An").build(),
                PageRequest.of(1, 1, Sort.by("name").descending()));
        assertThat(next.getItems()).extracting(ProductListItemResponse::getSlug)
                .containsExactly("wave1-ao-khoac-an-mong");

        assertThat(search("wave1-ao-khoac-an")).first().extracting(ProductListItemResponse::getSlug)
                .isEqualTo("wave1-ao-khoac-an");
        assertThat(search("ao khoac").size()).isGreaterThanOrEqualTo(2);
        assertThat(search("Áo khoác").size()).isGreaterThanOrEqualTo(2);
        assertThat(search("khoac").size()).isGreaterThanOrEqualTo(2);
        assertThat(search("Áo")).first().extracting(ProductListItemResponse::getSlug)
                .isEqualTo("two-letter-name");
        assertThat(search("mot-san-pham-khong-ton-tai")).isEmpty();
        assertThat(products.getAllProducts(ProductFilter.builder().keyword("Áo khoác An")
                .isDeleted(true).status(ProductStatus.PUBLISHED).build(), PageRequest.of(0, 10)).getItems())
                .extracting(ProductListItemResponse::getSlug).containsExactly("deleted-test");
    }

    private java.util.List<ProductListItemResponse> search(String keyword) {
        return products.getAllProducts(ProductFilter.builder().keyword(keyword).build(),
                PageRequest.of(0, 10)).getItems();
    }

    private void insert(String name, String slug, String searchText, boolean deleted) {
        jdbc.update("""
                INSERT INTO products (id, name, slug, search_text, status, is_featured, is_deleted, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'PUBLISHED', FALSE, ?, NOW(), NOW())
                """, UUID.randomUUID().toString(), name, slug, searchText, deleted);
    }
}
