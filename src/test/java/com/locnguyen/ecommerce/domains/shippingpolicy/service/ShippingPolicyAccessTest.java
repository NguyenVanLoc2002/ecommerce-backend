package com.locnguyen.ecommerce.domains.shippingpolicy.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.domains.user.entity.Role;
import com.locnguyen.ecommerce.domains.user.entity.User;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.enums.UserStatus;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import com.locnguyen.ecommerce.domains.user.service.AdminActorLookup;
import com.locnguyen.ecommerce.domains.user.permission.service.EffectivePermissions;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Account;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ShippingPolicyAccessTest {
    private final UUID id = UUID.randomUUID();
    private final UserRepository users = mock(UserRepository.class);
    private final User user = mock(User.class);
    private final EffectivePermissions permissions = mock(EffectivePermissions.class);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void onlyExplicitlyGrantedActiveAdminsCanEditOrPublish() {
        var access = new ShippingPolicyAccess(new ShippingPolicyAccess.Settings(true, Set.of(id), Set.of()), new AdminActorLookup(users), permissions);
        var role = mock(Role.class);
        when(role.getName()).thenReturn(RoleName.ADMIN);
        when(users.findByEmailAndDeletedFalse("test@example.invalid")).thenReturn(Optional.of(user));
        when(user.getStatus()).thenReturn(UserStatus.ACTIVE);
        when(user.getRoles()).thenReturn(Set.of(role));
        when(user.getId()).thenReturn(id);
        when(permissions.activeAccount("test@example.invalid")).thenReturn(Optional.of(new Account(id, true, Set.of(RoleName.ADMIN), 0, 0)));
        when(permissions.hasCurrentGlobalPermission(id, "shipping.policy.read")).thenReturn(true);
        when(permissions.hasCurrentGlobalPermission(id, "shipping.policy.write")).thenReturn(true);
        authenticate("staff-session", "permission:shipping.policy.read", "permission:shipping.policy.write");

        assertThat(access.requireEdit()).isEqualTo(id);
        assertThat(access.capabilities().canPublish()).isFalse();
        assertThatThrownBy(access::requirePublish).isInstanceOf(AppException.class);

        authenticate("ROLE_CUSTOMER");
        assertThatThrownBy(access::requireEdit).isInstanceOf(AppException.class);
        authenticate("staff-session", "permission:shipping.policy.write");
        when(user.getStatus()).thenReturn(UserStatus.LOCKED);
        assertThatThrownBy(access::requireEdit).isInstanceOf(AppException.class);
    }

    @Test
    void staffReadIsEffectivePermissionNotAllowlistAndWriteRemainsDenied() {
        var access = new ShippingPolicyAccess(new ShippingPolicyAccess.Settings(true, Set.of(id), Set.of(id)),
                new AdminActorLookup(users), permissions);
        when(permissions.activeAccount("test@example.invalid")).thenReturn(Optional.of(new Account(id, true, Set.of(RoleName.STAFF), 0, 0)));
        when(permissions.hasCurrentGlobalPermission(id, "shipping.policy.read")).thenReturn(true);
        authenticate("staff-session", "permission:shipping.policy.read");
        assertThat(access.requireRead()).isEqualTo(id);
        var capabilities = access.capabilities();
        assertThat(capabilities.canRead()).isTrue();
        assertThat(capabilities.canEdit()).isFalse();
        assertThat(capabilities.canPublish()).isFalse();
        assertThatThrownBy(access::requireEdit).isInstanceOf(AppException.class);
        when(permissions.hasCurrentGlobalPermission(id, "shipping.policy.read")).thenReturn(false);
        assertThatThrownBy(access::requireRead).isInstanceOf(AppException.class);
    }

    private static void authenticate(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "test@example.invalid", null, java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList()));
    }
}
