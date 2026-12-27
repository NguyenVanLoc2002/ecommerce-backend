package com.locnguyen.ecommerce.domains.admin.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.auditlog.enums.AuditAction;
import com.locnguyen.ecommerce.domains.auditlog.service.AuditLogService;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.permission.WarehouseAssignment.Kind;
import com.locnguyen.ecommerce.domains.user.permission.service.WarehouseAssignments;
import com.locnguyen.ecommerce.domains.user.permission.service.EffectivePermissions;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class StaffPermissionManagement {

    private final EffectivePermissions permissions;
    private final WarehouseAssignments assignments;
    private final WarehouseAssignmentManagement warehouseManagement;
    private final AuditLogService auditLog;
    private final ObjectMapper json;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public View get(UUID userId, UUID warehouseId) {
        Account actor = activeActor();
        RoleName actorRole = StaffDelegation.explicitAdministrativeRole(actor.roles());
        Account target = permissions.requireStaffAccount(userId);
        if (!actor.id().equals(userId)) {
            StaffDelegation.requireTargetRoles(actorRole, target.roles());
        }
        Scope scope = Scope.GLOBAL;
        if (warehouseId != null) {
            scope = Scope.warehouse(warehouseId);
            requireWarehouseScope(actor, actorRole, target, warehouseId);
        }
        return view(target, scope, permissions.currentPolicy(), permissions.loadOverrides(userId));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public View getOwn() {
        Account actor = activeActor();
        return view(actor, permissions.currentPolicy(), permissions.loadOverrides(actor.id()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Preview preview(UUID userId, Set<RoleName> proposedRoles) {
        Account actor = activeActor();
        Account target = permissions.requireStaffAccount(userId);
        RoleName actorRole = requireOtherUser(actor, target);
        requireStaffRoles(proposedRoles);
        StaffDelegation.requireTargetRoles(actorRole, proposedRoles);

        Policy policy = permissions.currentPolicy();
        List<Rule> overrides = permissions.loadOverrides(userId);
        Account proposed = new Account(userId, target.active(), proposedRoles, target.policyVersion(), target.userVersion());
        Map<String, Decision> before = view(target, policy, overrides).permissions().stream()
                .collect(Collectors.toMap(Decision::code, Function.identity()));
        Set<Rule> removed = Set.copyOf(permissions.unassignableAllows(proposedRoles, policy, overrides));
        Set<String> removedCodes = removed.stream().map(Rule::code).collect(Collectors.toUnmodifiableSet());
        List<Rule> retained = overrides.stream().filter(rule -> !removed.contains(rule)).toList();
        List<Diff> changes = new ArrayList<>();
        List<String> review = new ArrayList<>();
        for (Decision next : view(proposed, policy, retained).permissions()) {
            Decision previous = before.get(next.code());
            if (!previous.equals(next)) {
                changes.add(new Diff(previous, next));
            }
            if (removedCodes.contains(next.code()) || next.reviewRequired()
                    || (next.override() != null && !previous.inheritedFrom().equals(next.inheritedFrom()))) {
                review.add(next.code());
            }
        }
        return new Preview(target.version(), List.copyOf(changes), List.copyOf(review));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OverridePreview previewOverride(UUID userId, Scope scope, String code, Effect effect, String version) {
        if (!Scope.GLOBAL.equals(scope)) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Override preview requires GLOBAL scope with an empty key");
        }
        OverrideContext context = validateOverride(userId, scope, code, effect, version);
        List<Rule> rules = permissions.loadOverrides(userId);
        Decision before = decision(context.target(), context, rules);
        Rule proposed = effect == null ? null : new Rule(code, scope, effect);
        Decision after = permissions.decision(context.target(), scope, context.policy(), context.definition(), proposed);
        return new OverridePreview(context.target().version(), before, after);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public View override(UUID userId, Scope scope, String code, Effect effect, String version, String reason) {
        permissions.lockStaffWrites();
        OverrideContext context = validateOverride(userId, scope, code, effect, version);
        String explanation = StaffDelegation.requireReason(reason);
        List<Rule> previous = permissions.loadOverrides(userId);
        Decision before = decision(context.target(), context, previous);
        if (Objects.equals(before.override(), effect)) {
            return view(context.target(), context.scope(), context.policy(), previous);
        }

        permissions.saveOverride(userId, code, context.scope(), effect);
        Account updated = permissions.requireStaffAccount(userId);
        List<Rule> overrides = permissions.loadOverrides(userId);
        Decision after = decision(updated, context, overrides);
        audit(AuditAction.STAFF_PERMISSION_OVERRIDE_CHANGED, "USER", userId.toString(),
                new Change(context.actorId(), context.scope(), code, before, after, explanation));
        return view(updated, context.scope(), context.policy(), overrides);
    }

    private OverrideContext validateOverride(UUID userId, Scope scope, String code, Effect effect, String version) {
        Account actor = activeActor();
        Account target = permissions.requireStaffAccount(userId);
        RoleName actorRole = requireOtherUser(actor, target);
        Policy policy = permissions.currentPolicy();
        Definition definition = requirePermission(policy, code);
        if (EffectivePermissions.isLoyaltyOperationsPermission(code)
                && (!Scope.GLOBAL.equals(scope) || actorRole != RoleName.SUPER_ADMIN)) {
            throw new AppException(ErrorCode.FORBIDDEN, "Loyalty operations permissions require GLOBAL per-account grant by SUPER_ADMIN");
        }
        if (EffectivePermissions.isFinancePermission(code)
                && (!Scope.GLOBAL.equals(scope) || actorRole != RoleName.SUPER_ADMIN)) {
            throw new AppException(ErrorCode.FORBIDDEN, "Finance permission requires GLOBAL per-account grant by SUPER_ADMIN");
        }
        if (EffectivePermissions.isIndependentRefundPermission(code)
                && (!Scope.GLOBAL.equals(scope) || actorRole != RoleName.SUPER_ADMIN)) {
            throw new AppException(ErrorCode.FORBIDDEN, "Independent refund permission requires GLOBAL per-account grant by SUPER_ADMIN");
        }
        if (EffectivePermissions.isShipmentExceptionPermission(code) && actorRole != RoleName.SUPER_ADMIN) {
            throw new AppException(ErrorCode.FORBIDDEN, "Shipment exception permissions require SUPER_ADMIN per-account grants");
        }
        if ("shipping.policy.read".equals(code)
                && (!Scope.GLOBAL.equals(scope) || actorRole != RoleName.SUPER_ADMIN)) {
            throw new AppException(ErrorCode.FORBIDDEN, "Shipping policy read grants are GLOBAL per-account only by SUPER_ADMIN");
        }
        if (!Scope.GLOBAL.equals(scope)) {
            UUID warehouseId = warehouseKey(scope, definition);
            requireWarehouseScope(actor, actorRole, target, warehouseId);
            scope = Scope.warehouse(warehouseId);
        } else if (actorRole == RoleName.ADMIN && !definition.staffDelegable()) {
            throw new AppException(ErrorCode.FORBIDDEN, "Permission exceeds your delegation scope");
        }
        if (effect == Effect.DENY && code.equals("staff.accounts.write")
                && target.roles().contains(RoleName.SUPER_ADMIN)) {
            throw new AppException(ErrorCode.FORBIDDEN, "SUPER_ADMIN must retain staff account administration");
        }
        if (effect != null && !permissions.canUseScope(target.roles(), scope, definition)) {
            throw new AppException(ErrorCode.FORBIDDEN, "Permission exceeds the target's scope");
        }

        checkVersion(version, target.version());
        return new OverrideContext(actor.id(), target, scope, policy, definition);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RoleGrants getRole(RoleName role) {
        requireSuperAdmin(activeActor());
        requireStaffRoles(Set.of(role));
        return roleView(permissions.currentPolicy(), role);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RoleGrants changeRole(RoleName role, String code, boolean granted, String scope, String version, String reason) {
        permissions.lockStaffWrites();
        Account actor = activeActor();
        requireSuperAdmin(actor);
        requireStaffRoles(Set.of(role));
        if (role == RoleName.SUPER_ADMIN || (granted && actor.roles().contains(role))) {
            throw new AppException(ErrorCode.FORBIDDEN, "The role grant exceeds your delegation scope");
        }
        Policy policy = permissions.currentPolicy();
        Definition definition = requirePermission(policy, code);
        Scope grantScope = switch (scope) {
            case "GLOBAL" -> Scope.GLOBAL;
            case "WAREHOUSE" -> new Scope("WAREHOUSE", "");
            default -> throw new AppException(ErrorCode.BAD_REQUEST, "Unsupported grant scope");
        };
        if (EffectivePermissions.isLoyaltyOperationsPermission(code) && granted) {
            throw new AppException(ErrorCode.FORBIDDEN, "Loyalty operations permissions cannot be granted to roles");
        }
        if (EffectivePermissions.isFinancePermission(code) && granted) {
            throw new AppException(ErrorCode.FORBIDDEN, "Finance permission cannot be granted to roles");
        }
        if (EffectivePermissions.isIndependentRefundPermission(code) && granted) {
            throw new AppException(ErrorCode.FORBIDDEN, "Independent refund permissions cannot be granted to roles");
        }
        if (EffectivePermissions.isShipmentExceptionPermission(code) && granted) {
            throw new AppException(ErrorCode.FORBIDDEN, "Shipment exception permissions cannot be granted to any role");
        }
        if ("shipping.policy.read".equals(code) && granted
                && (role == RoleName.STAFF || !Scope.GLOBAL.equals(grantScope))) {
            throw new AppException(ErrorCode.FORBIDDEN, "Shipping policy read cannot be granted to the STAFF role or a warehouse");
        }
        boolean warehouseOnly = role == RoleName.STAFF && definition.warehouseMinimumRole() == RoleName.STAFF
                && !permissions.canUseScope(Set.of(role), Scope.GLOBAL, definition);
        boolean warehouseGrant = !Scope.GLOBAL.equals(grantScope);
        if (warehouseOnly != warehouseGrant
                || (granted && !permissions.canUseScope(Set.of(role), grantScope, definition))) {
            throw new AppException(ErrorCode.FORBIDDEN, "Permission exceeds the role's scope");
        }

        checkVersion(version, Long.toString(policy.version()));
        String explanation = StaffDelegation.requireReason(reason);
        boolean before = policy.grants().getOrDefault(code, Set.of()).contains(role);
        if (before == granted) {
            return roleView(policy, role);
        }

        permissions.setRoleGrant(role, code, granted);
        audit(AuditAction.STAFF_ROLE_PERMISSION_CHANGED, "ROLE", role.name(),
                new Change(actor.id(), grantScope, code, before, granted, explanation));
        return roleView(permissions.currentPolicy(), role);
    }

    private Account activeActor() {
        return SecurityUtils.getCurrentUsername().flatMap(permissions::activeAccount)
                .filter(account -> account.roles().stream().anyMatch(role -> role != RoleName.CUSTOMER))
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    private RoleName requireOtherUser(Account actor, Account target) {
        RoleName role = StaffDelegation.explicitAdministrativeRole(actor.roles());
        if (actor.id().equals(target.id())) {
            throw new AppException(ErrorCode.FORBIDDEN, "You cannot manage your own permissions");
        }
        StaffDelegation.requireTargetRoles(role, target.roles());
        return role;
    }

    private void requireSuperAdmin(Account actor) {
        if (StaffDelegation.explicitAdministrativeRole(actor.roles()) != RoleName.SUPER_ADMIN) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
    }

    private UUID warehouseKey(Scope scope, Definition definition) {
        if (!"WAREHOUSE".equals(scope.type()) || definition.warehouseMinimumRole() == null || scope.key() == null) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Unsupported permission scope");
        }
        try {
            UUID id = UUID.fromString(scope.key());
            if (!id.toString().equalsIgnoreCase(scope.key())) {
                throw new IllegalArgumentException("Noncanonical warehouse UUID");
            }
            return id;
        } catch (IllegalArgumentException exception) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Invalid warehouse UUID");
        }
    }

    private void requireWarehouseScope(Account actor, RoleName role, Account target, UUID warehouseId) {
        warehouseManagement.requireManagedWarehouse(actor, role, warehouseId);
        if (!target.active() || !Kind.STAFF_ACCESS.accepts(target.roles())
                || !assignments.warehouseIds(target.id(), Kind.STAFF_ACCESS).contains(warehouseId)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
    }

    private static void requireStaffRoles(Set<RoleName> roles) {
        if (roles.isEmpty() || roles.contains(RoleName.CUSTOMER)) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Select one or more staff roles");
        }
    }

    public static void checkVersion(String actual, String expected) {
        if (!Objects.equals(actual, expected)) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }

    private static Definition requirePermission(Policy policy, String code) {
        Definition definition = policy.definitions().get(code);
        if (definition == null) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Unknown permission");
        }
        return definition;
    }

    private Decision decision(Account account, OverrideContext context, List<Rule> rules) {
        Rule matching = rules.stream()
                .filter(rule -> context.scope().equals(rule.scope()) && context.definition().code().equals(rule.code()))
                .findFirst().orElse(null);
        return permissions.decision(account, context.scope(), context.policy(), context.definition(), matching);
    }

    private View view(Account account, Policy policy, List<Rule> rules) {
        return view(account, Scope.GLOBAL, policy, rules);
    }

    private View view(Account account, Scope scope, Policy policy, List<Rule> rules) {
        return new View(account.id(), account.active(), account.roles(), scope, account.version(),
                permissions.decisions(account, scope, policy, rules));
    }

    private RoleGrants roleView(Policy policy, RoleName role) {
        return new RoleGrants(role, Long.toString(policy.version()), policy.definitions().values().stream()
                .sorted(java.util.Comparator.comparing(Definition::code))
                .map(definition -> new RolePermission(definition, policy.grants()
                        .getOrDefault(definition.code(), Set.of()).contains(role))).toList());
    }

    private void audit(AuditAction action, String entityType, String id, Change details) {
        try {
            auditLog.logInTransaction(action, entityType, id, json.writeValueAsString(details));
        } catch (JsonProcessingException exception) {
            throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR, exception);
        }
    }

    public record View(UUID userId, boolean active, Set<RoleName> roles, Scope scope, String version,
                       List<Decision> permissions) {}
    public record Diff(Decision before, Decision after) {}
    public record Preview(String version, List<Diff> changes, List<String> reviewRequired) {}
    public record OverridePreview(String version, Decision before, Decision after) {}
    public record RolePermission(Definition permission, boolean granted) {}
    public record RoleGrants(RoleName role, String version, List<RolePermission> permissions) {}
    private record OverrideContext(UUID actorId, Account target, Scope scope, Policy policy, Definition definition) {}
    private record Change(UUID actorId, Scope scope, String code, Object before, Object after, String reason) {}
}
