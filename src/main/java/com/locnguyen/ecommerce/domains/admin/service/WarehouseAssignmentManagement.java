package com.locnguyen.ecommerce.domains.admin.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.auditlog.enums.AuditAction;
import com.locnguyen.ecommerce.domains.auditlog.service.AuditLogService;
import com.locnguyen.ecommerce.domains.inventory.enums.WarehouseStatus;
import com.locnguyen.ecommerce.domains.inventory.repository.WarehouseRepository;
import com.locnguyen.ecommerce.domains.inventory.service.WarehouseService;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Account;
import com.locnguyen.ecommerce.domains.user.permission.WarehouseAssignment;
import com.locnguyen.ecommerce.domains.user.permission.WarehouseAssignment.Change;
import com.locnguyen.ecommerce.domains.user.permission.WarehouseAssignment.Kind;
import com.locnguyen.ecommerce.domains.user.permission.service.EffectivePermissions;
import com.locnguyen.ecommerce.domains.user.permission.service.WarehouseAssignments;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class WarehouseAssignmentManagement {

    private final EffectivePermissions permissions;
    private final WarehouseAssignments assignments;
    private final WarehouseService warehouses;
    private final WarehouseRepository warehouseRepository;
    private final AuditLogService auditLog;
    private final ObjectMapper json;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public View get(UUID userId) {
        return view(manage(userId));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public View set(UUID userId, UUID warehouseId, boolean assigned, String version, String reason) {
        permissions.lockStaffWrites();
        Management scope = manage(userId);
        requireActiveDelegation(scope.actor(), scope.actorRole(), warehouseId);
        StaffPermissionManagement.checkVersion(version, scope.target().version());
        String explanation = StaffDelegation.requireReason(reason);

        boolean exists = assignments.warehouseIds(userId, scope.kind()).contains(warehouseId);
        if (exists != assigned) {
            WarehouseAssignment assignment = new WarehouseAssignment(userId, warehouseId, scope.kind());
            if (assigned) {
                assignments.grant(assignment, explanation);
            } else {
                assignments.revoke(assignment, explanation);
            }
        }
        Account updated = permissions.requireStaffAccount(userId);
        return view(new Management(scope.actor(), scope.actorRole(), updated, scope.kind()));
    }

    void requireManagedWarehouse(Account actor, RoleName role, UUID warehouseId) {
        requireManagementPermission(actor);
        requireActiveDelegation(actor, role, warehouseId);
    }

    private void requireActiveDelegation(Account actor, RoleName role, UUID warehouseId) {
        if (warehouses.activeWarehouseIds(Set.of(warehouseId)).isEmpty()
                || (role != RoleName.SUPER_ADMIN
                    && !assignments.warehouseIds(actor.id(), Kind.ADMIN_DELEGATION).contains(warehouseId))) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
    }

    private Management manage(UUID userId) {
        Account actor = SecurityUtils.getCurrentUsername().flatMap(permissions::activeAccount)
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        RoleName role = StaffDelegation.explicitAdministrativeRole(actor.roles());
        requireManagementPermission(actor);
        if (actor.id().equals(userId)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        Account target = permissions.requireStaffAccount(userId);
        if (!target.active()) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        if (Kind.STAFF_ACCESS.accepts(target.roles())) {
            return new Management(actor, role, target, Kind.STAFF_ACCESS);
        }
        if (role == RoleName.SUPER_ADMIN && Kind.ADMIN_DELEGATION.accepts(target.roles())) {
            return new Management(actor, role, target, Kind.ADMIN_DELEGATION);
        }
        throw new AppException(ErrorCode.FORBIDDEN);
    }

    private void requireManagementPermission(Account actor) {
        if (!permissions.allowsGlobal(actor, WarehouseAssignments.MANAGE)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
    }

    private View view(Management scope) {
        boolean superAdmin = scope.actorRole() == RoleName.SUPER_ADMIN;
        List<WarehouseRepository.AssignmentCandidate> rows;
        if (superAdmin) {
            rows = warehouseRepository.findAssignmentCandidates(WarehouseStatus.ACTIVE);
        } else {
            Set<UUID> delegation = assignments.warehouseIds(scope.actor().id(), Kind.ADMIN_DELEGATION);
            if (delegation.isEmpty()) {
                throw new AppException(ErrorCode.FORBIDDEN);
            }
            rows = warehouseRepository.findAssignmentCandidatesIn(delegation, WarehouseStatus.ACTIVE);
            if (rows.isEmpty()) {
                throw new AppException(ErrorCode.FORBIDDEN);
            }
        }
        Set<UUID> assigned = assignments.warehouseIds(scope.target().id(), scope.kind());
        List<UUID> visible = rows.stream().map(WarehouseRepository.AssignmentCandidate::getId)
                .filter(assigned::contains).sorted().toList();
        List<Candidate> candidates = rows.stream().map(row -> new Candidate(row.getId(), row.getName())).toList();
        return new View(scope.target().id(), scope.kind(), visible, scope.target().version(), candidates);
    }

    @EventListener
    public void audit(Change change) {
        try {
            auditLog.logInTransaction(AuditAction.STAFF_WAREHOUSE_ASSIGNMENT_CHANGED, "USER",
                    change.assignment().userId().toString(), json.writeValueAsString(change));
        } catch (JsonProcessingException exception) {
            throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR, exception);
        }
    }

    public record Candidate(UUID id, String name) {}

    public record View(UUID userId, Kind kind, List<UUID> warehouseIds, String version,
                       List<Candidate> candidates) {}

    private record Management(Account actor, RoleName actorRole, Account target, Kind kind) {}
}
