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
class ShippingPolicyPublicationOffIntegrationTest {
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
        // Explicitly exercise publication OFF with real HTTP authentication.
        registry.add("app.shipping.policy.publication-enabled", () -> "false");
        registry.add("app.shipping.policy.editors", () -> EDITOR + "," + PUBLISHER);
        registry.add("app.shipping.policy.publishers", () -> EDITOR + "," + PUBLISHER);
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    private final HttpClient http = HttpClient.newHttpClient();
    private String editor;

    @BeforeEach
    void prepare() throws Exception {
        jdbc.update("DELETE FROM shipping_policy_history");
        jdbc.update("DELETE FROM shipping_policy_versions");
        editor = fixture(EDITOR, "ADMIN");
    }

    @Test
    void publicationOffDoesNotPreventWriteOnlyArchiveOrRevealDraftContent() throws Exception {
        String root = fixture(UUID.randomUUID(), "SUPER_ADMIN");
        String reader = fixture(UUID.randomUUID(), "ADMIN");
        denyRead(root, EDITOR, "DENY");
        String secret = "Private OFF fixture " + UUID.randomUUID();
        var payload = Map.<String,Object>of("title", secret, "content", secret, "effectiveFrom", Instant.now().toString());
        noLeak(403, send("GET", POLICY + "/capabilities", editor, null), secret);
        var created = receipt(send("POST", POLICY, editor, payload), 1, "DRAFT", secret);
        String path = POLICY + "/" + created.path("version").asLong();
        noLeak(409, send("POST", path + "/publish", editor, Map.of("revision", 1)), secret);
        noLeak(404, send("GET", "/api/v1/policies/shipping", null, null), secret);
        receipt(send("POST", path + "/archive", editor, Map.of("revision", 1)), 2, "ARCHIVED", secret);
        var stored = expect(200, send("GET", path, reader, null)).path("data");
        assertThat(stored.path("content").asText()).isEqualTo(secret);
        assertThat(stored.path("status").asText()).isEqualTo("ARCHIVED");
        assertThat(expect(200, send("GET", path + "/history", reader, null)).at("/data/items").size()).isEqualTo(2);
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
