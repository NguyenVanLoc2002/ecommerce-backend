package com.locnguyen.ecommerce.domains.admin.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;

import java.util.Set;
import java.util.stream.Stream;

public final class StaffDelegation {

    private StaffDelegation() {}

    public static RoleName explicitAdministrativeRole(Set<RoleName> currentRoles) {
        return Stream.of(RoleName.SUPER_ADMIN, RoleName.ADMIN)
                .filter(currentRoles::contains)
                .filter(role -> SecurityUtils.hasRole(role.name()))
                .findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    public static void requireTargetRoles(RoleName actorRole, Set<RoleName> targetRoles) {
        if (actorRole == RoleName.ADMIN
                && targetRoles.stream().anyMatch(role -> role != RoleName.STAFF && role != RoleName.CUSTOMER)) {
            throw new AppException(ErrorCode.FORBIDDEN, "Roles exceed your delegation scope");
        }
    }

    public static String requireReason(String reason) {
        if (reason == null || reason.isBlank() || reason.strip().length() > 500) {
            throw new AppException(ErrorCode.VALIDATION_ERROR,
                    "A change reason between 1 and 500 characters is required");
        }
        return reason.strip();
    }
}
