package com.locnguyen.ecommerce.domains.shipment.enums;

import java.util.Set;

public enum CancellationOperationStatus {
    PENDING,
    UNKNOWN,
    CONFIRMED,
    REJECTED;

    public static final Set<CancellationOperationStatus> BLOCKS_FULFILLMENT = Set.of(PENDING, UNKNOWN, CONFIRMED);

    public static boolean awaitingVerification(CancellationOperationStatus status) {
        return status == PENDING || status == UNKNOWN;
    }
}
