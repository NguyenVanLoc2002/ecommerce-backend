package com.locnguyen.ecommerce.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.locnguyen.ecommerce.common.security.JwtTokenProvider;
import com.locnguyen.ecommerce.domains.inventory.dto.ReserveStockRequest;
import com.locnguyen.ecommerce.domains.inventory.service.InventoryService;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "app.inventory.count-preview-delay-ms=100"
})
@ActiveProfiles("test")
@Testcontainers
class InventoryCountImportIntegrationTest {

    private static final String INVENTORY = "/api/v1/admin/inventories";
    private static final String IMPORTS = INVENTORY + "/count-imports";
    private static final String SECRET = UUID.randomUUID().toString() + UUID.randomUUID();

    @Container
    static final MariaDBContainer<?> DB = new MariaDBContainer<>("mariadb:11.4");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("app.jwt.secret", () -> SECRET);
    }

    @Autowired private TestRestTemplate http;
    @Autowired private JwtTokenProvider tokens;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private InventoryService inventoryService;
    @Autowired private TransactionTemplate transactions;

    private Actor admin;
    private Actor other;

    @BeforeEach
    void setUp() {
        var factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(30));
        http.getRestTemplate().setRequestFactory(factory);
        admin = actor("ADMIN");
        other = actor("SUPER_ADMIN");
    }

    @Test
    void previewsAndCommitsTwoWarehousesAndReplaysSameResult() throws Exception {
        String variant = variant();
        String first = stock(variant, 9, 4);
        String second = stock(variant, 3, 0);
        String unchanged = stock(variant, 2, 0);
        byte[] file = workbook(admin, List.of(first, second, unchanged), book -> {
            edit(row(book, first), 12, "=First warehouse");
            edit(row(book, second), 0, "Empty shelf");
            edit(row(book, unchanged), 2, null);
            row(book, first).getCell(6).setCellValue(999);
            row(book, first).getCell(7).setCellValue(999);
        });
        var accepted = upload(admin, file);
        JsonNode job = awaitPreview(accepted, admin, "READY");
        assertThat(accepted.getBody().path("data").path("previewToken")).isEqualTo(job.path("previewToken"));
        assertThat(data(upload(admin, file), HttpStatus.OK)).isEqualTo(job);
        var summary = job.path("summary");
        assertThat(summary.path("increases").asInt()).isEqualTo(1);
        assertThat(summary.path("decreases").asInt()).isEqualTo(1);
        assertThat(summary.path("unchanged").asInt()).isEqualTo(1);
        assertThat(summary.path("beforeOnHand").asInt()).isEqualTo(14);
        assertThat(summary.path("afterOnHand").asInt()).isEqualTo(14);
        assertThat(summary.path("reserved").asInt()).isEqualTo(4);
        assertThat(balance(first)).containsExactly(9, 4, 0);
        assertThat(balance(second)).containsExactly(3, 0, 0);

        String route = route(job);
        JsonNode page = data(get(admin, route + "/rows?page=2&size=1"), HttpStatus.OK);
        assertThat(page.path("totalItems").asInt()).isEqualTo(3);
        assertThat(page.path("items")).hasSize(1);
        assertThat(page.path("items").get(0).path("source").path("sku").asText()).startsWith("000");
        assertThat(data(get(admin, route + "/rows?page=10&size=1"), HttpStatus.OK).path("items")).isEmpty();

        var confirmations = concurrently(() -> commit(admin, job), () -> commit(admin, job));
        JsonNode committed = data(confirmations.get(0), HttpStatus.OK);
        assertThat(data(confirmations.get(1), HttpStatus.OK)).isEqualTo(committed);
        assertThat(committed.path("status").asText()).isEqualTo("COMMITTED");
        assertThat(balance(first)).containsExactly(12, 4, 1);
        assertThat(balance(second)).containsExactly(0, 0, 1);
        assertThat(balance(unchanged)).containsExactly(2, 0, 0);
        assertThat(movementCount(job)).isEqualTo(2);
        assertThat(data(upload(admin, file), HttpStatus.OK)).isEqualTo(committed);
        byte[] changedFile = editFile(file, book -> edit(row(book, first), 13, "Different count"));
        assertThat(upload(admin, changedFile).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        var history = data(get(admin, INVENTORY + "/movements?variantId=" + variant), HttpStatus.OK).path("items");
        var increase = find(history, "quantity", 3);
        assertThat(increase.path("beforeOnHand").asInt()).isEqualTo(9);
        assertThat(increase.path("afterOnHand").asInt()).isEqualTo(12);
        assertThat(increase.path("afterReserved").asInt()).isEqualTo(4);
        assertThat(increase.path("afterAvailable").asInt()).isEqualTo(8);
        assertThat(increase.path("referenceId")).isEqualTo(job.path("batchId"));
        assertThat(increase.path("referenceType").asText()).isEqualTo("INVENTORY_COUNT");
        assertThat(increase.path("sourceRow").asInt()).isBetween(2, 4);
        assertThat(increase.path("createdBy").asText()).isEqualTo(admin.email());
        assertThat(increase.path("note").asText()).isEqualTo("=First warehouse");
        try (var report = report(admin, job)) {
            var sheet = report.getSheet("Result");
            assertThat(sheet.getLastRowNum()).isEqualTo(3);
            assertThat(findRow(sheet, "=First warehouse", 4).getCell(4).getCellType().name()).isEqualTo("STRING");
        }
        assertThat(get(other, route).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(download(other, route + "/result").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(download(actor("STAFF"), route + "/result").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(commit(other, job).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void reportsRowErrorsAndRequiresTheCurrentPreviewTokenAfterCorrection() throws Exception {
        String variant = variant();
        String valid = stock(variant, 9, 4);
        String second = stock(variant, 5, 0);
        String deleted = stock(variant, 5, 0);
        String noPair = warehouse();
        String versionMismatch = stock(variant, 6, 0);
        byte[] baseline = workbook(admin, List.of(valid, second, deleted, versionMismatch), book -> { });
        byte[] invalid = editFile(baseline, book -> {
            var sheet = book.getSheet("Inventory");
            var prototype = row(book, valid);
            edit(prototype, 3, "Below the reserved floor");
            row(book, second).getCell(10).setCellFormula("2+1");
            row(book, versionMismatch).getCell(9).setCellValue("99");
            edit(row(book, versionMismatch), 4, "Version changed");
            edit(row(book, deleted), 7, "Should fail scope check");
            Row mismatch = copy(sheet.createRow(5), prototype);
            mismatch.getCell(3).setCellValue(UUID.randomUUID().toString());
            Row sku = copy(sheet.createRow(6), prototype);
            sku.getCell(2).setCellValue("000-unknown");
            sku.getCell(10).setBlank();
            Row unknown = copy(sheet.createRow(7), prototype);
            unknown.getCell(0).setCellValue("unknown-warehouse");
            unknown.getCell(10).setCellValue("3");
            Row unpaired = copy(sheet.createRow(8), prototype);
            unpaired.getCell(0).setCellValue(noPair);
        });
        jdbc.update("UPDATE warehouses SET is_deleted = TRUE WHERE id = (SELECT warehouse_id FROM inventories WHERE id = ?)", deleted);
        var job = awaitPreview(upload(admin, invalid), admin, "INVALID");
        var errors = new ArrayList<String>();
        for (JsonNode line : data(get(admin, route(job) + "/rows"), HttpStatus.OK).path("items")) {
            line.path("errors").forEach(error -> errors.add(error.path("column").asText() + ":" + error.path("code").asText()));
        }
        assertThat(errors).contains("counted_on_hand:BELOW_RESERVED", "counted_on_hand:REQUIRED",
                "counted_on_hand:INVALID_COUNT", "row:DUPLICATE_PAIR", "inventory_id:ID_MISMATCH",
                "sku:UNKNOWN_SKU", "warehouse_code:UNKNOWN_WAREHOUSE", "inventory_id:PAIR_NOT_FOUND",
                "warehouse_code:WAREHOUSE_OUT_OF_SCOPE", "stock_version:STALE_STOCK");
        assertThat(commit(admin, job).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(balance(valid)).containsExactly(9, 4, 0);
        assertThat(movementCount(job)).isZero();
        try (var report = report(admin, job)) {
            assertThat(findRow(report.getSheet("Result"), "INVALID_COUNT", 13).getCell(12).getStringCellValue())
                    .isEqualTo("counted_on_hand");
        }

        byte[] corrected = editFile(baseline, book -> {
            var sheet = book.getSheet("Inventory");
            sheet.removeRow(row(book, deleted));
            edit(row(book, valid), 4, "Count equals reserved");
            edit(row(book, second), 5, null);
            edit(row(book, versionMismatch), 6, null);
        });
        var next = awaitPreview(upload(admin, corrected), admin, "READY");
        assertThat(next.path("batchId")).isEqualTo(job.path("batchId"));
        assertThat(next.path("previewToken")).isNotEqualTo(job.path("previewToken"));
        assertThat(commit(admin, job).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(data(commit(admin, next), HttpStatus.OK).path("status").asText()).isEqualTo("COMMITTED");
        assertThat(balance(valid)).containsExactly(4, 4, 1);
    }

    @Test
    void reserveAndReleaseBetweenPreviewAndCommitInvalidateTheEntireBatch() throws Exception {
        String variant = variant();
        String first = stock(variant, 8, 0);
        String second = stock(variant, 6, 0);
        var job = awaitPreview(upload(admin, workbook(admin, List.of(first, second), book -> {
            edit(row(book, first), 9, "Recount");
            edit(row(book, second), 7, "Recount");
        })), admin, "READY");

        String ref = UUID.randomUUID().toString();
        var reservation = new ReserveStockRequest();
        reservation.setVariantId(UUID.fromString(variant));
        reservation.setWarehouseId(UUID.fromString(warehouseId(first)));
        reservation.setReferenceType("ORDER");
        reservation.setReferenceId(ref);
        reservation.setQuantity(2);
        inventoryService.reserveStock(reservation);
        inventoryService.releaseStock("ORDER", ref);
        var conflict = data(commit(admin, job), HttpStatus.CONFLICT);
        assertThat(conflict.path("status").asText()).isEqualTo("CONFLICT");
        assertThat(data(commit(admin, job), HttpStatus.CONFLICT)).isEqualTo(conflict);
        assertThat(balance(first)).containsExactly(8, 0, 2);
        assertThat(balance(second)).containsExactly(6, 0, 0);
        assertThat(movementCount(job)).isZero();
        try (var report = report(admin, job)) {
            assertThat(findRow(report.getSheet("Result"), "STALE_STOCK", 13).getCell(12).getStringCellValue())
                    .isEqualTo("stock_version");
        }
    }

    @Test
    void distinctAdminsCommitOverlappingBatchesWithExactlyOneWinner() throws Exception {
        String variant = variant();
        String first = stock(variant, 8, 0);
        String second = stock(variant, 6, 0);
        var a = awaitPreview(upload(admin, workbook(admin, List.of(first, second), book -> {
            edit(row(book, first), 12, "A");
            edit(row(book, second), 10, "A");
        })), admin, "READY");
        var b = awaitPreview(upload(other, workbook(other, List.of(first, second), book -> {
            edit(row(book, first), 9, "B");
            edit(row(book, second), 7, "B");
        })), other, "READY");
        var responses = concurrently(() -> commit(admin, a), () -> commit(other, b));
        assertThat(responses.stream().map(ResponseEntity::getStatusCode))
                .containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
        boolean aWon = responses.get(0).getStatusCode() == HttpStatus.OK;
        assertThat(balance(first)).containsExactly(aWon ? 12 : 9, 0, 1);
        assertThat(balance(second)).containsExactly(aWon ? 10 : 7, 0, 1);
        assertThat(movementCount(aWon ? a : b)).isEqualTo(2);
        assertThat(movementCount(aWon ? b : a)).isZero();
    }

    @Test
    void movementFailureRollsBackAllRowsAndSameCommitCanRetry() throws Exception {
        String variant = variant();
        String first = stock(variant, 8, 0);
        String second = stock(variant, 6, 0);
        var job = awaitPreview(upload(admin, workbook(admin, List.of(first, second), book -> {
            var sheet = book.getSheet("Inventory");
            edit(sheet.getRow(1), 10, "first row");
            edit(sheet.getRow(2), 10, "reject count test");
        })), admin, "READY");
        jdbc.execute("""
                ALTER TABLE stock_movements ADD CONSTRAINT qc_count_movement
                CHECK (note <> 'reject count test')
                """);
        try {
            var failure = commit(admin, job);
            assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(failure.getBody().path("code").asText()).isEqualTo("CONFLICT");
            assertThat(balance(first)).containsExactly(8, 0, 0);
            assertThat(balance(second)).containsExactly(6, 0, 0);
            assertThat(movementCount(job)).isZero();
            assertThat(data(get(admin, route(job)), HttpStatus.OK).path("status").asText()).isEqualTo("READY");
        } finally {
            jdbc.execute("ALTER TABLE stock_movements DROP CONSTRAINT qc_count_movement");
        }
        assertThat(data(commit(admin, job), HttpStatus.OK).path("status").asText()).isEqualTo("COMMITTED");
        assertThat(movementCount(job)).isEqualTo(2);
    }

    @Test
    void crossesTheLookupAndLockBatchBoundaryWithARealWorkbook() throws Exception {
        var ids = new ArrayList<String>();
        String warehouse = warehouse();
        for (int i = 0; i < 251; i++) {
            ids.add(stock(variant(), warehouse, 9, 3));
        }
        var job = awaitPreview(upload(admin, workbook(admin, ids, book -> {
            for (Row row : book.getSheet("Inventory")) {
                if (row.getRowNum() > 0) {
                    edit(row, 10, "QC bulk");
                }
            }
        })), admin, "READY");
        assertThat(job.path("summary").path("increases").asInt()).isEqualTo(251);
        assertThat(data(commit(admin, job), HttpStatus.OK).path("status").asText()).isEqualTo("COMMITTED");
        assertThat(movementCount(job)).isEqualTo(251);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM inventories
                WHERE warehouse_id = ? AND on_hand = 10 AND reserved = 3 AND version = 1
                """, Integer.class, warehouse)).isEqualTo(251);
    }

    @Test
    void warehouseRemovedAfterPreviewBlocksTheEntireBatch() throws Exception {
        String variant = variant();
        String first = stock(variant, 8, 0);
        String second = stock(variant, 6, 0);
        var job = awaitPreview(upload(admin, workbook(admin, List.of(first, second), book -> {
            edit(row(book, first), 9, "Recount");
            edit(row(book, second), 7, "Recount");
        })), admin, "READY");

        jdbc.update("UPDATE warehouses SET is_deleted = TRUE WHERE id = ?", warehouseId(first));
        assertThat(data(commit(admin, job), HttpStatus.CONFLICT).path("status").asText()).isEqualTo("CONFLICT");
        assertThat(balance(first)).containsExactly(8, 0, 0);
        assertThat(balance(second)).containsExactly(6, 0, 0);
        assertThat(movementCount(job)).isZero();
        try (var report = report(admin, job)) {
            assertThat(findRow(report.getSheet("Result"), "WAREHOUSE_OUT_OF_SCOPE", 13)
                    .getCell(12).getStringCellValue()).isEqualTo("warehouse_code");
        }
    }

    @Test
    void rejectsMalformedWorkbooksAndRechecksLiveAdminPermission() throws Exception {
        String stock = stock(variant(), 8, 0);
        byte[] workbook = workbook(admin, List.of(stock), book -> edit(row(book, stock), 9, "Recount"));
        var staff = actor("STAFF");
        assertThat(upload(staff, workbook).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(upload(null, workbook).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(upload(admin, "corrupt".getBytes(java.nio.charset.StandardCharsets.UTF_8)).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        byte[] wrongVersion = editFile(workbook, book -> book.getSheet("Instructions").getRow(0).getCell(1).setCellValue(1));
        assertThat(upload(admin, wrongVersion).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        var job = awaitPreview(upload(admin, workbook), admin, "READY");
        jdbc.update("DELETE FROM user_roles WHERE user_id = ?", admin.id());
        assertThat(commit(admin, job).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(download(admin, route(job) + "/result").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(balance(stock)).containsExactly(8, 0, 0);
        assertThat(movementCount(job)).isZero();
    }

    @Test
    void permissionRevocationStopsExistingSessionAndQueuedPreviewWorker() throws Exception {
        String stock = stock(variant(), 8, 0);
        byte[] workbook = workbook(admin, List.of(stock), book -> edit(row(book, stock), 9, "Recount"));
        var ready = awaitPreview(upload(admin, workbook), admin, "READY");
        String permissions = "/api/v1/admin/users/" + admin.id() + "/permissions";
        String version = data(get(other, permissions), HttpStatus.OK).path("version").asText();

        String queuedId = UUID.randomUUID().toString();
        var staging = new ByteArrayOutputStream();
        try (var compressed = new GZIPOutputStream(staging)) {
            compressed.write("[]".getBytes(StandardCharsets.UTF_8));
        }
        transactions.executeWithoutResult(transaction -> {
            jdbc.update("""
                    INSERT INTO inventory_count_batches (id, owner_id, preview_token, upload_hash,
                        status, staging, updated_at)
                    VALUES (?, ?, ?, ?, 'QUEUED', ?, NOW())
                    """, queuedId, admin.id(), UUID.randomUUID().toString(), "0".repeat(64), staging.toByteArray());
            var override = new HttpEntity<>(Map.of("scope", Map.of("type", "GLOBAL", "key", ""),
                    "mode", "DENY", "version", version, "reason", "Change inventory assignment"), headers(other));
            data(http.exchange(permissions + "/inventory.write/override", HttpMethod.PUT, override, JsonNode.class),
                    HttpStatus.OK);
        });

        assertThat(get(admin, route(ready)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(commit(admin, ready).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(download(admin, route(ready) + "/result").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        String status = null;
        for (int attempt = 0; attempt < 100; attempt++) {
            status = jdbc.queryForObject("SELECT status FROM inventory_count_batches WHERE id = ?", String.class, queuedId);
            if (!"QUEUED".equals(status)) {
                break;
            }
            Thread.sleep(100);
        }
        assertThat(status).isEqualTo("FAILED");
        assertThat(balance(stock)).containsExactly(8, 0, 0);
        assertThat(movementCount(ready)).isZero();
    }

    private record Actor(String id, String email, String token) {
    }

    private Actor actor(String role) {
        String id = UUID.randomUUID().toString();
        String email = id + "@qc.test";
        jdbc.update("""
                INSERT INTO users (id, email, password_hash, created_at, updated_at)
                VALUES (?, ?, 'test-only', NOW(), NOW())
                """, id, email);
        jdbc.update("INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = ?", id, role);
        return new Actor(id, email, tokens.generateAccessToken(email, List.of(role)));
    }

    private HttpHeaders headers(Actor actor) {
        var headers = new HttpHeaders();
        if (actor != null) {
            headers.setBearerAuth(actor.token());
        }
        return headers;
    }

    private ResponseEntity<JsonNode> upload(Actor actor, byte[] file) {
        var headers = headers(actor);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("file", new ByteArrayResource(file) {
            @Override public String getFilename() {
                return "count.xlsx";
            }
        });
        return http.postForEntity(IMPORTS, new HttpEntity<>(form, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> get(Actor actor, String route) {
        return http.exchange(route, HttpMethod.GET, new HttpEntity<>(headers(actor)), JsonNode.class);
    }

    private ResponseEntity<byte[]> download(Actor actor, String route) {
        return http.exchange(route, HttpMethod.GET, new HttpEntity<>(headers(actor)), byte[].class);
    }

    private ResponseEntity<JsonNode> commit(Actor actor, JsonNode job) {
        return http.postForEntity(route(job) + "/commit", new HttpEntity<>(
                Map.of("previewToken", job.path("previewToken").asText()), headers(actor)), JsonNode.class);
    }

    private JsonNode data(ResponseEntity<JsonNode> response, HttpStatus status) {
        assertThat(response.getStatusCode()).as("Response %s", response.getBody()).isEqualTo(status);
        return response.getBody().path("data");
    }

    private JsonNode awaitPreview(ResponseEntity<JsonNode> accepted, Actor actor, String status) throws Exception {
        JsonNode job = data(accepted, HttpStatus.ACCEPTED);
        assertThat(job.path("status").asText()).isEqualTo("QUEUED");
        for (int attempt = 0; attempt < 100; attempt++) {
            job = data(get(actor, route(job)), HttpStatus.OK);
            if (!"QUEUED".equals(job.path("status").asText())) {
                break;
            }
            Thread.sleep(100);
        }
        assertThat(job.path("status").asText()).as("Job %s", job).isEqualTo(status);
        return job;
    }

    private List<ResponseEntity<JsonNode>> concurrently(Callable<ResponseEntity<JsonNode>> a,
                                                        Callable<ResponseEntity<JsonNode>> b) throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return a.call();
            });
            var second = pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return b.call();
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private String route(JsonNode job) {
        return IMPORTS + "/" + job.path("batchId").asText();
    }

    private XSSFWorkbook report(Actor actor, JsonNode job) throws Exception {
        var result = download(actor, route(job) + "/result");
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getHeaders().getCacheControl()).contains("no-store");
        return new XSSFWorkbook(new ByteArrayInputStream(result.getBody()));
    }

    private byte[] workbook(Actor actor, List<String> ids, Consumer<XSSFWorkbook> changes) throws Exception {
        var exported = http.postForEntity(INVENTORY + "/export", new HttpEntity<>(
                Map.of("mode", "SELECTED", "inventoryIds", ids), headers(actor)), byte[].class);
        assertThat(exported.getStatusCode()).isEqualTo(HttpStatus.OK);
        return editFile(exported.getBody(), changes);
    }

    private byte[] editFile(byte[] source, Consumer<XSSFWorkbook> changes) throws Exception {
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(source)); var output = new ByteArrayOutputStream()) {
            changes.accept(book);
            book.write(output);
            return output.toByteArray();
        }
    }

    private Row row(XSSFWorkbook workbook, String id) {
        return findRow(workbook.getSheet("Inventory"), id, 3);
    }

    private static Row findRow(Iterable<Row> rows, String value, int column) {
        for (Row row : rows) {
            if (row.getCell(column) != null && value.equals(row.getCell(column).toString())) {
                return row;
            }
        }
        throw new AssertionError("Missing XLSX value " + value);
    }

    private static Row copy(Row target, Row source) {
        for (int i = 0; i < source.getLastCellNum(); i++) {
            var cell = source.getCell(i);
            switch (cell.getCellType()) {
                case STRING -> target.createCell(i).setCellValue(cell.getStringCellValue());
                case NUMERIC -> target.createCell(i).setCellValue(cell.getNumericCellValue());
                default -> target.createCell(i).setBlank();
            }
        }
        return target;
    }

    private static void edit(Row row, int count, String reason) {
        row.getCell(10).setCellValue(count);
        if (reason != null) {
            row.getCell(11).setCellValue(reason);
        }
    }

    private JsonNode find(JsonNode rows, String field, int value) {
        for (JsonNode row : rows) {
            if (row.path(field).asInt() == value) {
                return row;
            }
        }
        throw new AssertionError("Missing movement " + value);
    }

    private String variant() {
        String id = UUID.randomUUID().toString();
        String product = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO products (id, name, slug, created_at, updated_at) VALUES (?, ?, ?, NOW(), NOW())",
                product, product, product);
        jdbc.update("""
                INSERT INTO product_variants (id, product_id, sku, variant_name, base_price, created_at, updated_at)
                VALUES (?, ?, ?, 'Test', 1000, NOW(), NOW())
                """, id, product, "000" + id);
        return id;
    }

    private String warehouse() {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO warehouses (id, name, code, created_at, updated_at) VALUES (?, ?, ?, NOW(), NOW())",
                id, id, id);
        return id;
    }

    private String stock(String variant, int onHand, int reserved) {
        return stock(variant, warehouse(), onHand, reserved);
    }

    private String stock(String variant, String warehouse, int onHand, int reserved) {
        String id = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO inventories (id, variant_id, warehouse_id, on_hand, reserved, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 0, NOW(), NOW())
                """, id, variant, warehouse, onHand, reserved);
        return id;
    }

    private String warehouseId(String stock) {
        return jdbc.queryForObject("SELECT warehouse_id FROM inventories WHERE id = ?", String.class, stock);
    }

    private List<Integer> balance(String id) {
        return jdbc.queryForObject("SELECT on_hand, reserved, version FROM inventories WHERE id = ?",
                (rs, row) -> List.of(rs.getInt(1), rs.getInt(2), rs.getInt(3)), id);
    }

    private int movementCount(JsonNode job) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM stock_movements WHERE reference_id = ?",
                Integer.class, job.path("batchId").asText());
    }
}
