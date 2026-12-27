package com.locnguyen.ecommerce.domains.inventory.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record InventoryExportRequest(
        @NotNull Mode mode,
        InventoryFilter filter,
        @Size(max = MAX_ROWS) List<@NotNull UUID> inventoryIds) {

    public static final int MAX_ROWS = 10_000;

    public enum Mode {
        TEMPLATE, ALL, FILTERED, SELECTED;

        @JsonCreator
        public static Mode fromJson(String value) {
            return valueOf(value);
        }
    }
}
