package com.locnguyen.ecommerce.domains.inventory.repository;

import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.hibernate.Session;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class InventoryCountRepository {

    private final NamedParameterJdbcTemplate jdbc;
    private final EntityManager entityManager;

    public void configureBatchWrites() {
        entityManager.unwrap(Session.class).setJdbcBatchSize(50);
    }

    public record WarehouseCode(String code, UUID id, boolean deleted) {
    }

    public record PairIds(UUID variantId, UUID warehouseId) {
    }

    public record Pair(PairIds ids, UUID inventoryId, long version, int onHand, int reserved) {
    }

    public List<UUID> findQueuedIds(int limit) {
        return jdbc.query("""
                SELECT id FROM inventory_count_batches
                WHERE status = 'QUEUED' ORDER BY updated_at, id LIMIT :limit
                """, Map.of("limit", limit), (rs, row) -> UUID.fromString(rs.getString(1)));
    }

    public List<WarehouseCode> warehouses(List<String> codes) {
        return jdbc.query("SELECT code, id, is_deleted FROM warehouses WHERE code IN (:codes)",
                Map.of("codes", codes), (rs, row) -> new WarehouseCode(
                        rs.getString(1), UUID.fromString(rs.getString(2)), rs.getBoolean(3)));
    }

    public List<Pair> pairs(List<PairIds> ids) {
        var tuples = ids.stream().map(pair -> new Object[]{
                pair.variantId().toString(), pair.warehouseId().toString()}).toList();
        return jdbc.query("""
                SELECT i.id, i.variant_id, i.warehouse_id, i.version, i.on_hand, i.reserved
                FROM inventories i WHERE (i.variant_id, i.warehouse_id) IN (:pairs)
                """, Map.of("pairs", tuples), (rs, row) -> new Pair(
                new PairIds(UUID.fromString(rs.getString(2)), UUID.fromString(rs.getString(3))),
                UUID.fromString(rs.getString(1)), rs.getLong(4), rs.getInt(5), rs.getInt(6)));
    }
}
