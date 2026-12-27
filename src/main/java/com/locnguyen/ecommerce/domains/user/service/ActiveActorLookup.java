package com.locnguyen.ecommerce.domains.user.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.user.enums.UserStatus;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ActiveActorLookup {
    private final UserRepository users;

    @Transactional(readOnly = true)
    public Actor current() {
        String email = SecurityUtils.getCurrentUsername()
                .orElseThrow(() -> new AppException(ErrorCode.UNAUTHORIZED));
        return users.findByEmailAndDeletedFalse(email)
                .filter(user -> user.getStatus() == UserStatus.ACTIVE)
                .map(user -> new Actor(user.getId(), user.getRoles().stream()
                        .map(role -> role.getName().name())
                        .filter(SecurityUtils::hasRole)
                        .collect(Collectors.toUnmodifiableSet())))
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    public record Actor(UUID id, Set<String> roles) {}
}
