package com.locnguyen.ecommerce.domains.shipment.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Account;
import com.locnguyen.ecommerce.domains.user.permission.WarehouseAssignment.Kind;
import com.locnguyen.ecommerce.domains.user.permission.service.EffectivePermissions;
import com.locnguyen.ecommerce.domains.user.permission.service.WarehouseAssignments;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import java.util.Map;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Whole-order exception scope; assignment to a task is never authorization.
 * All reads must use the same scope predicate before selecting a row or counting
 * it. Mutations take the permission fence before loading the current actor.
 */
@Service
@RequiredArgsConstructor
public class ShipmentExceptionAccess {

    public static final String READ = "shipment.exceptions.read";
    public static final String MANAGE = "shipment.exceptions.manage";
    public static final String CLOSE = "shipment.exceptions.close";

    private final EffectivePermissions permissions;
    private final WarehouseAssignments assignments;
    private final NamedParameterJdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockWrites() {
        permissions.lockStaffWrites();
    }

    public Access current(String code) {
        return currentOptional(code).orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    public Optional<Access> currentOptional(String code) {
        if (!SecurityUtils.hasAuthority("staff-session")) {
            return Optional.empty();
        }
        return SecurityUtils.getCurrentUsername().flatMap(permissions::activeAccount)
                .filter(account -> !account.roles().contains(RoleName.CUSTOMER))
                .flatMap(actor -> {
                    Set<RoleName> signedCurrentRoles = actor.roles().stream()
                            .filter(role -> SecurityUtils.hasRole(role.name()))
                            .collect(Collectors.toUnmodifiableSet());
                    Account current = new Account(actor.id(), actor.active(), signedCurrentRoles,
                            actor.policyVersion(), actor.userVersion());
                    return evaluate(current, code, Kind.STAFF_ACCESS.accepts(actor.roles()));
                });
    }

    /** Candidate availability is not authority; mutations recheck under the permission fence. */
    public Optional<Access> eligible(UUID accountId, String code) {
        return permissions.activeAccount(accountId)
                .flatMap(account -> evaluate(account, code, Kind.STAFF_ACCESS.accepts(account.roles())));
    }

    private Optional<Access> evaluate(Account account, String code, boolean staffAssignmentEligible) {
        if (!account.active() || account.roles().contains(RoleName.CUSTOMER)
                || !EffectivePermissions.isShipmentExceptionPermission(code)) {
            return Optional.empty();
        }
        boolean administrative = account.roles().contains(RoleName.SUPER_ADMIN)
                || account.roles().contains(RoleName.ADMIN);
        if (administrative) {
            return permissions.allowsGlobal(account, code)
                    ? Optional.of(new Access(account.id(), true, Set.of())) : Optional.empty();
        }
        if (!staffAssignmentEligible || !Kind.STAFF_ACCESS.accepts(account.roles())) {
            return Optional.empty();
        }
        Set<UUID> assigned = assignments.warehouseIds(account.id(), Kind.STAFF_ACCESS);
        if (assigned.isEmpty()) {
            return Optional.empty();
        }
        Set<UUID> allowed = permissions.allowedWarehouses(account, code, activeWarehouseIds(assigned));
        return allowed.isEmpty() ? Optional.empty() : Optional.of(new Access(account.id(), false, allowed));
    }

    private Set<UUID> activeWarehouseIds(Set<UUID> assigned) {
        return jdbc.queryForList("SELECT id FROM warehouses WHERE status='ACTIVE' AND is_deleted=FALSE AND id IN (:ids)",
                Map.of("ids", assigned.stream().map(UUID::toString).toList()), String.class).stream()
                .map(UUID::fromString).collect(Collectors.toUnmodifiableSet());
    }

    public record Access(UUID actorId, boolean global, Set<UUID> warehouseIds) {
        public boolean covers(boolean complete, Set<UUID> affected) {
            return global || (complete && affected != null && !affected.isEmpty()
                    && warehouseIds.containsAll(affected));
        }

        /** Intersection for an action that independently requires read and another permission. */
        public Access intersect(Access other) {
            if (!actorId.equals(other.actorId)) {
                throw new IllegalArgumentException("Cannot intersect different accounts");
            }
            if (global) {
                return other;
            }
            if (other.global) {
                return this;
            }
            return new Access(actorId, false, warehouseIds.stream().filter(other.warehouseIds::contains)
                    .collect(Collectors.toUnmodifiableSet()));
        }
    }
}
