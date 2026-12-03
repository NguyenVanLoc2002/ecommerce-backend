package com.locnguyen.ecommerce.domains.user.permission.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.repository.RoleRepository;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.*;
import com.locnguyen.ecommerce.domains.user.permission.repository.StaffPermissionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.ConcurrentLruCache;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class EffectivePermissions {

    private final StaffPermissionRepository repository;
    private final RoleRepository roles;
    private final ConcurrentLruCache<Account, Set<String>> cachedGlobalAccess =
            new ConcurrentLruCache<>(2048, this::loadGlobalAccess);
    private volatile Policy cachedPolicy;

    public Optional<Access> authenticate(String email, List<String> signedRoles) {
        return repository.accountByEmail(email).filter(Account::active)
                .flatMap(account -> access(account, signedRoles));
    }

    private Optional<Access> access(Account account, List<String> signedRoles) {
        Set<String> tokenRoles = account.roles().stream().map(Enum::name).filter(signedRoles::contains)
                .collect(Collectors.toUnmodifiableSet());
        boolean staffSession = account.roles().stream().anyMatch(EffectivePermissions::isStaffRole)
                && signedRoles.stream().anyMatch(role -> role.equals("STAFF") || role.equals("ADMIN") || role.equals("SUPER_ADMIN"));
        if (!staffSession) {
            return tokenRoles.isEmpty() ? Optional.empty() : Optional.of(new Access(tokenRoles, false, Set.of()));
        }
        return Optional.of(new Access(tokenRoles, true, cachedGlobalAccess.get(account)));
    }

    public boolean hasCurrentGlobalPermission(UUID userId, String code) {
        return repository.accountById(userId).filter(Account::active)
                .map(account -> cachedGlobalAccess.get(account).contains(code))
                .orElse(false);
    }

    private Set<String> loadGlobalAccess(Account account) {
        return decisions(account, Scope.GLOBAL, policyAt(account.policyVersion()), loadOverrides(account.id())).stream()
                .filter(Decision::allowed).map(Decision::code).collect(Collectors.toUnmodifiableSet());
    }

    private Policy policyAt(long version) {
        Policy snapshot = cachedPolicy;
        if (snapshot != null && snapshot.version() == version) {
            return snapshot;
        }
        snapshot = repository.policy();
        cachedPolicy = snapshot;
        return snapshot;
    }

    public Account requireStaffAccount(UUID id) {
        return repository.accountById(id).filter(account -> account.roles().stream().anyMatch(EffectivePermissions::isStaffRole))
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
    }

    public Optional<Account> activeAccount(String email) {
        return repository.accountByEmail(email).filter(Account::active);
    }

    public void lockStaffWrites() {
        roles.lockByName(RoleName.SUPER_ADMIN)
                .orElseThrow(() -> new AppException(ErrorCode.INTERNAL_SERVER_ERROR, "SUPER_ADMIN role is missing"));
    }

    public Policy currentPolicy() {
        return repository.policy();
    }

    public List<Rule> loadOverrides(UUID id) {
        return repository.overrides(id);
    }

    public List<Decision> decisions(Account account, Scope scope, Policy policy, List<Rule> overrides) {
        Map<String, Rule> matching = overrides.stream().filter(rule -> scope.equals(rule.scope()))
                .collect(Collectors.toMap(Rule::code, rule -> rule));
        return policy.definitions().values().stream().sorted(java.util.Comparator.comparing(Definition::code))
                .map(definition -> decide(account, scope, definition, policy.grants().getOrDefault(definition.code(), Set.of()),
                        matching.get(definition.code()))).toList();
    }

    public boolean canUseScope(Set<RoleName> roles, Scope scope, Definition definition) {
        return Scope.GLOBAL.equals(scope) && switch (definition.minimumRole()) {
            case STAFF -> roles.stream().anyMatch(EffectivePermissions::isStaffRole);
            case ADMIN -> roles.contains(RoleName.ADMIN) || roles.contains(RoleName.SUPER_ADMIN);
            case SUPER_ADMIN -> roles.contains(RoleName.SUPER_ADMIN);
            case CUSTOMER -> false;
        };
    }

    private Decision decide(Account account, Scope scope, Definition definition, Set<RoleName> grants, Rule override) {
        List<RoleName> inherited = account.roles().stream().filter(grants::contains).sorted().toList();
        Effect effect = override == null ? null : override.effect();
        boolean eligible = canUseScope(account.roles(), scope, definition);
        Source source;
        if (!account.active()) {
            source = Source.INACTIVE;
        } else if (!Scope.GLOBAL.equals(scope)) {
            source = Source.OUTSIDE_SCOPE;
        } else if (!eligible) {
            source = Source.ROLE_LIMIT;
        } else if (effect == Effect.DENY) {
            source = Source.DENY;
        } else if (effect == Effect.ALLOW) {
            source = Source.ALLOW;
        } else {
            source = inherited.isEmpty() ? Source.DEFAULT_DENY : Source.ROLE;
        }
        boolean allowed = source == Source.ROLE || source == Source.ALLOW;
        return new Decision(definition.code(), allowed, source, inherited, effect, override != null && !eligible);
    }

    public void saveOverride(UUID id, String code, Scope scope, Effect effect) {
        if (effect == null) {
            repository.deleteOverride(id, code, scope);
        } else {
            repository.setOverride(id, new Rule(code, scope, effect));
        }
        repository.bumpAccountVersion(id);
    }

    public void setRoleGrant(RoleName role, String code, boolean granted) {
        repository.setRoleGrant(role, code, granted);
    }

    public List<Rule> roleChanged(UUID id, Set<RoleName> nextRoles) {
        List<Rule> revoked = unassignableAllows(nextRoles, currentPolicy(), loadOverrides(id));
        if (!revoked.isEmpty()) {
            repository.deleteGlobalOverrides(id, revoked.stream().map(Rule::code).toList());
        }
        accountChanged(id);
        return revoked;
    }

    public List<Rule> unassignableAllows(Set<RoleName> roles, Policy policy, List<Rule> overrides) {
        return overrides.stream()
                .filter(rule -> rule.effect() == Effect.ALLOW && Scope.GLOBAL.equals(rule.scope()))
                .filter(rule -> !canUseScope(roles, rule.scope(), policy.definitions().get(rule.code())))
                .toList();
    }

    public void accountChanged(UUID id) {
        repository.bumpAccountVersion(id);
    }

    private static boolean isStaffRole(RoleName role) {
        return role != RoleName.CUSTOMER;
    }
}
