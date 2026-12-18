package com.locnguyen.ecommerce.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.security.JwtTokenProvider;
import com.locnguyen.ecommerce.common.utils.RequestHashUtils;
import com.locnguyen.ecommerce.domains.idempotency.enums.IdempotencyActionType;
import com.locnguyen.ecommerce.domains.idempotency.service.IdempotencyService;
import com.locnguyen.ecommerce.domains.inventory.dto.AdjustStockRequest;
import com.locnguyen.ecommerce.domains.inventory.dto.ReserveStockRequest;
import com.locnguyen.ecommerce.domains.inventory.entity.Inventory;
import com.locnguyen.ecommerce.domains.inventory.entity.Warehouse;
import com.locnguyen.ecommerce.domains.inventory.enums.StockMovementType;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryRepository;
import com.locnguyen.ecommerce.domains.inventory.repository.WarehouseRepository;
import com.locnguyen.ecommerce.domains.inventory.service.InventoryService;
import com.locnguyen.ecommerce.domains.product.entity.Product;
import com.locnguyen.ecommerce.domains.product.enums.ProductStatus;
import com.locnguyen.ecommerce.domains.product.repository.ProductRepository;
import com.locnguyen.ecommerce.domains.productvariant.entity.ProductVariant;
import com.locnguyen.ecommerce.domains.productvariant.repository.ProductVariantRepository;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Effect;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Scope;
import com.locnguyen.ecommerce.domains.user.permission.service.EffectivePermissions;
import com.locnguyen.ecommerce.domains.user.repository.RoleRepository;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class InventoryStockHistoryIntegrationTest {

    private static final String INVENTORIES = "/api/v1/admin/inventories";
    private static final String ACTOR = "inventory-qc@example.test";
    private static final String JWT_SECRET = UUID.randomUUID().toString() + UUID.randomUUID();

    @Container
    static final MariaDBContainer<?> MARIADB = new MariaDBContainer<>("mariadb:11.4");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MARIADB::getJdbcUrl);
        registry.add("spring.datasource.username", MARIADB::getUsername);
        registry.add("spring.datasource.password", MARIADB::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("app.jwt.secret", () -> JWT_SECRET);
        registry.add("app.jwt.access-token-expiration", () -> 900000);
    }

    @Autowired private TestRestTemplate http;
    @Autowired private JwtTokenProvider tokens;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private ProductRepository products;
    @Autowired private ProductVariantRepository variants;
    @Autowired private WarehouseRepository warehouses;
    @Autowired private InventoryRepository inventories;
    @Autowired private InventoryService inventoryService;
    @Autowired private IdempotencyService idempotency;
    @Autowired private EffectivePermissions permissions;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JdbcTemplate jdbc;

    private String actorEmail(String role) {
        return switch (role) {
            case "ADMIN" -> ACTOR;
            default -> "inventory-qc-" + role.toLowerCase(java.util.Locale.ROOT) + "@example.test";
        };
    }

    @BeforeEach
    void configureHttpClient() {
        for (String role : List.of("CUSTOMER", "STAFF", "ADMIN", "SUPER_ADMIN")) {
            HttpAccountFixture.ensureAccount(users, roles, actorEmail(role), role);
        }
        var factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(20));
        http.getRestTemplate().setRequestFactory(factory);
    }

    @Test
    void adjustmentContractAndPersistedHistory() {
        StockPair pair = createPair(10);
        assertThat(adjust(pair, "IMPORT", 1, "admin-only write", "STAFF").getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(adjust(pair, "IMPORT", 1, "no credentials", null).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertError(adjust(pair, "ADJUSTMENT", 1, "unknown enum", "ADMIN"), HttpStatus.BAD_REQUEST, "BAD_REQUEST");
        assertError(adjust(pair, "ADJUST", 0, "zero", "ADMIN"), HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        for (String type : List.of("IMPORT", "EXPORT", "RETURN")) {
            assertError(adjust(pair, type, -1, "invalid sign", "ADMIN"),
                    HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        }
        for (String type : List.of("RESERVE", "RELEASE")) {
            assertError(adjust(pair, type, 1, "requires reservation workflow", "ADMIN"),
                    HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        }
        assertError(adjust(pair, "IMPORT", Integer.MAX_VALUE, "overflow", "ADMIN"),
                HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertError(adjust(pair, "ADJUST", Integer.MIN_VALUE, "underflow", "ADMIN"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INVENTORY_NOT_ENOUGH");
        assertThat(movements(pair)).isEmpty();

        JsonNode imported = success(adjust(pair, "IMPORT", 1, "receive", "ADMIN"));
        assertMovement(imported, "IMPORT", 1, new Balance(10, 0), new Balance(11, 0));
        assertThat(imported.path("createdBy").asText()).isEqualTo(ACTOR);
        assertStock(pair, new Balance(11, 0), 1);
        JsonNode exported = success(adjust(pair, "EXPORT", 1, "write off", "SUPER_ADMIN"));
        assertMovement(exported, "EXPORT", 1, new Balance(11, 0), new Balance(10, 0));
        assertStock(pair, new Balance(10, 0), 2);

        JsonNode decreased = success(adjust(pair, "ADJUST", -2, "count lower", "ADMIN"));
        assertMovement(decreased, "ADJUST", -2, new Balance(10, 0), new Balance(8, 0));
        JsonNode increased = success(adjust(pair, "ADJUST", 1, "count higher", "ADMIN"));
        assertMovement(increased, "ADJUST", 1, new Balance(8, 0), new Balance(9, 0));
        JsonNode returned = success(adjust(pair, "RETURN", 1, "customer return", "ADMIN"));
        assertMovement(returned, "RETURN", 1, new Balance(9, 0), new Balance(10, 0));
        assertStock(pair, new Balance(10, 0), 5);
        assertHistory(pair, imported, exported, decreased, increased, returned);

        JsonNode listItem = success(request(HttpMethod.GET, INVENTORIES + "?variantId=" + pair.variantId(),
                "STAFF", null)).path("items").get(0);
        assertThat(listItem.path("version").asLong()).isEqualTo(5);
    }

    @Test
    void adjustmentReplayReturnsOriginalMovementAndStaleVersionDoesNotWrite() {
        StockPair pair = createPair(10);
        String key = UUID.randomUUID().toString();
        var request = new java.util.HashMap<String, Object>(Map.of(
                "variantId", pair.variantId(), "warehouseId", pair.warehouseId(),
                "movementType", "IMPORT", "quantity", 2, "expectedVersion", 0, "note", "idempotent receipt"));
        var headers = new HttpHeaders();
        headers.setBearerAuth(tokens.generateAccessToken(actorEmail("ADMIN"), List.of("ADMIN")));
        headers.set("Idempotency-Key", key);

        JsonNode first = success(http.exchange(INVENTORIES + "/adjust", HttpMethod.POST,
                new HttpEntity<>(request, headers), JsonNode.class));
        JsonNode replay = success(http.exchange(INVENTORIES + "/adjust", HttpMethod.POST,
                new HttpEntity<>(request, headers), JsonNode.class));
        assertThat(replay.path("id")).isEqualTo(first.path("id"));
        assertThat(replay.path("beforeOnHand").asInt()).isEqualTo(10);

        request.put("quantity", 3);
        assertError(http.exchange(INVENTORIES + "/adjust", HttpMethod.POST,
                new HttpEntity<>(request, headers), JsonNode.class),
                HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_CONFLICT");

        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        assertError(http.exchange(INVENTORIES + "/adjust", HttpMethod.POST,
                new HttpEntity<>(request, headers), JsonNode.class),
                HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION");
        assertStock(pair, new Balance(12, 0), 1);
        assertHistory(pair, first);
    }

    @Test
    void sortsDerivedAvailabilityAcrossWarehousePagesBeforeSlicing() {
        StockPair highOnHand = createPair(30);
        var variant = variants.findById(highOnHand.variantId()).orElseThrow();
        // All four rows share a variant so the filter also excludes unrelated stock.
        StockPair highAvailable = createPair(variant, 20);
        StockPair tie = createPair(variant, 4);
        StockPair middle = createPair(variant, 11);
        reserve(highOnHand, 26, "low availability despite high on-hand");

        String query = INVENTORIES + "?variantId=" + variant.getId() + "&size=1";
        var ascending = java.util.stream.IntStream.range(0, 4)
                .mapToObj(page -> success(request(HttpMethod.GET, query + "&page=" + page + "&sort=available,asc",
                        "STAFF", null)))
                .toList();
        assertThat(ascending).allSatisfy(page -> {
            assertThat(page.path("totalItems").asInt()).isEqualTo(4);
            assertThat(page.path("items").size()).isEqualTo(1);
        });
        var rows = ascending.stream().map(page -> page.path("items").get(0)).toList();
        assertThat(rows).extracting(row -> row.path("available").asInt()).containsExactly(4, 4, 11, 20);
        assertThat(rows.subList(0, 2)).extracting(row -> row.path("warehouseId").asText())
                .containsExactlyInAnyOrder(highOnHand.warehouseId().toString(), tie.warehouseId().toString());
        assertThat(rows.get(0).path("id").asText()).isLessThan(rows.get(1).path("id").asText());
        assertThat(rows.get(2).path("warehouseId").asText()).isEqualTo(middle.warehouseId().toString());
        assertThat(rows.get(3).path("warehouseId").asText()).isEqualTo(highAvailable.warehouseId().toString());

        JsonNode descending = success(request(HttpMethod.GET, query + "&sort=available,desc", "STAFF", null));
        assertThat(descending.path("items").get(0).path("warehouseId").asText())
                .isEqualTo(highAvailable.warehouseId().toString());
    }

    @Test
    void interruptedClaimRecoversAndTheSupersededClaimCannotWrite() {
        StockPair pair = createPair(10);
        String key = UUID.randomUUID().toString();
        UUID actor = users.findByEmail(ACTOR).orElseThrow().getId();
        AdjustStockRequest request = keyedReceipt(pair);
        var interrupted = idempotency.claim(actor, IdempotencyActionType.STOCK_ADJUSTMENT,
                key, RequestHashUtils.hash(request, actor));

        assertError(sendKeyedReceipt(request, keyedHeaders(key)), HttpStatus.CONFLICT,
                "IDEMPOTENCY_REQUEST_IN_PROGRESS");
        assertStock(pair, new Balance(10, 0), 0);
        jdbc.update("UPDATE idempotency_keys SET created_at = DATE_SUB(NOW(), INTERVAL 1 HOUR) WHERE id = ?",
                interrupted.id());

        JsonNode recovered = success(sendKeyedReceipt(request, keyedHeaders(key)));
        assertThat(success(sendKeyedReceipt(request, keyedHeaders(key))).path("id")).isEqualTo(recovered.path("id"));
        assertThatThrownBy(() -> transactions.executeWithoutResult(
                status -> idempotency.lockStockAdjustmentClaim(interrupted.id())))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS));
        assertStock(pair, new Balance(12, 0), 1);
        assertHistory(pair, recovered);
    }

    @Test
    void completedAdjustmentCannotReplayAfterEffectiveWriteAccessIsRevoked() {
        StockPair pair = createPair(10);
        UUID actor = users.findByEmail(ACTOR).orElseThrow().getId();
        HttpHeaders headers = keyedHeaders(UUID.randomUUID().toString());
        AdjustStockRequest request = keyedReceipt(pair);
        JsonNode completed = success(sendKeyedReceipt(request, headers));

        transactions.executeWithoutResult(status -> permissions.saveOverride(actor, "inventory.write", Scope.GLOBAL, Effect.DENY));
        try {
            assertThat(sendKeyedReceipt(request, headers).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        } finally {
            transactions.executeWithoutResult(status -> permissions.saveOverride(actor, "inventory.write", Scope.GLOBAL, null));
        }

        assertThat(success(sendKeyedReceipt(request, headers)).path("id")).isEqualTo(completed.path("id"));
        assertStock(pair, new Balance(12, 0), 1);
        assertHistory(pair, completed);
    }

    @Test
    void concurrentSubmissionsWithOneKeyCommitOnlyOneMovement() throws Exception {
        StockPair pair = createPair(10);
        String key = UUID.randomUUID().toString();
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var begin = new CountDownLatch(1);
        Callable<ResponseEntity<JsonNode>> submit = () -> {
            ready.countDown();
            await(begin);
            return sendKeyedReceipt(keyedReceipt(pair), keyedHeaders(key));
        };
        try {
            var first = executor.submit(submit);
            var second = executor.submit(submit);
            await(ready);
            begin.countDown();

            List<ResponseEntity<JsonNode>> responses = List.of(
                    first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
            assertThat(responses).anyMatch(response -> response.getStatusCode() == HttpStatus.OK);
            JsonNode completed = success(sendKeyedReceipt(keyedReceipt(pair), keyedHeaders(key)));
            for (var response : responses) {
                if (response.getStatusCode() == HttpStatus.OK) {
                    assertThat(success(response).path("id")).isEqualTo(completed.path("id"));
                } else {
                    assertError(response, HttpStatus.CONFLICT, "IDEMPOTENCY_REQUEST_IN_PROGRESS");
                }
            }
            assertStock(pair, new Balance(12, 0), 1);
            assertHistory(pair, completed);
        } finally {
            executor.shutdownNow();
        }
    }

    private HttpHeaders keyedHeaders(String key) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(tokens.generateAccessToken(ACTOR, List.of("ADMIN")));
        headers.set("Idempotency-Key", key);
        return headers;
    }

    private AdjustStockRequest keyedReceipt(StockPair pair) {
        var request = new AdjustStockRequest();
        request.setVariantId(pair.variantId());
        request.setWarehouseId(pair.warehouseId());
        request.setMovementType(StockMovementType.IMPORT);
        request.setQuantity(2);
        request.setExpectedVersion(0L);
        request.setNote("idempotent receipt");
        return request;
    }

    private ResponseEntity<JsonNode> sendKeyedReceipt(AdjustStockRequest receipt, HttpHeaders headers) {
        return http.exchange(INVENTORIES + "/adjust", HttpMethod.POST,
                new HttpEntity<>(receipt, headers), JsonNode.class);
    }

    @ParameterizedTest
    @MethodSource("invalidAdjustmentPayloads")
    void rejectsCoercedAdjustmentValuesWithoutChangingStock(Object type, Object quantity) {
        StockPair pair = createPair(10);
        var payload = Map.of("variantId", pair.variantId(), "warehouseId", pair.warehouseId(),
                "movementType", type, "quantity", quantity);
        assertError(request(HttpMethod.POST, INVENTORIES + "/adjust", "ADMIN", payload),
                HttpStatus.BAD_REQUEST, "BAD_REQUEST");
        assertStock(pair, new Balance(10, 0), 0);
        assertThat(movements(pair)).isEmpty();
    }

    private static List<Arguments> invalidAdjustmentPayloads() {
        return List.of(Arguments.of("ADJUST", -1.9), Arguments.of("IMPORT", "2"),
                Arguments.of(0, 1), Arguments.of("0", 1));
    }

    @Test
    void reservationFloorReleaseAndFulfillmentAdvanceVersion() {
        StockPair pair = createPair(10);
        reserve(pair, 4, "cancel");
        assertStock(pair, new Balance(10, 4), 1);
        JsonNode adjusted = success(adjust(pair, "ADJUST", -6, "counted reserved only", "ADMIN"));
        assertMovement(adjusted, "ADJUST", -6, new Balance(10, 4), new Balance(4, 4));
        assertStock(pair, new Balance(4, 4), 2);

        assertError(adjust(pair, "EXPORT", 1, "below reserved", "ADMIN"),
                HttpStatus.UNPROCESSABLE_ENTITY, "INVENTORY_NOT_ENOUGH");
        assertStock(pair, new Balance(4, 4), 2);
        assertThat(request(HttpMethod.POST, INVENTORIES + "/release?referenceType=ORDER&referenceId="
                + reference(pair, "cancel"), "ADMIN", null).getStatusCode().is2xxSuccessful()).isTrue();
        assertStock(pair, new Balance(4, 0), 3);

        reserve(pair, 4, "fulfill");
        assertStock(pair, new Balance(4, 4), 4);
        inventoryService.completeOrder("ORDER", reference(pair, "fulfill"));
        assertStock(pair, new Balance(0, 0), 5);

        List<JsonNode> history = movements(pair);
        assertThat(history).hasSize(5);
        assertMovement(byType(history, "RELEASE"), "RELEASE", 4, new Balance(4, 4), new Balance(4, 0));
        assertMovement(byType(history, "EXPORT"), "EXPORT", 4, new Balance(4, 4), new Balance(0, 0));
        assertThat(history.stream().filter(row -> row.path("movementType").asText().equals("RESERVE")))
                .extracting(row -> row.path("beforeOnHand").asInt(), row -> row.path("beforeReserved").asInt(),
                        row -> row.path("beforeAvailable").asInt(), row -> row.path("afterOnHand").asInt(),
                        row -> row.path("afterReserved").asInt(), row -> row.path("afterAvailable").asInt())
                .containsExactlyInAnyOrder(tuple(10, 0, 10, 10, 4, 6), tuple(4, 0, 4, 4, 4, 0));
    }

    @Test
    void concurrentAdjustmentsSerializeForOnlyTheSelectedWarehouse() throws Exception {
        StockPair pair = createPair(10);
        ProductVariant variant = variants.findById(pair.variantId()).orElseThrow();
        StockPair otherWarehouse = createPair(variant, 20);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var sent = new CountDownLatch(2);
            Callable<JsonNode> adjust = () -> {
                sent.countDown();
                return success(adjust(pair, "IMPORT", 1, "concurrent import", "ADMIN"));
            };
            var requests = transactions.execute(status -> {
                inventories.findByVariantIdAndWarehouseIdWithLock(pair.variantId(), pair.warehouseId()).orElseThrow();
                var first = executor.submit(adjust);
                var second = executor.submit(adjust);
                await(sent);
                assertMovement(success(adjust(otherWarehouse, "ADJUST", -2, "other warehouse", "ADMIN")),
                        "ADJUST", -2, new Balance(20, 0), new Balance(18, 0));
                assertThat(first).isNotDone();
                assertThat(second).isNotDone();
                return List.of(first, second);
            });
            JsonNode first = requests.get(0).get(15, TimeUnit.SECONDS);
            JsonNode second = requests.get(1).get(15, TimeUnit.SECONDS);
            assertThat(List.of(first, second)).extracting(row -> row.path("beforeOnHand").asInt(),
                    row -> row.path("afterOnHand").asInt())
                    .containsExactlyInAnyOrder(tuple(10, 11), tuple(11, 12));
            assertHistory(pair, first, second);
            assertStock(pair, new Balance(12, 0), 2);
            assertStock(otherWarehouse, new Balance(18, 0), 1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void adjustmentCompetingWithHoldCannotCrossReservedFloor() throws Exception {
        StockPair pair = createPair(10);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var sent = new CountDownLatch(1);
            var pendingAdjustment = transactions.execute(status -> {
                reserve(pair, 6, "concurrent");
                var request = executor.submit(() -> {
                    sent.countDown();
                    return adjust(pair, "ADJUST", -5, "concurrent reduction", "ADMIN");
                });
                await(sent);
                return request;
            });
            assertError(pendingAdjustment.get(15, TimeUnit.SECONDS),
                    HttpStatus.UNPROCESSABLE_ENTITY, "INVENTORY_NOT_ENOUGH");
            assertStock(pair, new Balance(10, 6), 1);
            JsonNode hold = movements(pair).get(0);
            assertMovement(hold, "RESERVE", 6, new Balance(10, 0), new Balance(10, 6));
            assertThat(movements(pair)).hasSize(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void releaseMakesStockAvailableToAConcurrentAdjustment() throws Exception {
        StockPair pair = createPair(10);
        reserve(pair, 10, "release-race");

        var executor = Executors.newSingleThreadExecutor();
        try {
            var sent = new CountDownLatch(1);
            var pendingAdjustment = transactions.execute(status -> {
                inventoryService.releaseStock("ORDER", reference(pair, "release-race"));
                var request = executor.submit(() -> {
                    sent.countDown();
                    return success(adjust(pair, "EXPORT", 10, "export after release", "ADMIN"));
                });
                await(sent);
                return request;
            });
            JsonNode exported = pendingAdjustment.get(15, TimeUnit.SECONDS);
            assertMovement(exported, "EXPORT", 10, new Balance(10, 0), new Balance(0, 0));
            assertStock(pair, new Balance(0, 0), 3);
            List<JsonNode> history = movements(pair);
            assertThat(history).hasSize(3);
            assertMovement(byType(history, "RELEASE"), "RELEASE", 10, new Balance(10, 10), new Balance(10, 0));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void checkoutHoldUsesCurrentStockAfterWarehouseSelection() {
        StockPair pair = createPair(10);
        transactions.executeWithoutResult(status -> {
            var candidate = inventoryService.findStockCandidates(List.of(pair.variantId())).get(0);
            assertThat(candidate.available()).isEqualTo(10);
            assertThat(candidate.warehouseId()).isEqualTo(pair.warehouseId());
            success(adjust(pair, "IMPORT", 1, "changed after selection", "ADMIN"));
            reserve(pair, 4, "checkout");
        });

        assertStock(pair, new Balance(11, 4), 2);
        assertMovement(byType(movements(pair), "RESERVE"), "RESERVE", 4, new Balance(11, 0), new Balance(11, 4));
    }

    @Test
    void reservationPagesFilterSameVariantAcrossWarehousesAndPreserveStock() {
        StockPair first = createPair(10);
        StockPair second = createPair(variants.findById(first.variantId()).orElseThrow(), 20);
        reserve(first, 2, "first");
        reserve(second, 3, "second");
        String route = INVENTORIES + "/reservations";
        String variant = route + "?variantId=" + first.variantId();
        String active = variant + "&status=ACTIVE&size=1&sort=createdAt,desc";
        JsonNode page0 = success(request(HttpMethod.GET, active, "ADMIN", null));
        JsonNode page1 = success(request(HttpMethod.GET, active + "&page=1", "SUPER_ADMIN", null));
        assertThat(page0.path("totalItems").asLong()).isEqualTo(2);
        assertThat(page0.path("totalPages").asInt()).isEqualTo(2);
        assertThat(page0.path("hasNext").asBoolean()).isTrue();
        assertThat(page1.path("hasPrevious").asBoolean()).isTrue();
        assertThat(List.of(page0.path("items").get(0).path("warehouseId").asText(),
                page1.path("items").get(0).path("warehouseId").asText()))
                .containsExactlyInAnyOrder(first.warehouseId().toString(), second.warehouseId().toString());

        JsonNode beyond = success(request(HttpMethod.GET, active + "&page=2", "ADMIN", null));
        assertThat(beyond.path("items")).isEmpty();
        assertThat(beyond.path("totalItems").asLong()).isEqualTo(2);

        String largePage = variant + "&status=ACTIVE&size=20";
        long lastSupportedPage = Integer.MAX_VALUE / 20;
        JsonNode largeEmpty = success(request(HttpMethod.GET, largePage + "&page=" + lastSupportedPage, "ADMIN", null));
        assertThat(largeEmpty.path("items")).isEmpty();
        assertThat(largeEmpty.path("totalItems").asLong()).isEqualTo(2);
        assertError(request(HttpMethod.GET, largePage + "&page=" + (lastSupportedPage + 1), "ADMIN", null),
                HttpStatus.BAD_REQUEST, "BAD_REQUEST");

        String byWarehouse = variant + "&warehouseId=" + first.warehouseId();
        JsonNode firstPage = success(request(HttpMethod.GET, byWarehouse + "&status=ACTIVE", "ADMIN", null));
        assertThat(firstPage.path("totalItems").asLong()).isEqualTo(1);
        JsonNode row = firstPage.path("items").get(0);
        assertThat(row.path("orderCode").asText()).isEqualTo(reference(first, "first"));
        assertThat(row.path("orderId").isNull()).isTrue();
        assertThat(row.path("warehouseName").asText()).startsWith("Warehouse ");
        assertThat(row.path("variantSku").asText()).startsWith("STOCK-");
        assertThat(row.path("variantName").asText()).isEqualTo("Default");
        assertThat(row.path("quantity").asInt()).isEqualTo(2);
        assertThat(row.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(row.path("createdAt").asText()).isNotBlank();

        assertStock(first, new Balance(10, 2), 1);
        assertStock(second, new Balance(20, 3), 1);
        inventoryService.releaseStock("ORDER", reference(first, "first"));
        JsonNode released = success(request(HttpMethod.GET, variant + "&status=RELEASED", "ADMIN", null));
        assertThat(released.path("totalItems").asLong()).isEqualTo(1);
        assertThat(released.path("items").get(0).path("id").asText()).isEqualTo(row.path("id").asText());
        assertThat(success(request(HttpMethod.GET, byWarehouse + "&status=ACTIVE", "ADMIN", null)).path("items"))
                .isEmpty();

        assertThat(request(HttpMethod.GET, route, null, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(request(HttpMethod.GET, route, "CUSTOMER", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(request(HttpMethod.GET, route, "STAFF", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(request(HttpMethod.GET, byWarehouse, "STAFF", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        for (String invalid : List.of("orderId=invalid", "status=FULFILLED", "sort=referenceId,asc")) {
            assertError(request(HttpMethod.GET, route + "?" + invalid, "ADMIN", null),
                    HttpStatus.BAD_REQUEST, "BAD_REQUEST");
        }
    }

    @Test
    void failedMovementInsertRollsBackStockAndVersion() {
        StockPair pair = createPair(10);
        var headers = new HttpHeaders();
        headers.setBearerAuth(tokens.generateAccessToken(actorEmail("ADMIN"), List.of("ADMIN")));
        headers.set("Idempotency-Key", UUID.randomUUID().toString());
        var payload = new HttpEntity<>(Map.of("variantId", pair.variantId(), "warehouseId", pair.warehouseId(),
                "movementType", "IMPORT", "quantity", 1, "expectedVersion", 0, "note", "qc reject movement"), headers);
        jdbc.execute("""
                ALTER TABLE stock_movements ADD CONSTRAINT qc_reject_movement
                CHECK (note <> 'qc reject movement')
                """);
        try {
            assertError(http.exchange(INVENTORIES + "/adjust", HttpMethod.POST, payload, JsonNode.class),
                    HttpStatus.CONFLICT, "CONFLICT");
            assertStock(pair, new Balance(10, 0), 0);
            assertThat(movements(pair)).isEmpty();
        } finally {
            jdbc.execute("ALTER TABLE stock_movements DROP CONSTRAINT qc_reject_movement");
        }
        JsonNode retry = success(http.exchange(INVENTORIES + "/adjust", HttpMethod.POST, payload, JsonNode.class));
        assertMovement(retry, "IMPORT", 1, new Balance(10, 0), new Balance(11, 0));
        assertHistory(pair, retry);
        assertStock(pair, new Balance(11, 0), 1);
    }

    private StockPair createPair(int onHand) {
        String suffix = UUID.randomUUID().toString();
        var product = new Product();
        product.setName("Inventory " + suffix);
        product.setSlug("inventory-" + suffix);
        product.setStatus(ProductStatus.PUBLISHED);

        var variant = new ProductVariant();
        variant.setProduct(products.saveAndFlush(product));
        variant.setSku("STOCK-" + suffix);
        variant.setVariantName("Default");
        variant.setBasePrice(new BigDecimal("10000"));
        return createPair(variants.saveAndFlush(variant), onHand);
    }

    private StockPair createPair(ProductVariant variant, int onHand) {
        String suffix = UUID.randomUUID().toString();
        var warehouse = new Warehouse();
        warehouse.setName("Warehouse " + suffix);
        warehouse.setCode("STOCK-" + suffix);

        var inventory = new Inventory();
        inventory.setVariant(variant);
        inventory.setWarehouse(warehouses.saveAndFlush(warehouse));
        inventory.setOnHand(onHand);
        inventories.saveAndFlush(inventory);
        return new StockPair(variant.getId(), inventory.getWarehouse().getId());
    }

    private ResponseEntity<JsonNode> adjust(StockPair pair, String type, int quantity, String note, String role) {
        return request(HttpMethod.POST, INVENTORIES + "/adjust", role, Map.of("variantId", pair.variantId(),
                "warehouseId", pair.warehouseId(), "movementType", type, "quantity", quantity, "note", note));
    }

    private void reserve(StockPair pair, int quantity, String suffix) {
        var hold = new ReserveStockRequest();
        hold.setVariantId(pair.variantId());
        hold.setWarehouseId(pair.warehouseId());
        hold.setReferenceType("ORDER");
        hold.setReferenceId(reference(pair, suffix));
        hold.setQuantity(quantity);
        inventoryService.reserveStock(hold);
    }

    private String reference(StockPair pair, String suffix) {
        return pair.variantId() + "-" + suffix;
    }

    private ResponseEntity<JsonNode> request(HttpMethod method, String path, String role, Object payload) {
        var headers = new HttpHeaders();
        if (role != null) {
            headers.setBearerAuth(tokens.generateAccessToken(actorEmail(role), List.of(role)));
        }
        return http.exchange(path, method, new HttpEntity<>(payload, headers), JsonNode.class);
    }

    private JsonNode success(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode()).describedAs("response %s", response.getBody()).isEqualTo(HttpStatus.OK);
        return response.getBody().path("data");
    }

    private void assertError(ResponseEntity<JsonNode> response, HttpStatus status, String code) {
        assertThat(response.getStatusCode()).describedAs("response %s", response.getBody()).isEqualTo(status);
        assertThat(response.getBody().path("code").asText()).isEqualTo(code);
    }

    private void assertStock(StockPair pair, Balance balance, long version) {
        JsonNode row = success(request(HttpMethod.GET,
                INVENTORIES + "/variant/" + pair.variantId() + "/warehouse/" + pair.warehouseId(), "STAFF", null));
        assertThat(row.path("onHand").asInt()).isEqualTo(balance.onHand());
        assertThat(row.path("reserved").asInt()).isEqualTo(balance.reserved());
        assertThat(row.path("available").asInt()).isEqualTo(balance.available());
        assertThat(row.path("version").asLong(-1)).isEqualTo(version);
    }

    private List<JsonNode> movements(StockPair pair) {
        JsonNode items = success(request(HttpMethod.GET, INVENTORIES + "/movements?variantId=" + pair.variantId()
                + "&warehouseId=" + pair.warehouseId(), "STAFF", null)).path("items");
        assertThat(items.isArray()).isTrue();
        return StreamSupport.stream(items.spliterator(), false).toList();
    }

    private JsonNode byType(List<JsonNode> history, String type) {
        return history.stream().filter(row -> row.path("movementType").asText().equals(type)).findFirst().orElseThrow();
    }

    private void assertHistory(StockPair pair, JsonNode... movements) {
        List<JsonNode> persisted = movements(pair);
        assertThat(persisted).hasSize(movements.length);
        for (JsonNode movement : movements) {
            JsonNode row = persisted.stream().filter(item -> item.path("id").equals(movement.path("id")))
                    .findFirst().orElseThrow();
            for (String field : List.of("movementType", "quantity", "variantId", "warehouseId", "note", "createdBy",
                    "beforeOnHand", "beforeReserved", "beforeAvailable", "afterOnHand", "afterReserved", "afterAvailable")) {
                assertThat(row.get(field)).as(field).isNotNull().isEqualTo(movement.get(field));
            }
        }
    }

    private void assertMovement(JsonNode row, String type, int quantity, Balance before, Balance after) {
        assertThat(row.path("movementType").asText()).isEqualTo(type);
        assertThat(row.path("quantity").asInt()).isEqualTo(quantity);
        assertThat(row.path("beforeOnHand").asInt()).isEqualTo(before.onHand());
        assertThat(row.path("beforeReserved").asInt()).isEqualTo(before.reserved());
        assertThat(row.path("beforeAvailable").asInt()).isEqualTo(before.available());
        assertThat(row.path("afterOnHand").asInt()).isEqualTo(after.onHand());
        assertThat(row.path("afterReserved").asInt()).isEqualTo(after.reserved());
        assertThat(row.path("afterAvailable").asInt()).isEqualTo(after.available());
    }

    private void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }

    private record StockPair(UUID variantId, UUID warehouseId) {}

    private record Balance(int onHand, int reserved) {
        private int available() {
            return onHand - reserved;
        }
    }
}
