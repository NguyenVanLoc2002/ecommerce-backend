package com.locnguyen.ecommerce.domains.shipment.service;

import com.locnguyen.ecommerce.domains.shipment.entity.Shipment;
import com.locnguyen.ecommerce.domains.shipment.entity.ShipmentBookingAttempt;
import com.locnguyen.ecommerce.domains.shipment.entity.ShipmentCancellationOperation;
import com.locnguyen.ecommerce.domains.shipment.enums.ShipmentStatus;
import com.locnguyen.ecommerce.domains.shipment.repository.ShipmentExceptionSourceRepository;
import lombok.RequiredArgsConstructor;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Projects verified source transitions atomically in their existing transaction. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ShipmentExceptionSource {

    private final ShipmentExceptionSourceRepository projection;

    public void refreshShipment(Shipment shipment) {
        projection.refreshShipment(shipment);
    }

    public void refreshCancellation(ShipmentCancellationOperation operation) {
        projection.refreshCancellation(operation);
    }

    public boolean blocksManualProgress(UUID orderId) {
        return projection.blocksManualProgress(orderId);
    }

    public void bookingChanged(ShipmentBookingAttempt attempt, UUID orderId) {
        projection.bookingChanged(attempt, orderId);
    }

    public void cancellationChanged(ShipmentCancellationOperation operation) {
        projection.cancellationChanged(operation);
    }

    public void deliveryTransition(Shipment shipment, UUID orderId, ShipmentStatus previous, ShipmentStatus next,
                                   boolean manual, String providerStatus) {
        projection.deliveryTransition(shipment, orderId, previous, next, manual, providerStatus);
    }
}
