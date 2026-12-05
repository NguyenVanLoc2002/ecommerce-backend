package com.locnguyen.ecommerce.domains.user.permission.service;

import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Scope;
import com.locnguyen.ecommerce.domains.user.permission.WarehouseAssignment;
import com.locnguyen.ecommerce.domains.user.permission.WarehouseAssignment.Change;
import com.locnguyen.ecommerce.domains.user.permission.WarehouseAssignment.Kind;
import com.locnguyen.ecommerce.domains.user.permission.repository.WarehouseAssignmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class WarehouseAssignments {

    public static final String RESERVATIONS_READ = "inventory.reservations";
    public static final String MANAGE = "warehouse.assignments.manage";

    private final WarehouseAssignmentRepository repository;
    private final EffectivePermissions permissions;
    private final ApplicationEventPublisher events;

    public Set<UUID> warehouseIds(UUID userId, Kind kind) {
        return repository.findForUser(userId).stream()
                .filter(assignment -> assignment.kind() == kind)
                .map(WarehouseAssignment::warehouseId).collect(Collectors.toUnmodifiableSet());
    }

    // All mutations run under EffectivePermissions.lockStaffWrites in the enclosing use case.
    @Transactional(propagation = Propagation.MANDATORY)
    public void grant(WarehouseAssignment assignment, String reason) {
        repository.insert(assignment);
        permissions.accountChanged(assignment.userId());
        events.publishEvent(new Change(null, assignment, reason));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void revoke(WarehouseAssignment assignment, String reason) {
        repository.delete(assignment);
        permissions.revokeWarehouseAccess(assignment.userId(), Scope.warehouse(assignment.warehouseId()));
        events.publishEvent(new Change(assignment, null, reason));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void accountChanged(UUID userId, boolean active, Set<RoleName> roles, String reason) {
        repository.findForUser(userId).stream()
                .filter(assignment -> !active || !assignment.kind().accepts(roles))
                .forEach(assignment -> revoke(assignment, reason));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void warehouseDisabled(UUID warehouseId, String reason) {
        repository.findForWarehouse(warehouseId).forEach(assignment -> revoke(assignment, reason));
    }
}
