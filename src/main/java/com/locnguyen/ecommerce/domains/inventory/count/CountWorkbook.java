package com.locnguyen.ecommerce.domains.inventory.count;

import java.util.List;

public final class CountWorkbook {

    public static final String VERSION = "1";
    public static final String INSTRUCTIONS = "Instructions";
    public static final String INVENTORY = "Inventory";
    public static final List<String> HEADERS = List.of(
            "warehouse_code", "warehouse_name", "sku", "inventory_id", "variant_id", "warehouse_id",
            "on_hand", "reserved", "available", "stock_version", "counted_on_hand", "reason");

    private CountWorkbook() {
    }
}
