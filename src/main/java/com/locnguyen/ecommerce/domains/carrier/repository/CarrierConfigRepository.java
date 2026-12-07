package com.locnguyen.ecommerce.domains.carrier.repository;

import com.locnguyen.ecommerce.domains.carrier.entity.CarrierConfig;
import com.locnguyen.ecommerce.domains.carrier.enums.CarrierProviderType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CarrierConfigRepository extends JpaRepository<CarrierConfig, UUID> {

    @Query("""
            select carrier.code from CarrierConfig config join config.carrier carrier
            where config.defaultPickupWarehouseId = :warehouseId order by carrier.code
            """)
    List<String> findPickupCarrierCodes(@Param("warehouseId") UUID warehouseId);

    List<CarrierConfig> findByEnabledTrueAndCarrierProviderType(CarrierProviderType providerType);

    Optional<CarrierConfig> findByCarrierId(UUID carrierId);
}
