package com.locnguyen.ecommerce.integration;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.category.dto.CreateCategoryRequest;
import com.locnguyen.ecommerce.domains.category.dto.UpdateCategoryRequest;
import com.locnguyen.ecommerce.domains.category.service.CategoryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "app.payment.paypal.enabled=false")
@ActiveProfiles("test")
@Testcontainers
class CategoryHierarchyIntegrationTest {
    @Container
    static final MariaDBContainer<?> DB = new MariaDBContainer<>("mariadb:11.4");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @Autowired CategoryService categories;

    @Test
    void rejectsCyclesAndAllowsValidRelationship() {
        UUID root = create(null);
        UUID child = create(root);
        UUID grandchild = create(child);
        for (UUID parent : new UUID[]{root, child, grandchild}) {
            assertThatThrownBy(() -> move(root, parent))
                    .isInstanceOfSatisfying(AppException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        }
        UUID other = create(null);
        move(grandchild, other);
        assertThat(categories.getAdminCategoryById(grandchild).getParentId()).isEqualTo(other);
    }

    @Test
    void oppositeConcurrentMovesCannotBothCommit() throws Exception {
        UUID left = create(null);
        UUID right = create(null);
        var waiting = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var a = executor.submit(() -> attempt(left, right, waiting, start));
            var b = executor.submit(() -> attempt(right, left, waiting, start));
            assertThat(waiting.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(a.get(20, TimeUnit.SECONDS)).isNotEqualTo(b.get(20, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }

    private boolean attempt(UUID from, UUID to, CountDownLatch waiting, CountDownLatch start)
            throws InterruptedException {
        waiting.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Move did not start");
        try {
            move(from, to);
            return true;
        } catch (AppException ex) {
            assertThat(ex.getErrorCode()).isIn(ErrorCode.BAD_REQUEST, ErrorCode.CONCURRENT_MODIFICATION);
            return false;
        }
    }

    private UUID create(UUID parent) {
        var request = new CreateCategoryRequest();
        request.setName("Category hierarchy fixture");
        request.setSlug("category-hierarchy-" + UUID.randomUUID());
        request.setParentId(parent);
        return categories.createCategory(request).getId();
    }

    private void move(UUID from, UUID to) {
        var request = new UpdateCategoryRequest();
        request.setParentId(to);
        categories.updateCategory(from, request);
    }
}
