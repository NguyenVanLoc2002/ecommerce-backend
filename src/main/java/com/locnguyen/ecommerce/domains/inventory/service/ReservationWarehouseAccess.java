package com.locnguyen.ecommerce.domains.inventory.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.inventory.dto.WarehouseResponse;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Account;
import com.locnguyen.ecommerce.domains.user.permission.WarehouseAssignment.Kind;
import com.locnguyen.ecommerce.domains.user.permission.service.EffectivePermissions;
import com.locnguyen.ecommerce.domains.user.permission.service.WarehouseAssignments;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ReservationWarehouseAccess {

    private final EffectivePermissions permissions;
    private final WarehouseAssignments assignments;
    private final WarehouseService warehouses;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Access current(UUID warehouseId) {
        Account actor = SecurityUtils.getCurrentUsername().flatMap(permissions::activeAccount)
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        if (actor.roles().contains(RoleName.ADMIN) || actor.roles().contains(RoleName.SUPER_ADMIN)) {
            if (permissions.allowsGlobal(actor, WarehouseAssignments.RESERVATIONS_READ)) {
                return new Access(true, Set.of());
            }
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        if (!Kind.STAFF_ACCESS.accepts(actor.roles())) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        Set<UUID> assigned = assignments.warehouseIds(actor.id(), Kind.STAFF_ACCESS);
        if (warehouseId != null && !assigned.contains(warehouseId)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        Set<UUID> candidates = warehouseId == null ? assigned : Set.of(warehouseId);
        Set<UUID> allowed = permissions.allowedWarehouses(actor, WarehouseAssignments.RESERVATIONS_READ,
                warehouses.activeWarehouseIds(candidates));
        if (allowed.isEmpty()) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return new Access(false, allowed);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Access currentWarehouseOptions() {
        Access access = current(null);
        if (!access.global()) {
            return access;
        }
        return new Access(true, warehouses.getActiveWarehouses().stream()
                .map(WarehouseResponse::getId).collect(Collectors.toUnmodifiableSet()));
    }

    public record Access(boolean global, Set<UUID> warehouseIds) {}
}
