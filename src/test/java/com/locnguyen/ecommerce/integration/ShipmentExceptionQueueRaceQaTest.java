package com.locnguyen.ecommerce.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.domains.carrier.entity.Carrier;
import com.locnguyen.ecommerce.domains.carrier.entity.CarrierConfig;
import com.locnguyen.ecommerce.domains.carrier.enums.CarrierProviderType;
import com.locnguyen.ecommerce.domains.carrier.provider.BookingLookupResult;
import com.locnguyen.ecommerce.domains.carrier.provider.CarrierProvider;
import com.locnguyen.ecommerce.domains.carrier.provider.CarrierProviderRegistry;
import com.locnguyen.ecommerce.domains.carrier.provider.ShipmentTrackingResult;
import com.locnguyen.ecommerce.domains.carrier.provider.ShippingOrderResult;
import com.locnguyen.ecommerce.domains.carrier.repository.CarrierConfigRepository;
import com.locnguyen.ecommerce.domains.carrier.repository.CarrierRepository;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.customer.repository.CustomerRepository;
import com.locnguyen.ecommerce.domains.inventory.dto.ReserveStockRequest;
import com.locnguyen.ecommerce.domains.inventory.entity.Inventory;
import com.locnguyen.ecommerce.domains.inventory.entity.Warehouse;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryRepository;
import com.locnguyen.ecommerce.domains.inventory.repository.WarehouseRepository;
import com.locnguyen.ecommerce.domains.inventory.service.InventoryService;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.order.entity.OrderItem;
import com.locnguyen.ecommerce.domains.order.enums.OrderStatus;
import com.locnguyen.ecommerce.domains.order.enums.PaymentMethod;
import com.locnguyen.ecommerce.domains.order.enums.PaymentStatus;
import com.locnguyen.ecommerce.domains.order.repository.OrderRepository;
import com.locnguyen.ecommerce.domains.payment.entity.Payment;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentRepository;
import com.locnguyen.ecommerce.domains.product.entity.Product;
import com.locnguyen.ecommerce.domains.product.enums.ProductStatus;
import com.locnguyen.ecommerce.domains.product.repository.ProductRepository;
import com.locnguyen.ecommerce.domains.productvariant.entity.ProductVariant;
import com.locnguyen.ecommerce.domains.productvariant.repository.ProductVariantRepository;
import com.locnguyen.ecommerce.domains.shipment.enums.ShipmentStatus;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import com.locnguyen.ecommerce.infrastructure.external.ahamove.AhamoveCarrierProvider;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Real HTTP + MariaDB 11.4 + Redis 7.2. Only the external carrier boundary is controlled.
 * No direct INSERT of booking/cancellation/shipment statuses or exception tasks.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.address=127.0.0.1")
@ActiveProfiles("test")
@Testcontainers
class ShipmentExceptionQueueRaceQaTest {
    private static final String BASE = "/api/v1/admin/shipment-exceptions";
    private static final String SHIPMENTS = "/api/v1/admin/shipments";
    private static final String ORDERS = "/api/v1/admin/orders";
    private static final String USERS = "/api/v1/admin/users/";
    private static final String READ = "shipment.exceptions.read";
    private static final String MANAGE = "shipment.exceptions.manage";
    private static final String CLOSE = "shipment.exceptions.close";
    private static final String PASSWORD = "ExceptionFixture123!";
    private static final BigDecimal UNIT_PRICE = new BigDecimal("100.00");

    @Container static final MariaDBContainer<?> DB = new MariaDBContainer<>("mariadb:11.4");
    @Container static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("app.jwt.secret", () -> "isolated-exception-queue-fixture-secret".repeat(2));
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    @Autowired UserRepository users;
    @Autowired CustomerRepository customers;
    @Autowired OrderRepository orders;
    @Autowired ProductRepository products;
    @Autowired ProductVariantRepository variants;
    @Autowired WarehouseRepository warehouses;
    @Autowired InventoryRepository inventories;
    @Autowired InventoryService inventory;
    @Autowired CarrierRepository carriers;
    @Autowired CarrierConfigRepository carrierConfigs;
    @Autowired PaymentRepository payments;
    @Autowired AhamoveCarrierProvider ahamove;
    @MockBean CarrierProviderRegistry providers;

    private final HttpClient http = HttpClient.newHttpClient();
    private CarrierProvider provider;
    private Actor root;
    private Actor reader;
    private final AtomicReference<Supplier<ShippingOrderResult>> bookingAction = new AtomicReference<>();

    @BeforeEach
    void configureControlledProviderAndActors() throws Exception {
        provider = mock(CarrierProvider.class);
        when(providers.find(CarrierProviderType.MOCK.name())).thenReturn(Optional.of(provider));
        when(providers.find(CarrierProviderType.AHAMOVE.name())).thenReturn(Optional.of(provider));
        when(provider.supportsBookingLookup()).thenReturn(true);
        when(provider.supportsIdempotentBooking()).thenReturn(true);
        when(provider.supportsCancellation()).thenReturn(true);
        when(provider.supportsTracking()).thenReturn(true);
        bookingAction.set(this::bookingSuccess);
        when(provider.prepareBooking(any(), any(), any(), anyString()))
                .thenAnswer(invocation -> (Supplier<ShippingOrderResult>) () -> bookingAction.get().get());
        when(provider.createShipment(any(), any(), any(), anyString()))
                .thenAnswer(invocation -> bookingAction.get().get());
        when(provider.findShipmentByIdempotencyKey(anyString(), anyString(), any()))
                .thenReturn(BookingLookupResult.confirmedAbsent());
        root = actor("SUPER_ADMIN");
        reader = actor("ADMIN");
        expect(403, send("GET", BASE, reader, null));
        expect(403, send("GET", BASE, root, null));
        assertThat(expect(200, send("GET", BASE + "/capabilities", reader, null)).at("/data/canRead").asBoolean()).isFalse();
        grant(root, reader, null, READ, "ALLOW", 200);
        grant(root, reader, null, MANAGE, "ALLOW", 200);
        grant(root, reader, null, CLOSE, "ALLOW", 200);
    }

    @Test
    void bookingPendingUnknownRetryAndResolutionKeepOneOccurrenceAndHandoffDoesNotMutateSource() throws Exception {
        Fixture f = fixture(2, false, CarrierProviderType.MOCK);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        bookingAction.set(() -> {
            entered.countDown();
            await(release);
            throw new IllegalStateException("Synthetic lost response");
        });
        var pending = http.sendAsync(request("POST", SHIPMENTS, root, createBody(f)),
                HttpResponse.BodyHandlers.ofString());
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(onlyBookingStatus(f)).isEqualTo("PENDING");
            assertThat(tasksFor(f)).isEmpty();
        } finally {
            release.countDown();
        }
        JsonNode shipment = expect(201, pending.get(20, TimeUnit.SECONDS)).path("data");
        assertThat(shipment.path("bookingStatus").asText()).isEqualTo("UNKNOWN");
        String shipmentId = shipment.path("id").asText();
        JsonNode task = oneTask(f, "BOOKING_UNKNOWN");
        assertThat(task.path("sourceState").asText()).isEqualTo("UNKNOWN");
        assertThat(task.path("scopeStatus").asText()).isEqualTo("COMPLETE");
        String id = task.path("id").asText();
        assertThat(task.path("sourceResolved").asBoolean()).isFalse();

        var source = sourceSnapshot(f);
        var initialCommand = command(task, "Start investigation");
        JsonNode started = expect(200, send("POST", BASE + "/" + id + "/start", reader, initialCommand)).path("data");
        assertThat(started.path("taskState").asText()).isEqualTo("IN_PROGRESS");
        assertThat(expect(200, send("POST", BASE + "/" + id + "/start", reader, initialCommand)).path("data"))
                .isEqualTo(started);
        var mismatchedReplay = new HashMap<>(initialCommand);
        mismatchedReplay.put("reason", "Different intent");
        expect(409, send("POST", BASE + "/" + id + "/start", reader, mismatchedReplay));
        expect(409, send("POST", BASE + "/" + id + "/handoff", reader, command(task, "Stale revision")));
        JsonNode fresh = detail(id, reader);
        expect(409, send("POST", BASE + "/" + id + "/close", reader, command(fresh, "Not proven")));
        expect(200, send("POST", BASE + "/" + id + "/handoff", reader, command(fresh, "Pass to operations")));
        assertThat(detail(id, reader).path("taskState").asText()).isEqualTo("HANDOFF");
        assertThat(detail(id, reader).path("canReopen").asBoolean()).isFalse();
        expect(409, send("POST", BASE + "/" + id + "/reopen", reader, command(detail(id, reader), "No new evidence")));
        assertThat(sourceSnapshot(f)).isEqualTo(source);

        var retryEntered = new CountDownLatch(1);
        var retryRelease = new CountDownLatch(1);
        bookingAction.set(() -> {
            retryEntered.countDown();
            await(retryRelease);
            throw new IllegalStateException("Second synthetic lost response");
        });
        var retry = http.sendAsync(request("POST", SHIPMENTS + "/" + shipmentId + "/booking/reconcile", root, null),
                HttpResponse.BodyHandlers.ofString());
        try {
            assertThat(retryEntered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(onlyBookingStatus(f)).isEqualTo("PENDING");
            assertThat(oneTask(f, "BOOKING_UNKNOWN").path("id").asText()).isEqualTo(id);
            assertThat(detail(id, reader).path("sourceResolved").asBoolean()).isFalse();
        } finally {
            retryRelease.countDown();
        }
        expect(200, retry.get(20, TimeUnit.SECONDS));
        assertThat(oneTask(f, "BOOKING_UNKNOWN").path("id").asText()).isEqualTo(id);
        assertThat(onlyBookingStatus(f)).isEqualTo("UNKNOWN");
        JsonNode unresolvedAgain = detail(id, reader);
        assertThat(unresolvedAgain.path("canReopen").asBoolean()).isTrue();
        var retrySource = sourceSnapshot(f);
        expect(200, send("POST", BASE + "/" + id + "/reopen", reader, command(unresolvedAgain, "New unresolved evidence")));
        assertThat(detail(id, reader).path("taskState").asText()).isEqualTo("OPEN");
        expect(200, send("POST", BASE + "/" + id + "/handoff", reader, command(detail(id, reader), "Second handoff")));
        assertThat(sourceSnapshot(f)).isEqualTo(retrySource);

        bookingAction.set(this::bookingSuccess);
        expect(200, send("POST", SHIPMENTS + "/" + shipmentId + "/booking/reconcile", root, null));
        JsonNode resolvedSource = oneTask(f, "BOOKING_UNKNOWN");
        assertThat(resolvedSource.path("id").asText()).isEqualTo(id);
        assertThat(resolvedSource.path("sourceState").asText()).isEqualTo("SUCCEEDED");
        assertThat(resolvedSource.path("sourceResolved").asBoolean()).isTrue();
        assertThat(resolvedSource.path("taskState").asText()).isNotEqualTo("RESOLVED");
        source = sourceSnapshot(f);
        expect(200, send("POST", BASE + "/" + id + "/close", reader, command(resolvedSource, "Carrier booking confirmed")));
        assertThat(detail(id, reader).path("taskState").asText()).isEqualTo("RESOLVED");
        assertThat(sourceSnapshot(f)).isEqualTo(source);
        assertThat(expect(200, send("GET", BASE + "/" + id + "/history", reader, null)).toString())
                .contains("Start investigation", "Pass to operations", "Carrier booking confirmed", reader.id().toString());
    }

    @Test
    void cancellationPendingIsNotExceptionAndConfirmedFailureIsNeverDeliveryFailure() throws Exception {
        Fixture f = fixture(2, false, CarrierProviderType.MOCK);
        JsonNode shipment = create(f);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(provider.cancelShipment(any(), anyString(), any())).thenAnswer(invocation -> {
            entered.countDown();
            await(release);
            throw new IllegalStateException("Synthetic cancellation timeout");
        });
        var pending = http.sendAsync(request("POST", ORDERS + "/" + f.orderId() + "/cancel", root,
                Map.of("reason", "Cancellation fixture")), HttpResponse.BodyHandlers.ofString());
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(cancellationStatus(f)).isEqualTo("PENDING");
            assertThat(tasksFor(f)).isEmpty();
            // The cancellation request is still in flight, so a concurrent genuine provider update
            // mapped to FAILED cannot create an ordinary delivery failure task.
            rawSync(shipment.path("id").asText(), "FAILED");
            assertThat(expect(200, send("GET", SHIPMENTS + "/" + shipment.path("id").asText(), root, null))
                    .at("/data/status").asText()).isEqualTo("FAILED");
            assertThat(cancellationStatus(f)).isEqualTo("PENDING");
            assertThat(tasksFor(f)).isEmpty();
        } finally {
            release.countDown();
        }
        assertThat(expect(200, pending.get(20, TimeUnit.SECONDS)).at("/data/status").asText()).isEqualTo("UNKNOWN");
        JsonNode task = oneTask(f, "CANCELLATION_UNKNOWN");
        expect(200, send("POST", ORDERS + "/" + f.orderId() + "/cancel", root, Map.of("reason", "Replay")));
        assertThat(oneTask(f, "CANCELLATION_UNKNOWN").path("id")).isEqualTo(task.path("id"));
        var before = sourceSnapshot(f);
        expect(200, send("POST", BASE + "/" + task.path("id").asText() + "/handoff", reader, command(task, "Billing handoff")));
        assertThat(sourceSnapshot(f)).isEqualTo(before);
        expect(200, send("POST", ORDERS + "/" + f.orderId() + "/cancellation/reconcile", root,
                Map.of("confirmed", true, "note", "Operator proof: cancelled")));
        assertThat(expect(200, send("GET", SHIPMENTS + "/" + shipment.path("id").asText(), root, null))
                .at("/data/status").asText()).isEqualTo("FAILED");
        task = oneTask(f, "CANCELLATION_UNKNOWN");
        assertThat(task.path("sourceState").asText()).isEqualTo("CONFIRMED");
        assertThat(task.path("sourceResolved").asBoolean()).isTrue();
        assertThat(tasksFor(f)).hasSize(1);
        assertThat(pendingFailure(shipment.path("id").asText()).get("disposition")).isEqualTo("SUPPRESSED");
        assertThat(task.path("scopeStatus").asText()).isEqualTo("COMPLETE");
        assertThat(task.path("warehouseIds").size()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM inventory_reservations WHERE reference_type='ORDER' AND reference_id=? AND status='RELEASED'",
                Long.class, f.orderCode())).isEqualTo(2L);
        Actor historicalReader = actor("STAFF");
        for (UUID warehouseId : f.warehouseIds()) {
            setWarehouse(historicalReader, warehouseId, true);
            grant(root, historicalReader, warehouseId, READ, "ALLOW", 200);
        }
        assertThat(detail(task.path("id").asText(), historicalReader).path("warehouseIds")).isEqualTo(task.path("warehouseIds"));
        assertThat(expect(200, send("GET", BASE + "?warehouseId=" + f.warehouseIds().get(0), historicalReader, null))
                .at("/data/totalItems").asLong()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE id=?", String.class, f.orderId().toString()))
                .isEqualTo("CANCELLED");

        Fixture normal = fixture(1, false, null);
        create(normal);
        expect(200, send("POST", ORDERS + "/" + normal.orderId() + "/cancel", root,
                Map.of("reason", "Normal cancellation")));
        assertThat(cancellationStatus(normal)).isEqualTo("CONFIRMED");
        assertThat(tasksFor(normal)).isEmpty();
        Fixture noShipment = fixture(1, false, null);
        expect(200, send("POST", ORDERS + "/" + noShipment.orderId() + "/cancel", root,
                Map.of("reason", "No shipment cancellation")));
        assertThat(tasksFor(noShipment)).isEmpty();
    }

    @Test
    void genuineProviderFailureDuringPendingCancellationIsAdmittedOnlyAfterDirectRejection() throws Exception {
        Fixture f = fixture(2, false, CarrierProviderType.MOCK);
        String shipmentId = create(f).path("id").asText();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(provider.cancelShipment(any(), anyString(), any())).thenAnswer(invocation -> {
            entered.countDown();
            await(release);
            return false;
        });
        var pending = http.sendAsync(request("POST", ORDERS + "/" + f.orderId() + "/cancel", root,
                Map.of("reason", "Deterministic pending direct reject")), HttpResponse.BodyHandlers.ofString());
        Map<String, Object> originalEvidence;
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(cancellationStatus(f)).isEqualTo("PENDING");
            rawSync(shipmentId, "FAILED");
            rawSync(shipmentId, "FAILED");
            assertThat(tasksFor(f)).isEmpty();
            originalEvidence = pendingFailure(shipmentId);
            assertThat(originalEvidence.get("disposition")).isEqualTo("PENDING");
            assertThat(originalEvidence.get("scope_status")).isEqualTo("COMPLETE");
        } finally {
            release.countDown();
        }
        assertThat(expect(200, pending.get(20, TimeUnit.SECONDS)).at("/data/status").asText()).isEqualTo("REJECTED");
        JsonNode failed = oneTask(f, "DELIVERY_FAILED");
        assertOriginalFailure(failed, originalEvidence);
        assertThat(failed.path("warehouseIds").size()).isEqualTo(2);
        assertThat(pendingFailure(shipmentId).get("disposition")).isEqualTo("ADMITTED");
        expect(200, send("POST", ORDERS + "/" + f.orderId() + "/cancel", root, Map.of("reason", "Duplicate request")));
        rawSync(shipmentId, "FAILED");
        assertThat(tasksFor(f)).hasSize(1);
        assertThat(oneTask(f, "DELIVERY_FAILED").path("id")).isEqualTo(failed.path("id"));
        assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE id=?", String.class, f.orderId().toString()))
                .isEqualTo("PROCESSING");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM inventory_reservations WHERE reference_type='ORDER' AND reference_id=? AND status='PENDING'",
                Long.class, f.orderCode())).isEqualTo(2L);

        // Opposite ordering: accepted delivery failure after the provider has already rejected cancellation.
        Fixture rejectedFirst = fixture(1, false, CarrierProviderType.MOCK);
        String otherShipment = create(rejectedFirst).path("id").asText();
        when(provider.cancelShipment(any(), anyString(), any())).thenReturn(false);
        assertThat(expect(200, send("POST", ORDERS + "/" + rejectedFirst.orderId() + "/cancel", root,
                Map.of("reason", "Provider rejection precedes failure"))).at("/data/status").asText()).isEqualTo("REJECTED");
        assertThat(tasksFor(rejectedFirst)).isEmpty();
        rawSync(otherShipment, "FAILED");
        rawSync(otherShipment, "FAILED");
        assertThat(oneTask(rejectedFirst, "DELIVERY_FAILED").path("sourceState").asText()).isEqualTo("FAILED");
        assertThat(tasksFor(rejectedFirst)).hasSize(1);
    }

    @Test
    void unknownCancellationRejectionAdmitsOriginalFailureAndRollsBackTogetherWithAudit() throws Exception {
        Fixture f = fixture(2, false, CarrierProviderType.MOCK);
        String shipmentId = create(f).path("id").asText();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(provider.cancelShipment(any(), anyString(), any())).thenAnswer(invocation -> {
            entered.countDown();
            await(release);
            throw new IllegalStateException("Synthetic timeout after accepted failure");
        });
        var pending = http.sendAsync(request("POST", ORDERS + "/" + f.orderId() + "/cancel", root,
                Map.of("reason", "Cancellation uncertain")), HttpResponse.BodyHandlers.ofString());
        Map<String, Object> evidence;
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(cancellationStatus(f)).isEqualTo("PENDING");
            rawSync(shipmentId, "FAILED");
            rawSync(shipmentId, "FAILED");
            assertThat(tasksFor(f)).isEmpty();
            evidence = pendingFailure(shipmentId);
            assertThat(evidence.get("disposition")).isEqualTo("PENDING");
        } finally {
            release.countDown();
        }
        assertThat(expect(200, pending.get(20, TimeUnit.SECONDS)).at("/data/status").asText()).isEqualTo("UNKNOWN");
        JsonNode cancellation = oneTask(f, "CANCELLATION_UNKNOWN");
        assertThat(tasksFor(f)).hasSize(1);
        assertThat(pendingFailure(shipmentId)).isEqualTo(evidence);
        var before = sourceSnapshot(f);
        var reconcile = Map.<String, Object>of("confirmed", false, "note", "Verified by operator: not cancelled");
        String path = ORDERS + "/" + f.orderId() + "/cancellation/reconcile";
        // Reject specifically the new DELIVERY_FAILED history (not the existing cancellation task).
        String cancellationId = UUID.fromString(cancellation.path("id").asText()).toString();
        jdbc.execute("CREATE TRIGGER f09_r1_reject_admission BEFORE INSERT ON shipment_exception_task_history FOR EACH ROW "
                + "BEGIN IF NEW.task_id <> '" + cancellationId + "' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='F09 admission rollback'; END IF; END");
        try {
            assertThat(send("POST", path, root, reconcile).statusCode()).isGreaterThanOrEqualTo(400);
            assertThat(sourceSnapshot(f)).isEqualTo(before);
            assertThat(cancellationStatus(f)).isEqualTo("UNKNOWN");
            assertThat(pendingFailure(shipmentId).get("disposition")).isEqualTo("PENDING");
            assertThat(tasksFor(f)).hasSize(1);
            assertThat(oneTask(f, "CANCELLATION_UNKNOWN").path("writeVersion")).isEqualTo(cancellation.path("writeVersion"));
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS f09_r1_reject_admission");
        }
        assertThat(expect(200, send("POST", path, root, reconcile)).at("/data/status").asText()).isEqualTo("REJECTED");
        assertThat(oneTask(f, "CANCELLATION_UNKNOWN").path("sourceResolved").asBoolean()).isTrue();
        JsonNode failed = oneTask(f, "DELIVERY_FAILED");
        assertOriginalFailure(failed, evidence);
        assertThat(failed.path("warehouseIds").size()).isEqualTo(2);
        assertThat(pendingFailure(shipmentId).get("disposition")).isEqualTo("ADMITTED");
        expect(200, send("POST", path, root, reconcile));
        rawSync(shipmentId, "FAILED");
        assertThat(tasksFor(f)).hasSize(2);
        assertThat(oneTask(f, "DELIVERY_FAILED").path("id")).isEqualTo(failed.path("id"));
    }

    @Test
    void operatorRejectionWhileProviderInFlightCannotBeOverriddenByLateConfirmOrUnknown() throws Exception {
        for (boolean lateSuccess : List.of(true, false)) {
            Fixture f = fixture(1, false, CarrierProviderType.MOCK);
            String shipmentId = create(f).path("id").asText();
            var entered = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            when(provider.cancelShipment(any(), anyString(), any())).thenAnswer(invocation -> {
                entered.countDown();
                await(release);
                if (lateSuccess) return true;
                throw new IllegalStateException("Late synthetic timeout");
            });
            var pending = http.sendAsync(request("POST", ORDERS + "/" + f.orderId() + "/cancel", root,
                    Map.of("reason", "Provider still in flight")), HttpResponse.BodyHandlers.ofString());
            JsonNode admitted;
            Map<String, Object> rejectedSnapshot;
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(cancellationStatus(f)).isEqualTo("PENDING");
                rawSync(shipmentId, "FAILED");
                assertThat(tasksFor(f)).isEmpty();
                assertThat(expect(200, send("POST", ORDERS + "/" + f.orderId() + "/cancellation/reconcile", root,
                        Map.of("confirmed", false, "note", "Verified rejection while provider in flight")))
                        .at("/data/status").asText()).isEqualTo("REJECTED");
                admitted = oneTask(f, "DELIVERY_FAILED");
                rejectedSnapshot = sourceSnapshot(f);
            } finally {
                release.countDown();
            }
            assertThat(expect(200, pending.get(20, TimeUnit.SECONDS)).at("/data/status").asText()).isEqualTo("REJECTED");
            assertThat(sourceSnapshot(f)).isEqualTo(rejectedSnapshot);
            assertThat(tasksFor(f)).hasSize(1);
            assertThat(oneTask(f, "DELIVERY_FAILED").path("id")).isEqualTo(admitted.path("id"));
            assertThat(pendingFailure(shipmentId).get("disposition")).isEqualTo("ADMITTED");
        }
    }

    @Test
    void pendingFailureCaptureIsAtomicWithAcceptedProviderTransition() throws Exception {
        Fixture f = fixture(1, false, CarrierProviderType.MOCK);
        String shipmentId = create(f).path("id").asText();
        when(provider.cancelShipment(any(), anyString(), any())).thenThrow(new IllegalStateException("Synthetic timeout"));
        expect(200, send("POST", ORDERS + "/" + f.orderId() + "/cancel", root, Map.of("reason", "Uncertain cancellation")));
        JsonNode cancellation = oneTask(f, "CANCELLATION_UNKNOWN");
        assertThat(cancellationStatus(f)).isEqualTo("UNKNOWN");
        var before = sourceSnapshot(f);
        when(provider.getTracking(any(), any())).thenReturn(ShipmentTrackingResult.builder()
                .rawStatus("FAILED").status(ahamove.mapStatus("FAILED")).description("Provider fixture FAILED").build());
        jdbc.execute("CREATE TRIGGER f09_r1_reject_capture BEFORE INSERT ON shipment_exception_pending_failures FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='F09 capture rollback'");
        try {
            assertThat(send("POST", SHIPMENTS + "/" + shipmentId + "/provider/sync", root, null).statusCode())
                    .isGreaterThanOrEqualTo(400);
            assertThat(sourceSnapshot(f)).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shipment_exception_pending_failures WHERE shipment_id=?", Long.class, shipmentId)).isZero();
            assertThat(tasksFor(f)).hasSize(1);
            assertThat(oneTask(f, "CANCELLATION_UNKNOWN").path("writeVersion")).isEqualTo(cancellation.path("writeVersion"));
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS f09_r1_reject_capture");
        }
        rawSync(shipmentId, "FAILED");
        Map<String, Object> evidence = pendingFailure(shipmentId);
        assertThat(evidence.get("disposition")).isEqualTo("PENDING");
        assertThat(tasksFor(f)).hasSize(1);
        expect(200, send("POST", ORDERS + "/" + f.orderId() + "/cancellation/reconcile", root,
                Map.of("confirmed", false, "note", "Verified non-cancellation after retry")));
        assertOriginalFailure(oneTask(f, "DELIVERY_FAILED"), evidence);
        assertThat(tasksFor(f)).hasSize(2);
        assertThat(pendingFailure(shipmentId).get("disposition")).isEqualTo("ADMITTED");
    }

    @Test
    void laterAcceptedReturnedDoesNotEraseEarlierFailureAfterCancellationRejected() throws Exception {
        Fixture f = fixture(1, false, CarrierProviderType.MOCK);
        String shipmentId = create(f).path("id").asText();
        when(provider.cancelShipment(any(), anyString(), any())).thenThrow(new IllegalStateException("Synthetic timeout"));
        expect(200, send("POST", ORDERS + "/" + f.orderId() + "/cancel", root, Map.of("reason", "Uncertain cancellation")));
        rawSync(shipmentId, "FAILED");
        Map<String, Object> evidence = pendingFailure(shipmentId);
        rawSync(shipmentId, "RETURNED");
        JsonNode returned = oneTask(f, "SHIPMENT_RETURNED");
        assertThat(tasksFor(f)).hasSize(2); // CANCELLATION_UNKNOWN and RETURNED; FAILED still pending
        expect(200, send("POST", ORDERS + "/" + f.orderId() + "/cancellation/reconcile", root,
                Map.of("confirmed", false, "note", "Verified non-cancellation")));
        JsonNode failed = oneTask(f, "DELIVERY_FAILED");
        assertOriginalFailure(failed, evidence);
        assertThat(oneTask(f, "SHIPMENT_RETURNED").path("id")).isEqualTo(returned.path("id"));
        assertThat(failed.path("id")).isNotEqualTo(returned.path("id"));
        assertThat(tasksFor(f)).hasSize(3);
    }

    private void assertOriginalFailure(JsonNode failed, Map<String, Object> evidence) {
        assertThat(failed.path("sourceState").asText()).isEqualTo("FAILED");
        assertThat(failed.path("sourceResolved").asBoolean()).isFalse();
        assertThat(failed.path("sourceEvidenceId").asText()).isEqualTo(evidence.get("evidence_id").toString());
        assertThat(failed.path("occurrenceId").asText()).isEqualTo(evidence.get("occurrence_id").toString());
        assertThat(failed.path("sourceVersion").asLong()).isEqualTo(((Number) evidence.get("source_version")).longValue());
    }

    @Test
    void acceptedFailureAndVerifiedRejectionOverlapAtOrderLock() throws Exception {
        Fixture f = fixture(2, false, CarrierProviderType.MOCK);
        String shipmentId = create(f).path("id").asText();
        when(provider.cancelShipment(any(), anyString(), any())).thenThrow(new IllegalStateException("Synthetic timeout"));
        expect(200, send("POST", ORDERS + "/" + f.orderId() + "/cancel", root, Map.of("reason", "Uncertain cancellation")));
        assertThat(cancellationStatus(f)).isEqualTo("UNKNOWN");

        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(provider.getTracking(any(), any())).thenAnswer(invocation -> {
            entered.countDown();
            await(release);
            return ShipmentTrackingResult.builder().rawStatus("FAILED").status(ahamove.mapStatus("FAILED"))
                    .description("Synthetic genuine failure concurrently with rejection").build();
        });
        java.util.concurrent.CompletableFuture<HttpResponse<String>> sync;
        java.util.concurrent.CompletableFuture<HttpResponse<String>> reject;
        // The separate connection owns the order row until both HTTP requests are outstanding.
        try (var connection = jdbc.getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (var lock = connection.prepareStatement("SELECT id FROM orders WHERE id=? FOR UPDATE")) {
                lock.setString(1, f.orderId().toString());
                try (var rows = lock.executeQuery()) {
                    assertThat(rows.next()).isTrue();
                    sync = http.sendAsync(request("POST", SHIPMENTS + "/" + shipmentId + "/provider/sync", root, null),
                            HttpResponse.BodyHandlers.ofString());
                    assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                    reject = http.sendAsync(request("POST", ORDERS + "/" + f.orderId() + "/cancellation/reconcile", root,
                            Map.of("confirmed", false, "note", "Verified rejection concurrently with accepted failure")),
                            HttpResponse.BodyHandlers.ofString());
                    release.countDown();
                    Thread.sleep(200);
                    assertThat(sync.isDone()).isFalse();
                    assertThat(reject.isDone()).isFalse();
                }
            } finally {
                release.countDown();
                connection.commit();
            }
        }
        expect(200, sync.get(20, TimeUnit.SECONDS));
        assertThat(expect(200, reject.get(20, TimeUnit.SECONDS)).at("/data/status").asText()).isEqualTo("REJECTED");
        assertThat(oneTask(f, "CANCELLATION_UNKNOWN").path("sourceResolved").asBoolean()).isTrue();
        JsonNode failure = oneTask(f, "DELIVERY_FAILED");
        assertThat(failure.path("sourceState").asText()).isEqualTo("FAILED");
        assertThat(failure.path("scopeStatus").asText()).isEqualTo("COMPLETE");
        assertThat(failure.path("warehouseIds").size()).isEqualTo(2);
        assertThat(tasksFor(f)).hasSize(2);
        Long markers = jdbc.queryForObject("SELECT COUNT(*) FROM shipment_exception_pending_failures WHERE shipment_id=?",
                Long.class, shipmentId);
        if (markers == 1L) {
            var original = pendingFailure(shipmentId);
            assertOriginalFailure(failure, original);
            assertThat(original.get("disposition")).isEqualTo("ADMITTED");
        } else {
            assertThat(markers).isZero();
            assertThat(failure.path("sourceEvidenceId").asText()).isNotBlank();
        }
        var before = sourceSnapshot(f);
        expect(200, send("POST", ORDERS + "/" + f.orderId() + "/cancellation/reconcile", root,
                Map.of("confirmed", false, "note", "Duplicate rejection")));
        assertThat(sourceSnapshot(f)).isEqualTo(before);
        assertThat(tasksFor(f)).hasSize(2);
        assertThat(oneTask(f, "DELIVERY_FAILED").path("id")).isEqualTo(failure.path("id"));
        System.out.println("F09_R1_CONCURRENT_RACE: both HTTP requests outstanding under order lock; markers=" + markers
                + ", one DELIVERY_FAILED and one resolved CANCELLATION_UNKNOWN; duplicate rejection unchanged");
    }

    private Map<String, Object> pendingFailure(String shipmentId) {
        return jdbc.queryForMap("SELECT * FROM shipment_exception_pending_failures WHERE shipment_id=?", shipmentId);
    }

    @Test
    void acceptedManualAndProviderTransitionsOnlyNoLateDuplicateOrAmbiguousRawEvent() throws Exception {
        Fixture manual = fixture(1, false, null);
        String shipmentId = create(manual).path("id").asText();
        changeStatus(shipmentId, "FAILED");
        JsonNode failed = oneTask(manual, "DELIVERY_FAILED");
        changeStatus(shipmentId, "RETURNED");
        assertThat(oneTask(manual, "SHIPMENT_RETURNED").path("id")).isNotEqualTo(failed.path("id"));
        assertThat(oneTask(manual, "DELIVERY_FAILED").path("sourceState").asText()).isEqualTo("FAILED");
        assertThat(tasksFor(manual)).hasSize(2);

        Fixture actual = fixture(1, false, CarrierProviderType.AHAMOVE);
        String actualId = create(actual).path("id").asText();
        rawSync(actualId, "FAILED");
        rawSync(actualId, "FAILED"); // No eventTime: repeated scans must not create a second occurrence.
        assertThat(tasksFor(actual)).hasSize(1);
        assertThat(oneTask(actual, "DELIVERY_FAILED").path("sourceState").asText()).isEqualTo("FAILED");
        rawSync(actualId, "RETURNED");
        assertThat(tasksFor(actual)).hasSize(2);

        for (String raw : List.of("CANCELLED", "IN_RETURN")) {
            Fixture ambiguous = fixture(1, false, CarrierProviderType.AHAMOVE);
            String ambiguousId = create(ambiguous).path("id").asText();
            rawSync(ambiguousId, raw);
            // Both provider states map to FAILED, but neither proves ordinary failed delivery.
            assertThat(ahamove.mapStatus(raw)).isEqualTo(ShipmentStatus.FAILED);
            assertThat(tasksFor(ambiguous)).isEmpty();
        }
        Fixture late = fixture(1, false, CarrierProviderType.AHAMOVE);
        String lateId = create(late).path("id").asText();
        rawSync(lateId, "COMPLETED");
        assertThat(expect(200, send("GET", SHIPMENTS + "/" + lateId, root, null)).at("/data/status").asText())
                .isEqualTo("DELIVERED");
        rawSync(lateId, "FAILED");
        assertThat(expect(200, send("GET", SHIPMENTS + "/" + lateId, root, null)).at("/data/status").asText())
                .isEqualTo("DELIVERED");
        assertThat(tasksFor(late)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shipment_events WHERE shipment_id=? AND status='FAILED'",
                Long.class, lateId)).isPositive();
    }

    @Test
    void allWarehouseReadManageCloseAndCurrentScopeEnforcedIncludingSameTokenReplayAndCounts() throws Exception {
        Fixture f = fixture(2, false, null);
        String shipmentId = create(f).path("id").asText();
        changeStatus(shipmentId, "FAILED");
        JsonNode task = oneTask(f, "DELIVERY_FAILED");
        String id = task.path("id").asText();
        Actor staff = actor("STAFF");
        Actor other = actor("STAFF");
        Actor onlyBActor = actor("STAFF");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff_permissions WHERE code IN (?,?,?) AND minimum_role='ADMIN' AND warehouse_minimum_role='STAFF' AND staff_delegable=FALSE",
                Long.class, READ, MANAGE, CLOSE)).isEqualTo(3L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff_role_permissions WHERE permission_code IN (?,?,?)",
                Long.class, READ, MANAGE, CLOSE)).isZero();
        expect(403, send("GET", BASE, staff, null));
        UUID a = f.warehouseIds().get(0), b = f.warehouseIds().get(1);
        for (Actor person : List.of(staff, other)) {
            setWarehouse(person, a, true);
            grant(root, person, a, READ, "ALLOW", 200);
            grant(root, person, a, MANAGE, "ALLOW", 200);
        }
        setWarehouse(onlyBActor, b, true);
        grant(root, onlyBActor, b, READ, "ALLOW", 200);
        grant(root, onlyBActor, b, MANAGE, "ALLOW", 200);
        JsonNode onlyB = expect(200, send("GET", BASE + "?warehouseId=" + b, onlyBActor, null)).path("data");
        assertThat(onlyB.path("totalItems").asLong()).isZero();
        assertThat(onlyB.path("items").size()).isZero();
        assertThat(expect(200, send("GET", BASE + "/filters/warehouses", onlyBActor, null))
                .at("/data/totalItems").asLong()).isZero();
        expect(404, send("GET", BASE + "/" + id, onlyBActor, null));
        expect(404, send("GET", BASE + "/" + id + "/history", onlyBActor, null));
        expect(404, send("GET", BASE + "/" + id + "/assignees", onlyBActor, null));
        expect(404, send("POST", BASE + "/" + id + "/start", onlyBActor, command(task, "B only cannot mutate")));
        expect(403, send("GET", BASE, actor("CUSTOMER"), null));
        grant(root, staff, null, READ, "ALLOW", 403);
        grant(reader, staff, a, READ, "ALLOW", 403);
        for (String role : List.of("ADMIN", "STAFF", "SUPER_ADMIN")) {
            var roleState = expect(200, send("GET", "/api/v1/admin/roles/" + role + "/permissions", root, null)).path("data");
            expect(403, send("PUT", "/api/v1/admin/roles/" + role + "/permissions/" + READ, root,
                    Map.of("version", roleState.path("version").asText(), "granted", true, "reason", "Illegal role wide grant")));
        }
        JsonNode onlyA = expect(200, send("GET", BASE + "?warehouseId=" + a, staff, null)).path("data");
        assertThat(onlyA.path("totalItems").asLong()).isZero();
        assertThat(onlyA.path("items").size()).isZero();
        assertThat(expect(200, send("GET", BASE + "/filters/warehouses", staff, null)).at("/data/totalItems").asLong()).isZero();
        assertThat(expect(200, send("GET", BASE + "/filters/assignees", staff, null)).at("/data/totalItems").asLong()).isZero();
        expect(404, send("GET", BASE + "/" + id, staff, null));
        expect(404, send("GET", BASE + "/" + id + "/history", staff, null));
        expect(404, send("GET", BASE + "/" + id + "/assignees", staff, null));
        expect(404, send("POST", BASE + "/" + id + "/start", staff, command(task, "Not enough warehouses")));
        setWarehouse(staff, b, true);
        grant(root, staff, b, READ, "ALLOW", 200);
        JsonNode all = expect(200, send("GET", BASE + "?warehouseId=" + a + "&size=1", staff, null)).path("data");
        assertThat(all.path("totalItems").asLong()).isEqualTo(1);
        assertThat(all.path("items").get(0).path("id").asText()).isEqualTo(id);
        expect(403, send("POST", BASE + "/" + id + "/start", staff, command(task, "Read but not all manage")));
        grant(root, staff, b, MANAGE, "ALLOW", 200);
        expect(403, send("POST", BASE + "/" + id + "/handoff", staff, command(task, "Manage alone cannot hand off")));
        var candidates = expect(200, send("GET", BASE + "/" + id + "/assignees", staff, null));
        assertThat(candidates.toString()).contains(staff.id().toString()).doesNotContain(other.id().toString(), onlyBActor.id().toString());
        var invalidAssignee = command(detail(id, staff), "Assign cross scope");
        invalidAssignee.put("assigneeId", other.id().toString());
        expect(403, send("POST", BASE + "/" + id + "/assign", staff, invalidAssignee));
        var assignment = command(detail(id, staff), "Self assigned authorized handler");
        assignment.put("assigneeId", staff.id().toString());
        JsonNode assigned = expect(200, send("POST", BASE + "/" + id + "/assign", staff, assignment)).path("data");
        assertThat(expect(200, send("GET", BASE + "/filters/assignees", staff, null)).toString()).contains(staff.id().toString());
        assertThat(expect(200, send("GET", BASE + "/filters/assignees", onlyBActor, null)).at("/data/totalItems").asLong()).isZero();
        var availableWarehouses = expect(200, send("GET", BASE + "/filters/warehouses", staff, null)).path("data");
        assertThat(availableWarehouses.path("totalItems").asLong()).isEqualTo(2);
        assertThat(availableWarehouses.toString()).contains(a.toString(), b.toString());

        // Revoke explicit READ without touching assignment or MANAGE. Existing token and
        // previously committed idempotent replay must not reveal the inaccessible task.
        grant(root, staff, b, READ, "DENY", 200);
        expect(404, send("GET", BASE + "/" + id, staff, null));
        expect(404, send("GET", BASE + "/" + id + "/history", staff, null));
        expect(404, send("POST", BASE + "/" + id + "/assign", staff, assignment));
        assertThat(expect(200, send("GET", BASE + "?warehouseId=" + b, staff, null)).at("/data/totalItems").asLong()).isZero();
        assertThat(expect(200, send("GET", BASE + "/filters/warehouses", staff, null)).at("/data/totalItems").asLong()).isZero();
        assertThat(expect(200, send("GET", BASE + "/filters/assignees", staff, null)).at("/data/totalItems").asLong()).isZero();
        grant(root, staff, b, READ, "ALLOW", 200);
        assertThat(expect(200, send("POST", BASE + "/" + id + "/assign", staff, assignment)).path("data")).isEqualTo(assigned);

        // Independently revoke the warehouse assignment while preserving the same login token.
        setWarehouse(staff, b, false);
        expect(404, send("GET", BASE + "/" + id, staff, null));
        expect(404, send("GET", BASE + "/" + id + "/history", staff, null));
        expect(404, send("POST", BASE + "/" + id + "/assign", staff, assignment));
        assertThat(expect(200, send("GET", BASE + "?warehouseId=" + a, staff, null)).at("/data/totalItems").asLong())
                .isZero();

        Fixture ambiguous = fixture(1, true, null);
        String ambiguousShip = create(ambiguous).path("id").asText();
        changeStatus(ambiguousShip, "FAILED");
        JsonNode incomplete = oneTask(ambiguous, "DELIVERY_FAILED");
        assertThat(incomplete.path("scopeStatus").asText()).isEqualTo("INCOMPLETE");
        UUID known = ambiguous.warehouseIds().get(0);
        setWarehouse(staff, known, true);
        grant(root, staff, known, READ, "ALLOW", 200);
        grant(root, staff, known, MANAGE, "ALLOW", 200);
        assertThat(expect(200, send("GET", BASE + "?warehouseId=" + known, staff, null)).at("/data/totalItems").asLong())
                .isZero();
        expect(404, send("GET", BASE + "/" + incomplete.path("id").asText(), staff, null));
    }

    @Test
    void sourceAndTaskAuditRollbackAndConcurrentCommandsUseOneRevision() throws Exception {
        Fixture f = fixture(1, false, null);
        String shipmentId = create(f).path("id").asText();
        var original = sourceSnapshot(f);
        jdbc.execute("CREATE TRIGGER f09_reject_history BEFORE INSERT ON shipment_exception_task_history FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='F09 rollback fixture'");
        try {
            assertThat(send("PATCH", SHIPMENTS + "/" + shipmentId + "/status", root,
                    Map.of("status", "FAILED", "description", "Rollback test")).statusCode()).isGreaterThanOrEqualTo(400);
            assertThat(sourceSnapshot(f)).isEqualTo(original);
            assertThat(tasksFor(f)).isEmpty();
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS f09_reject_history");
        }
        changeStatus(shipmentId, "FAILED");
        JsonNode task = oneTask(f, "DELIVERY_FAILED");
        String id = task.path("id").asText();
        var source = sourceSnapshot(f);
        jdbc.execute("CREATE TRIGGER f09_reject_history BEFORE INSERT ON shipment_exception_task_history FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='F09 task rollback fixture'");
        var rolledBack = command(task, "Audit failure cannot commit state");
        try {
            assertThat(send("POST", BASE + "/" + id + "/start", reader, rolledBack).statusCode()).isGreaterThanOrEqualTo(400);
            assertThat(detail(id, reader).path("writeVersion")).isEqualTo(task.path("writeVersion"));
            assertThat(detail(id, reader).path("taskState").asText()).isEqualTo("OPEN");
            assertThat(sourceSnapshot(f)).isEqualTo(source);
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS f09_reject_history");
        }
        // Reuse the aborted key: no receipt from the rolled-back command may survive.
        var a = http.sendAsync(request("POST", BASE + "/" + id + "/start", reader, rolledBack), HttpResponse.BodyHandlers.ofString());
        var b = http.sendAsync(request("POST", BASE + "/" + id + "/start", reader, command(task, "Concurrent start")), HttpResponse.BodyHandlers.ofString());
        assertThat(List.of(a.get(20, TimeUnit.SECONDS).statusCode(), b.get(20, TimeUnit.SECONDS).statusCode()))
                .containsExactlyInAnyOrder(200, 409);
        assertThat(detail(id, reader).path("taskState").asText()).isEqualTo("IN_PROGRESS");
        assertThat(sourceSnapshot(f)).isEqualTo(source);
    }

    private Fixture fixture(int warehouseCount, boolean ambiguousHistory, CarrierProviderType type) {
        String key = UUID.randomUUID().toString();
        var user = new com.locnguyen.ecommerce.domains.user.entity.User();
        user.setEmail("fixture-order-" + key + "@example.test");
        user.setPasswordHash("not-used");
        Customer customer = customers.saveAndFlush(new Customer(users.saveAndFlush(user)));
        Order order = new Order();
        order.setCustomer(customer);
        order.setOrderCode("F09-" + key);
        order.setReceiverName("Synthetic receiver");
        order.setReceiverPhone("0900000000");
        order.setShippingStreet("Test Street");
        order.setShippingWard("Test Ward");
        order.setShippingDistrict("Test District");
        order.setShippingCity("Test City");
        BigDecimal total = UNIT_PRICE.multiply(BigDecimal.valueOf(warehouseCount));
        order.setSubTotal(total);
        order.setTotalAmount(total);
        order.setStatus(OrderStatus.PROCESSING);
        order.setPaymentMethod(PaymentMethod.COD);
        order.setPaymentStatus(PaymentStatus.PENDING);
        UUID carrierId = null;
        if (type != null) {
            Carrier carrier = new Carrier();
            carrier.setName("Fixture Carrier " + key);
            carrier.setCode("F09-" + key);
            carrier.setProviderType(type);
            carrier = carriers.saveAndFlush(carrier);
            if (type == CarrierProviderType.AHAMOVE) {
                CarrierConfig config = new CarrierConfig();
                config.setCarrier(carrier);
                config.setEnabled(true);
                carrierConfigs.saveAndFlush(config);
            }
            carrierId = carrier.getId();
            order.setCarrierId(carrierId);
            order.setCarrierName(carrier.getName());
            order.setCarrierCode(carrier.getCode());
            order.setCarrierProviderType(type);
        }

        List<UUID> warehouseIds = new ArrayList<>();
        List<ReserveStockRequest> holds = new ArrayList<>();
        for (int i = 0; i < warehouseCount; i++) {
            String unique = key + "-" + i;
            Product product = new Product();
            product.setName("Synthetic " + unique);
            product.setSlug("f09-" + unique);
            product.setStatus(ProductStatus.PUBLISHED);
            product = products.saveAndFlush(product);
            ProductVariant variant = new ProductVariant();
            variant.setProduct(product);
            variant.setSku("F09-" + unique);
            variant.setVariantName("Default");
            variant.setBasePrice(UNIT_PRICE);
            variant = variants.saveAndFlush(variant);
            Warehouse warehouse = new Warehouse();
            warehouse.setCode("F09-" + unique);
            warehouse.setName("Synthetic warehouse " + unique);
            warehouse = warehouses.saveAndFlush(warehouse);
            warehouseIds.add(warehouse.getId());
            Inventory stock = new Inventory();
            stock.setVariant(variant);
            stock.setWarehouse(warehouse);
            stock.setOnHand(10);
            stock.setReserved(0);
            inventories.saveAndFlush(stock);

            OrderItem item = new OrderItem();
            item.setOrder(order);
            item.setVariant(variant);
            item.setProductName(product.getName());
            item.setVariantName(variant.getVariantName());
            item.setSku(variant.getSku());
            item.setQuantity(1);
            item.setUnitPrice(UNIT_PRICE);
            item.setSalePrice(UNIT_PRICE);
            item.setLineTotal(UNIT_PRICE);
            order.getItems().add(item);
            ReserveStockRequest hold = new ReserveStockRequest();
            hold.setVariantId(variant.getId());
            hold.setWarehouseId(warehouse.getId());
            hold.setReferenceType("ORDER");
            hold.setReferenceId(order.getOrderCode());
            hold.setQuantity(1);
            hold.setExpiresAt(LocalDateTime.now().plusHours(1));
            holds.add(hold);
        }
        order = orders.saveAndFlush(order);
        for (ReserveStockRequest hold : holds) inventory.reserveStock(hold);
        if (ambiguousHistory) {
            // Produce historical ambiguity through actual release/reserve calls, not SQL state mutation.
            inventory.releaseStock("ORDER", order.getOrderCode());
            for (ReserveStockRequest hold : holds) inventory.reserveStock(hold);
        }
        Payment payment = new Payment();
        payment.setOrder(order);
        payment.setPaymentCode("F09-" + key);
        payment.setMethod(PaymentMethod.COD);
        payment.setAmount(total);
        payments.saveAndFlush(payment);
        return new Fixture(order.getId(), order.getOrderCode(), warehouseIds, carrierId);
    }

    private Map<String, Object> createBody(Fixture f) {
        return f.carrierId() == null
                ? Map.of("orderId", f.orderId().toString(), "carrier", "Manual fixture", "useManualCarrier", true)
                : Map.of("orderId", f.orderId().toString(), "carrierId", f.carrierId().toString());
    }

    private JsonNode create(Fixture f) throws Exception {
        return expect(201, send("POST", SHIPMENTS, root, createBody(f))).path("data");
    }

    private ShippingOrderResult bookingSuccess() {
        String reference = UUID.randomUUID().toString();
        return ShippingOrderResult.builder().carrierShipmentId(reference).trackingNumber(reference).rawStatus("PENDING").build();
    }

    private void changeStatus(String shipmentId, String status) throws Exception {
        expect(200, send("PATCH", SHIPMENTS + "/" + shipmentId + "/status", root,
                Map.of("status", status, "description", "Synthetic accepted " + status)));
    }

    private void rawSync(String shipmentId, String raw) throws Exception {
        when(provider.getTracking(any(), any())).thenReturn(ShipmentTrackingResult.builder()
                .rawStatus(raw).status(ahamove.mapStatus(raw)).description("Provider fixture " + raw).build());
        expect(200, send("POST", SHIPMENTS + "/" + shipmentId + "/provider/sync", root, null));
    }

    private String onlyBookingStatus(Fixture f) {
        return jdbc.queryForObject("SELECT status FROM shipment_booking_attempts WHERE shipment_id IN (SELECT id FROM shipments WHERE order_id=?)",
                String.class, f.orderId().toString());
    }

    private String cancellationStatus(Fixture f) {
        return jdbc.queryForObject("SELECT status FROM shipment_cancellation_operations WHERE order_id=?", String.class, f.orderId().toString());
    }

    private Map<String, Object> sourceSnapshot(Fixture f) {
        String id = f.orderId().toString();
        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("orders", snapshotRows("SELECT * FROM orders WHERE id=?", id));
        snapshot.put("orderItems", snapshotRows("SELECT * FROM order_items WHERE order_id=? ORDER BY id", id));
        snapshot.put("shipments", snapshotRows("SELECT * FROM shipments WHERE order_id=? ORDER BY id", id));
        snapshot.put("booking", snapshotRows("SELECT * FROM shipment_booking_attempts WHERE shipment_id IN (SELECT id FROM shipments WHERE order_id=?) ORDER BY id", id));
        snapshot.put("cancellation", snapshotRows("SELECT * FROM shipment_cancellation_operations WHERE order_id=? ORDER BY id", id));
        snapshot.put("events", snapshotRows("SELECT * FROM shipment_events WHERE shipment_id IN (SELECT id FROM shipments WHERE order_id=?) ORDER BY id", id));
        snapshot.put("holds", snapshotRows("SELECT * FROM inventory_reservations WHERE reference_type='ORDER' AND reference_id=? ORDER BY id", f.orderCode()));
        snapshot.put("inventory", snapshotRows("SELECT * FROM inventories WHERE variant_id IN (SELECT variant_id FROM order_items WHERE order_id=?) ORDER BY id", id));
        snapshot.put("movements", snapshotRows("SELECT * FROM stock_movements WHERE reference_type='ORDER' AND reference_id=? ORDER BY id", f.orderCode()));
        snapshot.put("payments", snapshotRows("SELECT * FROM payments WHERE order_id=? ORDER BY id", id));
        snapshot.put("refunds", snapshotRows("SELECT * FROM payment_refunds WHERE payment_id IN (SELECT id FROM payments WHERE order_id=?) ORDER BY id", id));
        snapshot.put("transactions", snapshotRows("SELECT * FROM payment_transactions WHERE payment_id IN (SELECT id FROM payments WHERE order_id=?) ORDER BY id", id));
        return snapshot;
    }

    private List<Map<String, Object>> snapshotRows(String query, String parameter) {
        return jdbc.queryForList(query, parameter).stream().map(row -> {
            Map<String, Object> normalized = new HashMap<>(row);
            normalized.replaceAll((key, value) -> value instanceof byte[] bytes ? java.util.HexFormat.of().formatHex(bytes) : value);
            return normalized;
        }).toList();

    }

    private List<JsonNode> tasksFor(Fixture f) throws Exception {
        // Use an independent persisted ID lookup for the assertion; only public HTTP detail is consumed.
        List<String> ids = jdbc.queryForList("SELECT id FROM shipment_exception_tasks WHERE order_id=? ORDER BY id",
                String.class, f.orderId().toString());
        List<JsonNode> result = new ArrayList<>();
        for (String taskId : ids) result.add(detail(taskId, reader));
        return result;
    }

    private JsonNode oneTask(Fixture f, String family) throws Exception {
        List<JsonNode> matches = tasksFor(f).stream().filter(node -> family.equals(node.path("sourceFamily").asText())).toList();
        assertThat(matches).hasSize(1);
        return matches.get(0);
    }

    private JsonNode detail(String id, Actor actor) throws Exception {
        return expect(200, send("GET", BASE + "/" + id, actor, null)).path("data");
    }

    private Map<String, Object> command(JsonNode task, String reason) {
        assertThat(task.hasNonNull("writeVersion")).isTrue();
        return new HashMap<>(Map.of("writeVersion", task.get("writeVersion"),
                "idempotencyKey", UUID.randomUUID().toString(), "reason", reason));
    }

    private Actor actor(String role) throws Exception {
        UUID id = UUID.randomUUID();
        String email = id + "@exception.example.test";
        jdbc.update("""
                INSERT INTO users(id,email,password_hash,first_name,last_name,created_at,updated_at)
                VALUES (?,?,?,'Exception','Fixture',NOW(),NOW())
                """, id.toString(), email, encoder.encode(PASSWORD));
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name=?", id.toString(), role);
        if ("CUSTOMER".equals(role)) {
            jdbc.update("INSERT INTO customers(id,user_id,created_at,updated_at) VALUES(?,?,NOW(),NOW())",
                    UUID.randomUUID().toString(), id.toString());
        }
        String token = expect(200, send("POST", "/api/v1/auth/login", null, Map.of("email", email, "password", PASSWORD)))
                .at("/data/tokens/accessToken").asText();
        assertThat(token).isNotBlank();
        return new Actor(id, token);
    }

    private void setWarehouse(Actor target, UUID warehouse, boolean assigned) throws Exception {
        String path = USERS + target.id() + "/warehouse-assignments";
        String version = expect(200, send("GET", path, root, null)).at("/data/version").asText();
        expect(200, send("PUT", path + "/" + warehouse, root,
                Map.of("assigned", assigned, "version", version, "reason", "F09 isolated fixture")));
    }

    private void grant(Actor by, Actor target, UUID warehouse, String code, String mode, int expected) throws Exception {
        String path = USERS + target.id() + "/permissions";
        String version = expect(200, send("GET", path + (warehouse == null ? "" : "?warehouseId=" + warehouse), root, null))
                .at("/data/version").asText();
        expect(expected, send("PUT", path + "/" + code + "/override", by,
                Map.of("scope", Map.of("type", warehouse == null ? "GLOBAL" : "WAREHOUSE",
                                "key", warehouse == null ? "" : warehouse.toString()),
                        "mode", mode, "version", version, "reason", "F09 isolated fixture")));
    }

    private HttpResponse<String> send(String method, String path, Actor actor, Map<String, Object> body) throws Exception {
        return http.send(request(method, path, actor, body), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(String method, String path, Actor actor, Map<String, Object> body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(25)).header("Content-Type", "application/json");
        if (actor != null) builder.header("Authorization", "Bearer " + actor.token());
        return builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
    }

    private JsonNode expect(int status, HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).as("HTTP status for %s", response.uri()).isEqualTo(status);
        return json.readTree(response.body());
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(15, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private record Fixture(UUID orderId, String orderCode, List<UUID> warehouseIds, UUID carrierId) {}
    private record Actor(UUID id, String token) {}
}
