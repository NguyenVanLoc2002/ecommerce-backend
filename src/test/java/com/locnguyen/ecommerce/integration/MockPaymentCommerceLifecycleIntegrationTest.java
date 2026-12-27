package com.locnguyen.ecommerce.integration;

import com.locnguyen.ecommerce.infrastructure.payment.paypal.PaypalClient;
import com.locnguyen.ecommerce.infrastructure.payment.paypal.PaypalPaymentProvider;
import com.locnguyen.ecommerce.infrastructure.payment.paypal.dto.PaypalLink;
import com.locnguyen.ecommerce.infrastructure.payment.paypal.dto.PaypalRefundDetails;

import com.locnguyen.ecommerce.common.time.RecordedEventClock;
import com.locnguyen.ecommerce.common.time.RecordedEventSource;
import com.locnguyen.ecommerce.common.time.UtcEpochMicrosConverter;
import com.locnguyen.ecommerce.domains.payment.dto.PaymentCaptureRequest;
import com.locnguyen.ecommerce.domains.payment.provider.PaymentProviderCaptureResult;
import com.locnguyen.ecommerce.infrastructure.payment.mock.MockPaymentProvider;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.locnguyen.ecommerce.domains.shippingpolicy.model.FreeShippingModels;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.security.JwtTokenProvider;
import com.locnguyen.ecommerce.domains.address.entity.Address;
import com.locnguyen.ecommerce.domains.carrier.entity.Carrier;
import com.locnguyen.ecommerce.domains.carrier.enums.CarrierProviderType;
import com.locnguyen.ecommerce.domains.carrier.repository.CarrierRepository;
import com.locnguyen.ecommerce.domains.shipment.repository.ShipmentRepository;
import com.locnguyen.ecommerce.domains.shippingpolicy.service.FreeShippingPolicyService;
import com.locnguyen.ecommerce.domains.shippingpolicy.model.FreeShippingModels.Change;
import org.springframework.jdbc.core.simple.JdbcClient;
import javax.sql.DataSource;
import com.locnguyen.ecommerce.domains.address.repository.AddressRepository;
import com.locnguyen.ecommerce.domains.cart.dto.AddCartItemRequest;
import com.locnguyen.ecommerce.domains.cart.enums.CartStatus;
import com.locnguyen.ecommerce.domains.cart.repository.CartRepository;
import com.locnguyen.ecommerce.domains.cart.service.CartService;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.customer.repository.CustomerRepository;
import com.locnguyen.ecommerce.domains.inventory.entity.Inventory;
import com.locnguyen.ecommerce.domains.inventory.entity.Warehouse;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryRepository;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryReservationRepository;
import com.locnguyen.ecommerce.domains.order.checkout.InventoryScheduler;
import com.locnguyen.ecommerce.domains.inventory.service.InventoryService;
import com.locnguyen.ecommerce.domains.inventory.dto.ReserveStockRequest;
import com.locnguyen.ecommerce.domains.inventory.repository.WarehouseRepository;
import com.locnguyen.ecommerce.domains.carrier.dto.DeliveryEstimateResponse;
import com.locnguyen.ecommerce.domains.order.dto.CreateOrderRequest;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.order.entity.OrderDeliverySla;
import com.locnguyen.ecommerce.domains.review.dto.CreateReviewRequest;
import com.locnguyen.ecommerce.domains.review.service.ReviewService;
import com.locnguyen.ecommerce.domains.order.dto.OrderFilter;
import com.locnguyen.ecommerce.domains.order.dto.OrderResponse;
import com.locnguyen.ecommerce.domains.order.enums.OrderStatus;
import com.locnguyen.ecommerce.domains.order.enums.PaymentMethod;
import com.locnguyen.ecommerce.domains.order.enums.PaymentStatus;
import com.locnguyen.ecommerce.domains.order.service.OrderService;
import com.locnguyen.ecommerce.domains.payment.dto.InitPaymentRequest;
import com.locnguyen.ecommerce.domains.payment.dto.PaymentCallbackRequest;
import com.locnguyen.ecommerce.domains.payment.entity.Payment;
import com.locnguyen.ecommerce.domains.payment.entity.PaymentRefund;
import com.locnguyen.ecommerce.domains.payment.entity.PaymentTransaction;
import com.locnguyen.ecommerce.domains.payment.enums.PaymentProviderType;
import com.locnguyen.ecommerce.domains.payment.enums.PaymentRecordStatus;
import com.locnguyen.ecommerce.domains.payment.enums.TransactionStatus;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentRepository;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentTransactionRepository;
import com.locnguyen.ecommerce.domains.payment.service.PaymentService;
import com.locnguyen.ecommerce.domains.product.entity.Product;
import com.locnguyen.ecommerce.domains.product.enums.ProductStatus;
import com.locnguyen.ecommerce.domains.product.repository.ProductRepository;
import com.locnguyen.ecommerce.domains.productvariant.entity.ProductVariant;
import com.locnguyen.ecommerce.domains.productvariant.repository.ProductVariantRepository;
import com.locnguyen.ecommerce.domains.user.entity.User;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.repository.RoleRepository;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import com.locnguyen.ecommerce.domains.order.repository.OrderItemRepository;
import com.locnguyen.ecommerce.domains.promotion.entity.Promotion;
import com.locnguyen.ecommerce.domains.promotion.entity.Voucher;
import com.locnguyen.ecommerce.domains.promotion.enums.DiscountType;
import com.locnguyen.ecommerce.domains.promotion.repository.PromotionRepository;
import com.locnguyen.ecommerce.domains.promotion.repository.VoucherRepository;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.order.repository.OrderRepository;
import com.locnguyen.ecommerce.domains.notification.repository.NotificationRepository;
import com.locnguyen.ecommerce.domains.returns.dto.CreateReturnRequest;
import com.locnguyen.ecommerce.domains.returns.dto.ExchangeResponse;
import com.locnguyen.ecommerce.domains.returns.dto.ExchangeSelection;
import com.locnguyen.ecommerce.domains.returns.enums.ExchangeStatus;
import com.locnguyen.ecommerce.domains.returns.repository.ReturnExchangeRepository;
import com.locnguyen.ecommerce.domains.returns.service.ExchangeService;
import com.locnguyen.ecommerce.domains.returns.service.ReturnRefundService;
import com.locnguyen.ecommerce.domains.payment.enums.RefundStatus;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentRefundRepository;
import com.locnguyen.ecommerce.domains.payment.service.PaymentRefundService;
import com.locnguyen.ecommerce.domains.invoice.service.InvoiceService;
import com.locnguyen.ecommerce.domains.returns.dto.ReturnDecisionRequest;
import com.locnguyen.ecommerce.domains.returns.dto.ReturnHandlingRequest;
import com.locnguyen.ecommerce.domains.returns.enums.ReturnPolicy;
import com.locnguyen.ecommerce.domains.returns.enums.ReturnReason;
import com.locnguyen.ecommerce.domains.returns.repository.ReturnDecisionRepository;
import com.locnguyen.ecommerce.domains.returns.enums.ReturnStatus;
import com.locnguyen.ecommerce.domains.returns.service.OrderReturnService;
import com.sun.net.httpserver.HttpServer;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import com.locnguyen.ecommerce.domains.payment.dto.RefundRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class MockPaymentCommerceLifecycleIntegrationTest {

    private static final String TEST_CARRIER_ENCRYPTION_KEY =
            Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
    private static final String TEST_JWT_SECRET = UUID.randomUUID().toString() + UUID.randomUUID();
    private static final int ORDER_QUANTITY = 2;
    private static final int INITIAL_ON_HAND = 10;
    private static final UUID F11_EDITOR = UUID.randomUUID();
    private static final UUID F11_PUBLISHER = UUID.randomUUID();

    @Container
    static final MariaDBContainer<?> MARIADB = new MariaDBContainer<>("mariadb:11.4")
            .withDatabaseName("ecommerce_test")
            .withUsername("test")
            .withPassword("test");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void configureDataSource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getProperty("issue34.benchmark.jdbc", MARIADB.getJdbcUrl()));
        if (Boolean.getBoolean("issue34.benchmark.baseline")) {
            registry.add("spring.flyway.enabled", () -> false);
        }
        registry.add("spring.datasource.username", MARIADB::getUsername);
        registry.add("spring.datasource.password", MARIADB::getPassword);
        registry.add("spring.datasource.driver-class-name", MARIADB::getDriverClassName);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("app.carrier.mock.enabled", () -> true);
        // Isolated historical snapshot test only; editorial policy is not a checkout pricing rule.
        registry.add("app.shipping.policy.publication-enabled", () -> true);
        registry.add("app.shipping.policy.editors", F11_EDITOR::toString);
        registry.add("app.shipping.policy.publishers", F11_PUBLISHER::toString);
        registry.add("app.tax.storefront-vat-inclusive", () -> true);
        registry.add("app.membership.effective-at", () -> "2020-01-01T00:00:00");
        registry.add("app.jwt.secret", () -> TEST_JWT_SECRET);
        registry.add("app.carrier.config-encryption-key", () -> TEST_CARRIER_ENCRYPTION_KEY);
        registry.add("app.jwt.access-token-expiration", () -> 900000);
    }

    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private CarrierRepository carrierRepository;
    @Autowired private ShipmentRepository shipmentRepository;
    @Autowired private ObjectMapper objectMapper;
    @LocalServerPort private int serverPort;
    @Autowired private FreeShippingPolicyService freeShippingPolicy;
    @Autowired private JwtTokenProvider tokenProvider;
    @Autowired private com.locnguyen.ecommerce.domains.payment.service.impl.FinanceReportReader financeReader;
    @Autowired private JdbcClient jdbc;
    @Autowired private DataSource dataSource;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private AddressRepository addressRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository productVariantRepository;
    @Autowired private WarehouseRepository warehouseRepository;
    @Autowired private InventoryRepository inventoryRepository;
    @Autowired private InventoryReservationRepository reservationRepository;
    @Autowired private InventoryScheduler inventoryScheduler;
    @Autowired private InventoryService inventoryService;
    @Autowired private CartRepository cartRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private PaymentTransactionRepository paymentTransactionRepository;
    @Autowired private CartService cartService;
    @Autowired private OrderService orderService;
    @Autowired private ReviewService reviewService;
    @Autowired private PaymentService paymentService;
    @Autowired private MockMvc mockMvc;
    @Autowired private EntityManager entityManager;
    @Autowired private OrderItemRepository orderItemRepository;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private VoucherRepository voucherRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderReturnService returnService;
    @Autowired private ExchangeService exchangeService;
    @Autowired private ReturnRefundService returnRefundService;
    @Autowired private PaymentRefundService paymentRefundService;
    @Autowired private PaymentRefundRepository paymentRefundRepository;

    @SpyBean private RecordedEventClock recordedEventClock;
    @SpyBean private MockPaymentProvider mockPaymentProvider;
    @SpyBean private PaypalClient paypalClient;
    @SpyBean private PaypalPaymentProvider paypalProvider;
    @Autowired private JdbcTemplate finJdbc;
    private static final Instant FIN_MIDNIGHT = LocalDate.of(2026, 12, 26)
            .atStartOfDay(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();

    private void finClock(Instant instant) {
        org.mockito.Mockito.doReturn(instant).when(recordedEventClock).now();
    }

    private long finMicros(Instant instant) {
        return new UtcEpochMicrosConverter().convertToDatabaseColumn(instant);
    }

    private void assertCanonical(String table, String prefix, UUID id, Instant expected, RecordedEventSource source) {
        var row = finJdbc.queryForMap("SELECT " + prefix + "_recorded_at_utc_us AS recorded, "
                + prefix + "_recorded_source AS source FROM " + table + " WHERE id=?", id.toString());
        if (expected == null) {
            assertThat(row.get("recorded")).isNull();
            assertThat(row.get("source")).isNull();
        } else {
            assertThat(((Number) row.get("recorded")).longValue()).isEqualTo(finMicros(expected));
            assertThat(row.get("source")).isEqualTo(source.name());
            Long jdbcReadback = finJdbc.queryForObject("SELECT " + prefix + "_recorded_at_utc_us FROM " + table
                    + " WHERE id=?", (rs, n) -> rs.getObject(1, Long.class), id.toString());
            assertThat(jdbcReadback).isEqualTo(finMicros(expected));
        }
    }

    @Test
    void fin01ActualCheckoutCodLegacyRefundUsesControlledUtcBothHalfOpenBoundaries() {
        assertThat(FIN_MIDNIGHT.atOffset(ZoneOffset.ofHours(7)).toInstant()).isEqualTo(FIN_MIDNIGHT);
        assertThat(FIN_MIDNIGHT.atOffset(ZoneOffset.ofHours(-5)).toInstant()).isEqualTo(FIN_MIDNIGHT);
        Instant end = FIN_MIDNIGHT.plusSeconds(86_400);
        for (Instant target : List.of(FIN_MIDNIGHT.minusNanos(1_000), FIN_MIDNIGHT,
                FIN_MIDNIGHT.plusNanos(1_000), end.minusNanos(1_000), end, end.plusNanos(1_000))) {
            var fixture = createFixture();
            addProductToCart(fixture);
            CreateOrderRequest input = new CreateOrderRequest();
            input.setShippingAddressId(fixture.addressId());
            input.setPaymentMethod(PaymentMethod.COD);
            String key = UUID.randomUUID().toString();
            // Exercise actual writer at controlled microseconds, not a post-write ORM fixture edit.
            Instant highPrecision = target.plusNanos(789);
            finClock(highPrecision);
            orderService.previewOrder(fixture.customer(),input);
            assertThat(finJdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE customer_id=?",Integer.class,fixture.customer().getId().toString())).isZero();
            var order = orderService.createOrder(fixture.customer(), input, key);
            UUID id = order.getId();
            var payment = paymentRepository.findByOrderId(id).orElseThrow();
            assertCanonical("orders", "creation", id, target, RecordedEventSource.ORDER_CHECKOUT_V1);
            assertThat(orderRepository.findById(id).orElseThrow().getCreationRecordedAtUtc()).isEqualTo(target);
            assertCanonical("payments", "collection", payment.getId(), null, null);
            finClock(highPrecision.plusSeconds(4));
            assertThat(orderService.createOrder(fixture.customer(), input, key).getId()).isEqualTo(id);
            assertCanonical("orders", "creation", id, target, RecordedEventSource.ORDER_CHECKOUT_V1);
            finClock(highPrecision);
            paymentService.completeCodPayment(id);
            assertCanonical("payments", "collection", payment.getId(), target, RecordedEventSource.PAYMENT_COD_V1);
            assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getCollectionRecordedAtUtc()).isEqualTo(target);
            var persisted = orderRepository.findById(id).orElseThrow();
            persisted.setStatus(OrderStatus.DELIVERED);
            orderRepository.saveAndFlush(persisted);
            orderService.completeOrder(id);
            var refund = paymentRefundService.initiateRefund(payment.getId(), new RefundRequest(payment.getAmount(), "FIN fixture", null));
            var reservation = paymentRefundRepository.findByPaymentIdOrderByCreatedAtDesc(payment.getId()).get(0);
            UUID refundId = reservation.getId();
            assertCanonical("payment_refunds", "completion", refundId, null, null);
            finClock(highPrecision);
            String reference = "FIN01-" + UUID.randomUUID();
            paymentRefundService.completeRefund(refund.refundCode(), reference);
            finClock(highPrecision.plusSeconds(2));
            paymentRefundService.completeRefund(refund.refundCode(), reference);
            assertCanonical("payment_refunds", "completion", refundId, target, RecordedEventSource.REFUND_FINALIZE_V1);
            assertThat(paymentRefundRepository.findById(refundId).orElseThrow().getCompletionRecordedAtUtc()).isEqualTo(target);
            assertCanonical("payments", "collection", payment.getId(), target, RecordedEventSource.PAYMENT_COD_V1);
            assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getStatus()).isEqualTo(PaymentRecordStatus.REFUNDED);
            assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getAmount()).isEqualByComparingTo(payment.getAmount());
            assertThat(paymentRefundRepository.findById(refundId).orElseThrow().getAmount()).isEqualByComparingTo(payment.getAmount());
            assertThat(paymentTransactionRepository.findByPaymentIdOrderByCreatedAtDesc(payment.getId()))
                    .filteredOn(t -> t.getStatus() == TransactionStatus.REFUNDED).hasSize(1);
            boolean in = !target.isBefore(FIN_MIDNIGHT) && target.isBefore(end);
            for (String[] def : List.of(new String[]{"orders","creation",id.toString()},
                    new String[]{"payments","collection",payment.getId().toString()},
                    new String[]{"payment_refunds","completion",refundId.toString()})) {
                String col = def[1] + "_recorded_at_utc_us";
                assertThat(finJdbc.queryForObject("SELECT COUNT(*) FROM " + def[0] + " WHERE id=? AND "
                                + col + ">=? AND " + col + "<?", Integer.class,
                        def[2],finMicros(FIN_MIDNIGHT),finMicros(end))).isEqualTo(in ? 1 : 0);
            }
            // Legacy DTO still has wall-clock date and no new API field.
            var legacyPayment = objectMapper.valueToTree(paymentService.getPaymentForCustomer(id, fixture.customer()));
            assertThat(legacyPayment.has("collectionRecordedAtUtc")).isFalse();
            assertThat(legacyPayment.has("paidAt")).isTrue();
            System.out.printf("FIN01_BOUNDARY zone=%s instant=%s utcMicros=%d inDay=%s%n",
                    ZoneId.systemDefault(),target,finMicros(target),in);
        }
    }

    @Test
    void fin01CaptureWebhookFailureAndConcurrentCaptureCallbackPreserveFirstEvent() throws Exception {
        for (String path : List.of("capture", "webhook", "race")) {
            var fixture = createFixture();
            addProductToCart(fixture);
            finClock(FIN_MIDNIGHT.minusNanos(1_000));
            var order = checkout(fixture);
            initiateMockPayment(order, fixture);
            var payment = paymentRepository.findByOrderId(order.getId()).orElseThrow();
            UUID paymentId = payment.getId();
            assertCanonical("payments","collection",paymentId,null,null);
            String token = "fin-capture-token-" + UUID.randomUUID();
            payment.setProviderOrderId(token); // synthetic provider authorization only, not a collection event
            paymentRepository.saveAndFlush(payment);
            var capture = new PaymentCaptureRequest();
            capture.setProvider("MOCK");
            capture.setProviderToken(token);
            org.mockito.Mockito.doReturn(Optional.of(PaymentProviderCaptureResult.builder()
                    .success(true).providerTxnId("fin-capture-" + UUID.randomUUID()).status("COMPLETED").build()))
                    .when(mockPaymentProvider).capturePayment(org.mockito.ArgumentMatchers.any(Payment.class),
                            org.mockito.ArgumentMatchers.eq(token));
            Instant target = FIN_MIDNIGHT.plusNanos(1_000);
            finClock(target);
            String reference = "fin-hook-" + UUID.randomUUID();
            String body = objectMapper.writeValueAsString(Map.of("orderCode",order.getOrderCode(),
                    "providerTxnId",reference,"status","SUCCESS"));
            if (path.equals("capture")) {
                paymentService.captureOnlinePayment(order.getId(),fixture.customer(),capture);
                assertCanonical("payments","collection",paymentId,target,RecordedEventSource.PAYMENT_CAPTURE_V1);
                finClock(target.plusSeconds(1));
                paymentService.captureOnlinePayment(order.getId(),fixture.customer(),capture);
                assertCanonical("payments","collection",paymentId,target,RecordedEventSource.PAYMENT_CAPTURE_V1);
            } else if (path.equals("webhook")) {
                String failed = objectMapper.writeValueAsString(Map.of("orderCode",order.getOrderCode(),
                        "providerTxnId","fin-fail-" + UUID.randomUUID(),"status","FAILED"));
                mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/webhooks/payment/MOCK")
                        .contentType("application/json").content(failed)).andExpect(status().isNoContent());
                assertCanonical("payments","collection",paymentId,null,null);
                mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/webhooks/payment/MOCK")
                        .contentType("application/json").content(body)).andExpect(status().isNoContent());
                assertCanonical("payments","collection",paymentId,target,RecordedEventSource.PAYMENT_WEBHOOK_V1);
                finClock(target.plusSeconds(1));
                mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/webhooks/payment/MOCK")
                        .contentType("application/json").content(body)).andExpect(status().isNoContent());
                assertCanonical("payments","collection",paymentId,target,RecordedEventSource.PAYMENT_WEBHOOK_V1);
            } else {
                var callback = new PaymentCallbackRequest();
                callback.setOrderCode(order.getOrderCode());
                callback.setProvider("MOCK");
                callback.setProviderTxnId(reference);
                callback.setStatus("SUCCESS");
                AtomicInteger calls = new AtomicInteger();
                org.mockito.Mockito.doAnswer(invocation -> target.plus(calls.getAndIncrement(), ChronoUnit.MICROS))
                        .when(recordedEventClock).now();
                CountDownLatch start = new CountDownLatch(1);
                CountDownLatch ready = new CountDownLatch(2);
                var a = CompletableFuture.runAsync(() -> {
                    ready.countDown(); awaitStart(start);
                    paymentService.captureOnlinePayment(order.getId(),fixture.customer(),capture);
                });
                var b = CompletableFuture.runAsync(() -> runCallback(ready,start,callback));
                awaitStart(ready); start.countDown();
                CompletableFuture.allOf(a,b).join();
                assertThat(calls.get()).isEqualTo(1);
                var actual = paymentRepository.findById(paymentId).orElseThrow();
                assertThat(actual.getCollectionRecordedSource()).isIn(RecordedEventSource.PAYMENT_CAPTURE_V1,
                        RecordedEventSource.PAYMENT_CALLBACK_V1);
                assertCanonical("payments","collection",paymentId,target,actual.getCollectionRecordedSource());
            }
            assertThat(paymentRepository.findById(paymentId).orElseThrow().getCollectionRecordedAtUtc()).isEqualTo(target);
            assertThat(paymentTransactionRepository.findByPaymentIdOrderByCreatedAtDesc(paymentId))
                    .filteredOn(t -> t.getStatus() == TransactionStatus.SUCCESS).hasSize(1);
            System.out.printf("FIN01_ONLINE zone=%s path=%s utcMicros=%d%n",
                    ZoneId.systemDefault(),path,finMicros(target));
        }
    }

    @Test
    void fin01WebhookReceiptLogSurvivesButCanonicalCollectionRollsBackAndRetryRecordsNewInstant() throws Exception {
        var fixture = createFixture();
        addProductToCart(fixture);
        finClock(FIN_MIDNIGHT.minusNanos(1_000));
        var order = checkout(fixture);
        initiateMockPayment(order,fixture);
        UUID paymentId = paymentRepository.findByOrderId(order.getId()).orElseThrow().getId();
        String reference = "fin-hook-rollback-" + UUID.randomUUID();
        String body = objectMapper.writeValueAsString(Map.of("orderCode",order.getOrderCode(),
                "providerTxnId",reference,"status","SUCCESS"));
        finJdbc.execute("CREATE TRIGGER fin01_fail_webhook_audit BEFORE INSERT ON payment_transactions FOR EACH ROW "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='FIN01 synthetic webhook canonical rollback'");
        try {
            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/webhooks/payment/MOCK")
                    .contentType("application/json").content(body)).andExpect(result -> assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(400));
            assertCanonical("payments","collection",paymentId,null,null);
            assertThat(paymentTransactionRepository.findByPaymentIdOrderByCreatedAtDesc(paymentId))
                    .filteredOn(t -> t.getStatus() == TransactionStatus.SUCCESS).isEmpty();
            // REQUIRES_NEW initial receipt is deliberately independent of the canonical financial transaction.
            assertThat(finJdbc.queryForObject("SELECT COUNT(*) FROM payment_webhook_logs WHERE provider_txn_id=? OR payload LIKE ?",
                    Integer.class,reference,"%"+reference+"%")).isPositive();
        } finally { finJdbc.execute("DROP TRIGGER IF EXISTS fin01_fail_webhook_audit"); }
        finClock(FIN_MIDNIGHT.plusNanos(1_000));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/webhooks/payment/MOCK")
                .contentType("application/json").content(body)).andExpect(status().isNoContent());
        assertCanonical("payments","collection",paymentId,FIN_MIDNIGHT.plusNanos(1_000),RecordedEventSource.PAYMENT_WEBHOOK_V1);
        finClock(FIN_MIDNIGHT.plusSeconds(1));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/webhooks/payment/MOCK")
                .contentType("application/json").content(body)).andExpect(status().isNoContent());
        assertCanonical("payments","collection",paymentId,FIN_MIDNIGHT.plusNanos(1_000),RecordedEventSource.PAYMENT_WEBHOOK_V1);
        assertThat(paymentTransactionRepository.findByPaymentIdOrderByCreatedAtDesc(paymentId))
                .filteredOn(t -> t.getStatus() == TransactionStatus.SUCCESS).hasSize(1);
    }

    @Test
    void fin01CheckoutAndRefundAuditFailureRollbackAndRetryNewInstant() {
        var fixture = createFixture();
        addProductToCart(fixture);
        CreateOrderRequest req = new CreateOrderRequest();
        req.setShippingAddressId(fixture.addressId());
        req.setPaymentMethod(PaymentMethod.COD);
        String key = UUID.randomUUID().toString();
        finClock(FIN_MIDNIGHT.minusNanos(1_000));
        finJdbc.execute("CREATE TRIGGER fin01_fail_payment_insert BEFORE INSERT ON payments FOR EACH ROW "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='FIN01 synthetic checkout rollback'");
        try {
            assertThatThrownBy(() -> orderService.createOrder(fixture.customer(), req, key)).isInstanceOf(RuntimeException.class);
            assertThat(finJdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE customer_id=?",Integer.class,
                    fixture.customer().getId().toString())).isZero();
            assertInventory(fixture.inventoryId(), INITIAL_ON_HAND, 0);
        } finally { finJdbc.execute("DROP TRIGGER IF EXISTS fin01_fail_payment_insert"); }
        Instant retry = FIN_MIDNIGHT.plusNanos(1_000);
        finClock(retry);
        var order = orderService.createOrder(fixture.customer(), req, key);
        assertCanonical("orders","creation",order.getId(),retry,RecordedEventSource.ORDER_CHECKOUT_V1);
        paymentService.completeCodPayment(order.getId());
        var payment = paymentRepository.findByOrderId(order.getId()).orElseThrow();
        var refund = paymentRefundService.initiateRefund(payment.getId(),new RefundRequest(BigDecimal.ONE,"FIN rollback fixture",null));
        UUID refundId = paymentRefundRepository.findByPaymentIdOrderByCreatedAtDesc(payment.getId()).get(0).getId();
        finClock(FIN_MIDNIGHT.minusNanos(1_000));
        finJdbc.execute("CREATE TRIGGER fin01_fail_refund_audit BEFORE INSERT ON payment_transactions FOR EACH ROW "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='FIN01 synthetic refund rollback'");
        String reference = "fin-retry-" + UUID.randomUUID();
        try {
            assertThatThrownBy(() -> paymentRefundService.completeRefund(refund.refundCode(),reference)).isInstanceOf(RuntimeException.class);
            assertCanonical("payment_refunds","completion",refundId,null,null);
            assertThat(paymentRefundRepository.findById(refundId).orElseThrow().getStatus()).isEqualTo(RefundStatus.PENDING);
            assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getStatus()).isEqualTo(PaymentRecordStatus.PAID);
        } finally { finJdbc.execute("DROP TRIGGER IF EXISTS fin01_fail_refund_audit"); }
        finClock(retry);
        paymentRefundService.completeRefund(refund.refundCode(),reference);
        assertCanonical("payment_refunds","completion",refundId,retry,RecordedEventSource.REFUND_FINALIZE_V1);
        assertThat(paymentTransactionRepository.findByPaymentIdOrderByCreatedAtDesc(payment.getId()))
                .filteredOn(t -> t.getStatus() == TransactionStatus.REFUNDED).hasSize(1);
    }

    @Test
    void fin01ReturnCodActualCompletionUsesSharedFinalizeAndKeepsAllocation() {
        var fixture = createFixture();
        addProductToCart(fixture);
        finClock(FIN_MIDNIGHT.minusNanos(1_000));
        var order = checkout(fixture, PaymentMethod.COD);
        paymentService.completeCodPayment(order.getId());
        var stored = orderRepository.findById(order.getId()).orElseThrow();
        stored.setStatus(OrderStatus.DELIVERED);
        orderRepository.saveAndFlush(stored);
        orderService.completeOrder(order.getId());
        var item = orderItemRepository.findByOrderIdOrderByCreatedAtAsc(order.getId()).get(0);
        var returned = inspectOneDefectiveReturn(fixture,order,item.getId(),"fin-return");
        returnRefundService.prepare(order.getId(),returned.id());
        var row = paymentRefundRepository.findByReturnId(returned.id()).orElseThrow();
        assertCanonical("payment_refunds","completion",row.getId(),null,null);
        String reference = "FINRETURN" + UUID.randomUUID().toString().replace("-","");
        paymentRefundService.submitCodReturnRefundEvidence(order.getId(),returned.id(),reference,"fin-maker@example.test");
        assertCanonical("payment_refunds","completion",row.getId(),null,null);
        finClock(FIN_MIDNIGHT);
        paymentRefundService.confirmCodReturnRefund(order.getId(),returned.id(),"fin-checker@example.test");
        finClock(FIN_MIDNIGHT.plusSeconds(1));
        paymentRefundService.confirmCodReturnRefund(order.getId(),returned.id(),"fin-checker@example.test");
        assertCanonical("payment_refunds","completion",row.getId(),FIN_MIDNIGHT,RecordedEventSource.REFUND_FINALIZE_V1);
        assertThat(paymentRefundRepository.findById(row.getId()).orElseThrow().getReturnLineAllocations())
                .isEqualTo(row.getReturnLineAllocations());
        assertThat(paymentRefundRepository.findById(row.getId()).orElseThrow().getAmount()).isEqualByComparingTo(row.getAmount());
    }

    @Test
    void fin01PaypalReturnVerifiedProviderCompletionUsesSharedFinalize() {
        var fixture = createFixture();
        addProductToCart(fixture);
        finClock(FIN_MIDNIGHT.minusNanos(1_000));
        var order = checkout(fixture);
        initiateMockPayment(order,fixture);
        var paid = paymentRepository.findByOrderId(order.getId()).orElseThrow();
        String token = "FINPP-" + UUID.randomUUID();
        String captureReference = "FINCAP-" + UUID.randomUUID();
        // Synthetic authorization and frozen currency snapshot; the provider adapter alone is stubbed.
        paid.setProviderOrderId(token);
        paid.setProviderCurrency("USD");
        paid.setProviderExchangeRate(new BigDecimal("25000"));
        paid.setProviderAmount(paid.getAmount().divide(new BigDecimal("25000"),2,java.math.RoundingMode.HALF_UP));
        paymentRepository.saveAndFlush(paid);
        var capture = new PaymentCaptureRequest();
        capture.setProvider("PAYPAL");
        capture.setProviderToken(token);
        org.mockito.Mockito.doReturn(Optional.of(PaymentProviderCaptureResult.builder().success(true)
                .providerTxnId(captureReference).status("COMPLETED").build()))
                .when(paypalProvider).capturePayment(org.mockito.ArgumentMatchers.any(Payment.class),
                        org.mockito.ArgumentMatchers.eq(token));
        paymentService.captureOnlinePayment(order.getId(),fixture.customer(),capture);
        assertCanonical("payments","collection",paid.getId(),FIN_MIDNIGHT.minusNanos(1_000),RecordedEventSource.PAYMENT_CAPTURE_V1);
        var stored = orderRepository.findById(order.getId()).orElseThrow();
        stored.setStatus(OrderStatus.DELIVERED);
        orderRepository.saveAndFlush(stored);
        orderService.completeOrder(order.getId());
        var item = orderItemRepository.findByOrderIdOrderByCreatedAtAsc(order.getId()).get(0);
        var returned = inspectOneDefectiveReturn(fixture,order,item.getId(),"fin-paypal-return");
        returnRefundService.prepare(order.getId(),returned.id());
        var row = paymentRefundRepository.findByReturnId(returned.id()).orElseThrow();
        String reference = "FINREFUND-" + UUID.randomUUID();
        var link = org.mockito.Mockito.mock(PaypalLink.class);
        org.mockito.Mockito.when(link.getRel()).thenReturn("up");
        org.mockito.Mockito.when(link.getHref()).thenReturn("https://example.test/v2/payments/captures/"+captureReference);
        var amount = new PaypalRefundDetails.Amount("USD",row.getAmount().divide(new BigDecimal("25000"),2,java.math.RoundingMode.HALF_UP));
        org.mockito.Mockito.doReturn(new PaypalRefundDetails(reference,"PENDING",row.getRefundCode(),amount,List.of(link)),
                new PaypalRefundDetails(reference,"COMPLETED",row.getRefundCode(),amount,List.of(link)))
                .when(paypalClient).getRefund(reference);
        paymentRefundService.verifyPaypalReturnRefund(order.getId(),returned.id(),reference);
        assertCanonical("payment_refunds","completion",row.getId(),null,null);
        finClock(FIN_MIDNIGHT);
        paymentRefundService.verifyPaypalReturnRefund(order.getId(),returned.id(),reference);
        finClock(FIN_MIDNIGHT.plusSeconds(1));
        paymentRefundService.verifyPaypalReturnRefund(order.getId(),returned.id(),reference);
        assertCanonical("payment_refunds","completion",row.getId(),FIN_MIDNIGHT,RecordedEventSource.REFUND_FINALIZE_V1);
        assertThat(paymentRefundRepository.findById(row.getId()).orElseThrow().getAmount()).isEqualByComparingTo(row.getAmount());
        org.mockito.Mockito.verify(paypalClient,org.mockito.Mockito.times(2)).getRefund(reference);
    }

    private String staffToken(String role) {
        String email = role.toLowerCase(java.util.Locale.ROOT) + "@staff-fixture.example.test";
        HttpAccountFixture.ensureAccount(userRepository, roleRepository, email, role);
        return tokenProvider.generateAccessToken(email, List.of(role));
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "issue34.benchmark", matches = "true")
    void benchmarkCartAndOrderPreview() throws Exception {
        var statistics = entityManager.getEntityManagerFactory()
                .unwrap(org.hibernate.SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        var previous = freeShippingPolicy.get();
        freeShippingPolicy.update(new Change(true, new BigDecimal("1000000"), previous.revision()));
        configureStorefrontVat();
        try (var counterConnection = dataSource.getConnection()) {
            for (int lineCount : List.of(1, 5, 10, 20, 50)) {
                CommerceFixture fixture = createFixture();
                addProductToCart(fixture);
                var original = productVariantRepository.findById(fixture.variantId()).orElseThrow();
                var warehouse = inventoryRepository.findById(fixture.inventoryId()).orElseThrow().getWarehouse();
                for (int index = 1; index < lineCount; index++) {
                    var variant = new ProductVariant();
                    variant.setProduct(original.getProduct());
                    variant.setSku("BENCH-" + UUID.randomUUID());
                    variant.setVariantName("Benchmark " + index);
                    variant.setBasePrice(original.getBasePrice());
                    variant = productVariantRepository.saveAndFlush(variant);
                    var inventory = new Inventory();
                    inventory.setVariant(variant);
                    inventory.setWarehouse(warehouse);
                    inventory.setOnHand(INITIAL_ON_HAND);
                    inventory.setReserved(0);
                    inventoryRepository.saveAndFlush(inventory);
                    var request = new AddCartItemRequest();
                    request.setVariantId(variant.getId());
                    request.setQuantity(1);
                    cartService.addItem(fixture.customer(), request);
                }
                var owner = user(fixture.customer().getUser().getEmail()).roles("CUSTOMER");
                var body = "{\"shippingAddressId\":\"" + fixture.addressId() + "\",\"paymentMethod\":\"COD\"}";
                for (var request : List.of(get("/api/v1/cart").with(owner),
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/orders/preview")
                                .with(owner).contentType("application/json").content(body))) {
                    for (int warmup = 0; warmup < 5; warmup++) {
                        mockMvc.perform(request).andExpect(status().isOk());
                    }
                    var times = new long[40];
                    long dbSelectsBefore = databaseSelects(counterConnection);
                    long maxSql = 0;
                    int bytes = 0;
                    for (int sample = 0; sample < times.length; sample++) {
                        long previousCount = statistics.getPrepareStatementCount();
                        long start = System.nanoTime();
                        var result = mockMvc.perform(request).andExpect(status().isOk()).andReturn();
                        times[sample] = System.nanoTime() - start;
                        maxSql = Math.max(maxSql, statistics.getPrepareStatementCount() - previousCount);
                        bytes = result.getResponse().getContentAsByteArray().length;
                    }
                    java.util.Arrays.sort(times);
                    System.out.printf(java.util.Locale.ROOT,
                            "ISSUE34_BENCH %d %s jpaSqlMax=%d dbSelectsPerRequest=%.2f bytes=%d p50Ms=%.3f p95Ms=%.3f providerCalls=0%n",
                            lineCount, request.buildRequest(new org.springframework.mock.web.MockServletContext()).getRequestURI(),
                            maxSql, (databaseSelects(counterConnection) - dbSelectsBefore) / (double) times.length,
                            bytes, times[19] / 1_000_000.0, times[37] / 1_000_000.0);
                }
            }
        } finally {
            statistics.setStatisticsEnabled(false);
            restoreFreeShipping(previous);
        }
    }

    private long databaseSelects(java.sql.Connection connection) throws java.sql.SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SHOW GLOBAL STATUS LIKE 'Com_select'")) {
            if (!rows.next()) throw new IllegalStateException("MariaDB Com_select not available");
            return rows.getLong(2);
        }
    }

    void configureStorefrontVat() {
        if (jdbc.sql("SELECT rate_revision FROM tax_categories WHERE code='STANDARD_REDUCIBLE'")
                .query(Integer.class).single() != 0) return;
        jdbc.sql("""
                INSERT INTO tax_rate_schedules(category_code,revision,created_by)
                VALUES ('STANDARD_REDUCIBLE',1,'00000000-0000-0000-0000-000000000001')
                """).update();
        jdbc.sql("""
                INSERT INTO tax_rates(category_code,revision,effective_from,fraction,active)
                VALUES ('STANDARD_REDUCIBLE',1,'2020-01-01',0.08,TRUE)
                """).update();
        jdbc.sql("UPDATE tax_categories SET rate_revision=1 WHERE code='STANDARD_REDUCIBLE'").update();
    }

    private void restoreFreeShipping(FreeShippingModels.Policy previous) {
        freeShippingPolicy.update(new Change(previous.enabled(), previous.threshold(), freeShippingPolicy.get().revision()));
    }

    private Voucher checkoutVoucher() {
        return checkoutVoucher(new BigDecimal("1000"));
    }

    Voucher checkoutVoucher(BigDecimal amount) {
        var promotion = new Promotion();
        promotion.setName("Checkout confirmation fixture");
        promotion.setDiscountType(DiscountType.FIXED_AMOUNT);
        promotion.setDiscountValue(amount);
        promotion.setStartDate(LocalDateTime.now().minusDays(1));
        promotion.setEndDate(LocalDateTime.now().plusDays(1));
        promotion.setActive(true);
        promotion = promotionRepository.saveAndFlush(promotion);
        var voucher = new Voucher();
        voucher.setCode("CONFIRM-" + UUID.randomUUID());
        voucher.setPromotion(promotion);
        voucher.setStartDate(promotion.getStartDate());
        voucher.setEndDate(promotion.getEndDate());
        voucher.setUsageLimit(1);
        voucher.setActive(true);
        return voucherRepository.saveAndFlush(voucher);
    }

    @Test
    void expiredVoucherRequiresConfirmationWithoutConsumingVoucherOrStock() {
        var fixture = createFixture();
        addProductToCart(fixture);
        var voucher = checkoutVoucher();
        var request = new CreateOrderRequest();
        request.setShippingAddressId(fixture.addressId());
        request.setPaymentMethod(PaymentMethod.COD);
        request.setVoucherCode(voucher.getCode());
        var preview = orderService.previewOrder(fixture.customer(), request);
        request.setConfirmationToken(preview.getConfirmationToken());
        voucher.setEndDate(LocalDateTime.now().minusMinutes(1));
        voucherRepository.saveAndFlush(voucher);

        assertThatThrownBy(() -> orderService.createOrder(fixture.customer(), request, UUID.randomUUID().toString()))
                .isInstanceOfSatisfying(AppException.class, error ->
                        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CHECKOUT_PRICE_CHANGED));
        assertThat(orderRepository.findByCustomerIdOrderByCreatedAtDesc(fixture.customer().getId(), PageRequest.of(0, 5)))
                .isEmpty();
        assertThat(voucherRepository.findById(voucher.getId()).orElseThrow().getUsageCount()).isZero();
        assertInventory(fixture.inventoryId(), INITIAL_ON_HAND, 0);
    }

    @Test
    void concurrentCheckoutReplaysOnceAndRejectsDifferentPayload() throws Exception {
        var fixture = createFixture();
        addProductToCart(fixture);
        var request = new CreateOrderRequest();
        request.setShippingAddressId(fixture.addressId());
        request.setPaymentMethod(PaymentMethod.COD);
        var key = UUID.randomUUID().toString();
        var voucher = checkoutVoucher();
        request.setVoucherCode(voucher.getCode());
        request.setConfirmationToken(orderService.previewOrder(fixture.customer(), request).getConfirmationToken());
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        java.util.function.Supplier<OrderResponse> submit = () -> {
            ready.countDown();
            try {
                if (!start.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Checkout start signal missed");
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(ex);
            }
            try {
                return orderService.createOrder(fixture.customer(), request, key);
            } catch (AppException ex) {
                assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS);
                return null;
            }
        };
        var first = CompletableFuture.supplyAsync(submit);
        var second = CompletableFuture.supplyAsync(submit);
        assertThat(ready.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        start.countDown();
        var firstResult = first.get(30, java.util.concurrent.TimeUnit.SECONDS);
        var secondResult = second.get(30, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(firstResult != null || secondResult != null).isTrue();
        var replay = orderService.createOrder(fixture.customer(), request, key);
        if (firstResult != null) assertThat(firstResult.getId()).isEqualTo(replay.getId());
        if (secondResult != null) assertThat(secondResult.getId()).isEqualTo(replay.getId());
        assertThat(orderRepository.findByCustomerIdOrderByCreatedAtDesc(fixture.customer().getId(), PageRequest.of(0, 5)))
                .hasSize(1);
        assertThat(paymentRepository.findByOrderId(replay.getId())).isPresent();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE entity_id = :code AND action = 'ORDER_CREATED'")
                .param("code", replay.getOrderCode()).query(Integer.class).single()).isEqualTo(1);
        assertInventory(fixture.inventoryId(), INITIAL_ON_HAND, ORDER_QUANTITY);
        assertThat(voucherRepository.findById(voucher.getId()).orElseThrow().getUsageCount()).isEqualTo(1);
        request.setCustomerNote("different payload");
        assertThatThrownBy(() -> orderService.createOrder(fixture.customer(), request, key))
                .isInstanceOfSatisfying(AppException.class, error ->
                        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_CONFLICT));

        var other = createFixture();
        addProductToCart(other);
        request.setShippingAddressId(other.addressId());
        request.setVoucherCode(null);
        request.setConfirmationToken(orderService.previewOrder(other.customer(), request).getConfirmationToken());
        var otherOrder = orderService.createOrder(other.customer(), request, key);
        assertThat(otherOrder.getId()).isNotEqualTo(replay.getId());
    }

    @Test
    void historicalCheckoutSnapshotSurvivesEditorialPolicyPublicationAndArchive() throws Exception {
        String editor = f11PolicyActor(F11_EDITOR), publisher = f11PolicyActor(F11_PUBLISHER);
        String policyPath = "/api/v1/admin/policies/shipping";
        long a = -1, b = -1;
        var previous = freeShippingPolicy.get();
        try {
            a = f11Publish(policyPath, "F11 editorial policy A", editor, publisher);
            mockMvc.perform(get("/api/v1/policies/shipping"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(a));
            var fixture = createFixture();
            addProductToCart(fixture);
            configureStorefrontVat();
            var carrier = new Carrier();
            carrier.setCode("F11-MOCK-" + UUID.randomUUID());
            carrier.setName("F11 isolated carrier");
            carrier.setProviderType(CarrierProviderType.MOCK);
            carrier = carrierRepository.saveAndFlush(carrier);
            var savedRule = freeShippingPolicy.update(new Change(true, new BigDecimal("200000"), previous.revision()));
            String owner = "Bearer " + tokenProvider.generateAccessToken(fixture.customer().getUser().getEmail(), List.of("CUSTOMER"));
            var payload = new java.util.HashMap<String,Object>();
            payload.put("shippingAddressId", fixture.addressId().toString());
            payload.put("carrierId", carrier.getId().toString());
            payload.put("paymentMethod", "COD");
            var preview = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/orders/preview")
                    .header("Authorization", owner).contentType("application/json").content(objectMapper.writeValueAsString(payload)))
                    .andExpect(status().isOk()).andReturn();
            String confirmation = objectMapper.readTree(preview.getResponse().getContentAsString()).at("/data/confirmationToken").asText();
            assertThat(confirmation).isNotBlank();
            payload.put("confirmationToken", confirmation);
            var checkout = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/orders")
                    .header("Authorization", owner).header("Idempotency-Key", UUID.randomUUID().toString())
                    .contentType("application/json").content(objectMapper.writeValueAsString(payload)))
                    .andExpect(status().isCreated()).andReturn();
            UUID orderId = UUID.fromString(objectMapper.readTree(checkout.getResponse().getContentAsString()).at("/data/id").asText());
            var before = f11OrderSnapshot(orderId, fixture);
            assertThat(before.getFreeShippingSnapshot()).isNotNull();
            assertThat(before.getFreeShippingSnapshot().policyRevision()).isEqualTo(savedRule.revision());
            assertThat(before.getShippingFee()).isEqualByComparingTo("0");
            assertThat(before.getTotalAmount()).isEqualByComparingTo("200000");
            // Persisted FreeShippingSnapshot is commercial evidence; there is no editorial document version column.
            b = f11Publish(policyPath, "F11 editorial policy B", editor, publisher);
            mockMvc.perform(get("/api/v1/policies/shipping"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(b));
            assertF11Snapshot(before, f11OrderSnapshot(orderId, fixture));
            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(policyPath + "/" + b + "/archive")
                    .header("Authorization", publisher).contentType("application/json").content("{\"revision\":2}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ARCHIVED"));
            // Preserve established archive semantics (no fallback once the effective latest version is archived).
            mockMvc.perform(get("/api/v1/policies/shipping")).andExpect(status().isNotFound());
            assertF11Snapshot(before, f11OrderSnapshot(orderId, fixture));
            assertThat(paymentRepository.findByOrderId(orderId).orElseThrow().getAmount()).isEqualByComparingTo("200000");
        } finally {
            restoreFreeShipping(previous);
            for (long version : new long[]{a,b}) {
                if (version >= 0) {
                    jdbc.sql("DELETE FROM shipping_policy_history WHERE version=:version").param("version", version).update();
                    jdbc.sql("DELETE FROM shipping_policy_versions WHERE version=:version").param("version", version).update();
                }
            }
        }
    }

    private String f11PolicyActor(UUID id) {
        String email = id + "@f11-history.example.test";
        jdbc.sql("""
                INSERT INTO users(id,email,password_hash,first_name,last_name,created_at,updated_at)
                VALUES(:id,:email,'not-used-by-JWT-fixture','F11','Fixture',NOW(),NOW())
                """).param("id", id.toString()).param("email", email).update();
        jdbc.sql("INSERT INTO user_roles(user_id,role_id) SELECT :id,id FROM roles WHERE name='ADMIN'")
                .param("id", id.toString()).update();
        return "Bearer " + tokenProvider.generateAccessToken(email, List.of("ADMIN"));
    }

    private long f11Publish(String path, String title, String editor, String publisher) throws Exception {
        var result = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                .header("Authorization", editor).contentType("application/json").content(objectMapper.writeValueAsString(
                        java.util.Map.of("title", title, "content", "Synthetic editorial document", "effectiveFrom", java.time.Instant.now().minusSeconds(60).toString()))))
                .andExpect(status().isOk()).andReturn();
        long version = objectMapper.readTree(result.getResponse().getContentAsString()).at("/data/version").asLong();
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path + "/" + version + "/publish")
                .header("Authorization", publisher).contentType("application/json").content("{\"revision\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PUBLISHED"));
        return version;
    }

    private OrderResponse f11OrderSnapshot(UUID orderId, CommerceFixture fixture) {
        entityManager.clear();
        return orderService.getOrderById(orderId, fixture.customer());
    }

    private void assertF11Snapshot(OrderResponse before, OrderResponse after) {
        assertThat(after.getFreeShippingSnapshot()).usingRecursiveComparison()
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .isEqualTo(before.getFreeShippingSnapshot());
        assertThat(after.getShippingFee()).isEqualByComparingTo(before.getShippingFee());
        assertThat(after.getTotalAmount()).isEqualByComparingTo(before.getTotalAmount());
        assertThat(after.getItems()).usingRecursiveComparison()
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class).isEqualTo(before.getItems());
    }

    @Test
    void checkoutRequiresNewConfirmationWhenFreeShippingChanges() {
        var fixture = createFixture();
        addProductToCart(fixture);
        var carrier = new Carrier();
        carrier.setCode("CONFIRM-" + UUID.randomUUID());
        carrier.setName("Isolated carrier");
        carrier.setProviderType(CarrierProviderType.MOCK);
        carrier = carrierRepository.saveAndFlush(carrier);
        var request = new CreateOrderRequest();
        request.setShippingAddressId(fixture.addressId());
        request.setCarrierId(carrier.getId());
        request.setPaymentMethod(PaymentMethod.COD);
        var previous = freeShippingPolicy.get();
        try {
            var firstRule = freeShippingPolicy.update(new Change(true, new BigDecimal("200000"), previous.revision()));
            var preview = orderService.previewOrder(fixture.customer(), request);
            assertThat(preview.getConfirmationToken()).isNotBlank();
            assertThat(preview.getShippingFee()).isEqualByComparingTo("0");
            var modifiedRevision = freeShippingPolicy.update(new Change(true, firstRule.threshold(), firstRule.revision()));
            assertThat(orderService.previewOrder(fixture.customer(), request).getConfirmationToken())
                    .isEqualTo(preview.getConfirmationToken());
            freeShippingPolicy.update(new Change(true, new BigDecimal("300000"), modifiedRevision.revision()));
            request.setConfirmationToken(preview.getConfirmationToken());
            var key = UUID.randomUUID().toString();
            assertThatThrownBy(() -> orderService.createOrder(fixture.customer(), request, key))
                    .isInstanceOfSatisfying(AppException.class, error ->
                            assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CHECKOUT_PRICE_CHANGED));
            assertThat(orderRepository.findByCustomerIdOrderByCreatedAtDesc(fixture.customer().getId(), PageRequest.of(0, 5)))
                    .isEmpty();
            assertInventory(fixture.inventoryId(), INITIAL_ON_HAND, 0);
            var renewed = orderService.previewOrder(fixture.customer(), request);
            assertThat(renewed.getShippingFee()).isEqualByComparingTo("25000");
            request.setConfirmationToken(renewed.getConfirmationToken());
            assertThatThrownBy(() -> orderService.createOrder(fixture.customer(), request, key))
                    .isInstanceOfSatisfying(AppException.class, error ->
                            assertThat(error.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_CONFLICT));
            var created = orderService.createOrder(fixture.customer(), request, UUID.randomUUID().toString());
            assertThat(created.getTotalAmount()).isEqualByComparingTo("225000");
            assertThat(paymentRepository.findByOrderId(created.getId()).orElseThrow().getAmount())
                    .isEqualByComparingTo("225000");
        } finally {
            restoreFreeShipping(previous);
        }
    }

    @Test
    void checkoutReconfirmsVatWhenPayableIsUnchangedAndReconfirmsCatalogPrice() {
        configureStorefrontVat();
        var fixture = createFixture();
        addProductToCart(fixture);
        var request = new CreateOrderRequest();
        request.setShippingAddressId(fixture.addressId());
        request.setPaymentMethod(PaymentMethod.COD);
        var first = orderService.previewOrder(fixture.customer(), request);
        try {
            jdbc.sql("""
                    UPDATE tax_rates SET fraction=0.10
                    WHERE category_code='STANDARD_REDUCIBLE' AND revision=1
                    """).update();
            var changedVat = orderService.previewOrder(fixture.customer(), request);
            assertThat(changedVat.getTotalAmount()).isEqualByComparingTo(first.getTotalAmount());
            assertThat(changedVat.getConfirmationToken()).isNotEqualTo(first.getConfirmationToken());
            request.setConfirmationToken(first.getConfirmationToken());
            assertThatThrownBy(() -> orderService.createOrder(fixture.customer(), request, UUID.randomUUID().toString()))
                    .isInstanceOfSatisfying(AppException.class, error ->
                            assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CHECKOUT_PRICE_CHANGED));
            request.setConfirmationToken(changedVat.getConfirmationToken());
            var variant = productVariantRepository.findById(fixture.variantId()).orElseThrow();
            variant.setBasePrice(new BigDecimal("130000"));
            productVariantRepository.saveAndFlush(variant);
            assertThatThrownBy(() -> orderService.createOrder(fixture.customer(), request, UUID.randomUUID().toString()))
                    .isInstanceOfSatisfying(AppException.class, error ->
                            assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CHECKOUT_PRICE_CHANGED));
            assertThat(orderRepository.findByCustomerIdOrderByCreatedAtDesc(fixture.customer().getId(), PageRequest.of(0, 5)))
                    .isEmpty();
            assertInventory(fixture.inventoryId(), INITIAL_ON_HAND, 0);
        } finally {
            jdbc.sql("""
                    UPDATE tax_rates SET fraction=0.08
                    WHERE category_code='STANDARD_REDUCIBLE' AND revision=1
                    """).update();
        }
    }

    @Test
    void authenticatedCartAndCheckoutUseConfiguredShippingAndVat() throws Exception {
        CommerceFixture fixture = createFixture();
        addProductToCart(fixture);
        var customer = fixture.customer();
        var auth = "Bearer " + tokenProvider.generateAccessToken(customer.getUser().getEmail(), List.of("CUSTOMER"));
        mockMvc.perform(get("/api/v1/cart")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/shipping/free-shipping-policy").header("Authorization", auth))
                .andExpect(status().isForbidden());
        configureStorefrontVat();

        var carrier = new Carrier();
        carrier.setCode("BENCH-MOCK-" + UUID.randomUUID());
        carrier.setName("Isolated carrier");
        carrier.setProviderType(CarrierProviderType.MOCK);
        carrier = carrierRepository.saveAndFlush(carrier);

        var previous = freeShippingPolicy.get();
        try {
            var admin = "Bearer " + staffToken("ADMIN");
            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                    "/api/v1/admin/shipping/free-shipping-policy").header("Authorization", admin)
                    .contentType("application/json").content("{\"enabled\":true,\"threshold\":200000,\"revision\":"
                            + previous.revision() + "}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.enabled").value(true));
            var saved = freeShippingPolicy.get();
            assertThatThrownBy(() -> freeShippingPolicy.update(new Change(true, new BigDecimal("250000"), previous.revision())))
                    .isInstanceOf(AppException.class);
            mockMvc.perform(get("/api/v1/cart").header("Authorization", auth)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.freeShipping.qualified").value(true))
                    .andExpect(jsonPath("$.data.freeShipping.remainingAmount").value(0))
                    .andExpect(jsonPath("$.data.vatSummary.kind").value("INCLUDED_SINGLE_RATE"))
                    .andExpect(jsonPath("$.data.vatSummary.rateFraction").value(0.08))
                    .andExpect(jsonPath("$.data.items[0].availableStock").value(INITIAL_ON_HAND));

            var body = "{\"shippingAddressId\":\"" + fixture.addressId() + "\",\"carrierId\":\""
                    + carrier.getId() + "\",\"paymentMethod\":\"COD\"}";
            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/orders/preview")
                    .header("Authorization", auth).contentType("application/json").content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.shippingFee").value(0))
                    .andExpect(jsonPath("$.data.totalAmount").value(200000))
                    .andExpect(jsonPath("$.data.vatSummary.kind").value("INCLUDED_SINGLE_RATE"));

            var promo = new Promotion();
            promo.setName("Threshold regression");
            promo.setDiscountType(DiscountType.FIXED_AMOUNT);
            promo.setDiscountValue(new BigDecimal("1000"));
            promo.setActive(true);
            promo.setStartDate(LocalDateTime.now().minusDays(1));
            promo.setEndDate(LocalDateTime.now().plusDays(1));
            promo = promotionRepository.saveAndFlush(promo);
            var voucher = new Voucher();
            voucher.setCode("THR-" + UUID.randomUUID());
            voucher.setPromotion(promo);
            voucher.setStartDate(promo.getStartDate());
            voucher.setEndDate(promo.getEndDate());
            voucher.setActive(true);
            voucherRepository.saveAndFlush(voucher);

            var voucherBody = body.substring(0, body.length() - 1) + ",\"voucherCode\":\"" + voucher.getCode() + "\"}";
            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                    "/api/v1/vouchers/" + voucher.getCode() + "/validate").header("Authorization", auth)
                    .contentType("application/json").content("{\"orderAmount\":200000}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.freeShipping.qualified").value(false))
                    .andExpect(jsonPath("$.data.freeShipping.eligibleAmount").value(199000));
            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/orders/preview")
                    .header("Authorization", auth).contentType("application/json").content(voucherBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.shippingFee").value(25000))
                    .andExpect(jsonPath("$.data.totalAmount").value(224000));

            var orderRequest = new CreateOrderRequest();
            orderRequest.setShippingAddressId(fixture.addressId());
            orderRequest.setCarrierId(carrier.getId());
            orderRequest.setPaymentMethod(PaymentMethod.COD);
            String idempotencyKey = UUID.randomUUID().toString();
            var result = orderService.createOrder(customer, orderRequest, idempotencyKey);
            assertThat(result.getShippingFee()).isEqualByComparingTo("0");
            assertThat(result.getTotalAmount()).isEqualByComparingTo("200000");
            assertThat(result.getFreeShippingSnapshot().quotedFee()).isEqualByComparingTo("25000");
            assertThat(result.getFreeShippingSnapshot().policyRevision()).isEqualTo(saved.revision());
            entityManager.clear();
            assertThat(paymentRepository.findByOrderId(result.getId()).orElseThrow().getAmount())
                    .isEqualByComparingTo("200000");
            freeShippingPolicy.update(new Change(false, saved.threshold(), saved.revision()));
            var stored = orderService.getOrderById(result.getId(), customer);
            assertThat(stored.getFreeShippingSnapshot()).usingRecursiveComparison()
                    .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                    .isEqualTo(result.getFreeShippingSnapshot());
            var cancelled = orderService.cancelMyOrder(result.getId(), customer);
            assertThat(cancelled.getStatus()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(cancelled.getFreeShippingSnapshot()).isEqualTo(stored.getFreeShippingSnapshot());
            assertThat(cancelled.getShippingFee()).isEqualByComparingTo("0");
            assertInventory(fixture.inventoryId(), INITIAL_ON_HAND, 0);

            var next = createFixture();
            addProductToCart(next);
            orderRequest.setShippingAddressId(next.addressId());
            var charged = orderService.createOrder(next.customer(), orderRequest, UUID.randomUUID().toString());
            assertThat(charged.getShippingFee()).isEqualByComparingTo("25000");
            assertThat(charged.getFreeShippingSnapshot()).isNull();
        } finally {
            restoreFreeShipping(previous);
        }
    }

    @Test
    void returnRefund_reservesPartialAmountsWithoutLegacyCompletion() throws Exception {
        CommerceFixture fixture = createFixture();
        addProductToCart(fixture);
        Promotion promo = new Promotion();
        promo.setName("Partial return rounding");
        promo.setDiscountType(DiscountType.FIXED_AMOUNT);
        promo.setDiscountValue(BigDecimal.ONE);
        promo.setActive(true);
        promo.setStartDate(LocalDateTime.now().minusDays(1));
        promo.setEndDate(LocalDateTime.now().plusDays(1));
        promo = promotionRepository.saveAndFlush(promo);
        Voucher voucher = new Voucher();
        voucher.setCode("RETURN-" + UUID.randomUUID());
        voucher.setPromotion(promo);
        voucher.setStartDate(promo.getStartDate());
        voucher.setEndDate(promo.getEndDate());
        voucher.setActive(true);
        voucherRepository.saveAndFlush(voucher);

        CreateOrderRequest checkout = new CreateOrderRequest();
        checkout.setShippingAddressId(fixture.addressId());
        checkout.setPaymentMethod(PaymentMethod.ONLINE);
        checkout.setVoucherCode(voucher.getCode());
        var order = orderService.createOrder(fixture.customer(), checkout, UUID.randomUUID().toString());
        initiateMockPayment(order, fixture);
        completeMockPayment(order.getOrderCode(), "RETURN-" + UUID.randomUUID());
        var original = orderRepository.findById(order.getId()).orElseThrow();
        original.setStatus(OrderStatus.DELIVERED);
        orderRepository.saveAndFlush(original);
        var item = orderItemRepository.findByOrderIdOrderByCreatedAtAsc(order.getId()).get(0);

        var first = inspectOneDefectiveReturn(fixture, order, item.getId(), "part-1");
        var second = inspectOneDefectiveReturn(fixture, order, item.getId(), "part-2");
        var refundOne = returnRefundService.prepare(order.getId(), first.id());
        var refundTwo = returnRefundService.prepare(order.getId(), second.id());
        assertThat(refundOne.amount()).isEqualByComparingTo("99999");
        assertThat(refundTwo.amount()).isEqualByComparingTo("100000");
        assertThat(refundOne.status()).isEqualTo(RefundStatus.PENDING);
        var customerRefund = returnService.getForCustomer(order.getId(), first.id(), fixture.customer());
        assertThat(customerRefund.request().status()).isEqualTo(ReturnStatus.INSPECTED);
        assertThat(customerRefund.refund().status()).isEqualTo(RefundStatus.PENDING);
        assertThat(customerRefund.refund().amount()).isEqualByComparingTo(refundOne.amount());
        assertThat(returnRefundService.prepare(order.getId(), first.id()).refundCode())
                .isEqualTo(refundOne.refundCode());
        var ledger = paymentRefundRepository.findByReturnId(first.id()).orElseThrow();
        assertThat(ledger.getReturnShippingAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(ledger.getReturnLineAllocations()).singleElement().satisfies(line -> {
            assertThat(line.orderItemId()).isEqualTo(item.getId());
            assertThat(line.quantity()).isEqualTo(1);
            assertThat(line.amount()).isEqualByComparingTo(refundOne.amount());
        });
        assertThatThrownBy(() -> paymentRefundService.completeRefund(refundOne.refundCode(), "caller-supplied"))
                .isInstanceOf(AppException.class).extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_REFUND_INVALID_STATUS);
        assertThat(paymentRepository.findByOrderId(order.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentRecordStatus.PAID);
    }

    private com.locnguyen.ecommerce.domains.returns.dto.ReturnResponse inspectOneDefectiveReturn(
            CommerceFixture fixture, OrderResponse order, UUID itemId, String key) {
        String actor = "returns-admin@example.test";
        var entry = returnService.create(order.getId(), fixture.customer(), key,
                new CreateReturnRequest(ReturnReason.DEFECTIVE, "Faulty item",
                        List.of(new CreateReturnRequest.Item(itemId, 1))));
        returnService.decide(order.getId(), entry.id(), "verify", actor, ReturnStatus.REQUESTED,
                new ReturnDecisionRequest("Delivery receipt", LocalDateTime.now(java.time.ZoneOffset.UTC).minusDays(1)));
        returnService.decide(order.getId(), entry.id(), "approve", actor, ReturnStatus.APPROVED,
                new ReturnDecisionRequest("Complaint accepted", null));
        returnService.handle(order.getId(), entry.id(), "receive", actor, ReturnStatus.RECEIVED,
                new ReturnHandlingRequest("Received", null, null, null, null, null,
                        List.of(new ReturnHandlingRequest.Line(itemId, 1, 0, 0))));
        return returnService.handle(order.getId(), entry.id(), "inspect", actor, ReturnStatus.INSPECTED,
                new ReturnHandlingRequest("Fault confirmed", null, null, null, null, null,
                        List.of(new ReturnHandlingRequest.Line(itemId, 1, 0, 1))));
    }
    @Autowired private InvoiceService invoiceService;
    @Autowired private ReturnExchangeRepository exchangeRepository;

    @Test
    void exchangeReservation_usesHistoricalPriceAndReleasesExpiredStock() throws Exception {
        CommerceFixture fixture = createFixture();
        var purchased = productVariantRepository.findById(fixture.variantId()).orElseThrow();
        var warehouse = inventoryRepository.findById(fixture.inventoryId()).orElseThrow().getWarehouse();
        var samePrice = saveSibling(purchased, "100000");
        var differentPrice = saveSibling(purchased, "120000");
        var emptyStock = saveSibling(purchased, "100000");
        Inventory alternateInventory = new Inventory();
        alternateInventory.setVariant(samePrice);
        alternateInventory.setWarehouse(warehouse);
        alternateInventory.setOnHand(1);
        alternateInventory = inventoryRepository.saveAndFlush(alternateInventory);

        addProductToCart(fixture);
        OrderResponse order = checkout(fixture);
        initiateMockPayment(order, fixture);
        completeMockPayment(order.getOrderCode(), "EXCHANGE-" + UUID.randomUUID());
        var storedOrder = orderRepository.findById(order.getId()).orElseThrow();
        storedOrder.setStatus(OrderStatus.DELIVERED);
        orderRepository.saveAndFlush(storedOrder);
        orderService.completeOrder(order.getId());
        samePrice.setBasePrice(new BigDecimal("140000"));
        productVariantRepository.saveAndFlush(samePrice);
        var noHistory = saveSibling(purchased, "100000");
        var itemId = orderItemRepository.findByOrderIdOrderByCreatedAtAsc(order.getId()).get(0).getId();
        var request = new CreateReturnRequest(ReturnReason.DEFECTIVE, "Damaged seam",
                List.of(new CreateReturnRequest.Item(itemId, 1)));
        var entry = returnService.create(order.getId(), fixture.customer(), "return", request);
        String actor = "returns-admin@example.test";
        returnService.decide(order.getId(), entry.id(), "verify", actor, ReturnStatus.REQUESTED,
                new ReturnDecisionRequest("Delivery receipt", LocalDateTime.now(java.time.ZoneOffset.UTC).minusDays(1)));
        returnService.decide(order.getId(), entry.id(), "approve", actor, ReturnStatus.APPROVED,
                new ReturnDecisionRequest("Complaint accepted", null));

        var unknown = new ExchangeSelection(itemId, noHistory.getId(), warehouse.getId(), 1, null);
        assertThat(exchangeService.reserve(order.getId(), entry.id(), "unknown", actor, unknown).status())
                .isEqualTo(ExchangeStatus.PRICE_REVIEW_REQUIRED);
        var unequal = new ExchangeSelection(itemId, differentPrice.getId(), warehouse.getId(), 1, null);
        assertThat(exchangeService.reserve(order.getId(), entry.id(), "unequal", actor, unequal).status())
                .isEqualTo(ExchangeStatus.DIFFERENT_PRICE);
        var unavailable = new ExchangeSelection(itemId, emptyStock.getId(), warehouse.getId(), 1, null);
        assertThat(exchangeService.reserve(order.getId(), entry.id(), "empty", actor, unavailable).status())
                .isEqualTo(ExchangeStatus.WAITING_CUSTOMER_CHOICE);

        var selection = new ExchangeSelection(itemId, samePrice.getId(), warehouse.getId(), 1, null);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var racingRequests = java.util.stream.Stream.of("hold-a", "hold-b")
                .map(key -> CompletableFuture.supplyAsync(() -> {
                    ready.countDown();
                    awaitStart(start);
                    try {
                        return new ExchangeRaceResult(key,
                                exchangeService.reserve(order.getId(), entry.id(), key, actor, selection), null);
                    } catch (AppException exception) {
                        return new ExchangeRaceResult(key, null, exception.getErrorCode());
                    }
                })).toList();
        awaitStart(ready);
        start.countDown();
        var results = racingRequests.stream().map(CompletableFuture::join).toList();
        assertThat(results).filteredOn(result -> result.error() == ErrorCode.RETURN_QUANTITY_UNAVAILABLE)
                .hasSize(1);
        var winner = results.stream().filter(result -> result.exchange() != null).findFirst().orElseThrow();
        var held = winner.exchange();
        assertThat(held.status()).isEqualTo(ExchangeStatus.RESERVED);
        assertThat(held.expiresAt()).isBetween(LocalDateTime.now(java.time.ZoneOffset.UTC).plusHours(47),
                LocalDateTime.now(java.time.ZoneOffset.UTC).plusHours(48));
        assertThat(exchangeService.reserve(order.getId(), entry.id(), winner.key(), actor, selection)).isEqualTo(held);
        assertInventory(alternateInventory.getId(), 1, 1);

        LocalDateTime expiredAt = LocalDateTime.now(java.time.ZoneOffset.UTC).minusMinutes(1);
        var storedExchange = exchangeRepository.findById(held.id()).orElseThrow();
        storedExchange.setExpiresAt(expiredAt);
        exchangeRepository.saveAndFlush(storedExchange);
        var stockHold = reservationRepository.findByVariantIdAndStatus(samePrice.getId(),
                com.locnguyen.ecommerce.domains.inventory.enums.ReservationStatus.PENDING).get(0);
        stockHold.setExpiresAt(expiredAt);
        reservationRepository.saveAndFlush(stockHold);
        inventoryService.releaseExpiredReservations();
        assertInventory(alternateInventory.getId(), 1, 0);
        assertThat(exchangeService.reserve(order.getId(), entry.id(), winner.key(), actor, selection).status())
                .isEqualTo(ExchangeStatus.HOLD_EXPIRED);

        var retry = exchangeService.reserve(order.getId(), entry.id(), "new-hold", actor, selection);
        assertThat(retry.status()).isEqualTo(ExchangeStatus.RESERVED);
        assertThat(exchangeService.cancel(order.getId(), entry.id(), retry.id(), actor).status())
                .isEqualTo(ExchangeStatus.CANCELLED);
        exchangeService.cancel(order.getId(), entry.id(), retry.id(), actor);
        assertInventory(alternateInventory.getId(), 1, 0);

        var nextHold = exchangeService.reserve(order.getId(), entry.id(), "ready-hold", actor, selection);
        assertThatThrownBy(() -> exchangeService.createReplacement(order.getId(), entry.id(), nextHold.id()))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.RETURN_DECISION_INVALID);
        returnService.handle(order.getId(), entry.id(), "receive", actor, ReturnStatus.RECEIVED,
                new ReturnHandlingRequest("Received", null, null, null, null, null,
                        List.of(new ReturnHandlingRequest.Line(itemId, 1, 0, 0))));
        returnService.handle(order.getId(), entry.id(), "inspect", actor, ReturnStatus.INSPECTED,
                new ReturnHandlingRequest("Passed inspection", null, null, null, null, warehouse.getId(),
                        List.of(new ReturnHandlingRequest.Line(itemId, 1, 1, 0))));
        assertThat(exchangeService.createReplacement(order.getId(), entry.id(), held.id()).status())
                .isEqualTo(ExchangeStatus.HOLD_EXPIRED);
        finClock(FIN_MIDNIGHT);
        var replacement = exchangeService.createReplacement(order.getId(), entry.id(), nextHold.id());
        assertThat(replacement.status()).isEqualTo(ExchangeStatus.REPLACEMENT_CREATED);
        finClock(FIN_MIDNIGHT.plusSeconds(1));
        assertThat(exchangeService.createReplacement(order.getId(), entry.id(), nextHold.id())).isEqualTo(replacement);
        assertCanonical("orders","creation",replacement.replacementOrderId(),FIN_MIDNIGHT,RecordedEventSource.ORDER_EXCHANGE_V1);
        var child = orderService.getOrderById(replacement.replacementOrderId(), fixture.customer());
        assertThat(returnService.getForCustomer(order.getId(), entry.id(), fixture.customer()).exchanges())
                .filteredOn(value -> value.status() == ExchangeStatus.REPLACEMENT_CREATED)
                .singleElement().satisfies(value -> assertThat(value.replacementOrderId()).isEqualTo(child.getId()));
        assertThat(child.getReplacementForOrderId()).isEqualTo(order.getId());
        assertThat(child.getTotalAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(child.getPaymentMethod()).isEqualTo(PaymentMethod.EXCHANGE);
        assertThat(child.getPaymentStatus()).isEqualTo(PaymentStatus.NOT_REQUIRED);
        assertThat(paymentRepository.findByOrderId(child.getId())).isEmpty();
        assertThatThrownBy(() -> invoiceService.generateInvoice(child.getId())).isInstanceOf(AppException.class);
        assertThat(orderService.processOrder(child.getId()).getStatus()).isEqualTo(OrderStatus.PROCESSING);
        assertInventory(alternateInventory.getId(), 1, 1);
        var replacementOrder = orderRepository.findById(child.getId()).orElseThrow();
        replacementOrder.setStatus(OrderStatus.DELIVERED);
        orderRepository.saveAndFlush(replacementOrder);
        orderService.completeOrder(child.getId());
        assertThat(customerRepository.findById(fixture.customer().getId()).orElseThrow().getQualifyingPoints())
                .isEqualTo(10L * ORDER_QUANTITY);
        assertThat(jdbc.sql("SELECT order_id FROM customer_membership_ledger WHERE customer_id = :customer")
                .param("customer", fixture.customer().getId().toString()).query(String.class).list())
                .containsExactly(order.getId().toString());
    }

    private record ExchangeRaceResult(String key, ExchangeResponse exchange, ErrorCode error) {}

    private ProductVariant saveSibling(ProductVariant purchased, String basePrice) {
        ProductVariant sibling = new ProductVariant();
        sibling.setProduct(purchased.getProduct());
        sibling.setSku("EXCHANGE-" + UUID.randomUUID());
        sibling.setVariantName("Alternate");
        sibling.setBasePrice(new BigDecimal(basePrice));
        return productVariantRepository.saveAndFlush(sibling);
    }
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private ReturnDecisionRepository returnDecisionRepository;

    @Test
    void returnIntake_checksOwnershipAndSerializesCompetingClaims() throws Exception {
        CommerceFixture fixture = createFixture();
        addProductToCart(fixture);
        OrderResponse order = checkout(fixture);
        var storedOrder = orderRepository.findById(order.getId()).orElseThrow();
        storedOrder.setStatus(OrderStatus.DELIVERED);
        orderRepository.saveAndFlush(storedOrder);
        var itemId = orderItemRepository.findByOrderIdOrderByCreatedAtAsc(order.getId()).get(0).getId();
        var request = new CreateReturnRequest(ReturnReason.DEFECTIVE, "Damaged seam",
                List.of(new CreateReturnRequest.Item(itemId, 1)));

        var otherCustomer = createFixture().customer();
        assertThatThrownBy(() -> returnService.create(order.getId(), otherCustomer, "owner", request))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.ORDER_NOT_FOUND);
        assertThatThrownBy(() -> returnService.listForCustomer(order.getId(), otherCustomer))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.ORDER_NOT_FOUND);
        var first = returnService.create(order.getId(), fixture.customer(), "first", request);
        assertThat(first.status()).isEqualTo(ReturnStatus.PENDING_DELIVERY_VERIFICATION);
        assertThatThrownBy(() -> returnService.getForCustomer(order.getId(), first.id(), otherCustomer))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.ORDER_NOT_FOUND);
        String returnsPath = "/api/v1/orders/{orderId}/returns";
        var owner = user(fixture.customer().getUser().getEmail()).roles("CUSTOMER");
        var stranger = user(otherCustomer.getUser().getEmail()).roles("CUSTOMER");
        mockMvc.perform(get(returnsPath, order.getId()).with(stranger))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
        mockMvc.perform(get(returnsPath + "/{returnId}", order.getId(), first.id()).with(stranger))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
        mockMvc.perform(get(returnsPath, order.getId()).with(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requests[0].id").value(first.id().toString()))
                .andExpect(jsonPath("$.data.eligibleItems[0].availableQuantity").value(1));
        var summary = returnService.listForCustomer(order.getId(), fixture.customer());
        assertThat(summary.requests()).extracting(entry -> entry.id()).containsExactly(first.id());
        assertThat(summary.eligibleItems()).singleElement().satisfies(item -> {
            assertThat(item.orderItemId()).isEqualTo(itemId);
            assertThat(item.availableQuantity()).isEqualTo(1);
            assertThat(item.allowedReasons()).contains(ReturnReason.DEFECTIVE).doesNotContain(ReturnReason.CHANGED_MIND);
        });
        var page = org.springframework.data.domain.PageRequest.of(0, 1);
        assertThat(returnService.listForAdmin(first.status(), order.getId(), page).getContent())
                .singleElement().satisfies(entry -> {
                    assertThat(entry.id()).isEqualTo(first.id());
                    assertThat(entry.items()).containsExactlyElementsOf(request.items());
                });
        assertThat(returnService.listForAdmin(ReturnStatus.APPROVED, order.getId(), page)).isEmpty();
        assertThat(returnService.listForAdmin(null, UUID.randomUUID(), page)).isEmpty();
        var discretionary = new CreateReturnRequest(ReturnReason.CHANGED_MIND, "Changed my mind",
                request.items(), true, true);
        assertThatThrownBy(() -> returnService.create(order.getId(), fixture.customer(), "policy", discretionary))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.RETURN_NOT_ELIGIBLE);
        assertThat(returnService.create(order.getId(), fixture.customer(), "first", request).id())
                .isEqualTo(first.id());
        var changed = new CreateReturnRequest(ReturnReason.WRONG_ITEM, request.note(), request.items());
        assertThatThrownBy(() -> returnService.create(order.getId(), fixture.customer(), "first", changed))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);

        var start = new CountDownLatch(1);
        var ready = new CountDownLatch(2);
        var second = CompletableFuture.supplyAsync(() -> submitCompetingReturn(ready, start, order, fixture, "second", request));
        var third = CompletableFuture.supplyAsync(() -> submitCompetingReturn(ready, start, order, fixture, "third", request));
        awaitStart(ready);
        start.countDown();
        assertThat(List.of(second.join(), third.join())).containsExactlyInAnyOrder("CREATED", "RETURN_QUANTITY_UNAVAILABLE");
        assertThat(returnService.listForCustomer(order.getId(), fixture.customer()).eligibleItems()).isEmpty();

        String actor = "returns-admin@example.test";
        var decision = new ReturnDecisionRequest("Verified against delivery receipt",
                LocalDateTime.now(java.time.ZoneOffset.UTC).minusDays(1).withNano(0));
        var verified = returnService.decide(order.getId(), first.id(), "verify", actor, ReturnStatus.REQUESTED, decision);
        assertThat(verified.status()).isEqualTo(ReturnStatus.REQUESTED);
        assertThat(returnService.decide(order.getId(), first.id(), "verify", actor, ReturnStatus.REQUESTED, decision))
                .isEqualTo(verified);
        var audit = returnDecisionRepository.findByReturnIdAndRequestKey(first.id(), "verify").orElseThrow();
        assertThat(audit.getActor()).isEqualTo(actor);
        assertThat(audit.getReason()).isEqualTo(decision.reason());
        assertThat(audit.getVerifiedDeliveredAt()).isEqualTo(decision.deliveredAt());
        assertThat(audit.getPreviousStatus()).isEqualTo(ReturnStatus.PENDING_DELIVERY_VERIFICATION);

        var approval = new ReturnDecisionRequest("Approve customer complaint", null);
        assertThat(returnService.decide(order.getId(), first.id(), "approve", actor, ReturnStatus.APPROVED, approval)
                .status()).isEqualTo(ReturnStatus.APPROVED);
        assertThatThrownBy(() -> returnService.decide(
                order.getId(), first.id(), "approve", actor, ReturnStatus.REJECTED, approval))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
        var receipt = new ReturnHandlingRequest("Parcel received", "Example Carrier", "TRACK-1",
                LocalDateTime.now(java.time.ZoneOffset.UTC).withNano(0), "receipt-1", null,
                List.of(new ReturnHandlingRequest.Line(itemId, 1, 0, 0)));
        assertThat(returnService.handle(order.getId(), first.id(), "receive", actor, ReturnStatus.RECEIVED, receipt)
                .status()).isEqualTo(ReturnStatus.RECEIVED);

        var invalidWarehouse = new ReturnHandlingRequest("Restock inspected item", null, null, null, "inspection-1",
                UUID.randomUUID(), List.of(new ReturnHandlingRequest.Line(itemId, 1, 1, 0)));
        assertThatThrownBy(() -> returnService.handle(
                order.getId(), first.id(), "inspect", actor, ReturnStatus.INSPECTED, invalidWarehouse))
                .isInstanceOf(AppException.class);
        assertInventory(fixture.inventoryId(), INITIAL_ON_HAND, ORDER_QUANTITY);

        UUID warehouseId = inventoryRepository.findById(fixture.inventoryId()).orElseThrow().getWarehouse().getId();
        var inspection = new ReturnHandlingRequest("Restock inspected item", null, null, null, "inspection-1",
                warehouseId, List.of(new ReturnHandlingRequest.Line(itemId, 1, 1, 0)));
        var inspected = returnService.handle(order.getId(), first.id(), "inspect", actor, ReturnStatus.INSPECTED, inspection);
        assertThat(inspected.status()).isEqualTo(ReturnStatus.INSPECTED);
        assertThat(returnService.handle(order.getId(), first.id(), "inspect", actor, ReturnStatus.INSPECTED, inspection))
                .isEqualTo(inspected);
        assertInventory(fixture.inventoryId(), INITIAL_ON_HAND + 1, ORDER_QUANTITY);
        var customerDetail = returnService.getForCustomer(order.getId(), first.id(), fixture.customer());
        assertThat(customerDetail.timeline()).extracting(event -> event.status())
                .containsExactly(ReturnStatus.PENDING_DELIVERY_VERIFICATION, ReturnStatus.REQUESTED,
                        ReturnStatus.APPROVED, ReturnStatus.RECEIVED, ReturnStatus.INSPECTED);
        assertThat(customerDetail.tracking().trackingNumber()).isEqualTo("TRACK-1");
        mockMvc.perform(get(returnsPath + "/{returnId}", order.getId(), first.id()).with(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.request.status").value("INSPECTED"))
                .andExpect(jsonPath("$.data.timeline[2].status").value("APPROVED"))
                .andExpect(jsonPath("$.data.tracking.trackingNumber").value("TRACK-1"))
                .andExpect(jsonPath("$.data.tracking.evidenceReference").doesNotExist());
        assertThat(customerDetail.inspection()).singleElement().satisfies(line -> {
            assertThat(line.orderItemId()).isEqualTo(itemId);
            assertThat(line.quantity()).isEqualTo(1);
            assertThat(line.restock()).isEqualTo(1);
        });
        assertThat(notificationRepository.findByCustomerIdOrderByCreatedAtDesc(
                fixture.customer().getId(), PageRequest.of(0, 100)).getContent())
                .filteredOn(notification -> first.id().equals(notification.getReferenceId())).hasSize(5);
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.DELIVERED);
    }

    private String submitCompetingReturn(CountDownLatch ready, CountDownLatch start, OrderResponse order,
                                         CommerceFixture fixture, String key, CreateReturnRequest request) {
        ready.countDown();
        awaitStart(start);
        try {
            returnService.create(order.getId(), fixture.customer(), key, request);
            return "CREATED";
        } catch (AppException exception) {
            return exception.getErrorCode().name();
        }
    }

    @Test
    void checkoutVoucher_previewMatchesPersistedLineSnapshotAndPaymentAmount() {
        CommerceFixture fixture = createFixture();
        addProductToCart(fixture);

        Promotion promotion = new Promotion();
        promotion.setName("Checkout snapshot test");
        promotion.setDiscountType(DiscountType.PERCENTAGE);
        promotion.setDiscountValue(new BigDecimal("10"));
        promotion.setActive(true);
        promotion.setStartDate(java.time.LocalDateTime.now().minusDays(1));
        promotion.setEndDate(java.time.LocalDateTime.now().plusDays(1));
        promotion = promotionRepository.saveAndFlush(promotion);

        Voucher voucher = new Voucher();
        voucher.setCode("SNAP-" + UUID.randomUUID());
        voucher.setPromotion(promotion);
        voucher.setStartDate(promotion.getStartDate());
        voucher.setEndDate(promotion.getEndDate());
        voucher.setActive(true);
        voucher = voucherRepository.saveAndFlush(voucher);

        CreateOrderRequest request = new CreateOrderRequest();
        request.setShippingAddressId(fixture.addressId());
        request.setPaymentMethod(PaymentMethod.ONLINE);
        request.setVoucherCode(voucher.getCode());

        var voucherQuote = orderService.quoteCartVoucher(fixture.customer(), voucher.getCode());
        var preview = orderService.previewOrder(fixture.customer(), request);
        assertThat(preview.getReturnPolicies()).singleElement().satisfies(line ->
                assertThat(line.policy()).isEqualTo(ReturnPolicy.REVIEW_REQUIRED));
        var order = orderService.createOrder(fixture.customer(), request, UUID.randomUUID().toString());
        initiateMockPayment(order, fixture);
        entityManager.clear();

        assertThat(order.getDiscountAmount()).isEqualByComparingTo(voucherQuote.getDiscountAmount());
        assertThat(order.getDiscountAmount()).isEqualByComparingTo(preview.getDiscountAmount());
        assertThat(order.getTotalAmount()).isEqualByComparingTo(preview.getTotalAmount());
        assertThat(paymentRepository.findByOrderId(order.getId()).orElseThrow().getAmount())
                .isEqualByComparingTo(order.getTotalAmount());
        assertThat(orderItemRepository.findByOrderIdOrderByCreatedAtAsc(order.getId())).singleElement()
                .satisfies(item -> {
                    assertThat(item.getQuantity()).isEqualTo(ORDER_QUANTITY);
                    assertThat(item.getVoucherEligible()).isTrue();
                    assertThat(item.getReturnPolicySnapshot()).isEqualTo(ReturnPolicy.REVIEW_REQUIRED);
                    assertThat(item.getExchangeBasePrices().get(fixture.variantId()))
                            .isEqualByComparingTo("100000");
                    assertThat(item.getVoucherAllocationVersion()).isEqualTo(1);
                    assertThat(item.getVoucherDiscountAmount()).isEqualByComparingTo(order.getDiscountAmount());
                    assertThat(item.getNetLineAmount()).isEqualByComparingTo(
                            item.getLineTotal().subtract(order.getDiscountAmount()));
                });

        // Checkout snapshots are evidence, not joins to mutable catalog or promotion settings.
        var variant = productVariantRepository.findById(fixture.variantId()).orElseThrow();
        var product = productRepository.findById(variant.getProduct().getId()).orElseThrow();
        product.setReturnPolicy(ReturnPolicy.CUSTOMIZED_FINAL_SALE);
        productRepository.saveAndFlush(product);
        variant.setBasePrice(new BigDecimal("140000"));
        productVariantRepository.saveAndFlush(variant);
        // Checkout consumed both quotas. A subsequent edit must start from the new version.
        var consumedVoucher = voucherRepository.findById(voucher.getId()).orElseThrow();
        assertThat(consumedVoucher.getVersion()).isGreaterThan(voucher.getVersion());
        assertThat(consumedVoucher.getUsageCount()).isEqualTo(1);
        var currentPromotion = promotionRepository.findById(promotion.getId()).orElseThrow();
        assertThat(currentPromotion.getVersion()).isGreaterThan(promotion.getVersion());
        assertThat(currentPromotion.getUsageCount()).isEqualTo(1);
        currentPromotion.setDiscountValue(new BigDecimal("25"));
        promotionRepository.saveAndFlush(currentPromotion);
        entityManager.clear();

        var historical = orderService.getOrderById(order.getId(), fixture.customer());
        assertThat(historical.getSubTotal()).isEqualByComparingTo(order.getSubTotal());
        assertThat(historical.getDiscountAmount()).isEqualByComparingTo(order.getDiscountAmount());
        assertThat(historical.getShippingFee()).isEqualByComparingTo(order.getShippingFee());
        assertThat(historical.getTotalAmount()).isEqualByComparingTo(order.getTotalAmount());
        assertThat(historical.getVoucherCode()).isEqualTo(order.getVoucherCode());
        assertThat(historical.getItems()).singleElement().satisfies(item -> {
            assertThat(item.getUnitPrice()).isEqualByComparingTo("100000");
            assertThat(item.getReturnPolicySnapshot()).isEqualTo(ReturnPolicy.REVIEW_REQUIRED);
        });
        assertThat(orderItemRepository.findByOrderIdOrderByCreatedAtAsc(order.getId())).singleElement()
                .satisfies(item -> assertThat(item.getVoucherDiscountAmount())
                        .isEqualByComparingTo(order.getDiscountAmount()));
    }

    @Test
    void warehousePickupPatchAndAhamoveReadinessOverHttp() throws Exception {
        CommerceFixture fixture = createFixture();
        String admin = staffToken("ADMIN");
        String staff = staffToken("STAFF");
        String warehouseId = adminHttp(admin, "POST", "/warehouses", """
                {"name":"Pickup","code":"PICKUP-%s","pickupAddress":"Address A",
                 "pickupContactName":"Sender","pickupContactPhone":"0900000000",
                 "pickupLat":10,"pickupLng":106}
                """.formatted(UUID.randomUUID()), 200).path("data").path("id").asText();
        String warehouse = "/warehouses/" + warehouseId;

        adminHttp(staff, "PATCH", warehouse, "{\"pickupLat\":null,\"pickupLng\":null}", 403);
        adminHttp(admin, "PATCH", warehouse, "{\"pickupContactName\":\"Updated Sender\"}", 200);
        assertPickupCoordinates(adminHttp(admin, "GET", warehouse, null, 200), "10", "106");

        adminHttp(admin, "PATCH", warehouse, "{\"pickupLat\":null}", 422);
        adminHttp(admin, "PATCH", warehouse, "{\"pickupLat\":11,\"pickupLng\":null}", 422);
        adminHttp(admin, "PATCH", warehouse, "{\"pickupLat\":91,\"pickupLng\":106}", 422);
        assertPickupCoordinates(adminHttp(admin, "GET", warehouse, null, 200), "10", "106");

        Carrier carrier = new Carrier();
        carrier.setCode("PICKUP-AHAMOVE-" + UUID.randomUUID().toString().substring(0, 8));
        carrier.setName("Pickup acceptance AhaMove");
        carrier.setProviderType(CarrierProviderType.AHAMOVE);
        carrier = carrierRepository.saveAndFlush(carrier);
        String integration = "/carriers/" + carrier.getId() + "/integration/ahamove";
        String settings = """
                {"apiKey":"fixture-only","phone":"0900000000","defaultServiceCode":"BIKE",
                 "baseUrl":"http://127.0.0.1:1","enabled":true,"pickupWarehouseId":"%s"}
                """.formatted(warehouseId);
        adminHttp(admin, "PUT", integration, settings, 200);
        assertThat(adminHttp(admin, "PATCH", warehouse, "{\"status\":\"INACTIVE\"}", 409)
                .path("message").asText()).contains(carrier.getCode());
        assertThat(adminHttp(admin, "DELETE", warehouse, null, 409).path("message").asText())
                .contains(carrier.getCode());

        adminHttp(admin, "PATCH", warehouse,
                "{\"pickupAddress\":\"Address B\",\"pickupLat\":null,\"pickupLng\":null}", 200);
        JsonNode draft = adminHttp(admin, "GET", warehouse, null, 200).path("data");
        assertThat(draft.path("pickupAddress").asText()).isEqualTo("Address B");
        assertThat(draft.hasNonNull("pickupLat")).isFalse();
        assertThat(draft.hasNonNull("pickupLng")).isFalse();
        assertThat(adminHttp(admin, "GET", integration, null, 200)
                .path("data").path("missingQuoteFields").toString()).contains("pickupWarehouse");
        adminHttp(admin, "PUT", integration, settings, 422);

        addProductToCart(fixture);
        CreateOrderRequest checkout = new CreateOrderRequest();
        checkout.setShippingAddressId(fixture.addressId());
        checkout.setPaymentMethod(PaymentMethod.COD);
        var order = orderService.createOrder(fixture.customer(), checkout, UUID.randomUUID().toString());
        orderService.confirmOrder(order.getId());
        orderService.processOrder(order.getId());

        JsonNode blocked = adminHttp(admin, "POST", "/shipments",
                "{\"orderId\":\"%s\",\"carrierId\":\"%s\"}".formatted(order.getId(), carrier.getId()), 422);
        assertThat(blocked.path("message").asText()).contains("Pickup warehouse");
        assertThat(shipmentRepository.existsByOrderId(order.getId())).isFalse();

        adminHttp(admin, "PATCH", warehouse, """
                {"pickupAddress":"Address C","pickupLat":-90,"pickupLng":180,"pickupCoordinatesVerified":true}
                """, 200);
        assertPickupCoordinates(adminHttp(admin, "GET", warehouse, null, 200), "-90", "180");

        var bookingPayload = new AtomicReference<JsonNode>();
        var provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/v3/accounts/token", exchange -> {
            try (exchange) {
                byte[] body = "{\"token\":\"fixture-token\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        provider.createContext("/v3/orders", exchange -> {
            try (exchange) {
                bookingPayload.set(objectMapper.readTree(exchange.getRequestBody()));
                byte[] body = "{\"order_id\":\"PICKUP-BOOKED\",\"status\":\"ASSIGNING\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        provider.start();
        try {
            String providerUrl = "http://127.0.0.1:" + provider.getAddress().getPort();
            adminHttp(admin, "PUT", integration, settings.replace("http://127.0.0.1:1", providerUrl), 200);
            JsonNode booking = adminHttp(admin, "POST", "/shipments",
                    "{\"orderId\":\"%s\",\"carrierId\":\"%s\"}".formatted(order.getId(), carrier.getId()), 201).path("data");
            assertThat(booking.path("bookingStatus").asText()).isEqualTo("SUCCEEDED");
            assertThat(booking.path("carrierShipmentId").asText()).isEqualTo("PICKUP-BOOKED");
            assertThat(bookingPayload.get()).isNotNull();
            assertThat(bookingPayload.get().path("path").get(0).path("address").asText()).isEqualTo("Address C");
            assertThat(bookingPayload.get().path("path").get(1).path("cod").isIntegralNumber()).isTrue();
            assertThat(bookingPayload.get().path("path").get(1).path("item_value").isIntegralNumber()).isTrue();
            assertThat(bookingPayload.get().path("items").get(0).path("price").isIntegralNumber()).isTrue();
            assertThat(bookingPayload.get().path("group_requests").isArray()).isTrue();
            assertThat(bookingPayload.get().path("group_requests").isEmpty()).isTrue();
            assertThat(bookingPayload.get().has("package_detail")).isFalse();
        } finally {
            provider.stop(0);
        }

        adminHttp(admin, "PATCH", warehouse,
                "{\"pickupAddress\":\"Address D\",\"pickupLat\":-90,\"pickupLng\":180}", 200);
        draft = adminHttp(admin, "GET", warehouse, null, 200).path("data");
        assertThat(draft.path("pickupAddress").asText()).isEqualTo("Address D");
        assertThat(draft.hasNonNull("pickupLat")).isFalse();
        assertThat(draft.hasNonNull("pickupLng")).isFalse();

        adminHttp(admin, "PATCH", warehouse, "{\"pickupLat\":15,\"pickupLng\":107}", 200);
        assertPickupCoordinates(adminHttp(admin, "GET", warehouse, null, 200), "15", "107");
        adminHttp(admin, "PATCH", warehouse, "{\"pickupLat\":null,\"pickupLng\":null}", 200);
        draft = adminHttp(admin, "GET", warehouse, null, 200).path("data");
        assertThat(draft.path("pickupAddress").asText()).isEqualTo("Address D");
        assertThat(draft.hasNonNull("pickupLat")).isFalse();
        assertThat(draft.hasNonNull("pickupLng")).isFalse();
        adminHttp(admin, "PATCH", warehouse, "{\"pickupLat\":15,\"pickupLng\":107}", 200);
        adminHttp(admin, "PATCH", warehouse, "{\"pickupAddress\":null}", 200);
        draft = adminHttp(admin, "GET", warehouse, null, 200).path("data");
        assertThat(draft.hasNonNull("pickupAddress")).isFalse();
        assertThat(draft.hasNonNull("pickupLat")).isFalse();
        assertThat(draft.hasNonNull("pickupLng")).isFalse();

        String clearDefault = "{\"enabled\":false,\"pickupWarehouseId\":null}";
        String deactivate = "{\"status\":\"INACTIVE\"}";
        adminHttp(admin, "PUT", integration, clearDefault, 200);

        // Competing requests must never both succeed and leave an inactive default.
        var client = HttpClient.newHttpClient();
        var select = client.sendAsync(adminRequest(admin, "PUT", integration,
                "{\"enabled\":false,\"pickupWarehouseId\":\"%s\"}".formatted(warehouseId)),
                HttpResponse.BodyHandlers.discarding());
        var deactivateWarehouse = client.sendAsync(adminRequest(admin, "PATCH", warehouse, deactivate),
                HttpResponse.BodyHandlers.discarding());
        int selectStatus = select.get().statusCode();
        int deactivateStatus = deactivateWarehouse.get().statusCode();
        assertThat(List.of(selectStatus, deactivateStatus)).isIn(List.of(200, 409), List.of(422, 200));

        adminHttp(admin, "PUT", integration, clearDefault, 200);
        adminHttp(admin, "PATCH", warehouse, deactivate, 200);
        adminHttp(admin, "DELETE", warehouse, null, 200);
        adminHttp(admin, "GET", warehouse, null, 404);
    }

    private void assertPickupCoordinates(JsonNode response, String latitude, String longitude) {
        assertThat(response.path("data").path("pickupLat").decimalValue()).isEqualByComparingTo(latitude);
        assertThat(response.path("data").path("pickupLng").decimalValue()).isEqualByComparingTo(longitude);
    }

    private JsonNode adminHttp(String token, String method, String path, String body, int expectedStatus)
            throws Exception {
        var response = HttpClient.newHttpClient().send(adminRequest(token, method, path, body),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s %s", method, path, response.body()).isEqualTo(expectedStatus);
        return objectMapper.readTree(response.body());
    }

    private HttpRequest adminRequest(String token, String method, String path, String body) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + "/api/v1/admin" + path))
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .build();
    }

    @Test
    void checkoutDeliverySla_roundTripsThroughMariaDbAndPreservesPayableAmounts() {
        CommerceFixture fixture = createFixture();
        addProductToCart(fixture);
        OrderResponse created = checkout(fixture);
        assertThat(created.getDeliveryEstimate()).isNull();

        var stored = orderRepository.findById(created.getId()).orElseThrow();
        stored.setDeliverySla(new OrderDeliverySla("TEST-SERVICE", 1, 3));
        orderRepository.saveAndFlush(stored);
        entityManager.clear();

        var reloaded = orderService.getOrderById(created.getId(), fixture.customer());
        assertThat(reloaded.getDeliveryEstimate()).isEqualTo(DeliveryEstimateResponse.configuredSla("TEST-SERVICE", 1, 3));
        assertThat(reloaded.getTotalAmount()).isEqualByComparingTo(created.getTotalAmount());
        assertThat(reloaded.getShippingFee()).isEqualByComparingTo(created.getShippingFee());
    }

    @Test
    void mockPaymentCommerceLifecycle_reservesStockMarksPaymentPaidProcessesOrderAndShowsCustomerHistory()
            throws Exception {
        CommerceFixture fixture = createFixture();
        addProductToCart(fixture);

        OrderResponse createdOrder = checkout(fixture);
        assertThat(createdOrder.getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(createdOrder.getPaymentStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(cartRepository.findById(fixture.cartId()).orElseThrow().getStatus())
                .isEqualTo(CartStatus.CHECKED_OUT);
        assertInventory(fixture.inventoryId(), INITIAL_ON_HAND, ORDER_QUANTITY);

        InitPaymentRequest initRequest = new InitPaymentRequest();
        initRequest.setProvider("MOCK");
        var initiatedPayment = paymentService.initiateOnlinePayment(
                createdOrder.getId(), fixture.customer(), initRequest, UUID.randomUUID().toString());
        assertThat(initiatedPayment.getPaymentUrl()).contains("/api/v1/payments/mock/complete");

        Payment payment = paymentRepository.findByOrderId(createdOrder.getId()).orElseThrow();
        String providerTransactionId = "MOCK-" + payment.getPaymentCode();
        finClock(FIN_MIDNIGHT.minusNanos(1_000));
        completeMockPayment(createdOrder.getOrderCode(), providerTransactionId);
        finClock(FIN_MIDNIGHT.plusNanos(1_000));
        completeMockPayment(createdOrder.getOrderCode(), providerTransactionId);
        assertCanonical("payments","collection",payment.getId(),FIN_MIDNIGHT.minusNanos(1_000),RecordedEventSource.PAYMENT_CALLBACK_V1);

        entityManager.clear();
        Payment paidPayment = paymentRepository.findByOrderId(createdOrder.getId()).orElseThrow();
        OrderResponse paidOrder = orderService.getOrderById(createdOrder.getId(), fixture.customer());
        assertThat(paidPayment.getStatus()).isEqualTo(PaymentRecordStatus.PAID);
        assertThat(paidOrder.getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(paidOrder.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(paymentTransactionRepository.findByPaymentIdOrderByCreatedAtDesc(paidPayment.getId()))
                .filteredOn(transaction -> transaction.getStatus() == TransactionStatus.SUCCESS)
                .hasSize(1);

        assertThat(orderService.confirmOrder(createdOrder.getId()).getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(orderService.processOrder(createdOrder.getId()).getStatus()).isEqualTo(OrderStatus.PROCESSING);
        assertInventory(fixture.inventoryId(), INITIAL_ON_HAND, ORDER_QUANTITY);

        var orderHistory = orderService.getMyOrders(fixture.customer(), new OrderFilter(), PageRequest.of(0, 20));
        assertThat(orderHistory.getItems())
                .singleElement()
                .satisfies(order -> {
                    assertThat(order.getId()).isEqualTo(createdOrder.getId());
                    assertThat(order.getStatus()).isEqualTo(OrderStatus.PROCESSING);
                    assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
                });
    }

    @Test
    void codMembershipAwardsOnlyAfterCollectionAndCompletionThenReversesOnce() {
        for (boolean paidFirst : new boolean[]{true, false}) {
            CommerceFixture fixture = createFixture();
            addProductToCart(fixture);
            CreateOrderRequest checkout = new CreateOrderRequest();
            checkout.setShippingAddressId(fixture.addressId());
            checkout.setPaymentMethod(PaymentMethod.COD);
            var response = orderService.createOrder(fixture.customer(), checkout, UUID.randomUUID().toString());
            var order = orderRepository.findById(response.getId()).orElseThrow();
            assertThat(order.getMembershipSnapshot().getNetAmount())
                    .isEqualByComparingTo(BigDecimal.valueOf(100_000L * ORDER_QUANTITY));
            order.setStatus(OrderStatus.DELIVERED);
            orderRepository.saveAndFlush(order);

            if (paidFirst) {
                paymentService.completeCodPayment(order.getId());
            } else {
                orderService.completeOrder(order.getId());
            }
            assertThat(customerRepository.findById(fixture.customer().getId()).orElseThrow().getQualifyingPoints()).isZero();

            if (paidFirst) {
                orderService.completeOrder(order.getId());
            } else {
                paymentService.completeCodPayment(order.getId());
            }
            long awarded = 10L * ORDER_QUANTITY;
            var member = customerRepository.findById(fixture.customer().getId()).orElseThrow();
            assertThat(member.getLoyaltyPoints()).isEqualTo(awarded);
            assertThat(member.getQualifyingPoints()).isEqualTo(awarded);

            var payment = paymentRepository.findByOrderId(order.getId()).orElseThrow();
            var refund = paymentRefundService.initiateRefund(payment.getId(), new RefundRequest(payment.getAmount(), "Fixture", null));
            paymentRefundService.completeRefund(refund.refundCode(), "COD-full-" + order.getId());
            paymentRefundService.completeRefund(refund.refundCode(), "COD-full-" + order.getId());
            var afterRefund = customerRepository.findById(fixture.customer().getId()).orElseThrow();
            assertThat(afterRefund.getLoyaltyPoints()).isZero();
            assertThat(afterRefund.getQualifyingPoints()).isZero();
            assertThat(jdbc.sql("SELECT COUNT(*) FROM customer_membership_ledger WHERE order_id = :orderId")
                    .param("orderId", order.getId().toString()).query(Long.class).single()).isEqualTo(2);
        }
    }

    @Test
    void codPaidStatusWithoutEvidenceOfTheFullAmountRequiresReconciliation() throws Exception {
        var fixture = createFixture();
        addProductToCart(fixture);
        var response = checkout(fixture, PaymentMethod.COD);
        var order = orderRepository.findById(response.getId()).orElseThrow();
        order.setStatus(OrderStatus.DELIVERED);
        orderRepository.saveAndFlush(order);
        paymentService.completeCodPayment(order.getId());
        var payment = paymentRepository.findByOrderId(order.getId()).orElseThrow();
        jdbc.sql("UPDATE payment_transactions SET amount = amount - 1 WHERE payment_id = :payment AND reference_type = 'COD_COLLECTION'")
                .param("payment", payment.getId().toString()).update();

        orderService.completeOrder(order.getId());

        var admin = staffToken("ADMIN");
        String path = "/customers/" + fixture.customer().getId();
        var profile = adminHttp(admin, "GET", path, null, 200).path("data");
        assertThat(profile.path("membership").path("qualifyingPoints").asLong()).isZero();
        var ledger = adminHttp(admin, "GET", path + "/membership/ledger?size=1&documentRef=" + order.getOrderCode(),
                null, 200).path("data");
        assertThat(ledger.path("totalItems").asLong()).isEqualTo(1);
        var entry = ledger.path("items").get(0);
        assertThat(entry.path("type").asText()).isEqualTo("RECONCILIATION_REQUIRED");
        assertThat(entry.path("availableDelta").asLong()).isZero();
        assertThat(entry.path("reason").asText()).contains("collection evidence");
    }

    @Test
    void codCollectionAndCompletionCanRaceWithoutDuplicatingTheAward() {
        var fixture = createFixture();
        addProductToCart(fixture);
        var response = checkout(fixture, PaymentMethod.COD);
        var order = orderRepository.findById(response.getId()).orElseThrow();
        order.setStatus(OrderStatus.DELIVERED);
        orderRepository.saveAndFlush(order);
        var start = new CountDownLatch(1);
        var ready = new CountDownLatch(2);
        var collection = CompletableFuture.runAsync(() -> {
            ready.countDown();
            awaitStart(start);
            paymentService.completeCodPayment(order.getId());
        });
        var completion = CompletableFuture.runAsync(() -> {
            ready.countDown();
            awaitStart(start);
            orderService.completeOrder(order.getId());
        });
        awaitStart(ready);
        start.countDown();
        CompletableFuture.allOf(collection, completion).join();
        paymentService.completeCodPayment(order.getId());

        var member = customerRepository.findById(fixture.customer().getId()).orElseThrow();
        assertThat(member.getLoyaltyPoints()).isEqualTo(10L * ORDER_QUANTITY);
        assertThat(member.getQualifyingPoints()).isEqualTo(10L * ORDER_QUANTITY);
        assertThat(jdbc.sql("SELECT source_type FROM customer_membership_ledger WHERE order_id = :orderId")
                .param("orderId", order.getId().toString()).query(String.class).list()).containsExactly("ORDER_COMPLETED");
    }

    @Test
    void verifiedReturnCanReducePointsAfterAnUnallocatedRefundAndFullReversalClearsTheFlag() throws Exception {
        var fixture = createFixture();
        addProductToCart(fixture);
        var response = checkout(fixture, PaymentMethod.COD);
        var order = orderRepository.findById(response.getId()).orElseThrow();
        order.setStatus(OrderStatus.DELIVERED);
        orderRepository.saveAndFlush(order);
        paymentService.completeCodPayment(order.getId());
        orderService.completeOrder(order.getId());

        var item = orderItemRepository.findByOrderIdOrderByCreatedAtAsc(order.getId()).get(0);
        var returned = inspectOneDefectiveReturn(fixture, response, item.getId(), "verified-partial");
        var verified = returnRefundService.prepare(order.getId(), returned.id());
        var payment = paymentRepository.findByOrderId(order.getId()).orElseThrow();
        BigDecimal unallocatedAmount = BigDecimal.ONE;
        var unallocated = paymentRefundService.initiateRefund(payment.getId(), new RefundRequest(unallocatedAmount, "Unallocated", null));
        String unallocatedReference = "unallocated-" + order.getId();
        paymentRefundService.completeRefund(unallocated.refundCode(), unallocatedReference);
        assertThat(customerRepository.findById(fixture.customer().getId()).orElseThrow().getQualifyingPoints()).isEqualTo(20);

        paymentRefundService.submitCodReturnRefundEvidence(order.getId(), returned.id(), "receipt-" + order.getId(), "maker");
        paymentRefundService.confirmCodReturnRefund(order.getId(), returned.id(), "checker");
        paymentRefundService.confirmCodReturnRefund(order.getId(), returned.id(), "checker");
        // The real Return writer shares finalizeRefund; its replay still produces one canonical projection.
        var canonical=paymentRefundRepository.findByReturnId(returned.id()).orElseThrow();
        var day=canonical.getCompletionRecordedAtUtc().atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate();
        var reportFilter=com.locnguyen.ecommerce.domains.payment.service.impl.FinanceReportProjection.filter(day,day,
                com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.Method.COD,day);
        var refundKey=com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.MetricKey.RECORDED_REFUNDED;
        assertThat(financeReader.read(reportFilter).rows()).filteredOn(row->canonical.getId().toString().equals(row.id()))
                .singleElement().satisfies(row->assertThat(row.amounts().get(refundKey)).isEqualByComparingTo(verified.amount()));

        var member = customerRepository.findById(fixture.customer().getId()).orElseThrow();
        assertThat(member.getQualifyingPoints()).isEqualTo(10);
        assertThat(member.getLoyaltyPoints()).isEqualTo(10);
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getMembershipSnapshot().isNeedsReconciliation()).isTrue();

        var finalRefund = paymentRefundService.initiateRefund(payment.getId(), new RefundRequest(
                payment.getAmount().subtract(verified.amount()).subtract(unallocatedAmount), "Remaining", null));
        assertThatThrownBy(() -> paymentRefundService.completeRefund(finalRefund.refundCode(), unallocatedReference))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.CONFLICT);
        paymentRefundService.completeRefund(finalRefund.refundCode(), "remaining-" + order.getId());

        var snapshot = orderRepository.findById(order.getId()).orElseThrow().getMembershipSnapshot();
        assertThat(snapshot.getAwardedPoints()).isZero();
        assertThat(snapshot.isNeedsReconciliation()).isFalse();
        var admin = staffToken("ADMIN");
        String route = "/customers/" + fixture.customer().getId() + "/membership/ledger";
        var ledger = adminHttp(admin, "GET", route + "?size=1&documentRef=" + verified.refundCode(), null, 200).path("data");
        assertThat(ledger.path("totalItems").asLong()).isEqualTo(1);
        var entry = ledger.path("items").get(0);
        assertThat(entry.path("type").asText()).isEqualTo("REFUND_SETTLED");
        assertThat(entry.path("orderId").asText()).isEqualTo(order.getId().toString());
        assertThat(entry.path("qualifyingDelta").asLong()).isEqualTo(-10);
        assertThat(entry.path("availableAfter").asLong()).isEqualTo(10);
    }

    @Test
    void adminReservationsResolveCheckoutOrderIdAndDisplayActiveHold() throws Exception {
        var fixture = createFixture();
        addProductToCart(fixture);
        var order = checkout(fixture);
        var admin = staffToken("ADMIN");
        String route = "/inventories/reservations?status=ACTIVE&size=1&orderId=";

        JsonNode page = adminHttp(admin, "GET", route + order.getId(), null, 200).path("data");
        assertThat(page.path("totalItems").asLong()).isEqualTo(1);
        JsonNode row = page.path("items").get(0);
        assertThat(row.path("orderId").asText()).isEqualTo(order.getId().toString());
        assertThat(row.path("orderCode").asText()).isEqualTo(order.getOrderCode());
        assertThat(row.path("variantId").asText()).isEqualTo(fixture.variantId().toString());
        assertThat(row.path("quantity").asInt()).isEqualTo(ORDER_QUANTITY);
        assertThat(row.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(row.path("expiresAt").asText()).isNotBlank();

        JsonNode empty = adminHttp(admin, "GET", route + UUID.randomUUID(), null, 200).path("data");
        assertThat(empty.path("totalItems").asLong()).isZero();
        assertThat(empty.path("totalPages").asInt()).isZero();
        assertThat(empty.path("items")).isEmpty();
    }

    @Test
    void adminCustomerAddressesAreScopedAndIndependentOfOrderSnapshotsOverHttp() throws Exception {
        var owner = createFixture();
        var other = createFixture();
        assertThat(owner.customer().getUser().getFirstName()).isEqualTo(other.customer().getUser().getFirstName());
        assertThat(owner.customer().getUser().getLastName()).isEqualTo(other.customer().getUser().getLastName());
        addProductToCart(owner);
        var order = checkout(owner);
        var address = addressRepository.findById(owner.addressId()).orElseThrow();
        address.setStreetAddress("99 Current Street");
        address.setDefaultAddress(true);
        addressRepository.saveAndFlush(address);

        var secondAddress = new Address();
        secondAddress.setCustomer(owner.customer());
        secondAddress.setReceiverName("Alternate Receiver");
        secondAddress.setPhoneNumber("0900000001");
        secondAddress.setStreetAddress("2 Test Street");
        secondAddress.setWard("Ward 1");
        secondAddress.setCity("Ho Chi Minh City");
        secondAddress = addressRepository.saveAndFlush(secondAddress);

        var path = "/customers/" + owner.customer().getId() + "/addresses";
        var otherPath = "/customers/" + other.customer().getId() + "/addresses";
        var staff = staffToken("STAFF");
        var admin = staffToken("ADMIN");
        var superAdmin = staffToken("SUPER_ADMIN");
        var customer = tokenProvider.generateAccessToken(owner.customer().getUser().getEmail(), List.of("CUSTOMER"));

        var response = HttpClient.newHttpClient().send(adminRequest(staff, "GET", path, null),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(value -> assertThat(value).contains("no-store"));
        var addresses = objectMapper.readTree(response.body()).path("data");
        assertThat(addresses).hasSize(2);
        assertThat(addresses.get(0).path("id").asText()).isEqualTo(owner.addressId().toString());
        assertThat(addresses.get(0).path("streetAddress").asText()).isEqualTo("99 Current Street");
        assertThat(addresses.get(0).path("isDefault").asBoolean()).isTrue();
        assertThat(addresses.get(1).path("id").asText()).isEqualTo(secondAddress.getId().toString());
        var otherAddresses = adminHttp(superAdmin, "GET", otherPath, null, 200).path("data");
        assertThat(otherAddresses).hasSize(1);
        assertThat(otherAddresses.get(0).path("id").asText()).isEqualTo(other.addressId().toString());

        adminHttp(customer, "GET", path, null, 403);
        adminHttp("", "GET", path, null, 401);
        assertThat(adminHttp(admin, "GET", "/customers/" + owner.customer().getUser().getId() + "/addresses",
                null, 404).path("code").asText()).isEqualTo("CUSTOMER_NOT_FOUND");

        address.softDelete("fixture");
        secondAddress.softDelete("fixture");
        addressRepository.saveAllAndFlush(List.of(address, secondAddress));
        assertThat(adminHttp(staff, "GET", path, null, 200).path("data")).isEmpty();
        adminHttp(admin, "DELETE", "/customers/" + owner.customer().getId(), null, 200);
        assertThat(adminHttp(staff, "GET", path, null, 404).path("code").asText()).isEqualTo("CUSTOMER_NOT_FOUND");
        var orderDetail = adminHttp(staff, "GET", "/orders/" + order.getId(), null, 200).path("data");
        assertThat(orderDetail.path("shippingStreet").asText()).isEqualTo("1 Test Street");
        assertThat(orderDetail.path("receiverName").asText()).isEqualTo("Lifecycle Customer");
    }

    @Test
    void adminCustomerSummaryReconcilesOrdersAndRefundsAcrossPagesOverHttp() throws Exception {
        var owner = createFixture();
        var other = createFixture();
        var empty = createFixture();
        var lastPurchase = LocalDate.now().minusDays(2).atTime(12, 0);

        var partial = summaryOrder(owner, "140000", PaymentMethod.COD, OrderStatus.COMPLETED);
        partial.setSubTotal(new BigDecimal("130000"));
        partial.setShippingFee(new BigDecimal("10000"));
        partial = orderRepository.saveAndFlush(partial);
        paymentService.createCodPayment(partial);
        paymentService.completeCodPayment(partial.getId());
        var partialPayment = paymentRepository.findByOrderId(partial.getId()).orElseThrow();
        recordSummaryCollection(partialPayment, null, "COD_COLLECTION"); // repeated evidence is a single collection
        recordSummaryRefund(partialPayment, RefundStatus.COMPLETED, "20000");
        recordSummaryRefund(partialPayment, RefundStatus.COMPLETED, "20000");
        var pendingRefund = recordSummaryRefund(partialPayment, RefundStatus.PENDING, "10000");
        recordSummaryRefund(partialPayment, RefundStatus.PROCESSING, "5000");
        recordSummaryRefund(partialPayment, RefundStatus.FAILED, "10000");
        partialPayment.setStatus(PaymentRecordStatus.PARTIALLY_REFUNDED);
        paymentRepository.saveAndFlush(partialPayment);
        var paidOrder = orderRepository.findById(partial.getId()).orElseThrow();
        paidOrder.setPaymentStatus(PaymentStatus.PARTIALLY_REFUNDED);
        orderRepository.saveAndFlush(paidOrder);
        setSummaryOrderDate(partial, lastPurchase.minusDays(2));

        var full = summaryOrder(owner, "60000", PaymentMethod.ONLINE, OrderStatus.COMPLETED);
        var fullPayment = summaryPayment(full, PaymentRecordStatus.REFUNDED, null, null, null);
        recordSummaryCollection(fullPayment, PaymentProviderType.MOMO, "WEBHOOK");
        recordSummaryRefund(fullPayment, RefundStatus.COMPLETED, "60000");
        summaryOrder(owner, "30000", PaymentMethod.ONLINE, OrderStatus.CANCELLED);
        var cancelled = summaryOrder(owner, "50000", PaymentMethod.ONLINE, OrderStatus.CANCELLED);
        var latePayment = summaryPayment(cancelled, PaymentRecordStatus.PAID, null, null, null);
        recordSummaryCollection(latePayment, PaymentProviderType.MOMO, "LATE_SUCCESS_AFTER_CANCEL");
        recordSummaryRefund(latePayment, RefundStatus.PENDING, "12000");
        summaryOrder(owner, "70000", PaymentMethod.COD, OrderStatus.DELIVERED);
        var unconfirmedCod = summaryOrder(owner, "30000", PaymentMethod.COD, OrderStatus.COMPLETED);
        summaryPayment(unconfirmedCod, PaymentRecordStatus.PAID, null, null, null);

        var usd = summaryOrder(owner, "250000", PaymentMethod.ONLINE, OrderStatus.COMPLETED);
        recordSummaryCollection(summaryPayment(usd, PaymentRecordStatus.PAID, "USD", "10", "25000"),
                PaymentProviderType.PAYPAL, "CAPTURE");
        setSummaryOrderDate(usd, lastPurchase.minusDays(1));
        var eur = summaryOrder(owner, "280000", PaymentMethod.ONLINE, OrderStatus.COMPLETED);
        recordSummaryCollection(summaryPayment(eur, PaymentRecordStatus.PAID, "EUR", "10", "28000"),
                PaymentProviderType.PAYPAL, "CAPTURE");
        setSummaryOrderDate(eur, lastPurchase);
        var unverifiedPaypal = summaryOrder(owner, "90000", PaymentMethod.ONLINE, OrderStatus.COMPLETED);
        recordSummaryCollection(summaryPayment(unverifiedPaypal, PaymentRecordStatus.PAID, "USD", "10", null),
                PaymentProviderType.PAYPAL, "CAPTURE");

        var replacement = summaryOrder(owner, "0", PaymentMethod.EXCHANGE, OrderStatus.COMPLETED);
        jdbc.sql("UPDATE orders SET replacement_for_order_id = ? WHERE id = ?")
                .params(partial.getId().toString(), replacement.getId().toString()).update();
        var otherOrder = summaryOrder(other, "42000", PaymentMethod.ONLINE, OrderStatus.COMPLETED);
        recordSummaryCollection(summaryPayment(otherOrder, PaymentRecordStatus.PAID, null, null, null),
                PaymentProviderType.MOMO, "WEBHOOK");

        var staff = staffToken("STAFF");
        var customer = tokenProvider.generateAccessToken(owner.customer().getUser().getEmail(), List.of("CUSTOMER"));
        var path = "/customers/" + owner.customer().getId() + "/summary";
        var page = adminHttp(staff, "GET", "/orders?size=1&customerId=" + owner.customer().getId(), null, 200).path("data");
        assertThat(page.path("items")).hasSize(1);
        assertThat(page.path("totalPages").asInt()).isGreaterThan(1);
        var summary = adminHttp(staff, "GET", path, null, 200).path("data");
        assertThat(summary.path("customerId").asText()).isEqualTo(owner.customer().getId().toString());
        assertThat(summary.at("/period/type").asText()).isEqualTo("LIFETIME");
        assertThat(summary.at("/period/timeZone").asText()).isEqualTo(java.time.ZoneId.systemDefault().getId());
        assertThat(OffsetDateTime.parse(summary.at("/period/asOf").asText()).toLocalDateTime()).isAfter(lastPurchase);
        assertThat(summary.path("currency").asText()).isEqualTo("VND");
        assertThat(summary.path("ordersCreated").asLong()).isEqualTo(9);
        assertThat(summary.path("successfulPurchases").asLong()).isEqualTo(3);
        assertThat(OffsetDateTime.parse(summary.path("lastPurchaseAt").asText()).toLocalDateTime()).isEqualTo(lastPurchase);
        assertThat(summary.path("netCollected").decimalValue()).isEqualByComparingTo("680000");
        var reconciliation = summary.path("reconciliation");
        assertThat(reconciliation.path("status").asText()).isEqualTo("PENDING");
        assertThat(reconciliation.path("ordersAwaitingCodCollection").asLong()).isEqualTo(2);
        assertThat(reconciliation.path("codAwaitingCollectionAmount").decimalValue()).isEqualByComparingTo("100000");
        assertThat(reconciliation.path("pendingRefundAmount").decimalValue()).isEqualByComparingTo("27000");
        assertThat(reconciliation.path("cancelledUnrefundedAmount").decimalValue()).isEqualByComparingTo("50000");
        assertThat(reconciliation.path("unverifiedOrderCount").asLong()).isEqualTo(2);

        var transferReference = UUID.randomUUID().toString();
        paymentRefundService.completeRefund(pendingRefund.getRefundCode(), transferReference);
        paymentRefundService.completeRefund(pendingRefund.getRefundCode(), transferReference);
        var settledSummary = adminHttp(staff, "GET", path, null, 200).path("data");
        assertThat(settledSummary.path("netCollected").decimalValue()).isEqualByComparingTo("670000");
        assertThat(settledSummary.at("/reconciliation/pendingRefundAmount").decimalValue()).isEqualByComparingTo("17000");

        var otherSummary = adminHttp(staff, "GET", "/customers/" + other.customer().getId() + "/summary", null, 200).path("data");
        assertThat(otherSummary.path("ordersCreated").asLong()).isEqualTo(1);
        assertThat(otherSummary.path("successfulPurchases").asLong()).isEqualTo(1);
        assertThat(otherSummary.path("netCollected").decimalValue()).isEqualByComparingTo("42000");
        assertThat(otherSummary.at("/reconciliation/status").asText()).isEqualTo("CLEAR");
        var emptySummary = adminHttp(staff, "GET", "/customers/" + empty.customer().getId() + "/summary", null, 200).path("data");
        assertThat(emptySummary.path("ordersCreated").asLong()).isZero();
        assertThat(emptySummary.path("netCollected").decimalValue()).isEqualByComparingTo("0");
        assertThat(emptySummary.path("lastPurchaseAt").isNull()).isTrue();
        assertThat(emptySummary.at("/reconciliation/status").asText()).isEqualTo("CLEAR");

        adminHttp(customer, "GET", path, null, 403);
        adminHttp("", "GET", path, null, 401);
        assertThat(adminHttp(staff, "GET", "/customers/" + UUID.randomUUID() + "/summary", null, 404)
                .path("code").asText()).isEqualTo("CUSTOMER_NOT_FOUND");
        var admin = staffToken("ADMIN");
        adminHttp(admin, "DELETE", "/customers/" + owner.customer().getId(), null, 200);
        assertThat(adminHttp(staff, "GET", path, null, 404).path("code").asText()).isEqualTo("CUSTOMER_NOT_FOUND");
    }

    @Test
    void customerAnalyticsSegmentsUseVietnamDatesReconciledOrdersAndDatabaseFilters() throws Exception {
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        var newCustomer = analyticsMember(3000);
        var active = analyticsMember(3001);
        var frequent = analyticsMember(3002);
        var atRisk = analyticsMember(3003);
        var atRiskBoundary = analyticsMember(3004);
        var dormant = analyticsMember(3005);
        var awaitingCod = analyticsMember(3006);
        var gold = analyticsMember(2999);
        var deleted = analyticsMember(3007);
        var removedAccount = analyticsMember(3008);

        analyticsPurchase(newCustomer, "120000", analyticsDay(today.minusDays(30)), PaymentRecordStatus.PAID);
        analyticsPurchase(active, "120000", analyticsDay(today.minusDays(90)), PaymentRecordStatus.PAID);
        analyticsPurchase(atRisk, "120000", analyticsDay(today.minusDays(91)), PaymentRecordStatus.PAID);
        analyticsPurchase(atRiskBoundary, "120000", analyticsDay(today.minusDays(180)), PaymentRecordStatus.PAID);
        analyticsPurchase(dormant, "120000", analyticsDay(today.minusDays(181)), PaymentRecordStatus.PAID);
        analyticsPurchase(gold, "9000000", analyticsDay(today.minusDays(30)), PaymentRecordStatus.PAID);

        analyticsPurchase(frequent, "1000000", analyticsDay(today.minusDays(3)), PaymentRecordStatus.PAID);
        analyticsPurchase(frequent, "1000000", analyticsDay(today.minusDays(2)), PaymentRecordStatus.PAID);
        var partial = analyticsPurchase(frequent, "1200000", analyticsDay(today.minusDays(1)),
                PaymentRecordStatus.PARTIALLY_REFUNDED);
        recordSummaryRefund(partial, RefundStatus.COMPLETED, "200000");
        var pending = recordSummaryRefund(partial, RefundStatus.PENDING, "100000");
        var fullyRefunded = analyticsPurchase(frequent, "60000", analyticsDay(today.minusDays(1)), PaymentRecordStatus.REFUNDED);
        recordSummaryRefund(fullyRefunded, RefundStatus.COMPLETED, "60000");
        summaryOrder(frequent, "500000", PaymentMethod.COD, OrderStatus.CANCELLED);
        var replacement = summaryOrder(frequent, "0", PaymentMethod.EXCHANGE, OrderStatus.COMPLETED);
        jdbc.sql("UPDATE orders SET replacement_for_order_id = ? WHERE id = ?")
                .params(partial.getOrder().getId().toString(), replacement.getId().toString()).update();

        var cod = summaryOrder(awaitingCod, "80000", PaymentMethod.COD, OrderStatus.COMPLETED);
        summaryPayment(cod, PaymentRecordStatus.PAID, null, null, null);
        adminHttp(staffToken("ADMIN"), "DELETE", "/customers/" + deleted.customer().getId(), null, 200);
        jdbc.sql("UPDATE users SET is_deleted = TRUE WHERE id = ?")
                .param(removedAccount.customer().getUser().getId().toString()).update();

        String path = "/customers/analytics/segments";
        var staff = staffToken("STAFF");
        var response = HttpClient.newHttpClient().send(adminRequest(staff, "GET", path + "?tier=DIAMOND", null),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        var result = objectMapper.readTree(response.body()).path("data");
        assertThat(result.at("/metadata/timeZone").asText()).isEqualTo("Asia/Ho_Chi_Minh");
        assertThat(result.at("/metadata/policyVersion").asText()).isEqualTo("v1");
        var customers = result.at("/customers/items");
        assertThat(customers).hasSize(7);
        assertSegment(customers, newCustomer, "NEW_CUSTOMER", 30);
        assertSegment(customers, active, "ACTIVE", 90);
        assertSegment(customers, atRisk, "AT_RISK", 91);
        assertSegment(customers, atRiskBoundary, "AT_RISK", 180);
        assertSegment(customers, dormant, "DORMANT", 181);
        var frequentRow = assertSegment(customers, frequent, "FREQUENT", 1);
        assertThat(frequentRow.path("reason").asText()).isEqualTo("FREQUENCY_AND_RECENCY_MET");
        assertThat(frequentRow.path("labels")).extracting(JsonNode::asText).containsExactly("HIGH_VALUE");
        assertThat(frequentRow.path("successfulPurchasesInWindow").asLong()).isEqualTo(3);
        assertThat(frequentRow.path("netCollectedInWindow").decimalValue()).isEqualByComparingTo("3000000");
        assertThat(frequentRow.path("dataStatus").asText()).isEqualTo("PENDING_RECONCILIATION");
        assertThat(frequentRow.has("email")).isFalse();
        assertThat(frequentRow.has("phoneNumber")).isFalse();
        var unmatched = analyticsCustomer(customers, awaitingCod);
        assertThat(unmatched.path("segment").asText()).isEqualTo("NO_PURCHASE");
        assertThat(unmatched.path("lastPurchaseAt").isNull()).isTrue();
        assertThat(unmatched.path("netCollectedLifetime").decimalValue()).isZero();
        assertThat(unmatched.path("dataStatus").asText()).isEqualTo("PENDING_RECONCILIATION");

        String filter = "?tier=DIAMOND&sortBy=LAST_PURCHASE_AT&size=1";
        var firstPage = adminHttp(staff, "GET", path + filter, null, 200).at("/data/customers");
        assertThat(firstPage.at("/items/0/customerId").asText()).isEqualTo(frequent.customer().getId().toString());
        assertThat(firstPage.path("totalItems").asLong()).isEqualTo(7);
        var nextPage = adminHttp(staff, "GET", path + filter + "&page=1", null, 200).at("/data/customers");
        assertThat(nextPage.at("/items/0/customerId").asText()).isEqualTo(newCustomer.customer().getId().toString());
        var pastEnd = adminHttp(staff, "GET", path + filter + "&page=100", null, 200).at("/data/customers");
        assertThat(pastEnd.path("items")).isEmpty();
        assertThat(pastEnd.path("totalItems").asLong()).isEqualTo(7);
        var filtered = adminHttp(staff, "GET", path + "?tier=DIAMOND&segment=FREQUENT&highValue=true"
                + "&minSuccessfulPurchases=3&maxSuccessfulPurchases=3&minNetCollected=3000000"
                + "&lastPurchaseFrom=" + today.minusDays(1) + "&lastPurchaseTo=" + today, null, 200).at("/data/customers");
        assertThat(filtered.path("totalItems").asLong()).isEqualTo(1);
        assertThat(filtered.at("/items/0/customerId").asText()).isEqualTo(frequent.customer().getId().toString());

        paymentRefundService.completeRefund(pending.getRefundCode(), UUID.randomUUID().toString());
        var updated = adminHttp(staff, "GET", path + "?tier=DIAMOND&segment=FREQUENT", null, 200)
                .at("/data/customers/items/0");
        assertThat(updated.path("netCollectedInWindow").decimalValue()).isEqualByComparingTo("2900000");
        assertThat(updated.path("labels")).isEmpty();
        assertThat(updated.path("dataStatus").asText()).isEqualTo("COMPLETE");
    }

    @Test
    void customerAnalyticsCohortsExcludeObservationEndAndRecomputeAfterSettlement() throws Exception {
        String path = "/customers/analytics/repeat-purchases";
        String staff = staffToken("STAFF");
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        LocalDate initialDay = today.minusDays(135);
        LocalDateTime first = analyticsDay(initialDay);
        var repeated = createFixture();
        var boundary = createFixture();
        var atEnd = createFixture();
        var observing = createFixture();
        var refunded = createFixture();

        analyticsPurchase(repeated, "100000", first, PaymentRecordStatus.PAID);
        analyticsPurchase(repeated, "200000", first, PaymentRecordStatus.PAID);
        analyticsPurchase(repeated, "300000", first.plusDays(10), PaymentRecordStatus.PAID);
        analyticsPurchase(boundary, "100000", first, PaymentRecordStatus.PAID);
        analyticsPurchase(boundary, "200000", first.plusDays(90), PaymentRecordStatus.PAID);
        analyticsPurchase(atEnd, "100000", first.plusDays(1), PaymentRecordStatus.PAID);
        analyticsPurchase(observing, "100000", analyticsDay(today.minusDays(20)), PaymentRecordStatus.PAID);

        var original = analyticsPurchase(refunded, "100000", first, PaymentRecordStatus.PAID);
        var refund = recordSummaryRefund(original, RefundStatus.PENDING, "100000");
        analyticsPurchase(refunded, "200000", first.plusDays(5), PaymentRecordStatus.PAID);

        String report = path + "?period=CUSTOM&from=" + initialDay + "&to=" + initialDay.plusDays(1);
        var initial = adminHttp(staff, "GET", report, null, 200).path("data");
        assertThat(initial.at("/total/numerator").asLong()).isEqualTo(2);
        assertThat(initial.at("/total/denominator").asLong()).isEqualTo(3);
        assertThat(initial.at("/total/ratePercent").decimalValue()).isEqualByComparingTo("66.67");
        assertThat(initial.at("/total/observing").asLong()).isZero();
        assertThat(initial.at("/total/dataStatus").asText()).isEqualTo("PENDING_RECONCILIATION");
        assertThat(initial.at("/cohorts/0/month").asText()).isEqualTo(java.time.YearMonth.from(initialDay).toString());

        paymentRefundService.completeRefund(refund.getRefundCode(), UUID.randomUUID().toString());
        var updated = adminHttp(staff, "GET", report, null, 200).at("/data/total");
        assertThat(updated.path("numerator").asLong()).isEqualTo(1);
        assertThat(updated.path("denominator").asLong()).isEqualTo(2);
        assertThat(updated.path("ratePercent").decimalValue()).isEqualByComparingTo("50");
        assertThat(updated.path("dataStatus").asText()).isEqualTo("COMPLETE");

        var immature = adminHttp(staff, "GET", path + "?period=CUSTOM&from=" + today.minusDays(20)
                + "&to=" + today.minusDays(19), null, 200).at("/data/total");
        assertThat(immature.path("denominator").asLong()).isZero();
        assertThat(immature.path("observing").asLong()).isEqualTo(1);
        assertThat(immature.path("ratePercent").isNull()).isTrue();
        var noEligible = adminHttp(staff, "GET", path + "?period=MONTH&from=2000-01-01", null, 200).at("/data/total");
        assertThat(noEligible.path("dataStatus").asText()).isEqualTo("NO_ELIGIBLE_CUSTOMERS");
        assertThat(noEligible.path("ratePercent").isNull()).isTrue();
        var zero = adminHttp(staff, "GET", path + "?period=CUSTOM&from=" + initialDay.plusDays(1)
                + "&to=" + initialDay.plusDays(2), null, 200).at("/data/total");
        assertThat(zero.path("denominator").asLong()).isEqualTo(1);
        assertThat(zero.path("ratePercent").decimalValue()).isZero();
        var quarter = adminHttp(staff, "GET", path + "?period=QUARTER&from=2000-10-01", null, 200).at("/data/period");
        assertThat(quarter.path("to").asText()).isEqualTo("2001-01-01");
    }

    @Test
    void customerAnalyticsRequiresEffectivePermissionAndKeepsUnavailableOfferRatesNull() throws Exception {
        String root = "/customers/analytics";
        String program = UUID.randomUUID().toString();
        String offerPath = root + "/offer-usage?programId=" + program;
        String segmentsPath = root + "/segments";
        String repeatPath = root + "/repeat-purchases?period=MONTH&from=2000-01-01";
        var customerUser = createFixture().customer().getUser();
        String customer = tokenProvider.generateAccessToken(customerUser.getEmail(), List.of("CUSTOMER"));
        for (String path : List.of(offerPath, segmentsPath, repeatPath)) {
            adminHttp(customer, "GET", path, null, 403);
            adminHttp("", "GET", path, null, 401);
        }

        String email = "analytics-denied-" + UUID.randomUUID() + "@staff-fixture.example.test";
        HttpAccountFixture.ensureAccount(userRepository, roleRepository, email, "STAFF");
        var staffUser = userRepository.findByEmail(email).orElseThrow();
        String token = tokenProvider.generateAccessToken(email, List.of("STAFF"));
        var offer = adminHttp(token, "GET", offerPath, null, 200).path("data");
        assertThat(offer.path("programId").asText()).isEqualTo(program);
        assertThat(offer.path("dataStatus").asText()).isEqualTo("DATA_UNAVAILABLE");
        assertThat(offer.path("observationDays").asInt()).isEqualTo(30);
        for (String metric : List.of("numerator", "denominator", "ratePercent")) {
            assertThat(offer.path(metric).isNull()).isTrue();
        }
        adminHttp(token, "GET", segmentsPath + "?size=101", null, 422);
        adminHttp(token, "GET", segmentsPath + "?sortBy=email", null, 400);
        adminHttp(token, "GET", segmentsPath + "?minNetCollected=1e39", null, 400);
        adminHttp(token, "GET", segmentsPath + "?maxNetCollected=0.001", null, 400);
        adminHttp(token, "GET", segmentsPath + "?minSuccessfulPurchases=3&maxSuccessfulPurchases=2", null, 400);
        adminHttp(token, "GET", root + "/repeat-purchases?period=QUARTER&from=2026-02-01", null, 400);

        String manager = staffToken("SUPER_ADMIN");
        String permissionsPath = "/users/" + staffUser.getId() + "/permissions";
        var revision = adminHttp(manager, "GET", permissionsPath, null, 200).at("/data/version").asText();
        adminHttp(manager, "PUT", permissionsPath + "/customer.read/override", """
                {"scope":{"type":"GLOBAL","key":""},"mode":"DENY","version":"%s","reason":"Constrain customer access"}
                """.formatted(revision), 200);
        for (String path : List.of(offerPath, segmentsPath, repeatPath)) {
            adminHttp(token, "GET", path, null, 403);
        }
    }

    @Test
    void customerOfferReceiptIsPrivateAndConcurrentReplaysKeepTheOriginalEvidence() throws Exception {
        var owner = createFixture();
        var another = createFixture();
        var promotion = offerProgram();
        var voucher = offerVoucher(promotion);
        var offerId = UUID.randomUUID();
        var path = "/promotions/" + promotion.getId();
        var issuePath = path + "/customer-offers/" + offerId;
        var reportPath = "/customers/analytics/offer-usage?programId=" + promotion.getId();
        var admin = staffToken("ADMIN");
        var staff = staffToken("STAFF");
        var ownerToken = offerCustomerToken(owner);
        var anotherToken = offerCustomerToken(another);
        var issue = """
                {"voucherId":"%s","customerId":"%s"}
                """.formatted(voucher.getId(), owner.customer().getId());

        assertThat(adminHttp(staff, "GET", reportPath, null, 200).at("/data/dataStatus").asText())
                .isEqualTo("DATA_UNAVAILABLE");
        adminHttp(staff, "PUT", path + "/offer-source", "{\"available\":true}", 403);
        adminHttp(admin, "PUT", path + "/offer-source", "{\"available\":true}", 200);
        adminHttp(staff, "PUT", issuePath, issue, 403);
        assertOfferRate(adminHttp(staff, "GET", reportPath, null, 200), "NO_ELIGIBLE_CUSTOMERS", 0, 0, null);

        var client = HttpClient.newHttpClient();
        var issueA = client.sendAsync(adminRequest(admin, "PUT", issuePath, issue), HttpResponse.BodyHandlers.ofString());
        var issueB = client.sendAsync(adminRequest(admin, "PUT", issuePath, issue), HttpResponse.BodyHandlers.ofString());
        assertThat(issueA.get().statusCode()).as(issueA.get().body()).isEqualTo(200);
        assertThat(issueB.get().statusCode()).as(issueB.get().body()).isEqualTo(200);
        JsonNode grant = objectMapper.readTree(issueA.get().body()).path("data");
        assertThat(grant.path("status").asText()).isEqualTo("ISSUED");
        assertThat(grant.path("issuedAt"))
                .isEqualTo(objectMapper.readTree(issueB.get().body()).at("/data/issuedAt"));
        adminHttp(admin, "PUT", issuePath, issue.replace(owner.customer().getId().toString(),
                another.customer().getId().toString()), 409);

        String inbox = "/account/customer-offers";
        String receipt = inbox + "/" + offerId + "/receipt";
        assertThat(offerCustomerHttp(ownerToken, "GET", inbox, 200).at("/data/items/0/id").asText())
                .isEqualTo(offerId.toString());
        assertThat(offerCustomerHttp(ownerToken, "GET", inbox, 200).at("/data/items/0").has("voucherCode")).isFalse();
        assertThat(offerCustomerHttp(anotherToken, "GET", inbox, 200).at("/data/items")).isEmpty();
        offerCustomerHttp(anotherToken, "PUT", receipt, 404);
        assertOfferRate(adminHttp(staff, "GET", reportPath, null, 200), "NO_ELIGIBLE_CUSTOMERS", 0, 0, null);

        var receiptA = client.sendAsync(offerCustomerRequest(ownerToken, "PUT", receipt), HttpResponse.BodyHandlers.ofString());
        var receiptB = client.sendAsync(offerCustomerRequest(ownerToken, "PUT", receipt), HttpResponse.BodyHandlers.ofString());
        assertThat(receiptA.get().statusCode()).as(receiptA.get().body()).isEqualTo(200);
        assertThat(receiptB.get().statusCode()).as(receiptB.get().body()).isEqualTo(200);
        var recorded = objectMapper.readTree(receiptA.get().body()).path("data");
        assertThat(recorded.path("voucherCode").asText()).isEqualTo(voucher.getCode());
        assertThat(recorded.path("receivedAt").asText()).isNotBlank();
        assertThat(recorded.path("receivedAt"))
                .isEqualTo(objectMapper.readTree(receiptB.get().body()).at("/data/receivedAt"));
        assertOfferRate(adminHttp(staff, "GET", reportPath, null, 200), "OBSERVATION_IN_PROGRESS", 0, 0, null);

        var revoke = adminHttp(admin, "PUT", issuePath + "/revocation", null, 200);
        assertThat(revoke.at("/data/status").asText()).isEqualTo("REVOKED");
        assertThat(revoke.at("/data/revokedAt"))
                .isEqualTo(adminHttp(admin, "PUT", issuePath + "/revocation", null, 200).at("/data/revokedAt"));
        offerCustomerHttp(ownerToken, "PUT", receipt, 409);

        UUID racingOfferId = UUID.randomUUID();
        String racingGrant = path + "/customer-offers/" + racingOfferId;
        adminHttp(admin, "PUT", racingGrant, issue, 200);
        var acknowledge = client.sendAsync(offerCustomerRequest(ownerToken, "PUT", inbox + "/" + racingOfferId + "/receipt"),
                HttpResponse.BodyHandlers.ofString());
        var concurrentRevocation = client.sendAsync(adminRequest(admin, "PUT", racingGrant + "/revocation", null),
                HttpResponse.BodyHandlers.ofString());
        assertThat(concurrentRevocation.get().statusCode()).as(concurrentRevocation.get().body()).isEqualTo(200);
        assertThat(acknowledge.get().statusCode()).as(acknowledge.get().body()).isIn(200, 409);
        var finalGrant = adminHttp(admin, "PUT", racingGrant, issue, 200).path("data");
        assertThat(finalGrant.path("status").asText()).isEqualTo("REVOKED");
        if (acknowledge.get().statusCode() == 200) {
            assertThat(java.time.Instant.parse(finalGrant.path("receivedAt").asText()))
                    .isBeforeOrEqualTo(java.time.Instant.parse(finalGrant.path("revokedAt").asText()));
        } else {
            assertThat(finalGrant.path("receivedAt").isNull() || finalGrant.path("receivedAt").isMissingNode()).isTrue();
        }

        adminHttp(admin, "PUT", path + "/offer-source", "{\"available\":false}", 200);
        JsonNode outage = adminHttp(staff, "GET", reportPath, null, 200).path("data");
        assertThat(outage.path("dataStatus").asText()).isEqualTo("DATA_UNAVAILABLE");
        assertThat(outage.path("denominator").isNull()).isTrue();
        assertThat(outage.path("numerator").isNull()).isTrue();
        assertThat(outage.path("ratePercent").isNull()).isTrue();
        adminHttp(admin, "PUT", path + "/offer-source", "{\"available\":true}", 200);
        assertOfferRate(adminHttp(staff, "GET", reportPath, null, 200), "OBSERVATION_IN_PROGRESS", 0, 0, null);
    }

    @Test
    void customerOfferRateDeduplicatesMatureReceiptsAndReconcilesRedemptionEvidence() throws Exception {
        var promotion = offerProgram();
        var voucher = offerVoucher(promotion);
        var secondVoucher = offerVoucher(promotion);
        var thirtyDayVoucher = offerVoucher(promotion);
        var first = createFixture();
        var boundaries = createFixture();
        var cod = createFixture();
        var issuedOnly = createFixture();
        var immature = createFixture();
        var refunded = createFixture();
        var excluded = createFixture();
        LocalDate receiptDay = LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).minusDays(35);
        LocalDateTime start = receiptDay.atStartOfDay().minusHours(7);
        String report = "/customers/analytics/offer-usage?programId=" + promotion.getId();
        String staff = staffToken("STAFF");
        adminHttp(staffToken("ADMIN"), "PUT", "/promotions/" + promotion.getId() + "/offer-source",
                "{\"available\":true}", 200);

        seedOfferGrant(first, voucher, start, start.plusDays(3), null);
        seedOfferGrant(first, secondVoucher, start, start.plusDays(4), null);
        seedOfferGrant(boundaries, voucher, start, start.plusDays(60), start.plusDays(2));
        seedOfferGrant(boundaries, secondVoucher, start, start.plusDays(5), null);
        seedOfferGrant(boundaries, thirtyDayVoucher, start, start.plusDays(60), null);
        seedOfferGrant(cod, voucher, start, start.plusDays(7), null);
        seedOfferGrant(refunded, voucher, start, start.plusDays(7), null);
        seedOfferGrant(excluded, voucher, start, start.plusDays(7), null);
        seedOfferGrant(immature, voucher, start.plusDays(31), start.plusDays(60), null);
        jdbc.sql("""
                INSERT INTO customer_offer_grants
                    (id, program_id, voucher_id, customer_id, issued_by, issued_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """).params(UUID.randomUUID().toString(), promotion.getId().toString(), voucher.getId().toString(),
                issuedOnly.customer().getId().toString(), issuedOnly.customer().getUser().getId().toString(),
                start, start.plusDays(3)).update();

        var firstPurchase = voucherPurchase(first, voucher, start);
        var secondPurchase = voucherPurchase(first, secondVoucher, start.plusDays(2));
        for (var partial : List.of(firstPurchase, secondPurchase)) {
            var partialRefund = recordSummaryRefund(partial, RefundStatus.PENDING, "1000");
            paymentRefundService.completeRefund(partialRefund.getRefundCode(), UUID.randomUUID().toString());
        }
        voucherPurchase(boundaries, voucher, start.minusNanos(1000));
        voucherPurchase(boundaries, voucher, start.plusDays(2));
        voucherPurchase(boundaries, thirtyDayVoucher, start.plusDays(30));
        voucherPurchase(boundaries, secondVoucher, start.plusDays(5));
        var cancelled = summaryOrder(boundaries, "100000", PaymentMethod.ONLINE, OrderStatus.CANCELLED);
        setSummaryOrderDate(cancelled, orderTime(start.plusDays(1)));
        linkVoucherUsage(boundaries, secondVoucher, cancelled);
        var unverified = summaryOrder(cod, "100000", PaymentMethod.COD, OrderStatus.COMPLETED);
        summaryPayment(unverified, PaymentRecordStatus.PAID, null, null, null);
        setSummaryOrderDate(unverified, orderTime(start.plusDays(1)));
        linkVoucherUsage(cod, voucher, unverified);
        voucherPurchase(issuedOnly, voucher, start.plusDays(1));
        voucherPurchase(immature, voucher, start.plusDays(32));
        voucherPurchase(excluded, voucher, start.plusDays(1));
        jdbc.sql("UPDATE users SET is_deleted = TRUE WHERE id = ?")
                .param(excluded.customer().getUser().getId().toString()).update();
        var reversible = voucherPurchase(refunded, voucher, start.plusDays(1));
        var refund = recordSummaryRefund(reversible, RefundStatus.PENDING, "100000");

        assertOfferRate(adminHttp(staff, "GET", report, null, 200), "PENDING_RECONCILIATION", 2, 4, "50");
        String cohort = report + "&period=CUSTOM&from=" + receiptDay + "&to=" + receiptDay.plusDays(1);
        assertOfferRate(adminHttp(staff, "GET", cohort, null, 200), "PENDING_RECONCILIATION", 2, 4, "50");
        assertOfferRate(adminHttp(staff, "GET", report + "&period=MONTH&from=2000-01-01", null, 200),
                "NO_ELIGIBLE_CUSTOMERS", 0, 0, null);
        adminHttp(staff, "GET", report + "&from=" + receiptDay, null, 400);
        adminHttp(staff, "GET", report + "&period=QUARTER&from=2026-02-01", null, 400);
        paymentRefundService.completeRefund(refund.getRefundCode(), UUID.randomUUID().toString());
        assertOfferRate(adminHttp(staff, "GET", cohort, null, 200), "PENDING_RECONCILIATION", 1, 4, "25");

        var zeroProgram = offerProgram();
        var zeroVoucher = offerVoucher(zeroProgram);
        adminHttp(staffToken("ADMIN"), "PUT", "/promotions/" + zeroProgram.getId() + "/offer-source",
                "{\"available\":true}", 200);
        seedOfferGrant(boundaries, zeroVoucher, start, start.plusDays(7), null);
        assertOfferRate(adminHttp(staff, "GET", "/customers/analytics/offer-usage?programId=" + zeroProgram.getId(), null, 200),
                "COMPLETE", 0, 1, "0");
    }

    private Promotion offerProgram() {
        var promotion = new Promotion();
        promotion.setName("Customer care fixture");
        promotion.setDiscountType(DiscountType.FIXED_AMOUNT);
        promotion.setDiscountValue(new BigDecimal("1000"));
        promotion.setStartDate(LocalDateTime.now().minusDays(80));
        promotion.setEndDate(LocalDateTime.now().plusDays(30));
        return promotionRepository.saveAndFlush(promotion);
    }

    private Voucher offerVoucher(Promotion promotion) {
        var voucher = new Voucher();
        voucher.setPromotion(promotion);
        voucher.setCode("OFFER-" + UUID.randomUUID());
        voucher.setStartDate(promotion.getStartDate());
        voucher.setEndDate(promotion.getEndDate());
        return voucherRepository.saveAndFlush(voucher);
    }

    private String offerCustomerToken(CommerceFixture fixture) {
        return tokenProvider.generateAccessToken(fixture.customer().getUser().getEmail(), List.of("CUSTOMER"));
    }

    private HttpRequest offerCustomerRequest(String token, String method, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + "/api/v1" + path))
                .timeout(Duration.ofSeconds(15)).header("Authorization", "Bearer " + token)
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
    }

    private JsonNode offerCustomerHttp(String token, String method, String path, int expectedStatus) throws Exception {
        var response = HttpClient.newHttpClient().send(offerCustomerRequest(token, method, path),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s %s", method, path, response.body()).isEqualTo(expectedStatus);
        if (expectedStatus == 200) {
            assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        }
        return objectMapper.readTree(response.body());
    }

    private void seedOfferGrant(CommerceFixture fixture, Voucher voucher, LocalDateTime received,
                                LocalDateTime expires, LocalDateTime revoked) {
        String actor = fixture.customer().getUser().getId().toString();
        jdbc.sql("""
                INSERT INTO customer_offer_grants
                    (id, program_id, voucher_id, customer_id, issued_by, issued_at, received_at,
                     expires_at, revoked_at, revoked_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """).params(UUID.randomUUID().toString(), voucher.getPromotion().getId().toString(),
                voucher.getId().toString(), fixture.customer().getId().toString(), actor, received.minusDays(1),
                received, expires, revoked, revoked == null ? null : actor).update();
    }

    private LocalDateTime orderTime(LocalDateTime utc) {
        return utc.atOffset(java.time.ZoneOffset.UTC).atZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDateTime();
    }

    private Payment voucherPurchase(CommerceFixture fixture, Voucher voucher, LocalDateTime utc) {
        var payment = analyticsPurchase(fixture, "100000", orderTime(utc), PaymentRecordStatus.PAID);
        linkVoucherUsage(fixture, voucher, payment.getOrder());
        return payment;
    }

    private void linkVoucherUsage(CommerceFixture fixture, Voucher voucher, Order order) {
        jdbc.sql("""
                INSERT INTO voucher_usages (id, voucher_id, customer_id, order_id, discount_amount, created_at, updated_at)
                VALUES (?, ?, ?, ?, 1000, CURRENT_TIMESTAMP(), CURRENT_TIMESTAMP())
                """).params(UUID.randomUUID().toString(), voucher.getId().toString(),
                fixture.customer().getId().toString(), order.getId().toString()).update();
    }

    private void assertOfferRate(JsonNode response, String status, long numerator, long denominator, String rate) {
        JsonNode result = response.path("data");
        assertThat(result.path("dataStatus").asText()).isEqualTo(status);
        assertThat(result.path("numerator").asLong()).isEqualTo(numerator);
        assertThat(result.path("denominator").asLong()).isEqualTo(denominator);
        if (rate == null) {
            assertThat(result.path("ratePercent").isNull()).isTrue();
        } else {
            assertThat(result.path("ratePercent").decimalValue()).isEqualByComparingTo(rate);
        }
    }

    private CommerceFixture analyticsMember(long points) {
        var fixture = createFixture();
        fixture.customer().setQualifyingPoints(points);
        customerRepository.saveAndFlush(fixture.customer());
        return fixture;
    }

    private LocalDateTime analyticsDay(LocalDate date) {
        return date.atStartOfDay(java.time.ZoneId.of("Asia/Ho_Chi_Minh"))
                .withZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDateTime();
    }

    private Payment analyticsPurchase(CommerceFixture fixture, String amount, LocalDateTime date, PaymentRecordStatus status) {
        var order = summaryOrder(fixture, amount, PaymentMethod.ONLINE, OrderStatus.COMPLETED);
        var payment = summaryPayment(order, status, null, null, null);
        recordSummaryCollection(payment, PaymentProviderType.MOMO, "WEBHOOK");
        setSummaryOrderDate(order, date);
        return payment;
    }

    private JsonNode assertSegment(JsonNode customers, CommerceFixture fixture, String segment, long age) {
        var row = analyticsCustomer(customers, fixture);
        assertThat(row.path("segment").asText()).isEqualTo(segment);
        assertThat(row.path("daysSinceLastPurchase").asLong()).isEqualTo(age);
        return row;
    }

    private JsonNode analyticsCustomer(JsonNode customers, CommerceFixture fixture) {
        for (JsonNode row : customers) {
            if (row.path("customerId").asText().equals(fixture.customer().getId().toString())) {
                return row;
            }
        }
        throw new AssertionError("Customer not found in analytics page: " + fixture.customer().getId());
    }

    private Order summaryOrder(CommerceFixture fixture, String amount, PaymentMethod method, OrderStatus status) {
        var order = new Order();
        order.setCustomer(fixture.customer());
        order.setOrderCode("KPI-" + UUID.randomUUID());
        order.setReceiverName("Lifecycle Customer");
        order.setReceiverPhone("0900000000");
        order.setShippingStreet("1 Test Street");
        order.setShippingWard("Ward 1");
        order.setShippingCity("Ho Chi Minh City");
        order.setTotalAmount(new BigDecimal(amount));
        order.setSubTotal(order.getTotalAmount());
        order.setPaymentMethod(method);
        order.setStatus(status);
        return orderRepository.saveAndFlush(order);
    }

    private Payment summaryPayment(Order order, PaymentRecordStatus status,
                                   String providerCurrency, String providerAmount, String exchangeRate) {
        order.setPaymentStatus(PaymentStatus.valueOf(status.name()));
        orderRepository.saveAndFlush(order);
        var payment = new Payment();
        payment.setOrder(order);
        payment.setPaymentCode("KPI-" + UUID.randomUUID());
        payment.setAmount(order.getTotalAmount());
        payment.setMethod(order.getPaymentMethod());
        payment.setStatus(status);
        payment.setPaidAt(LocalDateTime.now());
        payment.setProviderCurrency(providerCurrency);
        payment.setProviderAmount(providerAmount == null ? null : new BigDecimal(providerAmount));
        payment.setProviderExchangeRate(exchangeRate == null ? null : new BigDecimal(exchangeRate));
        return paymentRepository.saveAndFlush(payment);
    }

    private void recordSummaryCollection(Payment payment, PaymentProviderType provider, String referenceType) {
        var transaction = new PaymentTransaction();
        transaction.setPayment(payment);
        transaction.setTransactionCode("KPI-" + UUID.randomUUID());
        transaction.setAmount(payment.getAmount());
        transaction.setMethod(payment.getMethod());
        transaction.setStatus(TransactionStatus.SUCCESS);
        transaction.setProvider(provider);
        transaction.setReferenceType(referenceType);
        paymentTransactionRepository.saveAndFlush(transaction);
    }

    private PaymentRefund recordSummaryRefund(Payment payment, RefundStatus status, String amount) {
        var refund = new PaymentRefund();
        refund.setPayment(payment);
        refund.setRefundCode("KPI-" + UUID.randomUUID());
        refund.setStatus(status);
        refund.setAmount(new BigDecimal(amount));
        if (status == RefundStatus.COMPLETED) {
            refund.setRefundedAt(LocalDateTime.now());
        }
        return paymentRefundRepository.saveAndFlush(refund);
    }

    private void setSummaryOrderDate(Order order, LocalDateTime date) {
        jdbc.sql("UPDATE orders SET created_at = ? WHERE id = ?").params(date, order.getId().toString()).update();
    }

    @Test
    void customerOrderHistory_filtersOwnedSnapshotsBeforePagination() throws Exception {
        var owner = createFixture();
        var other = createFixture();
        addProductToCart(owner);
        addProductToCart(other);
        var ownedOrder = checkout(owner);
        var unrelatedOrder = checkout(other);
        var auth = "Bearer " + tokenProvider.generateAccessToken(owner.customer().getUser().getEmail(), List.of("CUSTOMER"));
        var acceptedStatuses = "PENDING,AWAITING_PAYMENT";
        var orderCode = ownedOrder.getOrderCode();
        var nameSnapshot = ownedOrder.getItems().get(0).getProductName();

        for (String keyword : List.of(orderCode.toLowerCase(java.util.Locale.ROOT), nameSnapshot)) {
            mockMvc.perform(get("/api/v1/orders").header("Authorization", auth)
                            .param("statuses", acceptedStatuses).param("keyword", keyword)
                            .param("createdFrom", ownedOrder.getCreatedAt().toLocalDate().toString()).param("size", "1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalItems").value(1))
                    .andExpect(jsonPath("$.data.items[0].orderCode").value(orderCode))
                    .andExpect(jsonPath("$.data.items[0].itemsPreview[0].productName").value(nameSnapshot));
        }

        for (String keyword : List.of(unrelatedOrder.getOrderCode(), "%", "_")) {
            mockMvc.perform(get("/api/v1/orders").header("Authorization", auth).param("keyword", keyword))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalItems").value(0));
        }
        mockMvc.perform(get("/api/v1/orders").header("Authorization", auth).param("statuses", "COMPLETED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalItems").value(0));
        mockMvc.perform(get("/api/v1/orders").header("Authorization", auth)
                        .param("createdFrom", LocalDate.now().plusDays(1).toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalItems").value(0));
        mockMvc.perform(get("/api/v1/orders").header("Authorization", auth)
                        .param("statuses", acceptedStatuses).param("page", "1").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isEmpty());
        mockMvc.perform(get("/api/v1/orders").header("Authorization", auth).param("keyword", "x".repeat(101)))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void reviewedItemLookup_isOrderAndCustomerScopedAndKeepsTheDuplicateGuard() throws Exception {
        var owner = createFixture();
        var other = createFixture();
        addProductToCart(owner);
        var created = checkout(owner);
        var completed = orderRepository.findById(created.getId()).orElseThrow();
        completed.setStatus(OrderStatus.COMPLETED);
        orderRepository.saveAndFlush(completed);

        UUID itemId = created.getItems().get(0).getId();
        var reviewRequest = new CreateReviewRequest();
        reviewRequest.setOrderItemId(itemId);
        reviewRequest.setRating(5);
        var review = reviewService.createReview(owner.customer(), reviewRequest);
        var ownerAuth = "Bearer " + tokenProvider.generateAccessToken(owner.customer().getUser().getEmail(), List.of("CUSTOMER"));
        var otherAuth = "Bearer " + tokenProvider.generateAccessToken(other.customer().getUser().getEmail(), List.of("CUSTOMER"));
        var path = "/api/v1/reviews/my/order-items";

        mockMvc.perform(get(path).param("orderId", created.getId().toString()).header("Authorization", ownerAuth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0]").value(itemId.toString()));
        mockMvc.perform(get(path).param("orderId", created.getId().toString()).header("Authorization", otherAuth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        mockMvc.perform(get(path).param("orderId", UUID.randomUUID().toString()).header("Authorization", ownerAuth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());

        mockMvc.perform(get("/api/v1/reviews/my").param("rating", "5").header("Authorization", ownerAuth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalItems").value(1));
        mockMvc.perform(get("/api/v1/reviews/my").param("rating", "4").header("Authorization", ownerAuth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalItems").value(0));
        mockMvc.perform(get("/api/v1/reviews/my").param("rating", "6").header("Authorization", ownerAuth))
                .andExpect(status().isUnprocessableEntity());
        mockMvc.perform(get("/api/v1/reviews/my/rating-counts").header("Authorization", ownerAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].rating").value(5)).andExpect(jsonPath("$.data[0].count").value(1));
        mockMvc.perform(get("/api/v1/reviews/my/rating-counts").header("Authorization", otherAuth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());

        reviewService.deleteReview(review.getId());
        mockMvc.perform(get("/api/v1/reviews/my/rating-counts").header("Authorization", ownerAuth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        mockMvc.perform(get(path).param("orderId", created.getId().toString()).header("Authorization", ownerAuth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0]").value(itemId.toString()));
        mockMvc.perform(get(path).param("orderId", created.getId().toString()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void concurrentSuccessCallbacks_recordOnlyOnePaymentTransition() throws Exception {
        CommerceFixture fixture = createFixture();
        addProductToCart(fixture);
        OrderResponse order = checkout(fixture);
        InitPaymentRequest initiate = new InitPaymentRequest();
        initiate.setProvider("MOCK");
        paymentService.initiateOnlinePayment(order.getId(), fixture.customer(), initiate,
                UUID.randomUUID().toString());
        PaymentCallbackRequest callback = new PaymentCallbackRequest();
        callback.setOrderCode(order.getOrderCode());
        callback.setStatus("SUCCESS");
        callback.setProvider("VNPAY");
        callback.setProviderTxnId("CONCURRENT-" + UUID.randomUUID());
        callback.setPayload("{\"event\":\"SUCCESS\"}");

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        CompletableFuture<Void> first = CompletableFuture.runAsync(() -> runCallback(ready, start, callback));
        CompletableFuture<Void> second = CompletableFuture.runAsync(() -> runCallback(ready, start, callback));
        ready.await();
        start.countDown();
        CompletableFuture.allOf(first, second).join();

        entityManager.clear();
        Payment payment = paymentRepository.findByOrderId(order.getId()).orElseThrow();
        assertThat(payment.getStatus()).isEqualTo(PaymentRecordStatus.PAID);
        assertThat(paymentTransactionRepository.findByPaymentIdOrderByCreatedAtDesc(payment.getId()))
                .filteredOn(transaction -> transaction.getStatus() == TransactionStatus.SUCCESS)
                .hasSize(1);
    }

    @Test
    void expiredUnpaidOrderReleasesStockAndLateSuccessRequiresRefund() {
        CommerceFixture fixture = createFixture();
        addProductToCart(fixture);
        OrderResponse order = checkout(fixture);
        initiateMockPayment(order, fixture);
        var reservation = reservationRepository.findExpiredReservations(LocalDateTime.now().plusYears(1)).stream()
                .filter(row -> order.getOrderCode().equals(row.getReferenceId()))
                .findFirst().orElseThrow();
        reservation.setExpiresAt(LocalDateTime.now().minusSeconds(1));
        reservationRepository.saveAndFlush(reservation);

        inventoryScheduler.releaseExpiredReservations();
        inventoryScheduler.releaseExpiredReservations();
        entityManager.clear();
        assertThat(orderService.getOrderById(order.getId(), fixture.customer()).getStatus())
                .isEqualTo(OrderStatus.CANCELLED);
        assertThat(paymentRepository.findByOrderId(order.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentRecordStatus.CANCELLED);
        assertInventory(fixture.inventoryId(), INITIAL_ON_HAND, 0);

        Inventory stock = inventoryRepository.findById(fixture.inventoryId()).orElseThrow();
        ReserveStockRequest anotherOrder = new ReserveStockRequest();
        anotherOrder.setVariantId(fixture.variantId());
        anotherOrder.setWarehouseId(stock.getWarehouse().getId());
        anotherOrder.setQuantity(INITIAL_ON_HAND);
        anotherOrder.setReferenceType("ORDER");
        anotherOrder.setReferenceId("OTHER-ORDER-" + UUID.randomUUID());
        inventoryService.reserveStock(anotherOrder);

        PaymentCallbackRequest callback = new PaymentCallbackRequest();
        callback.setOrderCode(order.getOrderCode());
        callback.setStatus("SUCCESS");
        callback.setProvider("VNPAY");
        callback.setProviderTxnId("LATE-" + UUID.randomUUID());
        finClock(FIN_MIDNIGHT.plusNanos(1_000));
        paymentService.processCallback(callback);
        var canonicalLate = paymentRepository.findByOrderId(order.getId()).orElseThrow();
        assertCanonical("payments","collection",canonicalLate.getId(),FIN_MIDNIGHT.plusNanos(1_000),RecordedEventSource.PAYMENT_CALLBACK_V1);
        var lateDate=FIN_MIDNIGHT.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate();
        var finFilter=com.locnguyen.ecommerce.domains.payment.service.impl.FinanceReportProjection.filter(lateDate,lateDate,
                com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.Method.ONLINE,lateDate);
        var key=com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.MetricKey.RECORDED_COLLECTED;
        var reported=financeReader.read(finFilter).rows().stream().filter(row->row.kind()==com.locnguyen.ecommerce.domains.payment.dto.FinanceReportModels.Kind.COLLECTION
                &&canonicalLate.getId().toString().equals(row.id())).toList();
        assertThat(reported).hasSize(1);
        assertThat(reported.get(0).amounts().get(key)).isEqualByComparingTo(canonicalLate.getAmount());


        entityManager.clear();
        assertThat(orderService.getOrderById(order.getId(), fixture.customer()).getStatus())
                .isEqualTo(OrderStatus.CANCELLED);
        assertThat(paymentRepository.findByOrderId(order.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentRecordStatus.PAID);
        assertThat(paymentTransactionRepository.findByPaymentIdOrderByCreatedAtDesc(
                paymentRepository.findByOrderId(order.getId()).orElseThrow().getId()))
                .anySatisfy(transaction -> assertThat(transaction.getReferenceType())
                        .isEqualTo("LATE_SUCCESS_AFTER_CANCEL"));
        assertInventory(fixture.inventoryId(), INITIAL_ON_HAND, INITIAL_ON_HAND);
    }

    @Test
    void concurrentExpiryAndCallbackNeverFulfillWithoutStock() throws Exception {
        CommerceFixture fixture = createFixture();
        addProductToCart(fixture);
        OrderResponse order = checkout(fixture);
        initiateMockPayment(order, fixture);
        var reservation = reservationRepository.findExpiredReservations(LocalDateTime.now().plusYears(1)).stream()
                .filter(row -> order.getOrderCode().equals(row.getReferenceId()))
                .findFirst().orElseThrow();
        reservation.setExpiresAt(LocalDateTime.now().minusSeconds(1));
        reservationRepository.saveAndFlush(reservation);

        PaymentCallbackRequest callback = new PaymentCallbackRequest();
        callback.setOrderCode(order.getOrderCode());
        callback.setStatus("SUCCESS");
        callback.setProvider("VNPAY");
        callback.setProviderTxnId("EXPIRY-RACE-" + UUID.randomUUID());
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        CompletableFuture<Void> expiry = CompletableFuture.runAsync(() -> {
            ready.countDown();
            awaitStart(start);
            inventoryScheduler.releaseExpiredReservations();
        });
        CompletableFuture<Void> success = CompletableFuture.runAsync(() -> runCallback(ready, start, callback));
        ready.await();
        start.countDown();
        CompletableFuture.allOf(expiry, success).join();

        entityManager.clear();
        OrderResponse current = orderService.getOrderById(order.getId(), fixture.customer());
        assertThat(current.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(current.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertInventory(fixture.inventoryId(), INITIAL_ON_HAND, 0);
    }

    private void runCallback(CountDownLatch ready, CountDownLatch start,
                             PaymentCallbackRequest callback) {
        ready.countDown();
        awaitStart(start);
        paymentService.processCallback(callback);
    }

    private void awaitStart(CountDownLatch start) {
        try {
            start.await();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while starting concurrent callback", exception);
        }
    }

    private void initiateMockPayment(OrderResponse order, CommerceFixture fixture) {
        InitPaymentRequest request = new InitPaymentRequest();
        request.setProvider("MOCK");
        paymentService.initiateOnlinePayment(order.getId(), fixture.customer(), request,
                UUID.randomUUID().toString());
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "issue34.sharedBenchmark", matches = "true")
    void benchmarkSharedDataset() throws Exception {
        var dataset = java.nio.file.Path.of(System.getProperty("issue34.benchmark.dataset"));
        boolean seed = Boolean.getBoolean("issue34.benchmark.seed");
        if (seed) {
            var previous = freeShippingPolicy.get();
            freeShippingPolicy.update(new Change(true, new BigDecimal("1000000"), previous.revision()));
            configureStorefrontVat();
            var voucher = checkoutVoucher();
            var carrier = new Carrier();
            carrier.setCode("LAB-BENCH-MOCK");
            carrier.setName("Benchmark mock");
            carrier.setProviderType(CarrierProviderType.MOCK);
            carrier = carrierRepository.saveAndFlush(carrier);
            var rows = new java.util.ArrayList<String>();
            for (int lines : List.of(1, 5, 10, 20, 50)) {
                var fixture = createFixture();
                addProductToCart(fixture);
                var original = productVariantRepository.findById(fixture.variantId()).orElseThrow();
                var warehouse = inventoryRepository.findById(fixture.inventoryId()).orElseThrow().getWarehouse();
                for (int index = 1; index < lines; index++) {
                    var variant = new ProductVariant();
                    variant.setProduct(original.getProduct());
                    variant.setSku("AB-" + UUID.randomUUID());
                    variant.setVariantName("Benchmark " + index);
                    variant.setBasePrice(original.getBasePrice());
                    variant = productVariantRepository.saveAndFlush(variant);
                    var inventory = new Inventory();
                    inventory.setVariant(variant);
                    inventory.setWarehouse(warehouse);
                    inventory.setOnHand(INITIAL_ON_HAND);
                    inventory.setReserved(0);
                    inventoryRepository.saveAndFlush(inventory);
                    var request = new AddCartItemRequest();
                    request.setVariantId(variant.getId());
                    request.setQuantity(1);
                    cartService.addItem(fixture.customer(), request);
                }
                rows.add(String.join(",", String.valueOf(lines), fixture.customer().getUser().getEmail(),
                        fixture.addressId().toString(), carrier.getId().toString(), voucher.getCode()));
            }
            java.nio.file.Files.write(dataset, rows);
            if (Boolean.getBoolean("issue34.benchmark.seedOnly")) return;
        }

        try (var connection = sharedBenchmarkDataSource.getConnection()) {
            for (String row : java.nio.file.Files.readAllLines(dataset)) {
                String[] values = row.split(",");
                var principal = user(values[1]).roles("CUSTOMER");
                String body = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(
                        java.util.Map.of("shippingAddressId", values[2], "carrierId", values[3],
                                "voucherCode", values[4], "paymentMethod", "COD"));
                for (var request : List.of(get("/api/v1/cart").with(principal),
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/orders/preview")
                                .with(principal).contentType("application/json").content(body))) {
                    for (int warmup = 0; warmup < 24; warmup++) {
                        mockMvc.perform(request).andExpect(status().isOk());
                    }
                    var times = new long[100];
                    long before = sharedBenchmarkSelects(connection);
                    int bytes = 0;
                    int errors = 0;
                    for (int sample = 0; sample < times.length; sample++) {
                        long start = System.nanoTime();
                        var result = mockMvc.perform(request).andReturn().getResponse();
                        times[sample] = System.nanoTime() - start;
                        bytes = result.getContentAsByteArray().length;
                        if (result.getStatus() != 200) errors++;
                    }
                    java.util.Arrays.sort(times);
                    String route = request.buildRequest(new org.springframework.mock.web.MockServletContext()).getRequestURI();
                    System.out.printf(java.util.Locale.ROOT,
                            "ISSUE34_AB %s %s p50=%.3f p95=%.3f p99=%.3f sql=%.2f bytes=%d external=0 errors=%d/100%n",
                            values[0], route, times[49] / 1_000_000.0, times[94] / 1_000_000.0,
                            times[98] / 1_000_000.0, (sharedBenchmarkSelects(connection) - before) / 100.0, bytes, errors);
                }
            }
        }
    }

    @Autowired private javax.sql.DataSource sharedBenchmarkDataSource;

    private long sharedBenchmarkSelects(java.sql.Connection connection) throws java.sql.SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SHOW GLOBAL STATUS LIKE 'Com_select'")) {
            if (!rows.next()) throw new IllegalStateException("MariaDB Com_select not available");
            return rows.getLong(2);
        }
    }

    CommerceFixture createFixture() {
        String suffix = UUID.randomUUID().toString();

        User user = new User();
        user.setEmail("lifecycle-" + suffix + "@example.test");
        user.setPasswordHash("not-used-by-this-integration-test");
        user.setFirstName("Lifecycle");
        user.setLastName("Customer");
        user.setRoles(Set.of(roleRepository.findByName(RoleName.CUSTOMER).orElseThrow()));
        user = userRepository.saveAndFlush(user);

        Customer customer = customerRepository.saveAndFlush(new Customer(user));

        Address address = new Address();
        address.setCustomer(customer);
        address.setReceiverName("Lifecycle Customer");
        address.setPhoneNumber("0900000000");
        address.setStreetAddress("1 Test Street");
        address.setWard("Ward 1");
        address.setDistrict("District 1");
        address.setCity("Ho Chi Minh City");
        address = addressRepository.saveAndFlush(address);

        Product product = new Product();
        product.setName("Lifecycle Product " + suffix);
        product.setSlug("lifecycle-product-" + suffix);
        product.setStatus(ProductStatus.PUBLISHED);
        product = productRepository.saveAndFlush(product);

        ProductVariant variant = new ProductVariant();
        variant.setProduct(product);
        variant.setSku("LIFECYCLE-" + suffix);
        variant.setVariantName("Default");
        variant.setBasePrice(new BigDecimal("100000.00"));
        variant = productVariantRepository.saveAndFlush(variant);

        Warehouse warehouse = new Warehouse();
        warehouse.setName("Lifecycle Warehouse " + suffix);
        warehouse.setCode("LIFE-" + suffix.substring(0, 8));
        warehouse = warehouseRepository.saveAndFlush(warehouse);

        Inventory inventory = new Inventory();
        inventory.setVariant(variant);
        inventory.setWarehouse(warehouse);
        inventory.setOnHand(INITIAL_ON_HAND);
        inventory.setReserved(0);
        inventory = inventoryRepository.saveAndFlush(inventory);

        return new CommerceFixture(customer, address.getId(), variant.getId(), inventory.getId());
    }

    void addProductToCart(CommerceFixture fixture) {
        AddCartItemRequest request = new AddCartItemRequest();
        request.setVariantId(fixture.variantId());
        request.setQuantity(ORDER_QUANTITY);
        cartService.addItem(fixture.customer(), request);
        entityManager.clear();
        fixture.setCartId(cartRepository.findByCustomerIdAndStatus(fixture.customer().getId(), CartStatus.ACTIVE)
                .orElseThrow()
                .getId());
    }

    private OrderResponse checkout(CommerceFixture fixture) {
        return checkout(fixture, PaymentMethod.ONLINE);
    }

    private OrderResponse checkout(CommerceFixture fixture, PaymentMethod paymentMethod) {
        CreateOrderRequest request = new CreateOrderRequest();
        request.setShippingAddressId(fixture.addressId());
        request.setPaymentMethod(paymentMethod);
        return orderService.createOrder(fixture.customer(), request, UUID.randomUUID().toString());
    }

    private void completeMockPayment(String orderCode, String providerTransactionId) throws Exception {
        mockMvc.perform(get("/api/v1/payments/mock/complete")
                        .param("orderCode", orderCode)
                        .param("providerTxnId", providerTransactionId)
                        .param("status", "SUCCESS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAID"));
    }

    private void assertInventory(UUID inventoryId, int onHand, int reserved) {
        entityManager.clear();
        Inventory inventory = inventoryRepository.findById(inventoryId).orElseThrow();
        assertThat(inventory.getOnHand()).isEqualTo(onHand);
        assertThat(inventory.getReserved()).isEqualTo(reserved);
        assertThat(inventory.getAvailable()).isEqualTo(onHand - reserved);
    }

    static final class CommerceFixture {
        private final Customer customer;
        private final UUID addressId;
        private final UUID variantId;
        private final UUID inventoryId;
        private UUID cartId;

        private CommerceFixture(Customer customer, UUID addressId, UUID variantId, UUID inventoryId) {
            this.customer = customer;
            this.addressId = addressId;
            this.variantId = variantId;
            this.inventoryId = inventoryId;
        }

        Customer customer() { return customer; }
        private UUID addressId() { return addressId; }
        UUID variantId() { return variantId; }
        UUID inventoryId() { return inventoryId; }
        private UUID cartId() { return cartId; }
        private void setCartId(UUID cartId) { this.cartId = cartId; }
    }
}
