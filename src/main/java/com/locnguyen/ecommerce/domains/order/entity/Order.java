package com.locnguyen.ecommerce.domains.order.entity;

import com.locnguyen.ecommerce.domains.order.model.OrderMembershipSnapshot;
import com.locnguyen.ecommerce.common.auditing.BaseEntity;
import com.locnguyen.ecommerce.domains.carrier.enums.CarrierProviderType;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.order.enums.OrderStatus;
import com.locnguyen.ecommerce.domains.order.enums.PaymentMethod;
import com.locnguyen.ecommerce.domains.order.enums.PaymentStatus;
import com.locnguyen.ecommerce.common.time.RecordedEventSource;
import com.locnguyen.ecommerce.common.time.UtcEpochMicrosConverter;
import jakarta.persistence.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.util.UUID;

/**
 * Order entity — immutable after creation (no soft delete).
 *
 * <p>Shipping address is snapshotted at creation time so the order retains
 * the address that was selected at checkout, even if the customer modifies
 * or soft-deletes their address record later.
 *
 * <p>Extends {@link BaseEntity} (no soft delete) — orders are permanent records.
 */
@Entity
@Table(name = "orders")
@Getter
@Setter
@NoArgsConstructor
@ToString
public class Order extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    @ToString.Exclude
    private Customer customer;

    @Column(name = "customer_id", insertable = false, updatable = false)
    private UUID customerId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "replacement_for_order_id", updatable = false, length = 36)
    private UUID replacementForOrderId;

    @Column(name = "order_code", length = 50, nullable = false, unique = true)
    private String orderCode;

    /** Customer identity captured at checkout; null for orders created before this snapshot existed. */
    @Column(name = "customer_name_snapshot", length = 200)
    @ToString.Exclude
    private String customerNameSnapshot;

    @Column(name = "customer_email_snapshot", length = 255)
    @ToString.Exclude
    private String customerEmailSnapshot;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 50, nullable = false)
    private OrderStatus status = OrderStatus.PENDING;

    // ─── Shipping address snapshot ──────────────────────────────────────────

    @Column(name = "receiver_name", length = 100, nullable = false)
    private String receiverName;

    @Column(name = "receiver_phone", length = 20, nullable = false)
    private String receiverPhone;

    @Column(name = "shipping_street", length = 255, nullable = false)
    private String shippingStreet;

    @Column(name = "shipping_ward", length = 100, nullable = false)
    private String shippingWard;

    @Column(name = "shipping_district", length = 100)
    private String shippingDistrict;

    @Column(name = "shipping_province_code", length = 2)
    private String shippingProvinceCode;

    @Column(name = "shipping_ward_code", length = 5)
    private String shippingWardCode;

    @Column(name = "shipping_city", length = 100, nullable = false)
    private String shippingCity;

    @Column(name = "shipping_postal_code", length = 20)
    private String shippingPostalCode;

    @Column(name = "carrier_id")
    private UUID carrierId;

    @Column(name = "carrier_code", length = 50)
    private String carrierCode;

    @Column(name = "carrier_name", length = 200)
    private String carrierName;

    @Enumerated(EnumType.STRING)
    @Column(name = "carrier_provider_type", length = 100)
    private CarrierProviderType carrierProviderType;

    @Embedded
    private OrderDeliverySla deliverySla;

    @Embedded
    private OrderFreeShipping freeShippingSnapshot;

    @Embedded
    private OrderMembershipSnapshot membershipSnapshot;

    // ─── Pricing ────────────────────────────────────────────────────────────

    @Column(name = "sub_total", precision = 18, scale = 2, nullable = false)
    private BigDecimal subTotal;

    @Column(name = "discount_amount", precision = 18, scale = 2, nullable = false)
    private BigDecimal discountAmount = BigDecimal.ZERO;

    @Column(name = "shipping_fee", precision = 18, scale = 2, nullable = false)
    private BigDecimal shippingFee = BigDecimal.ZERO;

    @Column(name = "total_amount", precision = 18, scale = 2, nullable = false)
    private BigDecimal totalAmount;

    // ─── Payment ────────────────────────────────────────────────────────────

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", length = 50, nullable = false)
    private PaymentMethod paymentMethod = PaymentMethod.COD;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", length = 50, nullable = false)
    private PaymentStatus paymentStatus = PaymentStatus.PENDING;

    @Column(name = "paid_at")
    private LocalDateTime paidAt;

    // ─── Voucher ────────────────────────────────────────────────────────────

    @Column(name = "voucher_code", length = 100)
    private String voucherCode;

    // ─── Notes ──────────────────────────────────────────────────────────────

    @Column(name = "customer_note", length = 500)
    private String customerNote;

    @Column(name = "admin_note", length = 500)
    private String adminNote;

    // ─── Items ──────────────────────────────────────────────────────────────

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = false)
    @ToString.Exclude
    private List<OrderItem> items = new ArrayList<>();

    // ─── Optimistic locking ─────────────────────────────────────────────────

    @Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;

    /** Null means no trusted prospective UTC provenance, not zero or a guessed historical time. */
    @Convert(converter = UtcEpochMicrosConverter.class)
    @Column(name = "creation_recorded_at_utc_us", updatable = false)
    @Setter(AccessLevel.NONE)
    private Instant creationRecordedAtUtc;

    @Enumerated(EnumType.STRING)
    @Column(name = "creation_recorded_source", length = 40, updatable = false)
    @Setter(AccessLevel.NONE)
    private RecordedEventSource creationRecordedSource;

    public void recordCreation(Instant instant, RecordedEventSource source) {
        if (creationRecordedAtUtc != null) return;
        creationRecordedAtUtc = Objects.requireNonNull(instant).truncatedTo(ChronoUnit.MICROS);
        creationRecordedSource = Objects.requireNonNull(source);
    }
}
