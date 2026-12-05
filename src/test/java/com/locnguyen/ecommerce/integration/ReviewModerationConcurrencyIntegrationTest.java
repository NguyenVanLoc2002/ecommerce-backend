package com.locnguyen.ecommerce.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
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
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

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
        properties = {"server.address=127.0.0.1", "spring.jpa.open-in-view=false"})
@ActiveProfiles("test")
@Testcontainers
class ReviewModerationConcurrencyIntegrationTest {

    private static final String PASSWORD = "ReviewFixture123";
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final String REVIEW_BUCKET = "test-review-images";
    private static final String STORAGE_USER = "review-test-user";
    private static final String STORAGE_PASSWORD = "review-test-password";

    @Container
    static final MariaDBContainer<?> DATABASE = new MariaDBContainer<>("mariadb:11.4");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);
    @Container
    static final GenericContainer<?> STORAGE = new GenericContainer<>("chrislusf/seaweedfs:3.89")
            .withCopyToContainer(Transferable.of("""
                    {"identities":[{"name":"review-tests","credentials":[{"accessKey":"%s","secretKey":"%s"}],
                    "actions":["Admin","Read","Write","List"]}]}
                    """.formatted(STORAGE_USER, STORAGE_PASSWORD)), "/etc/seaweedfs/s3-review.json")
            .withCommand("server", "-ip=127.0.0.1", "-ip.bind=0.0.0.0", "-s3",
                    "-s3.config=/etc/seaweedfs/s3-review.json", "-dir=/data")
            .withExposedPorts(8333)
            .waitingFor(Wait.forHttp("/").forStatusCode(403));

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("app.jwt.secret", () -> "isolated-review-integration-signing-key".repeat(2));
        registry.add("app.storage.review-images.enabled", () -> true);
        registry.add("app.storage.review-images.endpoint", ReviewModerationConcurrencyIntegrationTest::storageEndpoint);
        registry.add("app.storage.review-images.region", () -> "us-east-1");
        registry.add("app.storage.review-images.access-key-id", () -> STORAGE_USER);
        registry.add("app.storage.review-images.secret-access-key", () -> STORAGE_PASSWORD);
        registry.add("app.storage.review-images.bucket", () -> REVIEW_BUCKET);
        registry.add("app.storage.review-images.cleanup-fixed-delay-ms", () -> 500);
    }

    @BeforeAll
    static void createReviewBucket() {
        try (var client = storageClient()) {
            client.createBucket(request -> request.bucket(REVIEW_BUCKET));
        }
    }

    private static String storageEndpoint() {
        return "http://" + STORAGE.getHost() + ":" + STORAGE.getMappedPort(8333);
    }

    private static S3Client storageClient() {
        return S3Client.builder().endpointOverride(URI.create(storageEndpoint())).region(Region.US_EAST_1)
                .forcePathStyle(true).credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(STORAGE_USER, STORAGE_PASSWORD))).build();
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
        String id = fixture().reviewId();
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

    @ParameterizedTest
    @ValueSource(strings = {"APPROVED", "REJECTED"})
    void textReviewKeepsOrderOwnershipAndModerationVisibility(String decision) throws Exception {
        ReviewFixture fixture = fixture();
        String owner = login(fixture.customerEmail());
        String viewer = login(customer().email());
        String moderator = login(user("STAFF"));
        String customerPath = "/api/v1/reviews";
        String adminPath = "/api/v1/admin/reviews";
        String productPath = customerPath + "/product/" + fixture.productId();
        String detailPath = adminPath + "/" + fixture.reviewId();

        var disabled = post(customerPath + "/order-items/" + fixture.orderItemId() + "/video-uploads", owner, Map.of(
                "requestKey", UUID.randomUUID(), "filename", "test.mp4", "contentType", "video/mp4",
                "sizeBytes", 1, "sha256", "0".repeat(64)));
        assertThat(disabled.statusCode()).isEqualTo(503);
        assertThat(json.readTree(disabled.body()).path("code").asText()).isEqualTo("STORAGE_CONFIGURATION_INVALID");

        assertThat(get(productPath, null).statusCode()).isEqualTo(401);
        assertThat(getPageItems(productPath + "?status=PENDING", viewer)).isEmpty();
        assertThat(getPageItems(customerPath + "/my", viewer)).isEmpty();
        assertThat(get(detailPath, owner).statusCode()).isEqualTo(403);
        assertThat(responseData(get(detailPath, moderator), 200).path("status").asText()).isEqualTo("PENDING");

        Map<String, Object> body = Map.of(
                "orderItemId", fixture.orderItemId(), "rating", 5, "comment", "Review text only");
        var forbiddenOrder = post(customerPath, viewer, body);
        assertThat(forbiddenOrder.statusCode()).isEqualTo(404);
        assertThat(json.readTree(forbiddenOrder.body()).path("code").asText()).isEqualTo("ORDER_NOT_FOUND");
        HttpResponse<String> created = post(customerPath, owner, body);
        JsonNode review = responseData(created, 200);
        String reviewId = review.path("id").asText();
        assertThat(reviewId).isNotBlank();
        assertThat(review.path("status").asText()).isEqualTo("PENDING");
        assertThat(review.path("productImageUrl").asText()).isEqualTo("https://example.test/catalog.jpg");
        assertThat(review.path("comment").asText()).isEqualTo("Review text only");
        assertThat(review.path("mediaCount").asInt(-1)).isZero();
        assertThat(review.path("media").isArray()).isTrue();
        assertThat(review.path("media")).isEmpty();
        assertThat(getPageItems(productPath, viewer)).isEmpty();
        var duplicate = post(customerPath, owner, body);
        assertThat(duplicate.statusCode()).isEqualTo(409);
        assertThat(json.readTree(duplicate.body()).path("code").asText()).isEqualTo("REVIEW_ALREADY_EXISTS");

        var moderation = patch(adminPath + "/" + reviewId + "/status", moderator, Map.of("status", decision)).join();
        assertThat(responseData(moderation, 200).path("status").asText()).isEqualTo(decision);

        JsonNode ownReviews = getPageItems(customerPath + "/my", owner);
        assertThat(ownReviews).anySatisfy(entry -> {
            assertThat(entry.path("id").asText()).isEqualTo(reviewId);
            assertThat(entry.path("status").asText()).isEqualTo(decision);
        });
        JsonNode productReviews = getPageItems(productPath + "?status=PENDING", viewer);
        if (decision.equals("APPROVED")) {
            assertThat(productReviews).singleElement().satisfies(entry ->
                    assertThat(entry.path("id").asText()).isEqualTo(reviewId));
            String admin = login(user("ADMIN"));
            var deleted = http.send(request(customerPath + "/" + reviewId)
                    .header("Authorization", "Bearer " + admin).DELETE().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(deleted.statusCode()).isEqualTo(200);
            assertThat(getPageItems(productPath + "?includeDeleted=true", viewer)).isEmpty();
            assertThat(getPageItems(productPath + "?isDeleted=true", viewer)).isEmpty();
            assertThat(getPageItems(adminPath + "?productId=" + fixture.productId() + "&isDeleted=true", moderator))
                    .singleElement().satisfies(entry -> assertThat(entry.path("id").asText()).isEqualTo(reviewId));
        } else {
            assertThat(productReviews).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"APPROVED", "REJECTED"})
    void privateImageBytesFollowReviewVisibility(String decision) throws Exception {
        ReviewFixture fixture = fixture();
        String owner = login(fixture.customerEmail());
        String viewer = login(customer().email());
        String staff = login(user("STAFF"));
        String first = uploadedId(owner, fixture.orderItemId(), png());
        List<String> assetIds = decision.equals("APPROVED")
                ? List.of(uploadedId(owner, fixture.orderItemId(), png()), first) : List.of(first);
        var direct = HttpRequest.newBuilder(URI.create(storageEndpoint() + "/" + REVIEW_BUCKET
                + "/review-images/" + first + "/image")).timeout(TIMEOUT).GET().build();
        assertThat(http.send(direct, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);

        JsonNode created = responseData(post("/api/v1/reviews", owner,
                Map.of("orderItemId", fixture.orderItemId(), "rating", 4, "mediaAssetIds", assetIds)), 200);
        String id = created.path("id").asText();
        String adminPath = "/api/v1/admin/reviews/" + id;
        String ownerPath = "/api/v1/reviews/my/" + id;
        String storefront = "/api/v1/reviews/product/" + fixture.productId() + "/" + id;
        String storefrontImage = storefront + "/media/" + first;
        assertThat(created.path("productImageUrl").asText()).isEqualTo("https://example.test/catalog.jpg");
        assertThat(created.path("mediaCount").asInt()).isEqualTo(assetIds.size());
        assertThat(get(ownerPath, viewer).statusCode()).isEqualTo(404);
        assertThat(get(ownerPath + "/media/" + first, viewer).statusCode()).isEqualTo(404);
        assertThat(get(adminPath + "/media/" + first, owner).statusCode()).isEqualTo(403);
        assertThat(get(storefront, viewer).statusCode()).isEqualTo(404);
        assertThat(get(storefrontImage, viewer).statusCode()).isEqualTo(404);
        assertThat(get(storefrontImage, null).statusCode()).isEqualTo(401);

        JsonNode detail = responseData(get(adminPath, staff), 200);
        assertThat(detail.path("media")).extracting(image -> image.path("assetId").asText()).containsExactlyElementsOf(assetIds);
        JsonNode item = detail.path("media").get(0);
        assertThat(item.path("width").asInt()).isEqualTo(480);
        assertThat(item.path("height").asInt()).isEqualTo(240);
        assertThat(item.path("type").asText()).isEqualTo("IMAGE");
        assertThat(item.path("sizeBytes").asInt()).isPositive();
        assertThat(item.path("position").asInt(-1)).isZero();
        assertImage(item.path("url").asText(), staff, 480, 240);
        assertImage(ownerPath + "/media/" + first, owner, 480, 240);
        JsonNode list = getPageItems("/api/v1/admin/reviews?productId=" + fixture.productId(), staff);
        assertThat(list).anySatisfy(row -> {
            assertThat(row.path("id").asText()).isEqualTo(id);
            assertThat(row.path("mediaCount").asInt()).isEqualTo(assetIds.size());
            assertThat(row.has("media")).isFalse();
            assertThat(row.path("mediaPreview").path("thumbnailUrl").asText()).isEqualTo(item.path("thumbnailUrl").asText());
        });
        assertImage(item.path("thumbnailUrl").asText(), staff, 240, 120);

        assertThat(patch(adminPath + "/status", staff, Map.of("status", decision)).join().statusCode()).isEqualTo(200);
        if (decision.equals("APPROVED")) {
            assertImage(storefrontImage, viewer, 480, 240);
            assertThat(responseData(get(storefront, viewer), 200).path("mediaCount").asInt()).isEqualTo(2);
            String admin = login(user("ADMIN"));
            assertThat(http.send(request("/api/v1/reviews/" + id).header("Authorization", "Bearer " + admin)
                    .DELETE().build(), HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
            assertThat(get(storefrontImage, viewer).statusCode()).isEqualTo(404);
            assertThat(get(ownerPath + "/media/" + first, owner).statusCode()).isEqualTo(404);
            assertThat(get(adminPath + "/media/" + first, staff).statusCode()).isEqualTo(404);
        } else {
            assertThat(get(storefrontImage, viewer).statusCode()).isEqualTo(404);
            assertImage(ownerPath + "/media/" + first, owner, 480, 240);
            try (var client = storageClient()) {
                client.deleteObject(request -> request.bucket(REVIEW_BUCKET).key("review-images/" + first + "/image"));
            }
            assertThat(get(ownerPath + "/media/" + first, owner).statusCode()).isEqualTo(404);
        }
    }

    @Test
    void rejectsWrongOrderAndUnreadyImagesAtomicallyAndCleansExpiredUpload() throws Exception {
        CustomerFixture customer = customer();
        ReviewFixture fixture = fixture(customer);
        ReviewFixture otherItem = fixture(customer);
        String owner = login(customer.email());
        String other = login(customer().email());
        byte[] bytes = png();
        assertThat(upload(other, fixture.orderItemId(), bytes).statusCode()).isEqualTo(404);
        assertThat(upload(owner, fixture.orderItemId(), "interrupted".getBytes(StandardCharsets.UTF_8)).statusCode())
                .isEqualTo(422);
        String valid = uploadedId(owner, fixture.orderItemId(), bytes);
        String staged = uploadedId(owner, fixture.orderItemId(), bytes);
        jdbc.update("UPDATE review_images SET ready = false WHERE id = ?", staged);
        assertThat(post("/api/v1/reviews", owner, Map.of("orderItemId", otherItem.orderItemId(), "rating", 4,
                "mediaAssetIds", List.of(valid))).statusCode()).isEqualTo(422);
        assertThat(post("/api/v1/reviews", owner, Map.of("orderItemId", fixture.orderItemId(), "rating", 4,
                "mediaAssetIds", List.of(valid, staged))).statusCode()).isEqualTo(422);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reviews WHERE order_item_id = ?",
                Integer.class, fixture.orderItemId())).isZero();
        jdbc.update("UPDATE review_images SET expires_at = DATE_SUB(UTC_TIMESTAMP(), INTERVAL 1 HOUR) WHERE id = ?", staged);
        long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        while (System.nanoTime() < deadline && jdbc.queryForObject("SELECT COUNT(*) FROM review_images WHERE id = ?",
                Integer.class, staged) != 0) {
            Thread.sleep(100);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM review_images WHERE id = ?", Integer.class, staged)).isZero();
        try (var client = storageClient()) {
            assertThat(client.listObjectsV2(request -> request.bucket(REVIEW_BUCKET).prefix("review-images/" + staged))
                    .contents()).isEmpty();
        }
        Map<String, Object> body = Map.of("orderItemId", fixture.orderItemId(), "rating", 4, "mediaAssetIds", List.of(valid));
        var first = http.sendAsync(postRequest("/api/v1/reviews", owner, body), HttpResponse.BodyHandlers.ofString());
        var second = http.sendAsync(postRequest("/api/v1/reviews", owner, body), HttpResponse.BodyHandlers.ofString());
        CompletableFuture.allOf(first, second).get(25, TimeUnit.SECONDS);
        assertThat(List.of(first.join().statusCode(), second.join().statusCode())).containsExactlyInAnyOrder(200, 409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM review_images WHERE id = ? AND review_id IS NOT NULL",
                Integer.class, valid)).isEqualTo(1);
    }

    @Test
    void decodesJpegAndWebpAndRejectsIncorrectDeclaredType() throws Exception {
        ReviewFixture fixture = fixture();
        String owner = login(fixture.customerEmail());
        var jpeg = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 2, BufferedImage.TYPE_INT_RGB), "jpeg", jpeg);
        byte[] webp = Base64.getDecoder().decode(
                "UklGRjgAAABXRUJQVlA4ICwAAACQAQCdASoCAAIAAgA0JaACdLoAA5gA/vmTb/+QH/+QH/+QH/8gP+IXeyAwAA==");

        assertThat(upload(owner, fixture.orderItemId(), webp).statusCode()).isEqualTo(422);
        String jpegId = responseData(upload(owner, fixture.orderItemId(), jpeg.toByteArray(), "image/jpeg"), 200)
                .path("assetId").asText();
        String webpId = responseData(upload(owner, fixture.orderItemId(), webp, "image/webp"), 200)
                .path("assetId").asText();
        JsonNode review = responseData(post("/api/v1/reviews", owner, Map.of("orderItemId", fixture.orderItemId(),
                "rating", 4, "mediaAssetIds", List.of(jpegId, webpId))), 200);
        assertThat(review.path("media")).extracting(image -> image.path("contentType").asText())
                .containsExactly("image/jpeg", "image/jpeg");
        assertThat(review.path("media").get(1).path("width").asInt()).isEqualTo(2);
    }

    private static byte[] png() throws Exception {
        var buffer = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(480, 240, BufferedImage.TYPE_INT_RGB), "png", buffer);
        return buffer.toByteArray();
    }

    private String uploadedId(String token, String itemId, byte[] bytes) throws Exception {
        JsonNode data = responseData(upload(token, itemId, bytes), 200);
        assertThat(data.path("assetId").asText()).isNotBlank();
        assertThat(data.path("expiresAt").asText()).isNotBlank();
        return data.path("assetId").asText();
    }

    private HttpResponse<String> upload(String token, String itemId, byte[] bytes) throws Exception {
        return upload(token, itemId, bytes, "image/png");
    }

    private HttpResponse<String> upload(String token, String itemId, byte[] bytes, String contentType) throws Exception {
        String boundary = UUID.randomUUID().toString();
        var body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"review-image\"\r\n"
                + "Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(bytes);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return http.send(request("/api/v1/reviews/media/uploads?orderItemId=" + itemId)
                .setHeader("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertImage(String path, String token, int width, int height) throws Exception {
        var response = http.send(request(path).header("Authorization", "Bearer " + token).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).contains("image/png");
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(response.body()));
        assertThat(image.getWidth()).isEqualTo(width);
        assertThat(image.getHeight()).isEqualTo(height);
    }

    private JsonNode getPageItems(String path, String token) throws Exception {
        JsonNode items = responseData(get(path, token), 200).path("items");
        assertThat(items.isArray()).as("items for %s", path).isTrue();
        return items;
    }

    private JsonNode responseData(HttpResponse<String> response, int expectedStatus) throws Exception {
        assertThat(response.statusCode()).as("HTTP response %s", response.body()).isEqualTo(expectedStatus);
        return json.readTree(response.body()).path("data");
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder request = request(path);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String token, Map<String, Object> body) throws Exception {
        return http.send(postRequest(path, token, body), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest postRequest(String path, String token, Map<String, Object> body) throws Exception {
        return request(path).header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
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

    private record CustomerFixture(String id, String email) {}

    private record ReviewFixture(String reviewId, String productId, String orderItemId, String customerEmail) {}

    private CustomerFixture customer() {
        String email = user("CUSTOMER");
        String id = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO customers(id,user_id,created_at,updated_at)
                SELECT ?,id,NOW(),NOW() FROM users WHERE email=?
                """, id, email);
        return new CustomerFixture(id, email);
    }

    private ReviewFixture fixture() {
        return fixture(customer());
    }

    private ReviewFixture fixture(CustomerFixture customer) {
        String product = UUID.randomUUID().toString();
        String variant = UUID.randomUUID().toString();
        String order = UUID.randomUUID().toString();
        String item = UUID.randomUUID().toString();
        String reviewedItem = UUID.randomUUID().toString();
        String review = UUID.randomUUID().toString();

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
                VALUES (?,?,?,'COMPLETED','Fixture','0900000000','Street','Ward','District','City',200,200,NOW(),NOW())
                """, order, customer.id(), order);
        jdbc.update("""
                INSERT INTO order_items(id,order_id,variant_id,product_name,variant_name,sku,
                    product_image_url,unit_price,quantity,line_total,created_at,updated_at)
                VALUES (?,?,?,'Product','Variant',?,'https://example.test/catalog.jpg',100,1,100,NOW(),NOW()),
                       (?,?,?,'Product','Variant',?,'https://example.test/catalog.jpg',100,1,100,NOW(),NOW())
                """, item, order, variant, variant, reviewedItem, order, variant, variant);
        jdbc.update("""
                INSERT INTO reviews(id,customer_id,product_id,variant_id,order_item_id,rating,created_at,updated_at)
                VALUES (?,?,?,?,?,4,NOW(),NOW())
                """, review, customer.id(), product, variant, reviewedItem);
        return new ReviewFixture(review, product, item, customer.email());
    }
}
