package com.locnguyen.ecommerce.domains.shipment.repository;

import com.locnguyen.ecommerce.domains.shipment.entity.ShipmentCancellationOperation;
import org.springframework.data.jpa.repository.JpaRepository;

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

    @Query("select c.orderId as orderId, c.status as status from ShipmentCancellationOperation c where c.orderId in :ids")
    List<StatusSummary> findStatusSummaries(@Param("ids") Collection<UUID> ids);

    boolean existsByOrderIdAndStatusIn(UUID orderId, Collection<CancellationOperationStatus> statuses);

    interface StatusSummary {
        UUID getOrderId();
        CancellationOperationStatus getStatus();
    }
}
