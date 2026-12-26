package com.locnguyen.ecommerce.domains.payment.entity;

import com.locnguyen.ecommerce.common.auditing.BaseEntity;
import com.locnguyen.ecommerce.domains.payment.enums.RefundStatus;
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

import com.locnguyen.ecommerce.domains.payment.dto.ReturnRefundAllocation;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Records a single refund request against a {@link Payment}.
 *
 * <p>A payment may accumulate multiple partial refunds until the total
 * refunded amount reaches the original payment amount, at which point
 * the payment status transitions to REFUNDED.
 *
 * <p>Extends {@link BaseEntity} for a full audit trail (created_by / updated_by).
 */
@Entity
@Table(name = "payment_refunds",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_payment_refunds_code", columnNames = "refund_code")
        }
)
@Getter
@Setter
@NoArgsConstructor
@ToString(exclude = "payment")
public class PaymentRefund extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false)
    private Payment payment;

    @Column(name = "refund_code", length = 50, nullable = false, unique = true)
    private String refundCode;

    @Column(name = "amount", precision = 18, scale = 2, nullable = false)
    private BigDecimal amount;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "independent_case_id", updatable = false, length = 36)
    private UUID independentCaseId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "return_id", updatable = false, length = 36)
    private UUID returnId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "return_line_allocations", updatable = false, columnDefinition = "LONGTEXT")
    private List<ReturnRefundAllocation> returnLineAllocations;

    @Column(name = "return_shipping_amount", precision = 18, scale = 2, updatable = false)
    private BigDecimal returnShippingAmount;

    @Column(name = "reason", length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 50, nullable = false)
    private RefundStatus status = RefundStatus.PENDING;

    @Column(name = "provider_refund_id", length = 200)
    private String providerRefundId;

    @Column(name = "settlement_reference", length = 200)
    private String settlementReference;

    @Column(name = "settlement_submitted_by", length = 255)
    private String settlementSubmittedBy;

    @Column(name = "refunded_at")
    private LocalDateTime refundedAt;

    @Column(name = "requested_by", length = 255)
    private String requestedBy;

    @Column(name = "note", length = 500)
    private String note;

    /** Null means no trusted prospective UTC provenance, not zero or a guessed historical time. */
    @Convert(converter = UtcEpochMicrosConverter.class)
    @Column(name = "completion_recorded_at_utc_us")
    @Setter(AccessLevel.NONE)
    private Instant completionRecordedAtUtc;

    @Enumerated(EnumType.STRING)
    @Column(name = "completion_recorded_source", length = 40)
    @Setter(AccessLevel.NONE)
    private RecordedEventSource completionRecordedSource;

    public void recordCompletion(Instant instant, RecordedEventSource source) {
        if (completionRecordedAtUtc != null || refundedAt != null || status == RefundStatus.COMPLETED) return;
        completionRecordedAtUtc = Objects.requireNonNull(instant).truncatedTo(ChronoUnit.MICROS);
        completionRecordedSource = Objects.requireNonNull(source);
    }
}
