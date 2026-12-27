package com.locnguyen.ecommerce.domains.shipment.repository;

import com.locnguyen.ecommerce.domains.shipment.entity.ShipmentCancellationOperation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;

import com.locnguyen.ecommerce.domains.shipment.enums.CancellationOperationStatus;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ShipmentCancellationOperationRepository
        extends JpaRepository<ShipmentCancellationOperation, UUID> {

    Optional<ShipmentCancellationOperation> findByOrderId(UUID orderId);

    @Query("select c.orderId from ShipmentCancellationOperation c where c.id = :operationId")
    Optional<UUID> findOrderIdByOperationId(@Param("operationId") UUID operationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from ShipmentCancellationOperation c where c.id = :operationId")
    Optional<ShipmentCancellationOperation> findByIdWithLock(@Param("operationId") UUID operationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from ShipmentCancellationOperation c where c.orderId = :orderId")
    Optional<ShipmentCancellationOperation> findByOrderIdWithLock(@Param("orderId") UUID orderId);

    @Query("select c.orderId as orderId, c.status as status from ShipmentCancellationOperation c where c.orderId in :ids")
    List<StatusSummary> findStatusSummaries(@Param("ids") Collection<UUID> ids);

    boolean existsByOrderIdAndStatusIn(UUID orderId, Collection<CancellationOperationStatus> statuses);

    interface StatusSummary {
        UUID getOrderId();
        CancellationOperationStatus getStatus();
    }
}
