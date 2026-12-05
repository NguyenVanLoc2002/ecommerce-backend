package com.locnguyen.ecommerce.domains.order.dto;

import java.time.LocalDateTime;
import java.util.UUID;

public record AdminReservationResponse(
        UUID id,
        UUID orderId,
        String orderCode,
        UUID variantId,
        String variantSku,
        String variantName,
        UUID warehouseId,
        String warehouseName,
        Integer quantity,
        Status status,
        LocalDateTime expiresAt,
        LocalDateTime createdAt) {

    public enum Status {
        ACTIVE,
        RELEASED,
        EXPIRED,
        CANCELLED
    }
}
