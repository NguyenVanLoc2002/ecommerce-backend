package com.locnguyen.ecommerce.integration;

import com.locnguyen.ecommerce.domains.user.entity.User;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.repository.RoleRepository;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;

import java.util.Set;

final class HttpAccountFixture {

    private HttpAccountFixture() {}

    static void ensureAccount(UserRepository users, RoleRepository roles, String email, String roleName) {
        if (users.existsByEmail(email)) {
            return;
        }
        User account = new User();
        account.setEmail(email);
        account.setPasswordHash("!disabled-password-login-for-signed-test-token");
        account.setRoles(roles.findByNameIn(Set.of(RoleName.valueOf(roleName))));
        users.saveAndFlush(account);
    }
}
