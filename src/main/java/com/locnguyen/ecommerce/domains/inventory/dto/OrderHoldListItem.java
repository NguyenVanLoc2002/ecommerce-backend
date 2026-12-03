package com.locnguyen.ecommerce.domains.inventory.dto;

import com.locnguyen.ecommerce.domains.inventory.enums.ReservationStatus;

import java.time.LocalDateTime;
import java.util.UUID;

public record OrderHoldListItem(
        UUID id,
        String orderCode,
        UUID variantId,
        String variantSku,
        String variantName,
        UUID warehouseId,
        String warehouseName,
        Integer quantity,
        ReservationStatus status,
        LocalDateTime expiresAt,
        LocalDateTime createdAt) {
}
