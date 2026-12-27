package com.locnguyen.ecommerce.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.address=127.0.0.1")
@ActiveProfiles("test")
@Testcontainers
class AdminQuickEditIntegrationTest {
    private static final String ROOT = "/api/v1/admin/";
    private static final String PASSWORD = "QuickEditFixture123";

    @Container
    static final MariaDBContainer<?> DATABASE = new MariaDBContainer<>("mariadb:11.4");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("app.jwt.secret", () -> "isolated-quick-edit-signing-key".repeat(2));
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Autowired com.locnguyen.ecommerce.domains.product.repository.ProductRepository productRepository;
    @Autowired com.locnguyen.ecommerce.domains.product.service.ProductService productService;
    @Autowired com.locnguyen.ecommerce.domains.category.service.CategoryService categoryService;
    private final HttpClient http = HttpClient.newHttpClient();
    private String firstAdmin;
    private String secondAdmin;
    private String staff;

    @BeforeEach
    void authenticate() throws Exception {
        firstAdmin = login(user("ADMIN").email());
        secondAdmin = login(user("ADMIN").email());
        staff = login(user("STAFF").email());
    }

    @ParameterizedTest
    @EnumSource(Resource.class)
    void staleSnapshotAndInterveningLegacyFormCannotOverwrite(Resource resource) throws Exception {
        Target row = create(resource);
        String oldVersion = versionFromList(row, firstAdmin);
        assertThat(versionFromList(row, secondAdmin)).isEqualTo(oldVersion);

        Map<String, Object> legacyForm = resource == Resource.CUSTOMER
                ? Map.of("firstName", "Updated profile")
                : Map.of("description", "Updated in full form");
        JsonNode edited = expect(200, send("PATCH", row.detail(), firstAdmin, legacyForm));
        String version = edited.at("/data/writeVersion").asText();
        assertThat(version).isNotBlank().isNotEqualTo(oldVersion);
        expectConflict(send("PATCH", row.update(), secondAdmin, payload(oldVersion, resource.first)));
        assertThat(expect(200, send("GET", row.detail(), secondAdmin, null)).at("/data/status").asText())
                .isEqualTo("ACTIVE");

        JsonNode winner = expect(200, send("PATCH", row.update(), firstAdmin, payload(version, resource.first)));
        assertThat(winner.at("/data/writeVersion").asText()).isNotBlank().isNotEqualTo(version);
        expectConflict(send("PATCH", row.update(), secondAdmin, payload(version, resource.second)));
        JsonNode current = expect(200, send("GET", row.detail(), secondAdmin, null)).path("data");
        assertThat(current).isEqualTo(winner.path("data"));
        assertThat(versionFromList(row, secondAdmin)).isEqualTo(current.path("writeVersion").asText());

        Map<String, Object> legacyChange = resource == Resource.BRAND ? Map.of("status", "ACTIVE") : resource.second;
        expect(200, send("PATCH", row.update(), secondAdmin, legacyChange));
        assertThat(versionFromList(row, secondAdmin)).isNotEqualTo(current.path("writeVersion").asText());
    }

    @ParameterizedTest
    @EnumSource(Resource.class)
    void simultaneousWritesWithSameVersionCommitOneResultAndOneAudit(Resource resource) throws Exception {
        Target row = create(resource);
        String version = versionFromList(row, firstAdmin);
        assertThat(versionFromList(row, secondAdmin)).isEqualTo(version);

        // Delay updates so both independent HTTP requests reach the write while the first is in flight.
        jdbc.execute("CREATE TRIGGER delay_quick_edit BEFORE UPDATE ON " + resource.table
                + " FOR EACH ROW DO SLEEP(0.4)");
        HttpResponse<String> first;
        HttpResponse<String> second;
        try {
            var firstUpdate = http.sendAsync(request("PATCH", row.update(), firstAdmin, payload(version, resource.first)),
                    HttpResponse.BodyHandlers.ofString());
            var secondUpdate = http.sendAsync(request("PATCH", row.update(), secondAdmin, payload(version, resource.second)),
                    HttpResponse.BodyHandlers.ofString());
            CompletableFuture.allOf(firstUpdate, secondUpdate).get(25, TimeUnit.SECONDS);
            first = firstUpdate.join();
            second = secondUpdate.join();
        } finally {
            jdbc.execute("DROP TRIGGER delay_quick_edit");
        }
        assertThat(new int[]{first.statusCode(), second.statusCode()}).containsExactlyInAnyOrder(200, 409);
        var winning = first.statusCode() == 200 ? first : second;
        expectConflict(first.statusCode() == 409 ? first : second);
        JsonNode stored = expect(200, send("GET", row.detail(), firstAdmin, null)).path("data");
        assertThat(stored).isEqualTo(json.readTree(winning.body()).path("data"));
        assertThat(stored.path("writeVersion").asText()).isNotEqualTo(version);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action=?",
                Long.class, row.id, resource.action)).isEqualTo(1L);
    }

    @Test
    void productQuickEditUsesAdminVersionAndRejectsStaleReplay() throws Exception {
        String slug = "f10-" + UUID.randomUUID();
        var created = expect(200, send("POST", ROOT + "products", firstAdmin,
                Map.of("name", slug, "slug", slug, "returnPolicy", "STANDARD"))).path("data");
        String path = ROOT + "products/" + created.path("id").asText();
        String version = created.path("writeVersion").asText();
        assertThat(version).matches("[0-9]+");
        assertThat(created.path("rawReturnPolicy").asText()).isEqualTo("STANDARD");
        assertThat(created.path("effectiveReturnPolicy").asText()).isEqualTo("STANDARD");
        var listed = expect(200, send("GET", ROOT + "products?keyword=" + slug, firstAdmin, null))
                .at("/data/items/0");
        assertThat(listed.path("writeVersion").asText()).isEqualTo(version);
        expect(403, send("PATCH", path + "/quick-edit", staff, Map.of("writeVersion", version, "featured", true)));
        expect(422, send("PATCH", path + "/quick-edit", firstAdmin, Map.of("featured", true)));
        var unsupported = send("PATCH", path + "/quick-edit", firstAdmin,
                Map.of("writeVersion", version, "status", "PUBLISHED"));
        assertThat(unsupported.statusCode()).isBetween(400, 499);
        expect(200, send("PATCH", path, secondAdmin, Map.of("description", "legacy form")));
        expectConflict(send("PATCH", path + "/quick-edit", firstAdmin, Map.of("writeVersion", version, "featured", true)));
        String fresh = expect(200, send("GET", path, firstAdmin, null)).at("/data/writeVersion").asText();
        var accepted = expect(200, send("PATCH", path + "/quick-edit", firstAdmin,
                Map.of("writeVersion", fresh, "name", "Tên F10 " + slug, "featured", true))).path("data");
        assertThat(accepted.path("featured").asBoolean()).isTrue();
        assertThat(accepted.path("writeVersion").asText()).isNotEqualTo(fresh);
        expectConflict(send("PATCH", path + "/quick-edit", firstAdmin, Map.of("writeVersion", fresh, "featured", true)));
        assertThat(jdbc.queryForObject("SELECT search_text FROM products WHERE id=?", String.class, created.path("id").asText())).contains("ten f10");
        assertThat(expect(200, send("GET", path, secondAdmin, null)).path("data").path("description").asText()).isEqualTo("legacy form");
    }

    @Test
    void productQuickEditTwoConcurrentTransactionsAndAudit() throws Exception {
        String slug = "f10-race-" + UUID.randomUUID();
        var product = expect(200, send("POST", ROOT + "products", firstAdmin,
                Map.of("name", slug, "slug", slug))).path("data");
        String id = product.path("id").asText();
        String endpoint = ROOT + "products/" + id + "/quick-edit";
        String version = product.path("writeVersion").asText();
        jdbc.execute("CREATE TRIGGER delay_f10_product BEFORE UPDATE ON products FOR EACH ROW DO SLEEP(0.4)");
        try {
            var a = http.sendAsync(request("PATCH", endpoint, firstAdmin, Map.of("writeVersion", version, "name", "First F10")), HttpResponse.BodyHandlers.ofString());
            var b = http.sendAsync(request("PATCH", endpoint, secondAdmin, Map.of("writeVersion", version, "name", "Second F10")), HttpResponse.BodyHandlers.ofString());
            CompletableFuture.allOf(a, b).get(25, TimeUnit.SECONDS);
            assertThat(new int[]{a.join().statusCode(), b.join().statusCode()}).containsExactlyInAnyOrder(200, 409);
            var winner = expect(200, a.join().statusCode() == 200 ? a.join() : b.join()).path("data");
            expectConflict(a.join().statusCode() == 409 ? a.join() : b.join());
            assertThat(jdbc.queryForObject("SELECT name FROM products WHERE id=?", String.class, id)).isEqualTo(winner.path("name").asText());
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='PRODUCT_UPDATED'", Long.class, id)).isEqualTo(1L);
        } finally {
            jdbc.execute("DROP TRIGGER delay_f10_product");
        }
    }

    @Test
    void overlappingLegacyTransactionCannotClobberCommittedQuickEdit() throws Exception {
        String slug = "f10-legacy-" + UUID.randomUUID();
        var product = expect(200, send("POST", ROOT + "products", firstAdmin,
                Map.of("name", slug, "slug", slug))).path("data");
        UUID id = UUID.fromString(product.path("id").asText());
        String path = ROOT + "products/" + id;
        String version = product.path("writeVersion").asText();
        var tx = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            // Load the legacy full-form entity in transaction A. B commits via real HTTP
            // in a separate server transaction before A attempts its different-field update.
            productRepository.findByIdAndDeletedFalse(id).orElseThrow();
            try {
                expect(200, send("PATCH", path + "/quick-edit", secondAdmin,
                        Map.of("writeVersion", version, "name", "Fresh F10 name")));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            var legacy = new com.locnguyen.ecommerce.domains.product.dto.UpdateProductRequest();
            legacy.setDescription("legacy stale transaction");
            productService.updateProduct(id, legacy);
        })).isInstanceOf(org.springframework.orm.ObjectOptimisticLockingFailureException.class);
        var current = expect(200, send("GET", path, firstAdmin, null)).path("data");
        assertThat(current.path("name").asText()).isEqualTo("Fresh F10 name");
        assertThat(jdbc.queryForObject("SELECT search_text FROM products WHERE id=?", String.class, id.toString())).contains("fresh f10 name");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='PRODUCT_UPDATED'",
                Long.class, id.toString())).isEqualTo(1L);
    }

    @Test
    void productResetResolvesSortedTiesAndRejectsChangedCategoryRevision() throws Exception {
        String slug = "f10-policy-" + UUID.randomUUID();
        var first = expect(201, send("POST", ROOT + "categories", firstAdmin,
                Map.of("name", slug + "-a", "slug", slug + "-a", "returnPolicy", "SEALED_ONLY"))).path("data");
        var second = expect(201, send("POST", ROOT + "categories", firstAdmin,
                Map.of("name", slug + "-b", "slug", slug + "-b", "returnPolicy", "SEALED_ONLY"))).path("data");
        String a = first.path("id").asText(), b = second.path("id").asText();
        expect(200, send("PATCH", ROOT + "categories/" + b, firstAdmin, Map.of("status", "INACTIVE")));
        var product = expect(200, send("POST", ROOT + "products", firstAdmin,
                Map.of("name", slug, "slug", slug, "returnPolicy", "SEALED_ONLY", "categoryIds", java.util.List.of(b, a)))).path("data");
        String path = ROOT + "products/" + product.path("id").asText();
        var preview = expect(200, send("GET", path + "/return-policy/reset-preview", firstAdmin, null)).path("data");
        assertThat(preview.path("returnPolicySource").asText()).isEqualTo("BOTH");
        assertThat(preview.path("resetReturnPolicySource").asText()).isEqualTo("CATEGORY");
        assertThat(preview.path("resetReturnPolicyCategoryIds").size()).isEqualTo(2);
        assertThat(preview.path("resetReturnPolicyCategoryIds")).isEqualTo(preview.path("returnPolicyCategoryIds"));
        expect(200, send("PATCH", ROOT + "categories/" + a, secondAdmin, Map.of("description", "new revision")));
        var stale = Map.<String,Object>of("writeVersion", preview.path("writeVersion").asText(),
                "dependencyRevision", preview.path("dependencyRevision").asText());
        expectConflict(send("POST", path + "/return-policy/reset", firstAdmin, stale));
        var current = expect(200, send("GET", path + "/return-policy/reset-preview", firstAdmin, null)).path("data");
        var beforeDelete = Map.<String,Object>of("writeVersion", current.path("writeVersion").asText(),
                "dependencyRevision", current.path("dependencyRevision").asText());
        expect(200, send("DELETE", ROOT + "categories/" + a, secondAdmin, null));
        expectConflict(send("POST", path + "/return-policy/reset", firstAdmin, beforeDelete));
        var afterDelete = expect(200, send("GET", path + "/return-policy/reset-preview", firstAdmin, null)).path("data");
        assertThat(afterDelete.path("rawReturnPolicy").asText()).isEqualTo("SEALED_ONLY");
        assertThat(afterDelete.path("resetReturnPolicyCategoryIds").size()).isEqualTo(1);
        assertThat(afterDelete.path("resetReturnPolicyCategoryIds").get(0).asText()).isEqualTo(b);
        var request = Map.<String,Object>of("writeVersion", afterDelete.path("writeVersion").asText(),
                "dependencyRevision", afterDelete.path("dependencyRevision").asText());
        expect(403, send("POST", path + "/return-policy/reset", staff, request));
        var reset = expect(200, send("POST", path + "/return-policy/reset", firstAdmin, request)).path("data");
        assertThat(reset.path("rawReturnPolicy").isMissingNode() || reset.path("rawReturnPolicy").isNull()).isTrue();
        assertThat(reset.path("effectiveReturnPolicy").asText()).isEqualTo("SEALED_ONLY");
        assertThat(reset.path("returnPolicySource").asText()).isEqualTo("CATEGORY");
        expectConflict(send("POST", path + "/return-policy/reset", firstAdmin, request));
        expect(200, send("PATCH", path, firstAdmin, Map.of("returnPolicy", "STANDARD")));
        var nullPatch = new HashMap<String,Object>(); nullPatch.put("returnPolicy", null);
        assertThat(expect(200, send("PATCH", path, firstAdmin, nullPatch)).at("/data/rawReturnPolicy").asText()).isEqualTo("STANDARD");
    }

    @Test
    void categoryWriterVersusResetAndHistoricalSnapshotPublicContract() throws Exception {
        String slug = "f10-history-" + UUID.randomUUID();
        String category = expect(201, send("POST", ROOT + "categories", firstAdmin,
                Map.of("name", slug, "slug", slug, "returnPolicy", "STANDARD"))).at("/data/id").asText();
        var product = expect(200, send("POST", ROOT + "products", firstAdmin,
                Map.of("name", slug, "slug", slug, "returnPolicy", "CUSTOMIZED_FINAL_SALE",
                        "status", "PUBLISHED", "categoryIds", java.util.List.of(category)))).path("data");
        String id = product.path("id").asText(), path = ROOT + "products/" + id;
        String variant = UUID.randomUUID().toString(), order = UUID.randomUUID().toString(), item = UUID.randomUUID().toString();
        String buyer = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO customers(id,user_id,created_at,updated_at) VALUES(?,?,NOW(),NOW())", buyer, user("CUSTOMER").id());
        jdbc.update("""
                INSERT INTO product_variants(id,product_id,sku,variant_name,base_price,created_at,updated_at)
                VALUES(?,?,?,'Fixture',50000,NOW(),NOW())
                """, variant, id, slug);
        jdbc.update("""
                INSERT INTO orders(id,customer_id,order_code,receiver_name,receiver_phone,shipping_street,
                                   shipping_ward,shipping_city,sub_total,total_amount,created_at,updated_at)
                VALUES(?,?,?,'Fixture','0900000000','Test street','Test ward','Test city',50000,50000,NOW(),NOW())
                """, order, buyer, slug);
        jdbc.update("""
                INSERT INTO order_items(id,order_id,variant_id,product_name,variant_name,sku,unit_price,
                                        quantity,line_total,return_policy_snapshot,created_at,updated_at)
                VALUES(?,?,?,'Fixture','Fixture',?,50000,1,50000,'CUSTOMIZED_FINAL_SALE',NOW(),NOW())
                """, item, order, variant, slug);
        var preview = expect(200, send("GET", path + "/return-policy/reset-preview", firstAdmin, null)).path("data");
        var stale = Map.<String,Object>of("writeVersion", preview.path("writeVersion").asText(),
                "dependencyRevision", preview.path("dependencyRevision").asText());
        var result = new java.util.concurrent.atomic.AtomicReference<CompletableFuture<HttpResponse<String>>>();
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var edit = new com.locnguyen.ecommerce.domains.category.dto.UpdateCategoryRequest();
            edit.setReturnPolicy(com.locnguyen.ecommerce.domains.returns.enums.ReturnPolicy.SEALED_ONLY);
            categoryService.updateCategory(UUID.fromString(category), edit);
            try {
                result.set(http.sendAsync(request("POST", path + "/return-policy/reset", secondAdmin, stale),
                        HttpResponse.BodyHandlers.ofString()));
                // Reset cannot use the old category revision while this real writer is uncommitted.
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> result.get().get(350, TimeUnit.MILLISECONDS))
                        .isInstanceOf(java.util.concurrent.TimeoutException.class);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        expectConflict(result.get().get(20, TimeUnit.SECONDS));
        var fresh = expect(200, send("GET", path + "/return-policy/reset-preview", firstAdmin, null)).path("data");
        expect(200, send("POST", path + "/return-policy/reset", firstAdmin, Map.of(
                "writeVersion", fresh.path("writeVersion").asText(), "dependencyRevision", fresh.path("dependencyRevision").asText())));
        var publicDetail = expect(200, send("GET", "/api/v1/products/" + id, null, null)).path("data");
        assertThat(publicDetail.path("returnPolicy").asText()).isEqualTo("SEALED_ONLY");
        for (String field : java.util.List.of("writeVersion", "dependencyRevision", "rawReturnPolicy",
                "effectiveReturnPolicy", "returnPolicySource", "returnPolicyCategoryIds")) {
            assertThat(publicDetail.has(field)).as(field).isFalse();
        }
        assertThat(jdbc.queryForObject("SELECT return_policy_snapshot FROM order_items WHERE id=?", String.class, item))
                .isEqualTo("CUSTOMIZED_FINAL_SALE");
    }

    @Test
    void customerAuthorizationAndValidationDoNotChangeStateAndStatusSortWorks() throws Exception {
        Target row = create(Resource.CUSTOMER);
        String version = versionFromList(row, firstAdmin);
        expect(403, send("PATCH", row.update(), staff, payload("0:0", row.resource.first)));
        expect(422, send("PATCH", row.update(), firstAdmin, payload("invalid", row.resource.first)));
        JsonNode current = expect(200, send("GET", row.detail(), staff, null));
        assertThat(current.at("/data/status").asText()).isEqualTo("ACTIVE");
        assertThat(current.at("/data/writeVersion").asText()).isEqualTo(version);

        expect(200, send("GET", ROOT + "customers?sort=status,asc&size=1", staff, null));
        expect(200, send("GET", ROOT + "customers?sort=email,desc&size=1", staff, null));

        expect(200, send("DELETE", row.detail(), firstAdmin, null));
        expect(404, send("PATCH", row.update(), firstAdmin, payload(version, row.resource.first)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"promotions", "vouchers"})
    void marketingEditsRejectStaleAndRacingWritesButAcceptLegacyClients(String resource) throws Exception {
        var now = java.time.LocalDateTime.now().withNano(0);
        var promotion = expect(201, send("POST", ROOT + "promotions", firstAdmin, Map.of(
                "name", "Fixture " + UUID.randomUUID(), "discountType", "FIXED_AMOUNT", "discountValue", 100000,
                "scope", "ORDER", "startDate", now.minusDays(1), "endDate", now.plusDays(7), "usageLimit", 50)));
        boolean voucher = resource.equals("vouchers");
        String promotionId = promotion.at("/data/id").asText();
        String id = voucher ? expect(200, send("POST", ROOT + resource, firstAdmin, Map.of(
                "promotionId", promotionId, "usageLimit", 40, "startDate", now.minusDays(1),
                "endDate", now.plusDays(3)))).at("/data/id").asText() : promotionId;
        String path = ROOT + resource + "/" + id;
        String action = voucher ? "VOUCHER_UPDATED" : "PROMOTION_UPDATED";
        String version = expect(200, send("GET", path, firstAdmin, null)).at("/data/writeVersion").asText();
        assertThat(version).matches("[0-9]+");
        assertThat(expect(200, send("GET", path, secondAdmin, null)).at("/data/writeVersion").asText()).isEqualTo(version);
        var change = payload(version, Map.of("usageLimit", 30));
        expect(403, send("PATCH", path, staff, change));
        expect(422, send("PATCH", path, firstAdmin, payload("invalid", Map.of("usageLimit", 22))));
        jdbc.execute("CREATE TRIGGER delay_marketing BEFORE UPDATE ON " + resource + " FOR EACH ROW DO SLEEP(0.4)");
        try {
            var a = http.sendAsync(request("PATCH", path, firstAdmin, change), HttpResponse.BodyHandlers.ofString());
            var b = http.sendAsync(request("PATCH", path, secondAdmin, payload(version, Map.of("usageLimit", 20))),
                    HttpResponse.BodyHandlers.ofString());
            CompletableFuture.allOf(a, b).get(25, TimeUnit.SECONDS);
            var winner = a.join().statusCode() == 200 ? a.join() : b.join();
            expectConflict(winner == a.join() ? b.join() : a.join());
            var saved = expect(200, winner).path("data");
            assertThat(saved.path("writeVersion").asText()).isNotEqualTo(version);
            expectConflict(send("PATCH", path, firstAdmin, change));
            var current = expect(200, send("GET", path, secondAdmin, null)).path("data");
            assertThat(current.path("usageLimit")).isEqualTo(saved.path("usageLimit"));
            assertThat(current.path("writeVersion")).isEqualTo(saved.path("writeVersion"));
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action=?",
                    Long.class, id, action)).isEqualTo(1L);
        } finally {
            jdbc.execute("DROP TRIGGER delay_marketing");
        }
        String beforeLegacy = expect(200, send("GET", path, firstAdmin, null)).at("/data/writeVersion").asText();
        expect(200, send("PATCH", path, secondAdmin, Map.of("usageLimit", 35)));
        expectConflict(send("PATCH", path, firstAdmin, payload(beforeLegacy, Map.of("usageLimit", 25))));
        assertThat(expect(200, send("GET", path, firstAdmin, null)).at("/data/usageLimit").asInt()).isEqualTo(35);
    }

    private Target create(Resource resource) throws Exception {
        if (resource == Resource.CUSTOMER) {
            Identity user = user("CUSTOMER");
            String id = UUID.randomUUID().toString();
            jdbc.update("""
                    INSERT INTO customers(id,user_id,created_at,updated_at)
                    VALUES (?,?,NOW(),NOW())
                    """, id, user.id());
            return new Target(resource, id, "?keyword=" + user.email());
        }
        String slug = "quick-edit-" + UUID.randomUUID();
        JsonNode created = expect(201, send("POST", ROOT + resource.path, firstAdmin, Map.of("name", slug, "slug", slug)));
        return new Target(resource, created.at("/data/id").asText(), "?name=" + slug);
    }

    private String versionFromList(Target row, String token) throws Exception {
        JsonNode item = expect(200, send("GET", ROOT + row.resource.path + row.filter, token, null)).at("/data/items/0");
        assertThat(item.path("id").asText()).isEqualTo(row.id);
        String version = item.path("writeVersion").asText();
        assertThat(version).isNotBlank();
        return version;
    }

    private void expectConflict(HttpResponse<String> response) throws Exception {
        assertThat(expect(409, response).path("code").asText()).isEqualTo("CONCURRENT_MODIFICATION");
    }

    private static Map<String, Object> payload(String version, Map<String, Object> fields) {
        Map<String, Object> body = new HashMap<>(fields);
        body.put("writeVersion", version);
        return body;
    }

    private Identity user(String role) {
        String id = UUID.randomUUID().toString();
        String email = id + "@example.test";
        jdbc.update("""
                INSERT INTO users(id,email,password_hash,first_name,last_name,created_at,updated_at)
                VALUES (?,?,?,'Quick Edit','Fixture',NOW(),NOW())
                """, id, email, encoder.encode(PASSWORD));
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name=?", id, role);
        return new Identity(id, email);
    }

    private String login(String email) throws Exception {
        return expect(200, send("POST", "/api/v1/auth/login", null, Map.of("email", email, "password", PASSWORD)))
                .at("/data/tokens/accessToken").asText();
    }

    private HttpResponse<String> send(String method, String path, String token, Map<String, Object> body) throws Exception {
        return http.send(request(method, path, token, body), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(String method, String path, String token, Map<String, Object> body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json");
        if (token != null) request.header("Authorization", "Bearer " + token);
        return request.method(method, body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
    }

    private JsonNode expect(int status, HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).as("HTTP response body: %s", status == 200 ? "(success expected)" : response.body())
                .isEqualTo(status);
        return json.readTree(response.body());
    }

    private enum Resource {
        BRAND("brands", "brands", "BRAND_UPDATED", Map.of("status", "INACTIVE"), Map.of("status", "INACTIVE")),
        CATEGORY("categories", "categories", "CATEGORY_UPDATED", Map.of("status", "INACTIVE", "sortOrder", 10),
                Map.of("status", "INACTIVE", "sortOrder", 20)),
        CUSTOMER("customers", "users", "CUSTOMER_STATUS_CHANGED", Map.of("status", "LOCKED"), Map.of("status", "INACTIVE"));

        private final String path;
        private final String table;
        private final String action;
        private final Map<String, Object> first;
        private final Map<String, Object> second;

        Resource(String path, String table, String action, Map<String, Object> first, Map<String, Object> second) {
            this.path = path;
            this.table = table;
            this.action = action;
            this.first = first;
            this.second = second;
        }
    }

    private record Identity(String id, String email) {}

    private record Target(Resource resource, String id, String filter) {
        String detail() {
            return ROOT + resource.path + "/" + id;
        }

        String update() {
            return resource == Resource.CUSTOMER ? detail() + "/status" : detail();
        }
    }
}
