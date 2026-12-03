package com.locnguyen.ecommerce.domains.inventory.repository;

import com.locnguyen.ecommerce.domains.inventory.dto.StockCandidate;
import com.locnguyen.ecommerce.domains.inventory.entity.Inventory;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

import java.util.UUID;
public interface InventoryRepository extends
        JpaRepository<Inventory, UUID>,
        JpaSpecificationExecutor<Inventory> {

    /**
     * Loads the to-one associations used by the inventory list read model in
     * the page query, preventing per-row lazy loads while mapping its DTO.
     */
    @Override
    @EntityGraph(attributePaths = {"variant", "variant.product", "warehouse"})
    org.springframework.data.domain.Page<Inventory> findAll(
            org.springframework.data.jpa.domain.Specification<Inventory> specification,
            org.springframework.data.domain.Pageable pageable);

    Optional<Inventory> findByVariantIdAndWarehouseId(UUID variantId, UUID warehouseId);

    List<Inventory> findByVariantId(UUID variantId);

    /**
     * Read warehouse candidates without loading managed inventory entities.
     * Checkout later reads the selected pair under a write lock.
     */
    @Query("""
            SELECT new com.locnguyen.ecommerce.domains.inventory.dto.StockCandidate(v.id, w.id, i.onHand - i.reserved)
            FROM Inventory i
            JOIN i.warehouse w
            JOIN i.variant v
            JOIN v.product p
            WHERE v.id IN :variantIds
              AND v.deleted = false
              AND p.deleted = false
              AND w.deleted = false
            """)
    List<StockCandidate> findStockCandidates(@Param("variantIds") List<UUID> variantIds);

    List<Inventory> findByWarehouseId(UUID warehouseId);

    /**
     * Sum available stock across all warehouses for a given variant.
     * Used by cart to validate quantity before add/update.
     */
    @Query("""
            SELECT COALESCE(SUM(i.onHand - i.reserved), 0)
            FROM Inventory i
            JOIN i.warehouse w
            JOIN i.variant v
            JOIN v.product p
            WHERE v.id = :variantId
              AND v.deleted = false
              AND p.deleted = false
              AND w.deleted = false
            """)
    int sumAvailableByVariantId(@Param("variantId") UUID variantId);

    interface VariantAvailability {
        UUID getVariantId();
        long getAvailableStock();
    }

    @Query("""
            SELECT v.id AS variantId, COALESCE(SUM(i.onHand - i.reserved), 0) AS availableStock
            FROM Inventory i
            JOIN i.warehouse w
            JOIN i.variant v
            JOIN v.product p
            WHERE v.id IN :variantIds
              AND v.deleted = false
              AND p.deleted = false
              AND w.deleted = false
            GROUP BY v.id
            """)
    List<VariantAvailability> sumAvailableByVariantIds(@Param("variantIds") List<UUID> variantIds);

    // The primary-key access path acquires overlapping batch locks in ascending inventory ID order.
    @Query(value = """
            SELECT * FROM inventories FORCE INDEX (PRIMARY)
            WHERE id IN (:ids) ORDER BY id FOR UPDATE
            """, nativeQuery = true)
    List<Inventory> lockCountRows(@Param("ids") List<String> ids);

    /**
     * Pessimistic lock read for critical sections.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Inventory i WHERE i.id = :id")
    Optional<Inventory> findByIdWithLock(@Param("id") UUID id);

    /**
     * Pessimistic lock by variant + warehouse.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Inventory i WHERE i.variant.id = :variantId AND i.warehouse.id = :warehouseId")
    Optional<Inventory> findByVariantIdAndWarehouseIdWithLock(
            @Param("variantId") UUID variantId, @Param("warehouseId") UUID warehouseId);
}
