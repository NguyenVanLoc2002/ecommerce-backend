package com.locnguyen.ecommerce.domains.carrier.service.impl;

import com.locnguyen.ecommerce.domains.carrier.repository.CarrierConfigRepository;
import com.locnguyen.ecommerce.domains.inventory.service.PickupWarehouseUsage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
class CarrierPickupWarehouseUsage implements PickupWarehouseUsage {

    private final CarrierConfigRepository carrierConfigRepository;

    @Override
    public List<String> findCarrierCodes(UUID warehouseId) {
        return carrierConfigRepository.findPickupCarrierCodes(warehouseId);
    }
}
