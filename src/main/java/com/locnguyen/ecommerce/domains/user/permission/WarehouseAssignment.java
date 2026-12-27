package com.locnguyen.ecommerce.domains.user.permission;

import com.locnguyen.ecommerce.domains.user.enums.RoleName;

import java.util.Set;
import java.util.UUID;

public record WarehouseAssignment(UUID userId, UUID warehouseId, Kind kind) {

    public enum Kind {
        STAFF_ACCESS,
        ADMIN_DELEGATION;

        public boolean accepts(Set<RoleName> roles) {
            if (roles.contains(RoleName.SUPER_ADMIN)) {
                return false;
            }
            return this == STAFF_ACCESS
                    ? roles.contains(RoleName.STAFF) && !roles.contains(RoleName.ADMIN)
                    : roles.contains(RoleName.ADMIN);
        }
    }

    public record Change(WarehouseAssignment before, WarehouseAssignment after, String reason) {
        public WarehouseAssignment assignment() {
            return before != null ? before : after;
        }
    }
}
