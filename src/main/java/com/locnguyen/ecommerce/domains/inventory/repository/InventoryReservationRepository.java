package com.locnguyen.ecommerce.domains.inventory.repository;

import com.locnguyen.ecommerce.domains.inventory.entity.InventoryReservation;
import com.locnguyen.ecommerce.domains.inventory.enums.ReservationStatus;
import com.locnguyen.ecommerce.domains.inventory.dto.OrderHoldListItem;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import java.util.UUID;
public interface InventoryReservationRepository extends JpaRepository<InventoryReservation, UUID> {

    String ORDER_HOLD_PROJECTION = """
            SELECT new com.locnguyen.ecommerce.domains.inventory.dto.OrderHoldListItem(
                r.id, r.referenceId, v.id, v.sku, v.variantName, w.id, w.name,
                r.quantity, r.status, r.expiresAt, r.createdAt)
            FROM InventoryReservation r
            JOIN r.variant v
            LEFT JOIN r.warehouse w
            """;

    String ORDER_HOLD_FILTER = """
            WHERE r.referenceType = 'ORDER'
              AND (:orderCode IS NULL OR r.referenceId = :orderCode)
              AND (:variantId IS NULL OR r.variant.id = :variantId)
              AND (:status IS NULL OR r.status = :status)
            """;

    String ORDER_HOLD_COUNT = "SELECT COUNT(r) FROM InventoryReservation r ";
    String WAREHOUSE_FILTER = " AND (:warehouseId IS NULL OR r.warehouse.id = :warehouseId)";
    String WAREHOUSE_SCOPE = " AND r.warehouse.id IN :warehouseIds";

    @Query(value = ORDER_HOLD_PROJECTION + ORDER_HOLD_FILTER + WAREHOUSE_FILTER,
            countQuery = ORDER_HOLD_COUNT + ORDER_HOLD_FILTER + WAREHOUSE_FILTER)
    Page<OrderHoldListItem> findOrderHolds(
            @Param("orderCode") String orderCode,
            @Param("warehouseId") UUID warehouseId,
            @Param("variantId") UUID variantId,
            @Param("status") ReservationStatus status,
            Pageable pageable);

    @Query(value = ORDER_HOLD_PROJECTION + ORDER_HOLD_FILTER + WAREHOUSE_SCOPE,
            countQuery = ORDER_HOLD_COUNT + ORDER_HOLD_FILTER + WAREHOUSE_SCOPE)
    Page<OrderHoldListItem> findScopedOrderHolds(
            @Param("orderCode") String orderCode,
            @Param("warehouseIds") Set<UUID> warehouseIds,
            @Param("variantId") UUID variantId,
            @Param("status") ReservationStatus status,
            Pageable pageable);

    List<InventoryReservation> findByVariantIdAndStatus(UUID variantId, ReservationStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<InventoryReservation> findByReferenceTypeAndReferenceIdAndStatus(
            String referenceType, String referenceId, ReservationStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<InventoryReservation> findByReferenceTypeAndReferenceIdAndVariantIdAndStatus(
            String referenceType, String referenceId, UUID variantId, ReservationStatus status);

    /**
     * Find all PENDING reservations that have passed their expiration time.
     */
    @Query("SELECT r FROM InventoryReservation r " +
            "WHERE r.status = 'PENDING' AND r.expiresAt IS NOT NULL AND r.expiresAt < :now")
    List<InventoryReservation> findExpiredReservations(@Param("now") LocalDateTime now);

    @Query("SELECT r FROM InventoryReservation r WHERE r.referenceType = 'EXCHANGE' "
            + "AND r.status = 'PENDING' AND r.expiresAt <= :now")
    List<InventoryReservation> findExpiredExchangeReservations(@Param("now") LocalDateTime now);

    @Query("SELECT DISTINCT r.referenceId FROM InventoryReservation r " +
            "WHERE r.referenceType = 'ORDER' AND r.status = 'PENDING' " +
            "AND r.expiresAt IS NOT NULL AND r.expiresAt <= :now")
    List<String> findExpiredOrderReferences(@Param("now") LocalDateTime now);

    /**
     * Mark expired reservations as EXPIRED.
     */
    @Modifying
    @Query("UPDATE InventoryReservation r SET r.status = 'EXPIRED' " +
            "WHERE r.status = 'PENDING' AND r.expiresAt IS NOT NULL AND r.expiresAt < :now")
    int expirePendingReservations(@Param("now") LocalDateTime now);
}
