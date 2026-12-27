package com.locnguyen.ecommerce.domains.inventory.dto;

import java.util.UUID;

public record StockCandidate(UUID variantId, UUID warehouseId, int available) {}
