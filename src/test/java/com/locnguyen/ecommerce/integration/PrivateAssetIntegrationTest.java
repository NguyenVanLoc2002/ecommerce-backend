package com.locnguyen.ecommerce.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.MountableFile;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.jpa.open-in-view=false")
@ActiveProfiles("test")
@Testcontainers
@Timeout(180)
class PrivateAssetIntegrationTest {
    private static final String PASSWORD = "PrivateAssetFixture123";
    private static final String BUCKET = "private-assets-it";
    private static final String KEY = "private-it-key";
    private static final String SECRET = "private-it-secret";
    private static final int MIB = 1024 * 1024;
    private static final byte[] SCANNER_FIXTURE = pdf("ClamAV synthetic signature fixture");

    @Container
    static final MariaDBContainer<?> DB = new MariaDBContainer<>("mariadb:11.4");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);
    @Container
    static final GenericContainer<?> S3 = new RestartableContainer("chrislusf/seaweedfs:3.89", 8333)
            .withCopyToContainer(Transferable.of("""
                    {"identities":[{"name":"private-it","credentials":[{"accessKey":"%s","secretKey":"%s"}],
                    "actions":["Admin","Read","Write","List"]}]}
                    """.formatted(KEY, SECRET)), "/etc/seaweedfs/private.json")
            .withCommand("server", "-ip=127.0.0.1", "-ip.bind=0.0.0.0", "-s3",
                    "-s3.config=/etc/seaweedfs/private.json", "-dir=/data")
            .withExposedPorts(8333).waitingFor(Wait.forHttp("/").forStatusCode(403));
    @Container
    static final GenericContainer<?> CLAM = new RestartableContainer(
            "clamav/clamav:1.4@sha256:55e069d518bf0306ed598f1b8a3c686ec48dfa58361af2515ecc95df1ae0e9a8", 3310)
            .withEnv("CLAMAV_NO_FRESHCLAMD", "true")
            .withCopyToContainer(MountableFile.forHostPath("config/clamav/storage-clamd.conf"),
                    "/etc/clamav/clamd.conf")
            .withCopyToContainer(Transferable.of(hash("MD5", SCANNER_FIXTURE) + ":" + SCANNER_FIXTURE.length
                    + ":BE47.Synthetic.Test.Signature\n", 0644), "/var/lib/clamav/private-it.hdb")
            .withExposedPorts(3310).waitingFor(Wait.forListeningPort())
            .withStartupTimeout(Duration.ofMinutes(3));

    private static final class RestartableContainer extends GenericContainer<RestartableContainer> {
        RestartableContainer(String image, int containerPort) {
            super(image);
            // A restart with an automatically published port changes the application endpoint on rootless Docker.
            try (var port = new ServerSocket(0)) {
                addFixedExposedPort(port.getLocalPort(), containerPort);
            } catch (IOException e) {
                throw new IllegalStateException("Cannot select an isolated test port", e);
            }
        }
    }

    @DynamicPropertySource
    static void config(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("app.jwt.secret", () -> "private-asset-integration-key".repeat(3));
        registry.add("app.storage.private-assets.worker.scan", () -> Integer.getInteger("runtime.worker.count", 2));
        registry.add("app.storage.private-assets.worker.cleanup", () -> Integer.getInteger("runtime.worker.count", 2));
        registry.add("app.storage.private-assets.worker.poster", () -> Integer.getInteger("runtime.worker.count", 2));
        registry.add("app.storage.private-assets.enabled", () -> true);
        registry.add("app.storage.private-assets.endpoint", PrivateAssetIntegrationTest::s3Endpoint);
        registry.add("app.storage.private-assets.region", () -> "us-east-1");
        registry.add("app.storage.private-assets.bucket", () -> BUCKET);
        registry.add("app.storage.private-assets.access-key-id", () -> KEY);
        registry.add("app.storage.private-assets.secret-access-key", () -> SECRET);
        registry.add("app.storage.private-assets.clamav-host", CLAM::getHost);
        registry.add("app.storage.private-assets.clamav-port", () -> CLAM.getMappedPort(3310));
        registry.add("app.storage.private-assets.scan-delay-ms", () -> 200);
        registry.add("app.storage.private-assets.cleanup-delay-ms", () -> 200);
    }

    @BeforeAll
    static void createBucket() {
        try (var storage = s3()) {
            storage.createBucket(r -> r.bucket(BUCKET));
        }
    }

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test
    void resumesRealMultipartAndEnforcesReviewModerationAndByteRanges() throws Exception {
        var fixture = fixture(2);
        String owner = fixture.owner().token();
        String viewer = actor("CUSTOMER").token();
        String admin = actor("ADMIN").token();
        byte[] video;
        try (var sample = getClass().getResourceAsStream("/storage/private-review.mp4")) {
            byte[] clip = sample.readAllBytes();
            // A valid MP4 free box grows the generated clip past the multipart threshold.
            video = Arrays.copyOf(clip, 17 * MIB);
            ByteBuffer.wrap(video, clip.length, 8).putInt(video.length - clip.length).putInt(0x66726565);
        }
        String uploads = reviewUploads(fixture.items().get(0));
        var request = metadata("review.mp4", "video/mp4", video);
        check("POST", uploads, viewer, request, 404);
        JsonNode reserved = check("POST", uploads, owner, request, 200);
        String id = reserved.path("assetId").asText();
        assertThat(reserved.path("uploadMode").asText()).isEqualTo("MULTIPART");
        assertThat(check("POST", uploads, owner, request, 200).path("assetId").asText()).isEqualTo(id);
        check("POST", uploads + "/" + id + "/parts/4", owner, null, 400);
        check("GET", uploads + "/" + id, viewer, null, 404);
        check("POST", "/reviews", owner, review(fixture.items().get(0), id), 422);

        var second = sign(uploads, id, 2, owner);
        byte[] interruptedPart = new byte[8 * MIB];
        interruptedPart[0] = 1;
        put(second, interruptedPart);
        assertThat(check("GET", uploads + "/" + id, owner, null, 200)
                .path("uploadedParts").get(0).path("number").asInt()).isEqualTo(2);
        check("POST", uploads + "/" + id + "/complete", owner, null, 422);
        String part2 = put(sign(uploads, id, 2, owner), Arrays.copyOfRange(video, 8 * MIB, 16 * MIB));
        String part1 = put(sign(uploads, id, 1, owner), Arrays.copyOfRange(video, 0, 8 * MIB));
        String part3 = put(sign(uploads, id, 3, owner), Arrays.copyOfRange(video, 16 * MIB, video.length));
        var manifest = Map.of("parts", List.of(Map.of("number", 1, "etag", part1),
                Map.of("number", 2, "etag", part2), Map.of("number", 3, "etag", part3)));
        long completeStarted = System.nanoTime();
        check("POST", uploads + "/" + id + "/complete", owner, manifest, 200);
        waitState(id, "AVAILABLE");
        long availableObserved = System.nanoTime();
        check("POST", uploads + "/" + id + "/complete", owner, null, 200);
        check("POST", "/reviews", owner, review(fixture.items().get(1), id), 404);
        var created = check("POST", "/reviews", owner, review(fixture.items().get(0), id), 200);
        String reviewId = created.path("id").asText();
        var medium = created.path("media").get(0);
        assertThat(medium.path("type").asText()).isEqualTo("VIDEO");
        assertThat(medium.path("durationMillis").asLong()).isEqualTo(1000);
        assertThat(medium.path("width").asInt()).isEqualTo(32);
        assertThat(medium.has("posterUrl")).isFalse();
        String own = "/reviews/my/" + reviewId + "/videos/" + id;
        String staff = "/admin/reviews/" + reviewId + "/videos/" + id;
        String poster = staff + "/poster";
        String product = "/reviews/product/" + fixture.product() + "/" + reviewId + "/videos/" + id;
        assertThat(send("GET", own, viewer, null, "bytes=0-15").statusCode()).isEqualTo(404);
        assertThat(send("GET", product, viewer, null, "bytes=0-15").statusCode()).isEqualTo(404);
        assertThat(send("GET", product, null, null, "bytes=0-15").statusCode()).isEqualTo(401);
        assertThat(send("GET", staff, owner, null, "bytes=0-15").statusCode()).isEqualTo(403);
        verifyRange(send("GET", own, owner, null, "bytes=0-15"), video);
        verifyRange(send("GET", staff, admin, null, "bytes=0-15"), video);
        await(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT poster_size_bytes IS NOT NULL FROM stored_assets WHERE id=?", Boolean.class, id)));
        assertThat(jdbc.queryForObject("SELECT scan_attempts FROM stored_assets WHERE id=?", Integer.class, id)).isOne();
        assertThat(jdbc.queryForObject("SELECT poster_attempts FROM stored_assets WHERE id=?", Integer.class, id)).isOne();
        long posterObserved = System.nanoTime();
        var adminMedia = check("GET", "/admin/reviews/" + reviewId, admin, null, 200).path("media").get(0);
        assertThat(adminMedia.path("posterUrl").asText()).isEqualTo("/api/v1" + poster);
        var adminPage = check("GET", "/admin/reviews?customerId=" + fixture.owner().customerId(), admin, null, 200);
        var summary = adminPage.path("items").get(0);
        assertThat(summary.path("mediaCount").asInt()).isEqualTo(1);
        assertThat(summary.has("media")).isFalse();
        assertThat(summary.has("mediaPreview")).isFalse();
        var frame = send("GET", poster, admin, null, null);
        assertThat(frame.statusCode()).isEqualTo(200);
        assertThat(frame.headers().firstValue("Content-Type")).contains("image/jpeg");
        assertThat(frame.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        var image = ImageIO.read(new ByteArrayInputStream(frame.body()));
        assertThat(image).isNotNull();
        assertThat(Math.max(image.getWidth(), image.getHeight())).isLessThanOrEqualTo(240);
        assertThat(frame.body().length).isLessThanOrEqualTo(64 * 1024);
        assertThat(send("GET", poster, owner, null, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", poster, null, null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", staff.replace(id, uuid()) + "/poster", admin, null, null).statusCode()).isEqualTo(404);
        assertThat(send("GET", own, owner, null, "bytes=999999999-").statusCode()).isEqualTo(416);
        assertThat(http.send(HttpRequest.newBuilder(URI.create(s3Endpoint() + "/" + BUCKET
                + "/private/assets/" + id)).GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
        check("PATCH", "/admin/reviews/" + reviewId + "/status", admin, Map.of("status", "APPROVED"), 200);
        verifyRange(send("GET", product, viewer, null, "bytes=0-15"), video);
        long deleteStarted = System.nanoTime();
        check("DELETE", "/reviews/" + reviewId, admin, null, 200);
        assertThat(send("GET", own, owner, null, null).statusCode()).isEqualTo(404);
        assertThat(send("GET", product, viewer, null, null).statusCode()).isEqualTo(404);
        assertThat(send("GET", poster, admin, null, null).statusCode()).isEqualTo(404);
        await(() -> state(id).equals("DELETED"));
        if (Boolean.getBoolean("runtime.worker.measure")) {
            System.out.printf("WORKER_OBSERVED scanMs=%d posterAfterScanMs=%d deleteMs=%d%n",
                    (availableObserved - completeStarted) / 1_000_000,
                    (posterObserved - availableObserved) / 1_000_000,
                    (System.nanoTime() - deleteStarted) / 1_000_000);
        }
        try (var storage = s3()) {
            assertThat(storage.listObjectsV2(r -> r.bucket(BUCKET).prefix("private/posters/" + id)).contents()).isEmpty();
        }
    }

    @Test
    void protectsPrivateDocumentTicketsAndReplacesOrDeletesIdempotently() throws Exception {
        var fixture = fixture(1);
        String owner = fixture.owner().token();
        String admin = actor("ADMIN").token();
        String outsider = actor("CUSTOMER").token();
        String documents = returnDocuments(fixture);
        String uploads = documents + "/uploads";
        byte[] bytes = pdf("Original evidence");
        String first = reserve(uploads, owner, bytes);
        var stillSigned = sign(uploads, first, 1, owner);
        put(stillSigned, bytes);
        check("POST", uploads + "/" + first + "/complete", owner, null, 200);
        var changedStaging = bytes.clone();
        changedStaging[12] = 'X';
        put(stillSigned, changedStaging);
        waitState(first, "AVAILABLE");
        check("PUT", documents + "/" + first, owner, null, 200);
        check("PUT", documents + "/" + first, owner, null, 200);
        String url = path(check("POST", documents + "/" + first + "/download", owner, null, 200).path("url").asText());
        var download = send("GET", url, owner, null, null);
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).isEqualTo(bytes);
        assertThat(download.headers().firstValue("Content-Disposition").orElseThrow()).startsWith("attachment");
        assertThat(send("GET", url, outsider, null, null).statusCode()).isEqualTo(404);
        assertThat(send("GET", url, null, null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", url + "tampered", owner, null, null).statusCode()).isEqualTo(404);
        assertThat(send("GET", url.replaceFirst("ticket=[0-9]+", "ticket=1"), owner, null, null).statusCode()).isEqualTo(404);

        String adminDocs = "/admin" + documents;
        String internal = upload(adminDocs + "/uploads", admin, pdf("Internal evidence"));
        check("PUT", adminDocs + "/" + internal, admin, null, 200);
        check("POST", documents + "/" + internal + "/download", owner, null, 404);
        check("POST", adminDocs + "/" + first + "/download", admin, null, 200);
        assertThat(check("GET", documents, owner, null, 200).path("totalItems").asInt()).isEqualTo(1);
        assertThat(check("GET", adminDocs, admin, null, 200).path("totalItems").asInt()).isEqualTo(2);

        String replacement = upload(uploads, owner, pdf("Replacement evidence"));
        check("PUT", documents + "/" + replacement + "?replaces=" + first, owner, null, 200);
        check("PUT", documents + "/" + replacement + "?replaces=" + first, owner, null, 200);
        check("PUT", documents + "/" + replacement, owner, null, 409);
        assertThat(send("GET", url, owner, null, null).statusCode()).isEqualTo(404);
        check("DELETE", documents + "/" + replacement, owner, null, 200);
        check("DELETE", documents + "/" + replacement, owner, null, 200);
        check("POST", adminDocs.replace("/documents", "/reject"), admin, Map.of("reason", "QC decision"), 200);
        assertThat(jdbc.queryForObject("SELECT TIMESTAMPDIFF(DAY, UTC_TIMESTAMP(), expires_at) FROM stored_assets WHERE id=?",
                Integer.class, internal)).isBetween(89, 90);
        check("POST", uploads, owner, metadata("test.pdf", "application/pdf", bytes), 409);
        jdbc.update("""
                UPDATE stored_assets SET expires_at=UTC_TIMESTAMP(6),
                    last_signature_expires_at=DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 MINUTE)
                WHERE id=?
                """, internal);
        await(() -> state(internal).equals("DELETED"));
    }

    @Test
    void quarantinesInvalidAndDetectedDocumentsAndRecoversFromScannerOutage() throws Exception {
        var fixture = fixture(1);
        String token = fixture.owner().token();
        String documents = returnDocuments(fixture);
        String uploads = documents + "/uploads";
        String infected = upload(uploads, token, SCANNER_FIXTURE, "QUARANTINED");
        check("PUT", documents + "/" + infected, token, null, 422);
        try (var fixturePdf = getClass().getResourceAsStream("/storage/encrypted-return.pdf")) {
            String encrypted = upload(uploads, token, fixturePdf.readAllBytes(), "QUARANTINED");
            check("PUT", documents + "/" + encrypted, token, null, 422);
        }

        byte[] pdf = pdf("Valid structure, stale checksum");
        var incorrect = new java.util.HashMap<>(metadata("evidence.pdf", "application/pdf", pdf));
        incorrect.put("sha256", "0".repeat(64));
        String mismatch = check("POST", uploads, token, incorrect, 200).path("assetId").asText();
        put(sign(uploads, mismatch, 1, token), pdf);
        check("POST", uploads + "/" + mismatch + "/complete", token, null, 200);
        waitState(mismatch, "QUARANTINED");

        String pending = reserve(uploads, token, pdf);
        var target = sign(uploads, pending, 1, token);
        put(target, pdf);
        String expired = reserve(uploads, token, pdf);
        put(sign(uploads, expired, 1, token), pdf);
        var docker = DockerClientFactory.instance().client();
        docker.stopContainerCmd(CLAM.getContainerId()).withTimeout(1).exec();
        try {
            check("POST", uploads + "/" + pending + "/complete", token, null, 200);
            await(() -> Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT scan_attempts > 0 AND scan_claim IS NULL AND state = 'PENDING_SCAN'
                    FROM stored_assets WHERE id = ?
                    """, Boolean.class, pending)));
            check("PUT", documents + "/" + pending, token, null, 422);
            check("POST", documents + "/" + pending + "/download", token, null, 404);
            check("POST", uploads + "/" + expired + "/complete", token, null, 200);
            jdbc.update("""
                    UPDATE stored_assets SET scan_deadline=DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 SECOND),
                        next_scan_at=UTC_TIMESTAMP(6) WHERE id=?
                    """, expired);
            waitState(expired, "QUARANTINED");
        } finally {
            docker.startContainerCmd(CLAM.getContainerId()).exec();
        }
        waitState(pending, "AVAILABLE");
    }

    @Test
    void abortsIncompleteMultipartAndEnforcesQuotaAcrossConcurrentReservations() throws Exception {
        var fixture = fixture(7);
        String owner = fixture.owner().token();
        String stagedPath = reviewUploads(fixture.items().get(0));
        var multipart = new java.util.HashMap<>(metadata("review.mp4", "video/mp4", new byte[1]));
        multipart.put("sizeBytes", 17 * MIB);
        String incomplete = check("POST", stagedPath, owner, multipart, 200).path("assetId").asText();
        put(sign(stagedPath, incomplete, 1, owner), new byte[8 * MIB]);
        try (var storage = s3()) {
            assertThat(storage.listMultipartUploads(r -> r.bucket(BUCKET).prefix("private/assets/" + incomplete))
                    .uploads()).hasSize(1);
            jdbc.update("UPDATE stored_assets SET last_signature_expires_at=UTC_TIMESTAMP(6) WHERE id=?", incomplete);
            check("DELETE", stagedPath + "/" + incomplete, owner, null, 200);
            await(() -> state(incomplete).equals("DELETED"));
            assertThat(storage.listMultipartUploads(r -> r.bucket(BUCKET).prefix("private/assets/" + incomplete))
                    .uploads()).isEmpty();
        }
        var requests = new ArrayList<CompletableFuture<HttpResponse<byte[]>>>();
        for (String item : fixture.items().subList(1, 7)) {
            var upload = new java.util.HashMap<>(metadata("quota.mp4", "video/mp4", new byte[1]));
            upload.put("sizeBytes", 100 * MIB);
            requests.add(http.sendAsync(request("POST", reviewUploads(item), owner, upload, null),
                    HttpResponse.BodyHandlers.ofByteArray()));
        }
        var statuses = requests.stream().map(CompletableFuture::join).map(HttpResponse::statusCode).toList();
        assertThat(statuses).containsExactlyInAnyOrder(200, 200, 200, 200, 200, 422);
        assertThat(jdbc.queryForObject("SELECT SUM(size_bytes) FROM stored_assets WHERE owner_id=? AND state='UPLOADING'",
                Long.class, fixture.owner().customerId())).isEqualTo(500L * MIB);
    }

    @Test
    void recoversDurableDeletionAfterStorageOutage() throws Exception {
        var fixture = fixture(1);
        String token = fixture.owner().token();
        String uploads = returnDocuments(fixture) + "/uploads";
        byte[] evidence = pdf("Durable cleanup fixture");
        for (int i = 0; i < 5; i++) {
            seedReservation(fixture, "UPLOADING", 100L * MIB, null, true);
        }
        seedReservation(fixture, "UPLOADING", 12L * MIB - evidence.length, null, false);
        String id = reserve(uploads, token, evidence);
        put(sign(uploads, id, 1, token), evidence);
        var docker = DockerClientFactory.instance().client();
        docker.stopContainerCmd(S3.getContainerId()).withTimeout(1).exec();
        try {
            jdbc.update("""
                    UPDATE stored_assets SET expires_at=UTC_TIMESTAMP(6),
                        last_signature_expires_at=DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 MINUTE) WHERE id=?
                    """, id);
            await(() -> Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT state = 'DELETE_PENDING' AND next_delete_at > DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 1 MINUTE)
                    FROM stored_assets WHERE id=?
                    """, Boolean.class, id)));
            var denied = send("POST", uploads, token, metadata("next.pdf", "application/pdf", evidence), null);
            assertThat(denied.statusCode()).isEqualTo(422);
            assertThat(json.readTree(denied.body()).path("code").asText()).isEqualTo("PRIVATE_ASSET_QUOTA_EXCEEDED");
        } finally {
            docker.startContainerCmd(S3.getContainerId()).exec();
        }
        await(() -> {
            try (var storage = s3()) {
                return storage.headBucket(r -> r.bucket(BUCKET)).sdkHttpResponse().isSuccessful();
            } catch (software.amazon.awssdk.core.exception.SdkException e) {
                return false;
            }
        });
        jdbc.update("UPDATE stored_assets SET next_delete_at=UTC_TIMESTAMP(6) WHERE id=?", id);
        waitState(id, "DELETED");
        reserve(uploads, token, evidence);
        try (var storage = s3()) {
            assertThat(storage.listObjectsV2(r -> r.bucket(BUCKET).prefix("private/staging/" + id)).contents()).isEmpty();
        }
    }

    @Test
    void boundsSessionsAndRetainedBytesWithoutBlockingIdempotentReplay() throws Exception {
        var fixture = fixture(2);
        String token = fixture.owner().token();
        for (int i = 0; i < 30; i++) {
            seedReservation(fixture, "UPLOADING", 1024, null, false);
        }
        seedReservation(fixture, "DELETE_PENDING", 1024, null, false);
        var first = metadata("one.mp4", "video/mp4", new byte[1024]);
        var second = metadata("two.mp4", "video/mp4", new byte[1024]);
        String firstPath = reviewUploads(fixture.items().get(0));
        String secondPath = reviewUploads(fixture.items().get(1));
        var firstCall = http.sendAsync(request("POST", firstPath, token, first, null), HttpResponse.BodyHandlers.ofByteArray());
        var secondCall = http.sendAsync(request("POST", secondPath, token, second, null), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(List.of(firstCall.join().statusCode(), secondCall.join().statusCode())).containsExactlyInAnyOrder(200, 422);
        boolean firstWon = firstCall.join().statusCode() == 200;
        var accepted = firstWon ? firstCall.join() : secondCall.join();
        assertThat(check("POST", firstWon ? firstPath : secondPath, token, firstWon ? first : second, 200).path("assetId"))
                .isEqualTo(json.readTree(accepted.body()).path("data").path("assetId"));

        var retained = fixture(1);
        for (int i = 0; i < 20; i++) {
            seedReservation(retained, "AVAILABLE", 100L * MIB, uuid(), true);
        }
        // An attached single PUT can still occupy both its sealed and staging keys.
        seedReservation(retained, "AVAILABLE", 14L * MIB, uuid(), false);
        seedReservation(retained, "DELETE_PENDING", 20L * MIB, uuid(), true);
        String retainedPath = reviewUploads(retained.items().get(0));
        check("POST", retainedPath, retained.owner().token(), first, 422);
        jdbc.update("UPDATE stored_assets SET staging_cleanup_at=NULL WHERE owner_id=? AND part_size=0",
                retained.owner().customerId());
        check("POST", retainedPath, retained.owner().token(), first, 200);
    }

    private void seedReservation(Fixture fixture, String state, long size, String attachment, boolean multipart) {
        String id = uuid();
        jdbc.update("""
                INSERT INTO stored_assets(id, owner_id, subject_id, request_key, attached_to, purpose, visibility,
                    state, object_key, filename, content_type, size_bytes, sha256, part_size, created_at, staging_cleanup_at)
                VALUES (?,?,?,?,?,'REVIEW_VIDEO','REVIEW_MODERATED',?,?,'fixture.mp4','video/mp4',?,?,?,UTC_TIMESTAMP(6),
                    CASE WHEN ? THEN DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 1 DAY) ELSE NULL END)
                """, id, fixture.owner().customerId(), fixture.items().get(0), uuid(), attachment, state,
                "private/assets/" + id, size, "0".repeat(64), multipart ? 8 * MIB : 0,
                !multipart && attachment != null);
    }

    private String upload(String uploads, String token, byte[] bytes) throws Exception {
        return upload(uploads, token, bytes, "AVAILABLE");
    }

    private String upload(String uploads, String token, byte[] bytes, String outcome) throws Exception {
        String id = reserve(uploads, token, bytes);
        put(sign(uploads, id, 1, token), bytes);
        check("POST", uploads + "/" + id + "/complete", token, null, 200);
        waitState(id, outcome);
        return id;
    }

    private String reserve(String uploads, String token, byte[] pdf) throws Exception {
        return check("POST", uploads, token, metadata("evidence.pdf", "application/pdf", pdf), 200).path("assetId").asText();
    }

    private JsonNode sign(String uploads, String id, int part, String token) throws Exception {
        var target = check("POST", uploads + "/" + id + "/parts/" + part, token, null, 200);
        assertThat(URI.create(target.path("uploadUrl").asText()).getQuery().contains("X-Amz-SignedHeaders=content-length"))
                .as("signed upload length").isTrue();
        return target;
    }

    private String put(JsonNode target, byte[] bytes) throws Exception {
        assertThat(target.path("sizeBytes").asLong()).isEqualTo(bytes.length);
        var request = HttpRequest.newBuilder(URI.create(target.path("uploadUrl").asText())).timeout(Duration.ofSeconds(30))
                .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes));
        if (target.path("contentType").isTextual()) request.header("Content-Type", target.path("contentType").asText());
        var result = http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(result.statusCode()).as("isolated storage PUT").isEqualTo(200);
        return result.headers().firstValue("ETag").orElseThrow();
    }

    private void waitState(String id, String expected) throws InterruptedException {
        try {
            await(() -> state(id).equals(expected));
        } catch (AssertionError failure) {
            assertThat(state(id)).as("private asset state after waiting").isEqualTo(expected);
            throw failure;
        }
    }

    private String state(String id) {
        return jdbc.queryForObject("SELECT state FROM stored_assets WHERE id=?", String.class, id);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(75).toNanos();
        while (System.nanoTime() < deadline && !condition.getAsBoolean()) Thread.sleep(150);
        assertThat(condition.getAsBoolean()).isTrue();
    }

    private static String reviewUploads(String item) { return "/reviews/order-items/" + item + "/video-uploads"; }
    private static String path(String absoluteApiPath) { return absoluteApiPath.substring("/api/v1".length()); }

    private static Map<String, Object> review(String item, String video) {
        return Map.of("orderItemId", item, "rating", 5, "comment", "Test video review", "videoAssetIds", List.of(video));
    }

    private static void verifyRange(HttpResponse<byte[]> response, byte[] source) {
        assertThat(response.statusCode()).isEqualTo(206);
        assertThat(response.headers().firstValue("Content-Range").orElseThrow()).isEqualTo("bytes 0-15/" + source.length);
        assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(response.body()).isEqualTo(Arrays.copyOf(source, 16));
    }

    private static Map<String, Object> metadata(String filename, String mime, byte[] data) {
        return Map.of("requestKey", uuid(), "filename", filename, "contentType", mime,
                "sizeBytes", data.length, "sha256", hash("SHA-256", data));
    }

    private JsonNode check(String method, String path, String token, Object body, int status) throws Exception {
        var response = send(method, path, token, body, null);
        var jsonBody = json.readTree(response.body());
        assertThat(response.statusCode()).as("%s %s %s", method, path.split("\\?", 2)[0],
                jsonBody.path("code").asText()).isEqualTo(status);
        return jsonBody.path("data");
    }

    private HttpResponse<byte[]> send(String method, String path, String token, Object body, String range) throws Exception {
        return http.send(request(method, path, token, body, range), HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpRequest request(String method, String path, String token, Object body, String range) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(30));
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (range != null) request.header("Range", range);
        if (body != null) request.header("Content-Type", "application/json");
        if (path.endsWith("/reject")) request.header("Idempotency-Key", uuid());
        return request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
    }

    private record Actor(String token, String customerId) {}
    private record Fixture(Actor owner, String order, String product, String variant, List<String> items) {}

    private Actor actor(String role) throws Exception {
        String id = uuid();
        String email = id + "@example.test";
        jdbc.update("""
                INSERT INTO users(id,email,password_hash,first_name,last_name,created_at,updated_at)
                VALUES (?,?,?,'Storage','Fixture',NOW(),NOW())
                """, id, email, passwords.encode(PASSWORD));
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name=?", id, role);
        String customer = null;
        if ("CUSTOMER".equals(role)) {
            customer = uuid();
            jdbc.update("INSERT INTO customers(id,user_id,created_at,updated_at) VALUES (?,?,NOW(),NOW())", customer, id);
        }
        var auth = check("POST", "/auth/login", null, Map.of("email", email, "password", PASSWORD), 200);
        return new Actor(auth.path("tokens").path("accessToken").asText(), customer);
    }

    private Fixture fixture(int count) throws Exception {
        var owner = actor("CUSTOMER");
        String product = uuid(), variant = uuid(), order = uuid();
        jdbc.update("INSERT INTO products(id,name,slug,created_at,updated_at) VALUES (?,'Synthetic',?,NOW(),NOW())",
                product, "storage-" + product);
        jdbc.update("""
                INSERT INTO product_variants(id,product_id,sku,variant_name,base_price,created_at,updated_at)
                VALUES (?,?,?,'Variant',100,NOW(),NOW())
                """, variant, product, variant);
        jdbc.update("""
                INSERT INTO orders(id,customer_id,order_code,status,receiver_name,receiver_phone,shipping_street,
                  shipping_ward,shipping_district,shipping_city,sub_total,total_amount,created_at,updated_at)
                VALUES (?,?,?,'COMPLETED','Fixture','0900000000','Street','Ward','District','City',100,100,NOW(),NOW())
                """, order, owner.customerId(), order);
        var items = new ArrayList<String>();
        for (int i = 0; i < count; i++) {
            String item = uuid();
            jdbc.update("""
                    INSERT INTO order_items(id,order_id,variant_id,product_name,variant_name,sku,
                      unit_price,quantity,line_total,created_at,updated_at)
                    VALUES (?,?,?,'Synthetic','Variant',?,100,1,100,NOW(),NOW())
                    """, item, order, variant, variant);
            items.add(item);
        }
        return new Fixture(owner, order, product, variant, items);
    }

    private String returnDocuments(Fixture fixture) {
        String returned = uuid();
        jdbc.update("""
                INSERT INTO order_returns(id,order_id,submitted_by_customer_id,request_key,reason,customer_note,
                  status,created_at,updated_at,requested_at)
                VALUES (?,?,?,?,'DEFECTIVE','Fixture','REQUESTED',NOW(),NOW(),NOW())
                """, returned, fixture.order(), fixture.owner().customerId(), returned);
        return "/orders/" + fixture.order() + "/returns/" + returned + "/documents";
    }

    private static String uuid() { return UUID.randomUUID().toString(); }

    private static String hash(String alg, byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance(alg).digest(data));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] pdf(String text) {
        var bytes = new ByteArrayOutputStream();
        bytes.writeBytes(("%PDF-1.7\n% " + text + "\n").getBytes(StandardCharsets.US_ASCII));
        int catalog = bytes.size();
        bytes.writeBytes("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n".getBytes(StandardCharsets.US_ASCII));
        int pages = bytes.size();
        bytes.writeBytes("2 0 obj\n<< /Type /Pages /Kids [] /Count 0 >>\nendobj\n".getBytes(StandardCharsets.US_ASCII));
        int xref = bytes.size();
        bytes.writeBytes(("xref\n0 3\n0000000000 65535 f \n%010d 00000 n \n%010d 00000 n \n"
                + "trailer\n<< /Size 3 /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n").formatted(catalog, pages, xref)
                .getBytes(StandardCharsets.US_ASCII));
        return bytes.toByteArray();
    }

    private static String s3Endpoint() { return "http://" + S3.getHost() + ":" + S3.getMappedPort(8333); }

    private static S3Client s3() {
        return S3Client.builder().endpointOverride(URI.create(s3Endpoint())).region(Region.US_EAST_1)
                .forcePathStyle(true).credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(KEY, SECRET))).build();
    }
}
