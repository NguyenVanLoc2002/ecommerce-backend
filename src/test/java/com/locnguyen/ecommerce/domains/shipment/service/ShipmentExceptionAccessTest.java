package com.locnguyen.ecommerce.domains.shipment.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Account;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Definition;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Effect;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Policy;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Rule;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Scope;
import com.locnguyen.ecommerce.domains.user.permission.WarehouseAssignment.Kind;
import com.locnguyen.ecommerce.domains.user.permission.repository.StaffPermissionRepository;
import com.locnguyen.ecommerce.domains.user.permission.service.EffectivePermissions;
import com.locnguyen.ecommerce.domains.user.permission.service.WarehouseAssignments;
import com.locnguyen.ecommerce.domains.user.repository.RoleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShipmentExceptionAccessTest {

    private static final String READ = ShipmentExceptionAccess.READ;
    private final UUID actor = UUID.randomUUID();
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final StaffPermissionRepository repository = mock(StaffPermissionRepository.class);
    private final EffectivePermissions permissions = new EffectivePermissions(repository, mock(RoleRepository.class));
    private final WarehouseAssignments assignments = mock(WarehouseAssignments.class);
    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final ShipmentExceptionAccess access = new ShipmentExceptionAccess(permissions, assignments, jdbc);
    private final Definition definition = new Definition(READ, RoleName.ADMIN, false, RoleName.STAFF);

    @AfterEach
    void resetAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void roleGrantCannotAuthorizeAnyAccountWithoutExplicitOverride() {
        Policy malformed = new Policy(1, Map.of(READ, definition), Map.of(READ,
                Set.of(RoleName.STAFF, RoleName.ADMIN, RoleName.SUPER_ADMIN)));
        for (RoleName role : List.of(RoleName.ADMIN, RoleName.SUPER_ADMIN)) {
            Account account = new Account(actor, true, Set.of(role), 1, 1);
            assertThat(permissions.decision(account, Scope.GLOBAL, malformed, definition, null).allowed()).isFalse();
            assertThat(permissions.decision(account, Scope.GLOBAL, malformed, definition,
                    new Rule(READ, Scope.GLOBAL, Effect.ALLOW)).allowed()).isTrue();
        }
        Account staff = new Account(actor, true, Set.of(RoleName.STAFF), 1, 1);
        assertThat(permissions.decision(staff, Scope.warehouse(first), malformed, definition, null).allowed()).isFalse();
        assertThat(permissions.decision(staff, Scope.GLOBAL, malformed, definition,
                new Rule(READ, Scope.GLOBAL, Effect.ALLOW)).allowed()).isFalse();
        Account mixed = new Account(actor, true, Set.of(RoleName.ADMIN, RoleName.CUSTOMER), 1, 1);
        assertThat(permissions.decision(mixed, Scope.GLOBAL, malformed, definition,
                new Rule(READ, Scope.GLOBAL, Effect.ALLOW)).allowed()).isFalse();
        assertThatThrownBy(() -> permissions.setRoleGrant(RoleName.ADMIN, READ, true))
                .isInstanceOf(AppException.class);
    }

    @Test
    void warehouseRightsMustCoverEveryProvenScopeAndRevocationIsReadAgain() {
        Account staff = new Account(actor, true, Set.of(RoleName.STAFF), 1, 1);
        when(repository.accountByEmail("staff@example.test")).thenReturn(Optional.of(staff));
        when(repository.policy()).thenReturn(new Policy(1, Map.of(READ, definition), Map.of()));
        when(assignments.warehouseIds(actor, Kind.STAFF_ACCESS)).thenReturn(Set.of(first, second));
        when(jdbc.queryForList(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.<String, Object>anyMap(),
                org.mockito.ArgumentMatchers.eq(String.class))).thenReturn(List.of(first.toString(), second.toString()));
        Rule a = new Rule(READ, Scope.warehouse(first), Effect.ALLOW);
        Rule b = new Rule(READ, Scope.warehouse(second), Effect.ALLOW);
        when(repository.overrides(actor)).thenReturn(List.of(a, b));
        signIn("staff@example.test", "STAFF");
        assertThat(access.current(READ).covers(true, Set.of(first, second))).isTrue();
        assertThat(access.current(READ).covers(true, Set.of())).isFalse();
        assertThat(access.current(READ).covers(false, Set.of(first))).isFalse();
        when(repository.overrides(actor)).thenReturn(List.of(a));
        assertThat(access.current(READ).covers(true, Set.of(first, second))).isFalse();
        assertThat(access.current(READ).covers(true, Set.of(first))).isTrue();
        when(assignments.warehouseIds(actor, Kind.STAFF_ACCESS)).thenReturn(Set.of(second));
        when(jdbc.queryForList(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.<String, Object>anyMap(),
                org.mockito.ArgumentMatchers.eq(String.class))).thenReturn(List.of(second.toString()));
        assertThat(access.currentOptional(READ)).isEmpty();
    }

    @Test
    void administrativeCapabilityRequiresCurrentSignedRoleAndExplicitAllow() {
        Account admin = new Account(actor, true, Set.of(RoleName.ADMIN), 1, 1);
        when(repository.accountByEmail("admin@example.test")).thenReturn(Optional.of(admin));
        when(repository.policy()).thenReturn(new Policy(1, Map.of(READ, definition), Map.of()));
        when(repository.overrides(actor)).thenReturn(List.of(new Rule(READ, Scope.GLOBAL, Effect.ALLOW)));
        signIn("admin@example.test", "STAFF");
        assertThat(access.currentOptional(READ)).isEmpty();
        signIn("admin@example.test", "ADMIN");
        assertThat(access.current(READ).covers(false, Set.of())).isTrue();
        when(repository.overrides(actor)).thenReturn(List.of(new Rule(READ, Scope.GLOBAL, Effect.DENY)));
        assertThat(access.currentOptional(READ)).isEmpty();
    }

    @Test
    void intersectionCanNeverBroadenEitherRequiredPermission() {
        var read = new ShipmentExceptionAccess.Access(actor, false, Set.of(first, second));
        var manage = new ShipmentExceptionAccess.Access(actor, false, Set.of(second));
        var global = new ShipmentExceptionAccess.Access(actor, true, Set.of());
        assertThat(read.intersect(manage).covers(true, Set.of(first, second))).isFalse();
        assertThat(read.intersect(manage).covers(true, Set.of(second))).isTrue();
        assertThat(global.intersect(manage)).isEqualTo(manage);
        assertThatThrownBy(() -> read.intersect(new ShipmentExceptionAccess.Access(UUID.randomUUID(), true, Set.of())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void signIn(String email, String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(email, null,
                List.of(new SimpleGrantedAuthority("staff-session"), new SimpleGrantedAuthority("ROLE_" + role))));
    }
}
