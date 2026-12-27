package com.locnguyen.ecommerce.domains.review.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "review_images")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReviewImage {
    @Id
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID customerId;
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID orderItemId;
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID reviewId;
    private Integer displayOrder;
    private String contentType;
    private int sizeBytes;
    private int thumbnailSizeBytes;
    private int width;
    private int height;
    private boolean ready;
    @Column(nullable = false)
    private Instant expiresAt;

    public ReviewImage(UUID id, UUID customerId, UUID orderItemId, String contentType, int sizeBytes,
                       int thumbnailSizeBytes, int width, int height, Instant expiresAt) {
        this.id = id;
        this.customerId = customerId;
        this.orderItemId = orderItemId;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.thumbnailSizeBytes = thumbnailSizeBytes;
        this.width = width;
        this.height = height;
        this.expiresAt = expiresAt;
    }

    public void markReady() {
        ready = true;
    }

    public boolean canAttach(UUID customer, UUID orderItem, Instant now) {
        return ready && reviewId == null && expiresAt.isAfter(now)
                && customerId.equals(customer) && orderItemId.equals(orderItem);
    }

    public void attach(UUID reviewId, int displayOrder) {
        this.reviewId = reviewId;
        this.displayOrder = displayOrder;
    }
}
