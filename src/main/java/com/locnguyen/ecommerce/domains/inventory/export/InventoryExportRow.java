package com.locnguyen.ecommerce.domains.inventory.export;

import java.util.UUID;

public record InventoryExportRow(
        UUID inventoryId, UUID variantId, UUID warehouseId, String warehouseCode, String warehouseName,
        String sku, int onHand, int reserved, long stockVersion) {

    public int available() {
        return onHand - reserved;
    }
}
