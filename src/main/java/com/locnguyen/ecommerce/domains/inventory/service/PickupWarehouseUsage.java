package com.locnguyen.ecommerce.domains.inventory.service;

import java.util.List;
import java.util.UUID;

/** Reports integrations that use a warehouse as their configured pickup default. */
public interface PickupWarehouseUsage {

    List<String> findCarrierCodes(UUID warehouseId);
}
