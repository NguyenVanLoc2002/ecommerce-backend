package com.locnguyen.ecommerce.domains.inventory.count;

import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Balance;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Error;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Input;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Key;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Line;
import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Preview;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryCountRepository;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryCountRepository.Pair;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryCountRepository.PairIds;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryCountRepository.WarehouseCode;
import com.locnguyen.ecommerce.domains.productvariant.service.VariantSkuLookup;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CountPreviewValidator {

    public static final int QUERY_CHUNK = 250;

    private final InventoryCountRepository repository;
    private final VariantSkuLookup variants;

    public Preview validate(List<Input> rows) {
        var warehouseCodes = rows.stream().map(Input::warehouseCode).filter(Objects::nonNull).distinct().toList();
        var skus = rows.stream().map(Input::sku).filter(Objects::nonNull).distinct().toList();
        var keys = rows.stream().filter(row -> row.warehouseCode() != null && row.sku() != null)
                .map(Input::key).toList();

        Map<String, WarehouseCode> warehouses = new HashMap<>();
        Map<String, UUID> variantIds = new HashMap<>();
        Map<PairIds, Pair> pairs = new HashMap<>();
        Set<Key> seen = new HashSet<>();
        Set<Key> duplicates = new HashSet<>();
        for (Key key : keys) {
            if (!seen.add(key)) {
                duplicates.add(key);
            }
        }
        for (var chunk : chunks(warehouseCodes)) {
            repository.warehouses(chunk).forEach(warehouse -> warehouses.put(warehouse.code(), warehouse));
        }
        for (var chunk : chunks(skus)) {
            variantIds.putAll(variants.findVisibleIds(chunk));
        }
        List<PairIds> requested = keys.stream().distinct()
                .map(key -> resolve(warehouses.get(key.warehouseCode()), variantIds.get(key.sku())))
                .filter(Objects::nonNull).toList();
        for (var chunk : chunks(requested)) {
            repository.pairs(chunk).forEach(pair -> pairs.put(pair.ids(), pair));
        }
        return new Preview(rows.stream()
                .map(row -> validateRow(row, warehouses.get(row.warehouseCode()), variantIds.get(row.sku()),
                        pairs, duplicates.contains(row.key())))
                .toList());
    }

    private PairIds resolve(WarehouseCode warehouse, UUID variantId) {
        return warehouse == null || warehouse.deleted() || variantId == null
                ? null : new PairIds(variantId, warehouse.id());
    }

    private Line validateRow(Input input, WarehouseCode warehouse, UUID variantId,
                             Map<PairIds, Pair> pairs, boolean duplicate) {
        List<Error> errors = new ArrayList<>(input.errors());
        if (input.warehouseCode() != null) {
            if (warehouse == null) {
                errors.add(new Error("warehouse_code", "UNKNOWN_WAREHOUSE"));
            } else if (warehouse.deleted()) {
                errors.add(new Error("warehouse_code", "WAREHOUSE_OUT_OF_SCOPE"));
            }
        }
        if (input.sku() != null && variantId == null) {
            errors.add(new Error("sku", "UNKNOWN_SKU"));
        }
        if (duplicate) {
            errors.add(new Error("row", "DUPLICATE_PAIR"));
        }
        PairIds ids = resolve(warehouse, variantId);
        Pair pair = pairs.get(ids);
        if (pair == null) {
            if (ids != null) {
                errors.add(new Error("inventory_id", "PAIR_NOT_FOUND"));
            }
            return new Line(input, null, null, null, List.copyOf(errors));
        }

        checkId(input.inventoryId(), pair.inventoryId(), "inventory_id", errors);
        checkId(input.variantId(), ids.variantId(), "variant_id", errors);
        checkId(input.warehouseId(), ids.warehouseId(), "warehouse_id", errors);
        if (input.stockVersion() != null && input.stockVersion() != pair.version()) {
            errors.add(new Error("stock_version", "STALE_STOCK"));
        }
        int reserved = pair.reserved();
        Integer count = input.countedOnHand();
        var before = new Balance(pair.onHand(), reserved);
        if (count == null) {
            return new Line(input, before, null, null, List.copyOf(errors));
        }
        if (count < reserved) {
            errors.add(new Error("counted_on_hand", "BELOW_RESERVED"));
        }
        if (count != pair.onHand() && input.reason() == null
                && errors.stream().noneMatch(error -> "reason".equals(error.column()))) {
            errors.add(new Error("reason", "REQUIRED"));
        }
        return new Line(input, before, new Balance(count, reserved), count - pair.onHand(), List.copyOf(errors));
    }

    private void checkId(UUID actual, UUID expected, String column, List<Error> errors) {
        if (actual != null && !actual.equals(expected)) {
            errors.add(new Error(column, "ID_MISMATCH"));
        }
    }

    public static <T> List<List<T>> chunks(List<T> values) {
        List<List<T>> chunks = new ArrayList<>();
        for (int offset = 0; offset < values.size(); offset += QUERY_CHUNK) {
            chunks.add(values.subList(offset, Math.min(values.size(), offset + QUERY_CHUNK)));
        }
        return chunks;
    }
}
