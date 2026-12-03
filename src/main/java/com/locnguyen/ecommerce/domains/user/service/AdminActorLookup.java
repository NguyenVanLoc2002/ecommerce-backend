package com.locnguyen.ecommerce.domains.user.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.user.entity.User;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.enums.UserStatus;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AdminActorLookup {
    private final UserRepository users;

    public UUID requireActiveAdmin() {
        if (!SecurityUtils.hasAnyRole("ADMIN", "SUPER_ADMIN")) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return SecurityUtils.getCurrentUsername().flatMap(users::findByEmailAndDeletedFalse)
                .filter(this::isActiveAdmin)
                .map(User::getId)
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }
    public boolean isActiveAdmin(UUID id) {
        return users.countByIdStatusAndRoles(id, UserStatus.ACTIVE, Set.of(RoleName.ADMIN, RoleName.SUPER_ADMIN)) > 0;
    }

    private boolean isActiveAdmin(User user) {
        return user.getStatus() == UserStatus.ACTIVE && user.getRoles().stream().anyMatch(role ->
                role.getName() == RoleName.ADMIN || role.getName() == RoleName.SUPER_ADMIN);
    }
}
