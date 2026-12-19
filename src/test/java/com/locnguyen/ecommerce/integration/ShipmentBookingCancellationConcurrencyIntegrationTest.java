package com.locnguyen.ecommerce.integration;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.carrier.entity.Carrier;
import com.locnguyen.ecommerce.domains.carrier.enums.CarrierProviderType;
import com.locnguyen.ecommerce.domains.carrier.provider.BookingLookupResult;
import com.locnguyen.ecommerce.domains.carrier.provider.CarrierProvider;
import com.locnguyen.ecommerce.domains.carrier.provider.CarrierProviderRegistry;
import com.locnguyen.ecommerce.domains.carrier.provider.ShippingOrderResult;
import com.locnguyen.ecommerce.domains.carrier.repository.CarrierRepository;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.customer.repository.CustomerRepository;
import com.locnguyen.ecommerce.domains.inventory.dto.ReserveStockRequest;
import com.locnguyen.ecommerce.domains.inventory.entity.Inventory;
import com.locnguyen.ecommerce.domains.inventory.entity.Warehouse;
import com.locnguyen.ecommerce.domains.inventory.enums.ReservationStatus;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryRepository;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryReservationRepository;
import com.locnguyen.ecommerce.domains.inventory.repository.WarehouseRepository;
import com.locnguyen.ecommerce.domains.inventory.service.InventoryService;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.order.enums.OrderStatus;
import com.locnguyen.ecommerce.domains.order.enums.PaymentMethod;
import com.locnguyen.ecommerce.domains.order.enums.PaymentStatus;
import com.locnguyen.ecommerce.domains.order.repository.OrderRepository;
import com.locnguyen.ecommerce.domains.product.entity.Product;
import com.locnguyen.ecommerce.domains.product.enums.ProductStatus;
import com.locnguyen.ecommerce.domains.product.repository.ProductRepository;
import com.locnguyen.ecommerce.domains.productvariant.entity.ProductVariant;
import com.locnguyen.ecommerce.domains.productvariant.repository.ProductVariantRepository;
import com.locnguyen.ecommerce.domains.shipment.dto.CancelOrderRequest;
import com.locnguyen.ecommerce.domains.shipment.dto.CreateShipmentRequest;
import com.locnguyen.ecommerce.domains.shipment.dto.ReconcileCancellationRequest;
import com.locnguyen.ecommerce.domains.shipment.entity.Shipment;
import com.locnguyen.ecommerce.domains.shipment.entity.ShipmentBookingAttempt;
import com.locnguyen.ecommerce.domains.shipment.entity.ShipmentCancellationOperation;
import com.locnguyen.ecommerce.domains.shipment.enums.BookingAttemptStatus;
import com.locnguyen.ecommerce.domains.shipment.enums.CancellationOperationStatus;
import com.locnguyen.ecommerce.domains.shipment.enums.ShipmentStatus;
import com.locnguyen.ecommerce.domains.shipment.repository.ShipmentBookingAttemptRepository;
import com.locnguyen.ecommerce.domains.shipment.repository.ShipmentCancellationOperationRepository;
import com.locnguyen.ecommerce.domains.shipment.repository.ShipmentRepository;
import com.locnguyen.ecommerce.domains.shipment.service.OrderCancellationService;
import com.locnguyen.ecommerce.domains.shipment.service.ShipmentService;
import com.locnguyen.ecommerce.domains.user.entity.User;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import com.locnguyen.ecommerce.support.MariaDbApplicationTestSupport;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@Import(ShipmentBookingCancellationConcurrencyIntegrationTest.LockHooks.class)
class ShipmentBookingCancellationConcurrencyIntegrationTest extends MariaDbApplicationTestSupport {

    private static final int HELD_QUANTITY = 2;
    private static final int ON_HAND = 10;
    private static final long WAIT_SECONDS = 20;
    private static final String BOOKING_WORKER = "wave3-booking-retry";
    private static final AtomicReference<LockOverlap> OVERLAP = new AtomicReference<>();

    @Autowired private UserRepository users;
    @Autowired private CustomerRepository customers;
    @Autowired private OrderRepository orders;
    @Autowired private ProductRepository products;
    @Autowired private ProductVariantRepository variants;
    @Autowired private WarehouseRepository warehouses;
    @Autowired private InventoryRepository inventories;
    @Autowired private InventoryReservationRepository reservations;
    @Autowired private InventoryService inventoryService;
    @Autowired private CarrierRepository carriers;
    @Autowired private ShipmentRepository shipments;
    @Autowired private ShipmentBookingAttemptRepository attempts;
    @Autowired private ShipmentService shipmentService;
    @Autowired private OrderCancellationService cancellationService;
    @Autowired private JdbcClient jdbc;
    @MockBean private CarrierProviderRegistry providers;
    private CarrierProvider carrier;

    @BeforeEach
    void useControlledCarrierOnly() {
        carrier = mock(CarrierProvider.class);
        when(providers.find(CarrierProviderType.MOCK.name())).thenReturn(Optional.of(carrier));
        when(carrier.supportsBookingLookup()).thenReturn(true);
        when(carrier.supportsIdempotentBooking()).thenReturn(true);
    }

    @Test
    void cancellationOwnsOrderLockBeforeRetryThenNoNewCarrierBookingAndHoldIsSafe() throws Exception {
        Fixture fixture = seedUnknownBooking();
        // Without this isolation a pre-lock SELECT cannot demonstrate the stale-read regression.
        assertThat(jdbc.sql("select @@tx_isolation").query(String.class).single()).isEqualTo("REPEATABLE-READ");
        when(carrier.findShipmentByIdempotencyKey(eq(fixture.key()), anyString(), isNull()))
                .thenReturn(BookingLookupResult.confirmedAbsent());

        var race = new LockOverlap(fixture.orderId());
        var cancellationWorker = Executors.newSingleThreadExecutor();
        var bookingWorker = Executors.newSingleThreadExecutor(task -> new Thread(task, BOOKING_WORKER));
        OVERLAP.set(race);
        try {
            var cancellation = cancellationWorker.submit(
                    () -> cancellationService.cancelOrder(fixture.orderId(), cancellationRequest()));
            await(race.cancellationWritten, "cancellation operation flushed with order lock still held");
            assertThat(cancellation.isDone()).isFalse();

            var booking = bookingWorker.submit(() -> shipmentService.reconcileBooking(fixture.shipmentId()));
            await(race.retryAtOrderLock, "retry reached order lock while cancellation was still open");
            assertThat(booking.isDone()).isFalse();

            race.allowCancellationCommit.countDown();
            assertThat(cancellation.get(WAIT_SECONDS, TimeUnit.SECONDS).getStatus())
                    .isEqualTo(CancellationOperationStatus.UNKNOWN);
            assertThat(booking.get(WAIT_SECONDS, TimeUnit.SECONDS).getBookingStatus())
                    .isEqualTo(BookingAttemptStatus.UNKNOWN);
        } finally {
            race.allowCancellationCommit.countDown();
            OVERLAP.set(null);
            cancellationWorker.shutdownNow();
            bookingWorker.shutdownNow();
        }

        assertThat(attempts.findByShipmentId(fixture.shipmentId()).orElseThrow().getAttemptCount()).isOne();
        verify(carrier, never()).createShipment(any(), any(), any(), anyString());
        assertAwaitingCancellationWithHold(fixture);
        confirmAndAssertSingleRelease(fixture);
    }

    @Test
    void bookingOwnsRetryBeforeCancellationThenReconcilesLostReplyWithoutDuplicateBookingOrRelease() throws Exception {
        Fixture fixture = seedUnknownBooking();
        var bookingDispatched = new CountDownLatch(1);
        var allowLostReply = new CountDownLatch(1);
        var booked = new AtomicReference<ShippingOrderResult>();
        var result = ShippingOrderResult.builder()
                .carrierShipmentId("remote-" + fixture.key())
                .rawStatus("BOOKED")
                .build();
        when(carrier.findShipmentByIdempotencyKey(eq(fixture.key()), anyString(), isNull()))
                .thenAnswer(call -> booked.get() == null
                        ? BookingLookupResult.confirmedAbsent()
                        : BookingLookupResult.found(booked.get()));
        when(carrier.createShipment(any(), any(), isNull(), eq(fixture.key())))
                .thenAnswer(call -> {
                    booked.set(result);
                    bookingDispatched.countDown();
                    await(allowLostReply, "controlled loss after carrier recorded booking");
                    throw new AppException(ErrorCode.CARRIER_PROVIDER_STATUS_UNKNOWN);
                });

        var bookingWorker = Executors.newSingleThreadExecutor();
        try {
            var booking = bookingWorker.submit(() -> shipmentService.reconcileBooking(fixture.shipmentId()));
            await(bookingDispatched, "retry committed its claim and reached the provider");
            assertThat(booking.isDone()).isFalse();
            assertThat(attempts.findByShipmentId(fixture.shipmentId()).orElseThrow().getStatus())
                    .isEqualTo(BookingAttemptStatus.PENDING);

            assertThat(cancellationService.cancelOrder(fixture.orderId(), cancellationRequest()).getStatus())
                    .isEqualTo(CancellationOperationStatus.UNKNOWN);
            assertThat(booking.isDone()).isFalse();
            assertAwaitingCancellationWithHold(fixture);

            allowLostReply.countDown();
            assertThat(booking.get(WAIT_SECONDS, TimeUnit.SECONDS).getBookingStatus())
                    .isEqualTo(BookingAttemptStatus.UNKNOWN);
        } finally {
            allowLostReply.countDown();
            bookingWorker.shutdownNow();
        }

        // Read-only lookup can attach evidence after a lost reply without starting another booking.
        var reconciled = shipmentService.reconcileBooking(fixture.shipmentId());
        assertThat(reconciled.getBookingStatus()).isEqualTo(BookingAttemptStatus.SUCCEEDED);
        assertThat(reconciled.getCarrierShipmentId()).isEqualTo(result.carrierShipmentId());
        assertThat(attempts.findByShipmentId(fixture.shipmentId()).orElseThrow().getAttemptCount()).isEqualTo(2);
        verify(carrier).createShipment(any(), any(), isNull(), eq(fixture.key()));
        assertAwaitingCancellationWithHold(fixture);
        confirmAndAssertSingleRelease(fixture);
    }

    @Test
    void ineligiblePartiallyRefundedOnlineOrderCannotCreateShipment() {
        var order = seedProcessingOrder(UUID.randomUUID().toString());
        order.setPaymentMethod(PaymentMethod.ONLINE);
        order.setPaymentStatus(PaymentStatus.PARTIALLY_REFUNDED);
        orders.saveAndFlush(order);

        var request = new CreateShipmentRequest();
        request.setOrderId(order.getId());
        assertThatThrownBy(() -> shipmentService.createShipment(request))
                .isInstanceOfSatisfying(AppException.class, failure -> {
                    assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_INVALID);
                    assertThat(failure).hasMessageContaining("payment not received");
                });
        assertThat(shipments.existsByOrderId(order.getId())).isFalse();
        verify(carrier, never()).createShipment(any(), any(), any(), anyString());
    }

    private void assertAwaitingCancellationWithHold(Fixture fixture) {
        assertThat(cancellationService.getByOrderId(fixture.orderId()).getStatus())
                .isEqualTo(CancellationOperationStatus.UNKNOWN);
        assertThat(orders.findById(fixture.orderId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PROCESSING);
        assertThat(reservations.findById(fixture.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.PENDING);
        assertThat(inventories.findById(fixture.inventoryId()).orElseThrow().getReserved()).isEqualTo(HELD_QUANTITY);
        assertThat(releaseCount(fixture)).isZero();

        var create = new CreateShipmentRequest();
        create.setOrderId(fixture.orderId());
        assertThatThrownBy(() -> shipmentService.createShipment(create))
                .isInstanceOfSatisfying(AppException.class,
                        failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_INVALID));
    }

    private void confirmAndAssertSingleRelease(Fixture fixture) {
        var confirmation = new ReconcileCancellationRequest();
        confirmation.setConfirmed(true);
        confirmation.setNote("Controlled operator confirmation: no remaining carrier fulfillment");
        var confirmed = cancellationService.reconcile(fixture.orderId(), confirmation);
        assertThat(confirmed.getStatus()).isEqualTo(CancellationOperationStatus.CONFIRMED);
        assertThat(cancellationService.reconcile(fixture.orderId(), confirmation).getId()).isEqualTo(confirmed.getId());
        assertThat(cancellationService.cancelOrder(fixture.orderId(), cancellationRequest()).getId())
                .isEqualTo(confirmed.getId());
        assertThat(orders.findById(fixture.orderId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(shipments.findById(fixture.shipmentId()).orElseThrow().getStatus()).isEqualTo(ShipmentStatus.FAILED);
        assertThat(reservations.findById(fixture.reservationId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.RELEASED);
        var inventory = inventories.findById(fixture.inventoryId()).orElseThrow();
        assertThat(inventory.getReserved()).isZero();
        assertThat(inventory.getOnHand()).isEqualTo(ON_HAND);
        assertThat(releaseCount(fixture)).isOne();
    }

    private long releaseCount(Fixture fixture) {
        return jdbc.sql("""
                        select count(*) from stock_movements
                        where reference_type = 'ORDER' and reference_id = :code and movement_type = 'RELEASE'
                        """)
                .param("code", fixture.orderCode())
                .query(Long.class)
                .single();
    }

    private Fixture seedUnknownBooking() {
        String key = UUID.randomUUID().toString();
        var order = seedProcessingOrder(key);

        var carrierEntity = new Carrier();
        carrierEntity.setCode("W3-" + key.substring(0, 8));
        carrierEntity.setName("Controlled Wave 3 carrier");
        carrierEntity.setProviderType(CarrierProviderType.MOCK);
        carrierEntity = carriers.saveAndFlush(carrierEntity);

        var product = new Product();
        product.setName("Synthetic product " + key);
        product.setSlug("w3-" + key);
        product.setStatus(ProductStatus.PUBLISHED);
        product = products.saveAndFlush(product);
        var variant = new ProductVariant();
        variant.setProduct(product);
        variant.setSku("W3-" + key);
        variant.setVariantName("Default");
        variant.setBasePrice(new BigDecimal("50.00"));
        variant = variants.saveAndFlush(variant);

        var warehouse = new Warehouse();
        warehouse.setName("Synthetic warehouse");
        warehouse.setCode("W3-" + key);
        warehouse = warehouses.saveAndFlush(warehouse);
        var inventory = new Inventory();
        inventory.setVariant(variant);
        inventory.setWarehouse(warehouse);
        inventory.setOnHand(ON_HAND);
        inventory.setReserved(0);
        inventory = inventories.saveAndFlush(inventory);
        var reserve = new ReserveStockRequest();
        reserve.setVariantId(variant.getId());
        reserve.setWarehouseId(warehouse.getId());
        reserve.setReferenceType("ORDER");
        reserve.setReferenceId(order.getOrderCode());
        reserve.setQuantity(HELD_QUANTITY);
        reserve.setExpiresAt(LocalDateTime.now().plusHours(1));
        UUID reservationId = inventoryService.reserveStock(reserve).getId();

        var shipment = new Shipment();
        shipment.setShipmentCode("W3-SHIP-" + key);
        shipment.setOrder(order);
        shipment.setCarrierEntity(carrierEntity);
        shipment.setCarrier(carrierEntity.getName());
        shipment.setBookingStatus(BookingAttemptStatus.UNKNOWN);
        shipment.setBookingAttemptKey(key);
        shipment = shipments.saveAndFlush(shipment);

        var attempt = new ShipmentBookingAttempt();
        attempt.setShipment(shipment);
        attempt.setProviderType(CarrierProviderType.MOCK);
        attempt.setStatus(BookingAttemptStatus.UNKNOWN);
        attempt.setIdempotencyKey(key);
        attempt.setRequestFingerprint("0".repeat(64));
        attempt.setStartedAt(LocalDateTime.now().minusMinutes(1));
        attempts.saveAndFlush(attempt);

        return new Fixture(order.getId(), order.getOrderCode(), shipment.getId(), inventory.getId(), reservationId, key);
    }

    private Order seedProcessingOrder(String key) {
        var user = new User();
        user.setEmail("wave3-overlap-" + key + "@example.test");
        user.setPasswordHash("not-used-by-this-integration-test");
        var customer = customers.saveAndFlush(new Customer(users.saveAndFlush(user)));

        var order = new Order();
        order.setCustomer(customer);
        order.setOrderCode("W3-RACE-" + key);
        order.setReceiverName("Synthetic receiver");
        order.setReceiverPhone("0900000000");
        order.setShippingStreet("1 Test Street");
        order.setShippingWard("Test Ward");
        order.setShippingDistrict("Test District");
        order.setShippingCity("Test City");
        order.setSubTotal(new BigDecimal("100.00"));
        order.setTotalAmount(new BigDecimal("100.00"));
        order.setStatus(OrderStatus.PROCESSING);
        order.setPaymentMethod(PaymentMethod.COD);
        order.setPaymentStatus(PaymentStatus.PENDING);
        return orders.saveAndFlush(order);
    }

    private static CancelOrderRequest cancellationRequest() {
        var request = new CancelOrderRequest();
        request.setReason("Synthetic cancellation request");
        return request;
    }

    private static void await(CountDownLatch latch, String stage) {
        try {
            assertThat(latch.await(WAIT_SECONDS, TimeUnit.SECONDS)).as(stage).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(stage, interrupted);
        }
    }

    private record Fixture(UUID orderId, String orderCode, UUID shipmentId, UUID inventoryId,
                           UUID reservationId, String key) {}

    private static final class LockOverlap {
        private final UUID orderId;
        private final CountDownLatch cancellationWritten = new CountDownLatch(1);
        private final CountDownLatch retryAtOrderLock = new CountDownLatch(1);
        private final CountDownLatch allowCancellationCommit = new CountDownLatch(1);

        private LockOverlap(UUID orderId) {
            this.orderId = orderId;
        }
    }

    /**
     * Observe real repository invocations. Transactions, repositories and MariaDB locks are not mocked.
     * Pause one request after its flush but before commit; let the other reach the shared order lock.
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class LockHooks {
        @Bean
        static BeanPostProcessor overlapHooks() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (bean instanceof OrderRepository && bean instanceof Advised repository) {
                        repository.addAdvice(0, (MethodInterceptor) invocation -> {
                            var race = OVERLAP.get();
                            if (race != null && Thread.currentThread().getName().equals(BOOKING_WORKER)
                                    && invocation.getMethod().getName().equals("findByIdWithLock")
                                    && race.orderId.equals(invocation.getArguments()[0])) {
                                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                                race.retryAtOrderLock.countDown();
                            }
                            return invocation.proceed();
                        });
                    }
                    if (bean instanceof ShipmentCancellationOperationRepository && bean instanceof Advised repository) {
                        repository.addAdvice(0, (MethodInterceptor) invocation -> {
                            Object result = invocation.proceed();
                            var race = OVERLAP.get();
                            if (race != null && invocation.getMethod().getName().equals("saveAndFlush")
                                    && result instanceof ShipmentCancellationOperation operation
                                    && race.orderId.equals(operation.getOrderId())) {
                                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                                race.cancellationWritten.countDown();
                                await(race.allowCancellationCommit, "let the cancellation transaction commit");
                            }
                            return result;
                        });
                    }
                    return bean;
                }
            };
        }
    }
}
