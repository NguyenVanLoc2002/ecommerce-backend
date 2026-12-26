package com.locnguyen.ecommerce.domains.shipment.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Repository
@RequiredArgsConstructor
public class ShipmentExceptionScopeRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public Set<UUID> activeWarehouseIds(Set<UUID> assigned) {
        if (assigned.isEmpty()) {
            return Set.of();
        }
        return jdbc.queryForList(
                "SELECT id FROM warehouses WHERE status='ACTIVE' AND is_deleted=FALSE AND id IN (:ids)",
                Map.of("ids", assigned.stream().map(UUID::toString).toList()), String.class).stream()
                .map(UUID::fromString).collect(Collectors.toUnmodifiableSet());
    }
}
