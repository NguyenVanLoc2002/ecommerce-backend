package com.locnguyen.ecommerce.domains.admin.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.admin.dto.CreateUserRequest;
import com.locnguyen.ecommerce.domains.admin.dto.UpdateUserRequest;
import com.locnguyen.ecommerce.domains.admin.service.AdminUserService;
import com.locnguyen.ecommerce.domains.auditlog.enums.AuditAction;
import com.locnguyen.ecommerce.domains.auditlog.service.AuditLogService;
import com.locnguyen.ecommerce.domains.auth.dto.UserResponse;
import com.locnguyen.ecommerce.domains.auth.mapper.UserMapper;
import com.locnguyen.ecommerce.domains.user.dto.AdminUserFilter;
import com.locnguyen.ecommerce.domains.user.entity.Role;
import com.locnguyen.ecommerce.domains.user.entity.User;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.enums.UserStatus;
import com.locnguyen.ecommerce.domains.user.repository.RoleRepository;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import com.locnguyen.ecommerce.domains.user.specification.UserSpecification;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
public class AdminUserServiceImpl implements AdminUserService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final UserMapper userMapper;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public UserResponse createUser(CreateUserRequest request) {
        rejectCustomerRole(request.getRoles());
        requireAtLeastOneSystemRole(request.getRoles());

        Actor actor = lockAndLoadActor();
        requireDelegation(actor, request.getRoles());
        requireReason(request.getReason());

        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmail(email)) {
            throw new AppException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }
        if (request.getPhoneNumber() != null
                && userRepository.existsByPhoneNumber(request.getPhoneNumber())) {
            throw new AppException(ErrorCode.PHONE_ALREADY_EXISTS);
        }

        Set<Role> resolvedRoles = resolveRoles(request.getRoles());

        User user = new User();
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        user.setFirstName(request.getFirstName().trim());
        user.setLastName(request.getLastName() != null ? request.getLastName().trim() : null);
        user.setPhoneNumber(request.getPhoneNumber());
        user.setStatus(UserStatus.ACTIVE);
        user.setRoles(resolvedRoles);

        user = userRepository.save(user);

        audit(AuditAction.USER_CREATED, actor, user, null, request.getReason());

        return userMapper.toUserResponse(user);
    }

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<UserResponse> getUsers(AdminUserFilter filter, Pageable pageable) {
        if (filter != null && filter.getRole() == RoleName.CUSTOMER) {
            throw new AppException(ErrorCode.BAD_REQUEST,
                    "CUSTOMER role is not supported here — use /api/v1/admin/customers");
        }
        return PagedResponse.of(
                userRepository.findAll(UserSpecification.withFilter(filter), pageable)
                        .map(userMapper::toUserResponse)
        );
    }

    @Override
    @Transactional(readOnly = true)
    public UserResponse getUserById(UUID id) {
        return userMapper.toUserResponse(findSystemUserOrThrow(id));
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public UserResponse updateUser(UUID id, UpdateUserRequest request) {
        Actor actor = lockAndLoadActor();
        User user = findSystemUserOrThrow(id);
        AccountState before = accountState(user);

        Set<RoleName> existingRoles = roleNames(user.getRoles());
        Set<RoleName> requestedRoles = request.getRoles();
        if (requestedRoles != null) {
            rejectCustomerRole(requestedRoles);
            requireAtLeastOneSystemRole(requestedRoles);
        }
        Set<RoleName> nextRoles = requestedRoles == null ? existingRoles : requestedRoles;
        UserStatus nextStatus = request.getStatus() == null ? user.getStatus() : request.getStatus();
        boolean rolesChanged = !existingRoles.equals(nextRoles);
        boolean statusChanged = user.getStatus() != nextStatus;

        if (actor.id().equals(id)) {
            if (rolesChanged || statusChanged) {
                throw new AppException(ErrorCode.FORBIDDEN, "You cannot change your own roles or status");
            }
        } else {
            requireDelegation(actor, existingRoles);
            requireDelegation(actor, nextRoles);
        }
        if (rolesChanged || statusChanged) {
            guardLastSuperAdmin(user, nextRoles, nextStatus);
            requireReason(request.getReason());
        }

        if (request.getFirstName() != null) {
            user.setFirstName(request.getFirstName().trim());
        }
        if (request.getLastName() != null) {
            user.setLastName(request.getLastName().trim());
        }
        if (request.getPhoneNumber() != null) {
            String newPhone = request.getPhoneNumber().trim();
            if (!newPhone.equals(user.getPhoneNumber())
                    && userRepository.existsByPhoneNumber(newPhone)) {
                throw new AppException(ErrorCode.PHONE_ALREADY_EXISTS);
            }
            user.setPhoneNumber(newPhone);
        }
        if (rolesChanged) {
            user.setRoles(resolveRoles(nextRoles));
        }
        if (statusChanged) {
            user.setStatus(nextStatus);
        }

        user = userRepository.save(user);
        audit(AuditAction.USER_UPDATED, actor, user, before,
                rolesChanged || statusChanged ? request.getReason() : null);
        return userMapper.toUserResponse(user);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteUser(UUID id, String reason) {
        Actor actor = lockAndLoadActor();
        User user = findSystemUserOrThrow(id);
        if (actor.id().equals(id)) {
            throw new AppException(ErrorCode.FORBIDDEN, "You cannot delete your own account");
        }

        Set<RoleName> roles = roleNames(user.getRoles());
        requireDelegation(actor, roles);
        guardLastSuperAdmin(user, roles, UserStatus.INACTIVE);
        requireReason(reason);
        AccountState before = accountState(user);

        user.setStatus(UserStatus.INACTIVE);
        user.softDelete(actor.email());
        userRepository.save(user);
        audit(AuditAction.USER_DISABLED, actor, user, before, reason);
    }

    private Actor lockAndLoadActor() {
        String username = SecurityUtils.getCurrentUsername()
                .filter(name -> SecurityUtils.hasAnyRole("ADMIN", "SUPER_ADMIN"))
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));

        // One database row serializes staff writes across application instances.
        // Acquire it before reading the actor, target or active-admin count.
        roleRepository.lockByName(RoleName.SUPER_ADMIN)
                .orElseThrow(() -> new AppException(ErrorCode.INTERNAL_SERVER_ERROR, "SUPER_ADMIN role is missing"));

        User user = userRepository.findByEmailAndDeletedFalse(username)
                .filter(candidate -> candidate.getStatus() == UserStatus.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        Set<RoleName> persistedRoles = roleNames(user.getRoles());
        RoleName actorRole = Stream.of(RoleName.SUPER_ADMIN, RoleName.ADMIN)
                .filter(persistedRoles::contains)
                .filter(role -> SecurityUtils.hasRole(role.name()))
                .findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        return new Actor(user.getId(), user.getEmail(), actorRole);
    }

    private void requireDelegation(Actor actor, Set<RoleName> roles) {
        if (actor.role() == RoleName.ADMIN
                && roles.stream().anyMatch(role -> role != RoleName.STAFF && role != RoleName.CUSTOMER)) {
            throw new AppException(ErrorCode.FORBIDDEN, "Roles exceed your delegation scope");
        }
    }

    private void requireReason(String reason) {
        if (reason == null || reason.isBlank() || reason.strip().length() > 500) {
            throw new AppException(ErrorCode.VALIDATION_ERROR,
                    "A change reason between 1 and 500 characters is required");
        }
    }

    private AccountState accountState(User user) {
        return new AccountState(roleNames(user.getRoles()).stream().sorted().toList(),
                user.getStatus(), user.isDeleted());
    }

    private void audit(AuditAction action, Actor actor, User target, AccountState before, String reason) {
        try {
            String details = objectMapper.writeValueAsString(
                    new AccountChange(actor.id(), before, accountState(target), reason == null ? null : reason.strip()));
            auditLogService.logInTransaction(action, "USER", target.getId().toString(), details);
        } catch (JsonProcessingException exception) {
            throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR, exception);
        }
    }

    private record Actor(UUID id, String email, RoleName role) {}

    private record AccountState(List<RoleName> roles, UserStatus status, boolean deleted) {}

    private record AccountChange(UUID actorId, AccountState before, AccountState after, String reason) {}

    private User findSystemUserOrThrow(UUID id) {
        User user = userRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (!user.hasSystemRole()) {
            throw new AppException(ErrorCode.USER_NOT_FOUND);
        }
        return user;
    }

    private void rejectCustomerRole(Set<RoleName> roles) {
        if (roles != null && roles.contains(RoleName.CUSTOMER)) {
            throw new AppException(ErrorCode.BAD_REQUEST,
                    "CUSTOMER role cannot be assigned via /api/v1/admin/users — " +
                            "customer accounts are created via /auth/register");
        }
    }

    private void requireAtLeastOneSystemRole(Set<RoleName> roles) {
        if (roles == null || roles.isEmpty()
                || roles.stream().anyMatch(role -> !UserSpecification.SYSTEM_ROLES.contains(role))) {
            throw new AppException(ErrorCode.VALIDATION_ERROR,
                    "Provide one or more system roles (STAFF, ADMIN, SUPER_ADMIN)");
        }
    }

    private Set<Role> resolveRoles(Set<RoleName> requestedRoles) {
        Set<Role> resolved = roleRepository.findByNameIn(requestedRoles);
        if (resolved.size() != requestedRoles.size()) {
            Set<RoleName> foundNames = resolved.stream()
                    .map(Role::getName)
                    .collect(Collectors.toSet());
            Set<RoleName> missing = requestedRoles.stream()
                    .filter(name -> !foundNames.contains(name))
                    .collect(Collectors.toSet());
            throw new AppException(ErrorCode.BAD_REQUEST,
                    "Unknown roles: " + missing + " — check Flyway seed data");
        }
        return resolved;
    }

    private Set<RoleName> roleNames(Set<Role> roles) {
        return roles.stream().map(Role::getName).collect(Collectors.toSet());
    }

    private void guardLastSuperAdmin(User affected, Set<RoleName> nextRoles, UserStatus nextStatus) {
        boolean currentlyActive = affected.getStatus() == UserStatus.ACTIVE
                && roleNames(affected.getRoles()).contains(RoleName.SUPER_ADMIN);
        boolean remainsActive = nextStatus == UserStatus.ACTIVE && nextRoles.contains(RoleName.SUPER_ADMIN);
        if (currentlyActive && !remainsActive && userRepository.countActiveByRoleName(RoleName.SUPER_ADMIN) <= 1) {
            throw new AppException(ErrorCode.FORBIDDEN, "Cannot remove the last active SUPER_ADMIN");
        }
    }
}
