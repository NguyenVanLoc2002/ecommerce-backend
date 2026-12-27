package com.locnguyen.ecommerce.domains.payment.entity;

import com.locnguyen.ecommerce.common.auditing.BaseEntity;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.order.enums.PaymentMethod;
import com.locnguyen.ecommerce.domains.payment.enums.PaymentRecordStatus;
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

/**
 * Payment record — one per order.
 *
 * <p>Tracks the overall payment state. The {@link Order} entity retains
 * denormalized copies of payment_method/payment_status/paid_at for fast
 * querying; this table holds the authoritative full record.
 *
 * <p>Extends {@link BaseEntity} (no soft delete) — payments are permanent records.
 */
@Entity
@Table(name = "payments",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_payments_order_id", columnNames = "order_id"),
                @UniqueConstraint(name = "uq_payments_code", columnNames = "payment_code")
        }
)
@Getter
@Setter
@NoArgsConstructor
@ToString
public class Payment extends BaseEntity {

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, unique = true)
    @ToString.Exclude
    private Order order;

    @Column(name = "payment_code", length = 50, nullable = false, unique = true)
    private String paymentCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "method", length = 50, nullable = false)
    private PaymentMethod method;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 50, nullable = false)
    private PaymentRecordStatus status = PaymentRecordStatus.PENDING;

    @Column(name = "amount", precision = 18, scale = 2, nullable = false)
    private BigDecimal amount;

    @Column(name = "provider_amount", precision = 18, scale = 2)
    private BigDecimal providerAmount;

    @Column(name = "provider_currency", length = 3)
    private String providerCurrency;

    @Column(name = "provider_exchange_rate", precision = 18, scale = 6)
    private BigDecimal providerExchangeRate;

    @Column(name = "paid_at")
    private LocalDateTime paidAt;

    @Column(name = "expired_at")
    private LocalDateTime expiredAt;

    /** Provider-assigned order identifier stored at initiate time for IPN callback mapping. */
    @Column(name = "provider_order_id", length = 100)
    private String providerOrderId;

    /** Provider-assigned request identifier stored for audit and debugging purposes. */
    @Column(name = "provider_request_id", length = 100)
    private String providerRequestId;

    @OneToMany(mappedBy = "payment", cascade = CascadeType.ALL, orphanRemoval = false)
    @ToString.Exclude
    private List<PaymentTransaction> transactions = new ArrayList<>();

    // ─── Optimistic locking ─────────────────────────────────────────────────

    @Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;

    /** Null means no trusted prospective UTC provenance, not zero or a guessed historical time. */
    @Convert(converter = UtcEpochMicrosConverter.class)
    @Column(name = "collection_recorded_at_utc_us")
    @Setter(AccessLevel.NONE)
    private Instant collectionRecordedAtUtc;

    @Enumerated(EnumType.STRING)
    @Column(name = "collection_recorded_source", length = 40)
    @Setter(AccessLevel.NONE)
    private RecordedEventSource collectionRecordedSource;

    public void recordCollection(Instant instant, RecordedEventSource source) {
        if (collectionRecordedAtUtc != null || paidAt != null || status == PaymentRecordStatus.PAID
                || status == PaymentRecordStatus.PARTIALLY_REFUNDED || status == PaymentRecordStatus.REFUNDED) return;
        collectionRecordedAtUtc = Objects.requireNonNull(instant).truncatedTo(ChronoUnit.MICROS);
        collectionRecordedSource = Objects.requireNonNull(source);
    }
}
