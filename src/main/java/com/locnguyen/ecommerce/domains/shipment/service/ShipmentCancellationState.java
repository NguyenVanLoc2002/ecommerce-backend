package com.locnguyen.ecommerce.domains.shipment.service;

import com.locnguyen.ecommerce.domains.shipment.enums.CancellationOperationStatus;
import com.locnguyen.ecommerce.domains.shipment.repository.ShipmentCancellationOperationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ShipmentCancellationState {
    private final ShipmentCancellationOperationRepository operations;

    public Map<UUID, CancellationOperationStatus> statuses(List<UUID> orderIds) {
        return orderIds.isEmpty() ? Map.of() : operations.findStatusSummaries(orderIds).stream()
                .collect(Collectors.toMap(ShipmentCancellationOperationRepository.StatusSummary::getOrderId,
                        ShipmentCancellationOperationRepository.StatusSummary::getStatus));
    }

    // Call after acquiring the order lock shared with cancellation creation.
    public boolean blocksFulfillment(UUID orderId) {
        return operations.existsByOrderIdAndStatusIn(orderId, CancellationOperationStatus.BLOCKS_FULFILLMENT);
    }
}
