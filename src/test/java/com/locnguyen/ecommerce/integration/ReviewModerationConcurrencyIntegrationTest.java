package com.locnguyen.ecommerce.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.address=127.0.0.1")
@ActiveProfiles("test")
@Testcontainers
class ReviewModerationConcurrencyIntegrationTest {

    private static final String PASSWORD = "ReviewFixture123";
    private static final Duration TIMEOUT = Duration.ofSeconds(20);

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
        registry.add("app.jwt.secret", () -> "isolated-review-integration-signing-key".repeat(2));
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    private final HttpClient http = HttpClient.newHttpClient();

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void concurrentModerationsCommitOneOutcomeAndItsSideEffects(boolean secondUsesLegacyEndpoint) throws Exception {
        String firstEmail = user("ADMIN");
        String secondEmail = user(secondUsesLegacyEndpoint ? "ADMIN" : "STAFF");
        String firstToken = login(firstEmail);
        String secondToken = login(secondEmail);
        String id = review();
        String canonical = "/api/v1/admin/reviews/" + id + "/status";
        String secondPath = secondUsesLegacyEndpoint ? "/api/v1/reviews/" + id + "/moderate" : canonical;
        String secondField = secondUsesLegacyEndpoint ? "action" : "status";

        // Delay the first UPDATE so the second request reaches the state transition during the same transaction.
        jdbc.execute("CREATE TRIGGER slow_review_update BEFORE UPDATE ON reviews FOR EACH ROW DO SLEEP(0.4)");
        HttpResponse<String> approve;
        HttpResponse<String> reject;
        try {
            var approved = patch(canonical, firstToken, Map.of("status", "APPROVED"));
            var rejected = patch(secondPath, secondToken, Map.of(secondField, "REJECTED", "adminNote", "QA reason"));
            CompletableFuture.allOf(approved, rejected).get(25, TimeUnit.SECONDS);
            approve = approved.join();
            reject = rejected.join();
        } finally {
            jdbc.execute("DROP TRIGGER slow_review_update");
        }
        assertThat(new int[]{approve.statusCode(), reject.statusCode()}).containsExactlyInAnyOrder(200, 409);

        boolean approved = approve.statusCode() == 200;
        JsonNode conflict = json.readTree((approved ? reject : approve).body());
        JsonNode success = json.readTree((approved ? approve : reject).body());
        String winningStatus = approved ? "APPROVED" : "REJECTED";
        String expectedEvent = "REVIEW_" + winningStatus;
        assertThat(conflict.path("code").asText()).isEqualTo("REVIEW_ALREADY_MODERATED");
        assertThat(success.path("data").path("status").asText()).isEqualTo(winningStatus);
        assertThat(jdbc.queryForObject("SELECT status FROM reviews WHERE id=?", String.class, id))
                .isEqualTo(winningStatus);
        assertThat(jdbc.queryForList(
                "SELECT action FROM audit_logs WHERE entity_type='REVIEW' AND entity_id=?", String.class, id))
                .containsExactly(expectedEvent);
        assertThat(jdbc.queryForList(
                "SELECT type FROM notifications WHERE reference_type='REVIEW' AND reference_id=?", String.class, id))
                .containsExactly(expectedEvent);
    }

    private CompletableFuture<HttpResponse<String>> patch(String path, String token, Map<String, String> body)
            throws Exception {
        return http.sendAsync(request(path).header("Authorization", "Bearer " + token)
                .method("PATCH", HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private String login(String email) throws Exception {
        var response = http.send(request("/api/v1/auth/login")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of(
                        "email", email, "password", PASSWORD))))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body()).path("data").path("tokens").path("accessToken").asText();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(TIMEOUT).header("Content-Type", "application/json");
    }

    private String user(String role) {
        String id = UUID.randomUUID().toString();
        String email = id + "@example.test";
        jdbc.update("""
                INSERT INTO users(id,email,password_hash,first_name,last_name,created_at,updated_at)
                VALUES (?,?,?,'Review','Fixture',NOW(),NOW())
                """, id, email, encoder.encode(PASSWORD));
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name=?", id, role);
        return email;
    }

    private String review() {
        String customerEmail = user("CUSTOMER");
        String customer = UUID.randomUUID().toString();
        String product = UUID.randomUUID().toString();
        String variant = UUID.randomUUID().toString();
        String order = UUID.randomUUID().toString();
        String item = UUID.randomUUID().toString();
        String review = UUID.randomUUID().toString();

        jdbc.update("""
                INSERT INTO customers(id,user_id,created_at,updated_at)
                SELECT ?,id,NOW(),NOW() FROM users WHERE email=?
                """, customer, customerEmail);
        jdbc.update("""
                INSERT INTO products(id,name,slug,created_at,updated_at) VALUES (?,'Product',?,NOW(),NOW())
                """, product, "review-" + product);
        jdbc.update("""
                INSERT INTO product_variants(id,product_id,sku,variant_name,base_price,created_at,updated_at)
                VALUES (?,?,?,'Variant',100,NOW(),NOW())
                """, variant, product, variant);
        jdbc.update("""
                INSERT INTO orders(id,customer_id,order_code,status,receiver_name,receiver_phone,shipping_street,
                    shipping_ward,shipping_district,shipping_city,sub_total,total_amount,created_at,updated_at)
                VALUES (?,?,?,'COMPLETED','Fixture','0900000000','Street','Ward','District','City',100,100,NOW(),NOW())
                """, order, customer, order);
        jdbc.update("""
                INSERT INTO order_items(id,order_id,variant_id,product_name,variant_name,sku,
                    unit_price,quantity,line_total,created_at,updated_at)
                VALUES (?,?,?,'Product','Variant',?,100,1,100,NOW(),NOW())
                """, item, order, variant, variant);
        jdbc.update("""
                INSERT INTO reviews(id,customer_id,product_id,variant_id,order_item_id,rating,created_at,updated_at)
                VALUES (?,?,?,?,?,4,NOW(),NOW())
                """, review, customer, product, variant, item);
        return review;
    }
}
