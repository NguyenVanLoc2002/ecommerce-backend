package com.locnguyen.ecommerce.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.address=127.0.0.1")
@ActiveProfiles("test")
@Testcontainers
class ShippingPolicyAuthorizationIntegrationTest {
    private static final UUID EDITOR = UUID.randomUUID();
    private static final UUID PUBLISHER = UUID.randomUUID();
    private static final String POLICY = "/api/v1/admin/policies/shipping";
    private static final String USERS = "/api/v1/admin/users/";
    private static final String CODE = "shipping.policy.read";
    private static final String PASSWORD = "PolicyFixture123!";

    @Container static final MariaDBContainer<?> DB = new MariaDBContainer<>("mariadb:11.4");
    @Container static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("app.jwt.secret", () -> "isolated-shipping-policy-fixture-secret".repeat(2));
        // Flag ON only in this isolated test to exercise actual publication.
        registry.add("app.shipping.policy.publication-enabled", () -> "true");
        registry.add("app.shipping.policy.editors", () -> EDITOR + "," + PUBLISHER);
        registry.add("app.shipping.policy.publishers", () -> EDITOR + "," + PUBLISHER);
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    private final HttpClient http = HttpClient.newHttpClient();
    private String editor;
    private String publisher;

    @BeforeEach
    void prepare() throws Exception {
        jdbc.update("DELETE FROM shipping_policy_history");
        jdbc.update("DELETE FROM shipping_policy_versions");
        editor = fixture(EDITOR, "ADMIN");
        publisher = fixture(PUBLISHER, "ADMIN");
    }

    @Test
    void staffReadGrantIsPerAccountAndRevokesWithoutNewLogin() throws Exception {
        UUID staffId = UUID.randomUUID(), otherId = UUID.randomUUID();
        String staff = fixture(staffId, "STAFF"), other = fixture(otherId, "STAFF");
        UUID rootId = UUID.randomUUID();
        String root = fixture(rootId, "SUPER_ADMIN"), admin = fixture(UUID.randomUUID(), "ADMIN");
        String customer = fixture(UUID.randomUUID(), "CUSTOMER");
        long version = create(editor).path("version").asLong();
        expect(403, send("GET", POLICY, staff, null));
        expect(403, send("GET", POLICY, other, null));
        expect(403, send("GET", POLICY, customer, null));
        var adminRead = expect(200, send("GET", POLICY + "/capabilities", admin, null)).path("data");
        assertThat(adminRead.path("canRead").asBoolean()).isTrue();
        assertThat(adminRead.path("canEdit").asBoolean()).isFalse();
        assertThat(adminRead.path("canPublish").asBoolean()).isFalse();

        String permissionPath = USERS + staffId + "/permissions";
        var snapshot = expect(200, send("GET", permissionPath, root, null)).path("data");
        String revision = snapshot.path("version").asText();
        Map<String,Object> grant = override("GLOBAL", "", "ALLOW", revision);
        expect(403, send("PUT", permissionPath + "/" + CODE + "/override", admin, grant));
        expect(403, send("PUT", permissionPath + "/" + CODE + "/override", root,
                override("WAREHOUSE", UUID.randomUUID().toString(), "ALLOW", revision)));
        var role = expect(200, send("GET", "/api/v1/admin/roles/STAFF/permissions", root, null)).path("data");
        expect(403, send("PUT", "/api/v1/admin/roles/STAFF/permissions/" + CODE, root,
                Map.of("granted", true, "version", role.path("version").asText(), "reason", "No role-wide policy read")));
        assertThat(expect(200, send("GET", "/api/v1/admin/roles/STAFF/permissions", root, null)).path("data")).isEqualTo(role);
        assertThat(expect(200, send("GET", permissionPath, root, null)).path("data")).isEqualTo(snapshot);

        var allowed = expect(200, send("PUT", permissionPath + "/" + CODE + "/override", root, grant)).path("data");
        var cap = expect(200, send("GET", POLICY + "/capabilities", staff, null)).path("data");
        assertThat(cap.path("canRead").asBoolean()).isTrue();
        assertThat(cap.path("canEdit").asBoolean()).isFalse();
        assertThat(cap.path("canPublish").asBoolean()).isFalse();
        expect(200, send("GET", POLICY, staff, null));
        assertThat(expect(200, send("GET", POLICY + "/" + version, staff, null)).at("/data/canPublishRevision").asBoolean()).isFalse();
        expect(200, send("GET", POLICY + "/" + version + "/history", staff, null));
        expect(403, send("POST", POLICY, staff, draft()));
        expect(403, send("PUT", POLICY + "/" + version, staff, Map.of("revision", 1, "draft", draft())));
        expect(403, send("POST", POLICY + "/" + version + "/publish", staff, Map.of("revision", 1)));
        expect(403, send("POST", POLICY + "/" + version + "/archive", staff, Map.of("revision", 1)));
        expect(403, send("GET", POLICY, other, null));

        expect(200, send("PUT", permissionPath + "/" + CODE + "/override", root,
                override("GLOBAL", "", "INHERIT", allowed.path("version").asText())));
        expect(403, send("GET", POLICY, staff, null));
        expect(403, send("GET", POLICY + "/capabilities", staff, null));
        expect(403, send("GET", POLICY + "/" + version, staff, null));
        expect(403, send("GET", POLICY + "/" + version + "/history", staff, null));
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='STAFF_PERMISSION_OVERRIDE_CHANGED'
                  AND actor=? AND JSON_UNQUOTE(JSON_EXTRACT(details, '$.actorId'))=?
                """, Long.class, staffId.toString(), rootId + "@policy.example.test", rootId.toString())).isEqualTo(2L);
    }

    @Test
    void makerCheckerUsesExactRevisionAndAtomicConcurrentEditPublish() throws Exception {
        var created = create(editor);
        long version = created.path("version").asLong();
        String path = POLICY + "/" + version;
        assertThat(created.path("canPublishRevision").asBoolean()).isFalse();
        assertThat(expect(200, send("GET", path, publisher, null)).at("/data/canPublishRevision").asBoolean()).isTrue();
        expect(403, send("POST", path + "/publish", editor, Map.of("revision", 1)));
        assertThat(historyCount(version)).isEqualTo(1L);
        var edited = expect(200, send("PUT", path, publisher, Map.of("revision", 1, "draft", draft()))).path("data");
        assertThat(edited.path("revision").asInt()).isEqualTo(2);
        expect(409, send("POST", path + "/publish", publisher, Map.of("revision", 1)));
        expect(403, send("POST", path + "/publish", publisher, Map.of("revision", 2)));
        assertThat(historyCount(version)).isEqualTo(2L);

        jdbc.execute("CREATE TRIGGER f11_delay_update BEFORE UPDATE ON shipping_policy_versions FOR EACH ROW DO SLEEP(0.4)");
        try {
            var edit = http.sendAsync(request("PUT", path, publisher, Map.of("revision", 2, "draft", draft())), HttpResponse.BodyHandlers.ofString());
            var publish = http.sendAsync(request("POST", path + "/publish", editor, Map.of("revision", 2)), HttpResponse.BodyHandlers.ofString());
            CompletableFuture.allOf(edit, publish).get(25, TimeUnit.SECONDS);
            assertThat(new int[]{edit.join().statusCode(), publish.join().statusCode()}).containsExactlyInAnyOrder(200, 409);
            assertThat(historyCount(version)).isEqualTo(3L);
            assertThat(jdbc.queryForObject("SELECT actor FROM shipping_policy_history WHERE version=? AND revision=3", String.class, version))
                    .isEqualTo(edit.join().statusCode() == 200 ? PUBLISHER.toString() : EDITOR.toString());
        } finally {
            jdbc.execute("DROP TRIGGER f11_delay_update");
        }
    }

    @Test
    void failureWritingHistoryRollsBackPublication() throws Exception {
        long version = create(editor).path("version").asLong();
        jdbc.execute("""
                CREATE TRIGGER f11_reject_history BEFORE INSERT ON shipping_policy_history FOR EACH ROW
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Isolated F11 history rollback'
                """);
        try {
            var response = send("POST", POLICY + "/" + version + "/publish", publisher, Map.of("revision", 1));
            assertThat(response.statusCode()).isGreaterThanOrEqualTo(400);
        } finally {
            jdbc.execute("DROP TRIGGER f11_reject_history");
        }
        assertThat(jdbc.queryForObject("SELECT status FROM shipping_policy_versions WHERE version=?", String.class, version)).isEqualTo("DRAFT");
        assertThat(jdbc.queryForObject("SELECT revision FROM shipping_policy_versions WHERE version=?", Integer.class, version)).isEqualTo(1);
        assertThat(historyCount(version)).isEqualTo(1L);
        var published = expect(200, send("POST", POLICY + "/" + version + "/publish", publisher, Map.of("revision", 1))).path("data");
        assertThat(published.path("status").asText()).isEqualTo("PUBLISHED");
        assertThat(published.path("publishedBy").asText()).isEqualTo(PUBLISHER.toString());
        assertThat(expect(200, send("GET", "/api/v1/policies/shipping", null, null)).path("data").path("version").asLong()).isEqualTo(version);
    }

    @Test
    void readDeniedWritersReceiveOnlyReceiptAcrossCreateEditPublishArchive() throws Exception {
        String root = fixture(UUID.randomUUID(), "SUPER_ADMIN");
        String reader = fixture(UUID.randomUUID(), "ADMIN");
        String secret = "F11 private draft " + UUID.randomUUID();
        var privateDraft = Map.<String,Object>of("title", secret, "content", secret + " content",
                "effectiveFrom", Instant.now().minusSeconds(60).toString());
        // Both already-open ADMIN sessions had successful read preflight, then lose read only.
        assertThat(expect(200, send("GET", POLICY + "/capabilities", editor, null)).at("/data/canRead").asBoolean()).isTrue();
        assertThat(expect(200, send("GET", POLICY + "/capabilities", publisher, null)).at("/data/canRead").asBoolean()).isTrue();
        // Both retain write and both allowlists.
        denyRead(root, EDITOR, "DENY");
        denyRead(root, PUBLISHER, "DENY");
        try {
            for (String writer : java.util.List.of(editor, publisher)) {
                var grants = expect(200, send("GET", "/api/v1/admin/permissions/me", writer, null)).path("data").path("permissions");
                assertThat(findPermission(grants, "shipping.policy.write").path("allowed").asBoolean()).isTrue();
                assertThat(findPermission(grants, CODE).path("allowed").asBoolean()).isFalse();
                noLeak(403, send("GET", POLICY, writer, null), secret);
                noLeak(403, send("GET", POLICY + "/capabilities", writer, null), secret);
            }
            var created = receipt(send("POST", POLICY, editor, privateDraft), 1, "DRAFT", secret);
            long version = created.path("version").asLong();
            String path = POLICY + "/" + version;
            for (String writer : java.util.List.of(editor, publisher)) {
                noLeak(403, send("GET", path, writer, null), secret);
                noLeak(403, send("GET", path + "/history", writer, null), secret);
            }
            var readback = expect(200, send("GET", path, reader, null)).path("data");
            assertThat(readback.path("title").asText()).isEqualTo(secret);
            assertThat(readback.path("content").asText()).isEqualTo(secret + " content");
            assertThat(receipt(send("PUT", path, editor, Map.of("revision", 1, "draft", privateDraft)),
                    2, "DRAFT", secret).path("version").asLong()).isEqualTo(version);
            noLeak(409, send("PUT", path, editor, Map.of("revision", 1, "draft", privateDraft)), secret);
            noLeak(409, send("POST", path + "/publish", editor, Map.of("revision", 1)), secret);
            noLeak(403, send("POST", path + "/publish", editor, Map.of("revision", 2)), secret);
            assertThat(historyCount(version)).isEqualTo(2L);
            assertThat(receipt(send("POST", path + "/publish", publisher, Map.of("revision", 2)),
                    3, "PUBLISHED", secret).path("version").asLong()).isEqualTo(version);
            assertThat(receipt(send("POST", path + "/archive", publisher, Map.of("revision", 3)),
                    4, "ARCHIVED", secret).path("version").asLong()).isEqualTo(version);
            noLeak(409, send("POST", path + "/archive", publisher, Map.of("revision", 3)), secret);
            assertThat(historyCount(version)).isEqualTo(4L);
            assertThat(expect(200, send("GET", path, reader, null)).at("/data/content").asText()).isEqualTo(secret + " content");
            assertThat(expect(200, send("GET", path + "/history", reader, null)).at("/data/items").size()).isEqualTo(4);
        } finally {
            denyRead(root, EDITOR, "INHERIT");
            denyRead(root, PUBLISHER, "INHERIT");
        }
        // Same existing session sees full mutation response once read is restored.
        assertThat(create(editor).path("title").asText()).isEqualTo("F11 fixture");
    }

    private static JsonNode findPermission(JsonNode permissions, String code) {
        for (JsonNode permission : permissions) {
            if (permission.path("code").asText().equals(code)) return permission;
        }
        throw new AssertionError("Missing permission " + code);
    }

    private void denyRead(String root, UUID actor, String mode) throws Exception {
        String path = USERS + actor + "/permissions";
        String version = expect(200, send("GET", path, root, null)).at("/data/version").asText();
        expect(200, send("PUT", path + "/" + CODE + "/override", root, override("GLOBAL", "", mode, version)));
    }

    private JsonNode receipt(HttpResponse<String> response, int revision, String status, String secret) throws Exception {
        JsonNode result = noLeak(200, response, secret).path("data");
        var fields = new java.util.HashSet<String>();
        result.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("version", "revision", "status");
        assertThat(result.path("revision").asInt()).isEqualTo(revision);
        assertThat(result.path("status").asText()).isEqualTo(status);
        assertThat(result.path("version").asLong()).isPositive();
        return result;
    }

    private JsonNode noLeak(int status, HttpResponse<String> response, String secret) throws Exception {
        var result = expect(status, response);
        assertThat(response.body()).doesNotContain(secret);
        if (status >= 400) {
            assertThat(result.path("data").isMissingNode() || result.path("data").isNull()).isTrue();
        }
        return result;
    }

    private long historyCount(long version) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM shipping_policy_history WHERE version=?", Long.class, version);
    }

    private JsonNode create(String token) throws Exception {
        return expect(200, send("POST", POLICY, token, draft())).path("data");
    }

    private Map<String,Object> draft() {
        return Map.of("title", "F11 fixture", "content", "Only isolated synthetic policy", "effectiveFrom", Instant.now().minusSeconds(60).toString());
    }

    private Map<String,Object> override(String type, String key, String mode, String revision) {
        return Map.of("scope", Map.of("type", type, "key", key), "mode", mode, "version", revision,
                "reason", "F11 fixture permission review");
    }

    private String fixture(UUID id, String role) throws Exception {
        String email = id + "@policy.example.test";
        jdbc.update("""
                INSERT IGNORE INTO users(id,email,password_hash,first_name,last_name,created_at,updated_at)
                VALUES (?,?,?,'Policy','Fixture',NOW(),NOW())
                """, id.toString(), email, encoder.encode(PASSWORD));
        jdbc.update("INSERT IGNORE INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name=?", id.toString(), role);
        if ("CUSTOMER".equals(role)) {
            jdbc.update("INSERT IGNORE INTO customers(id,user_id,created_at,updated_at) VALUES(?,?,NOW(),NOW())",
                    UUID.randomUUID().toString(), id.toString());
        }
        return expect(200, send("POST", "/api/v1/auth/login", null, Map.of("email", email, "password", PASSWORD)))
                .at("/data/tokens/accessToken").asText();
    }

    private HttpResponse<String> send(String method, String path, String token, Map<String,Object> body) throws Exception {
        return http.send(request(method, path, token, body), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(String method, String path, String token, Map<String,Object> body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json");
        if (token != null) builder.header("Authorization", "Bearer " + token);
        return builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
    }

    private JsonNode expect(int status, HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).as("HTTP status for %s", response.uri()).isEqualTo(status);
        return json.readTree(response.body());
    }
}
