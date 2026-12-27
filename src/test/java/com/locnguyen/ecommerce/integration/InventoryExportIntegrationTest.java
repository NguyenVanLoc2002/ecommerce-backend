package com.locnguyen.ecommerce.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.security.JwtTokenProvider;
import com.locnguyen.ecommerce.domains.inventory.dto.InventoryFilter;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryExportRepository;
import jakarta.persistence.EntityManagerFactory;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.hibernate.BaseSessionEventListener;
import org.hibernate.Session;
import com.locnguyen.ecommerce.domains.user.repository.RoleRepository;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "app.cors.allowed-origins=https://admin.example.test",
    "spring.jpa.properties.hibernate.generate_statistics=true"
})
@ActiveProfiles("test")
@Testcontainers
class InventoryExportIntegrationTest {

    private static final String INVENTORIES = "/api/v1/admin/inventories";
    private static final String ADMIN_ORIGIN = "https://admin.example.test";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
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
    }

    @Autowired private TestRestTemplate http;
    @Autowired private JwtTokenProvider tokens;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private InventoryExportRepository exportRepository;
    @Autowired private TransactionTemplate transactions;

    private String actorEmail(String role) {
        return "inventory-export-" + role.toLowerCase(java.util.Locale.ROOT) + "@example.test";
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
    void exportsExactScopesAndVersionedWorkbookUsingRealStockRows() throws Exception {
        String product = product("qc-counting");
        String firstWarehouse = warehouse("007");
        String secondWarehouse = warehouse("008");
        String deletedWarehouse = warehouse("deleted");
        jdbc.update("UPDATE warehouses SET is_deleted = TRUE WHERE id = ?", deletedWarehouse);
        String firstVariant = variant(product, "000123");
        String first = stock(firstVariant, firstWarehouse, 9, 4, 17);
        String second = stock(firstVariant, secondWarehouse, 0, 0, 0);
        String deleted = stock(firstVariant, deletedWarehouse, 50, 0, 0);
        String formulaText = stock(variant(product, "=1+1"), firstWarehouse, 7, 1, 2);
        String other = stock(variant(product("different"), "other"), secondWarehouse, 9, 0, 0);

        var listPage = http.exchange(INVENTORIES + "?keyword=qc-counting&page=1&size=1&sort=id,asc",
                HttpMethod.GET, new HttpEntity<>(headers("STAFF")), byte[].class);
        assertThat(listPage.getStatusCode()).isEqualTo(HttpStatus.OK);
        String pageTwoId = json.readTree(listPage.getBody()).path("data").path("items").get(0).path("id").asText();

        var filtered = export("ADMIN", Map.of("mode", "FILTERED", "filter", Map.of("keyword", "qc-counting")));
        try (var book = workbook(filtered, 3, 2)) {
            var data = book.getSheet("Inventory");
            assertThat(ids(book)).containsExactlyInAnyOrder(first, second, formulaText).contains(pageTwoId);
            Row firstRow = rowFor(book, first);
            Row secondRow = rowFor(book, second);
            assertThat(firstRow.getCell(2).getCellType()).isEqualTo(CellType.STRING);
            assertThat(firstRow.getCell(2).getStringCellValue()).isEqualTo("000123");
            assertThat(firstRow.getCell(2).getCellStyle().getDataFormatString()).isEqualTo("@");
            assertThat(secondRow.getCell(2).getStringCellValue()).isEqualTo("000123");
            assertThat(firstRow.getCell(0).getStringCellValue()).isEqualTo("007");
            assertThat(firstRow.getCell(5).getStringCellValue()).isEqualTo(firstWarehouse);
            assertThat(secondRow.getCell(5).getStringCellValue()).isEqualTo(secondWarehouse);
            assertThat(firstRow.getCell(6).getNumericCellValue()).isEqualTo(9);
            assertThat(firstRow.getCell(7).getNumericCellValue()).isEqualTo(4);
            assertThat(firstRow.getCell(8).getNumericCellValue()).isEqualTo(5);
            assertThat(firstRow.getCell(9).getStringCellValue()).isEqualTo("17");
            assertThat(secondRow.getCell(6).getNumericCellValue()).isZero();
            assertThat(firstRow.getCell(10).getCellType()).isEqualTo(CellType.BLANK);
            assertThat(firstRow.getCell(11).getCellType()).isEqualTo(CellType.BLANK);
            assertThat(rowFor(book, formulaText).getCell(2).getStringCellValue()).isEqualTo("=1+1");
            assertThat(data.getRow(0).getCell(10).getStringCellValue()).isEqualTo("counted_on_hand");
            secondRow.getCell(10).setCellValue(0);
            try (var bytes = new ByteArrayOutputStream()) {
                book.write(bytes);
                try (var reopened = new XSSFWorkbook(new ByteArrayInputStream(bytes.toByteArray()))) {
                    assertThat(rowFor(reopened, second).getCell(10).getCellType()).isEqualTo(CellType.NUMERIC);
                    assertThat(rowFor(reopened, second).getCell(10).getNumericCellValue()).isZero();
                    assertThat(rowFor(reopened, first).getCell(10).getCellType()).isEqualTo(CellType.BLANK);
                }
            }
        }

        try (var book = workbook(export("SUPER_ADMIN", Map.of("mode", "ALL")), 4, 2)) {
            assertThat(ids(book)).containsExactlyInAnyOrder(first, second, formulaText, other);
        }

        try (var book = workbook(export("ADMIN", Map.of("mode", "SELECTED",
                "inventoryIds", List.of(second, formulaText, second))), 2, 2)) {
            assertThat(ids(book)).containsExactlyInAnyOrder(second, formulaText);
        }
        assertError(export("ADMIN", Map.of("mode", "SELECTED", "inventoryIds", List.of(first, deleted))),
                HttpStatus.NOT_FOUND, "INVENTORY_NOT_FOUND");

        try (var book = workbook(export("ADMIN", Map.of("mode", "FILTERED",
                "filter", Map.of("warehouseId", firstWarehouse, "sku", "000", "lowStock", true))), 1, 1)) {
            assertThat(ids(book)).containsExactly(first);
        }
        assertThat(jdbc.queryForObject("SELECT version FROM inventories WHERE id = ?", Long.class, first))
                .isEqualTo(17L);
    }

    @Test
    void enforcesAuthorizationAndValidatesModesBeforeExport() throws Exception {
        var all = Map.of("mode", "ALL");
        assertError(export(null, all), HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
        assertError(export("CUSTOMER", all), HttpStatus.FORBIDDEN, "FORBIDDEN");
        assertError(export("STAFF", all), HttpStatus.FORBIDDEN, "FORBIDDEN");
        assertError(export("STAFF", Map.of("mode", "FILTERED", "filter", Map.of("warehouseId", UUID.randomUUID()))),
                HttpStatus.FORBIDDEN, "FORBIDDEN");
        assertError(export("STAFF", Map.of("mode", "SELECTED", "inventoryIds", List.of(UUID.randomUUID()))),
                HttpStatus.FORBIDDEN, "FORBIDDEN");
        assertError(export("ADMIN", Map.of("mode", "SELECTED", "inventoryIds", List.of())),
                HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertError(export("ADMIN", Map.of("mode", "TEMPLATE", "filter", Map.of())),
                HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertError(export("ADMIN", Map.of("mode", "FILTERED", "filter", Map.of("variantStatus", "typo"))),
                HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertError(export("ADMIN", Map.of("mode", 0)), HttpStatus.BAD_REQUEST, "BAD_REQUEST");

        try (var book = workbook(export("ADMIN", Map.of("mode", "TEMPLATE")), 0, 0)) {
            assertThat(book.getSheet("Inventory").getLastRowNum()).isZero();
            assertThat(book.getSheet("Inventory").getColumnStyle(2).getDataFormatString()).isEqualTo("@");
        }
        try (var book = workbook(export("ADMIN", Map.of("mode", "FILTERED",
                "filter", Map.of("warehouseId", UUID.randomUUID()))), 0, 0)) {
            assertThat(ids(book)).isEmpty();
        }
    }

    @Test
    void exportReadsCommittedValuesWhileAnotherTransactionHoldsTheStockRow() throws Exception {
        String product = product("export-concurrency");
        String warehouse = warehouse("concurrency");
        String id = stock(variant(product, "concurrent-item"), warehouse, 10, 3, 4);
        var selected = Map.of("mode", "SELECTED", "inventoryIds", List.of(id));

        var oldSnapshot = transactions.execute(status -> {
            jdbc.update("UPDATE inventories SET on_hand = 13, reserved = 4, version = 5 WHERE id = ?", id);
            return export("ADMIN", selected);
        });
        try (var book = workbook(oldSnapshot, 1, 1)) {
            var row = rowFor(book, id);
            assertThat(row.getCell(6).getNumericCellValue()).isEqualTo(10);
            assertThat(row.getCell(7).getNumericCellValue()).isEqualTo(3);
            assertThat(row.getCell(8).getNumericCellValue()).isEqualTo(7);
            assertThat(row.getCell(9).getStringCellValue()).isEqualTo("4");
        }
        try (var book = workbook(export("ADMIN", selected), 1, 1)) {
            var row = rowFor(book, id);
            assertThat(row.getCell(6).getNumericCellValue()).isEqualTo(13);
            assertThat(row.getCell(7).getNumericCellValue()).isEqualTo(4);
            assertThat(row.getCell(8).getNumericCellValue()).isEqualTo(9);
            assertThat(row.getCell(9).getStringCellValue()).isEqualTo("5");
        }
        jdbc.update("DELETE FROM inventories WHERE id = ?", id);
    }

    @Test
    void measuresBoundedXlsxAtTenThousandRowsAcrossTwoWarehouses() throws Exception {
        String product = product("export-volume");
        String firstWarehouse = warehouse("volume-east");
        String secondWarehouse = warehouse("volume-west");
        jdbc.update("""
                INSERT INTO product_variants (id, product_id, sku, variant_name, base_price, created_at, updated_at)
                SELECT UUID(), ?, CONCAT('00', LPAD(seq, 8, '0')), CONCAT('Variant ', seq), 10000, NOW(), NOW()
                FROM seq_1_to_5000
                """, product);
        jdbc.update("""
                INSERT INTO inventories (id, variant_id, warehouse_id, on_hand, reserved, created_at, updated_at)
                SELECT UUID(), v.id, w.id, 54, 7, NOW(), NOW()
                FROM product_variants v CROSS JOIN warehouses w
                WHERE v.product_id = ? AND w.id IN (?, ?)
                """, product, firstWarehouse, secondWarehouse);
        var filter = Map.of("mode", "FILTERED", "filter", Map.of("productId", product));
        try {
            // Measure projection SQL in its own session. HTTP authorization and scheduled jobs
            // also execute SQL, so a global Hibernate counter cannot identify export N+1s.
            var statementCount = new AtomicInteger();
            transactions.executeWithoutResult(status -> {
                var entityManager = EntityManagerFactoryUtils.getTransactionalEntityManager(entityManagerFactory);
                var session = java.util.Objects.requireNonNull(entityManager).unwrap(Session.class);
                session.addEventListeners(new BaseSessionEventListener() {
                    @Override
                    public void jdbcPrepareStatementStart() {
                        statementCount.incrementAndGet();
                    }
                });
                var projectionFilter = new InventoryFilter();
                projectionFilter.setProductId(UUID.fromString(product));
                assertThat(exportRepository.findRows(projectionFilter, Set.of(), 10_001)).hasSize(10_000);
            });
            assertThat(statementCount.get()).isEqualTo(1);
            for (int attempt = 1; attempt <= 3; attempt++) {
                long start = System.nanoTime();
                var response = export("ADMIN", filter);
                long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                try (var book = workbook(response, 10_000, 2)) {
                    var data = book.getSheet("Inventory");
                    assertThat(data.getLastRowNum()).isEqualTo(10_000);
                    assertThat(ids(book)).doesNotHaveDuplicates();
                    assertThat(data.getRow(10_000).getCell(8).getNumericCellValue()).isEqualTo(47);
                }
                System.out.printf("Inventory XLSX 10000 rows run %d: %d ms, %d bytes%n",
                        attempt, elapsed, response.getBody().length);
            }
            stock(variant(product, "volume-over-limit"), firstWarehouse, 8, 0, 0);
            assertError(export("ADMIN", filter), HttpStatus.UNPROCESSABLE_ENTITY, "INVENTORY_EXPORT_LIMIT_EXCEEDED");
        } finally {
            jdbc.update("DELETE FROM inventories WHERE warehouse_id IN (?, ?)", firstWarehouse, secondWarehouse);
            jdbc.update("DELETE FROM product_variants WHERE product_id = ?", product);
            jdbc.update("DELETE FROM warehouses WHERE id IN (?, ?)", firstWarehouse, secondWarehouse);
            jdbc.update("DELETE FROM products WHERE id = ?", product);
        }
    }

    private HttpHeaders headers(String role) {
        var headers = new HttpHeaders();
        headers.setOrigin(ADMIN_ORIGIN);
        if (role != null) {
            headers.setBearerAuth(tokens.generateAccessToken(actorEmail(role), List.of(role)));
        }
        return headers;
    }

    private ResponseEntity<byte[]> export(String role, Map<String, ?> payload) {
        return http.postForEntity(INVENTORIES + "/export", new HttpEntity<>(payload, headers(role)), byte[].class);
    }

    private XSSFWorkbook workbook(ResponseEntity<byte[]> response, int rows, int warehouses) throws IOException {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType().toString()).isEqualTo(XLSX);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        assertThat(response.getHeaders().getFirst("X-Inventory-Row-Count")).isEqualTo(Integer.toString(rows));
        assertThat(response.getHeaders().getFirst("X-Inventory-Warehouse-Count")).isEqualTo(Integer.toString(warehouses));
        assertThat(response.getHeaders().getAccessControlExposeHeaders())
                .contains("Content-Disposition", "X-Inventory-Row-Count", "X-Inventory-Warehouse-Count");
        var book = new XSSFWorkbook(new ByteArrayInputStream(response.getBody()));
        var instructions = book.getSheet("Instructions");
        assertThat(instructions.getRow(0).getCell(1).getStringCellValue()).isEqualTo("1");
        var batchCode = UUID.fromString(instructions.getRow(1).getCell(1).getStringCellValue());
        assertThat(response.getHeaders().getContentDisposition().getFilename())
                .isEqualTo("inventory-count-" + batchCode + ".xlsx");
        return book;
    }

    private void assertError(ResponseEntity<byte[]> response, HttpStatus status, String code) throws IOException {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getHeaders().containsKey(HttpHeaders.CONTENT_DISPOSITION)).isFalse();
        assertThat(json.readTree(response.getBody()).path("code").asText()).isEqualTo(code);
    }

    private static List<String> ids(XSSFWorkbook book) {
        var sheet = book.getSheet("Inventory");
        return IntStream.rangeClosed(1, sheet.getLastRowNum())
                .mapToObj(index -> sheet.getRow(index).getCell(3).getStringCellValue()).toList();
    }

    private static Row rowFor(XSSFWorkbook book, String id) {
        return book.getSheet("Inventory").getRow(ids(book).indexOf(id) + 1);
    }

    private String product(String name) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO products (id, name, slug, created_at, updated_at) VALUES (?, ?, ?, NOW(), NOW())",
                id, name, name);
        return id;
    }

    private String warehouse(String code) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO warehouses (id, name, code, created_at, updated_at) VALUES (?, ?, ?, NOW(), NOW())",
                id, "Warehouse " + code, code);
        return id;
    }

    private String variant(String product, String sku) {
        String id = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO product_variants (id, product_id, sku, variant_name, base_price, created_at, updated_at)
                VALUES (?, ?, ?, ?, 10000, NOW(), NOW())
                """, id, product, sku, sku);
        return id;
    }

    private String stock(String variant, String warehouse, int onHand, int reserved, long version) {
        String id = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO inventories (id, variant_id, warehouse_id, on_hand, reserved, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, NOW(), NOW())
                """, id, variant, warehouse, onHand, reserved, version);
        return id;
    }
}
