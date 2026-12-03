package com.locnguyen.ecommerce.domains.user.repository;

import com.locnguyen.ecommerce.domains.user.entity.User;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User, UUID>, JpaSpecificationExecutor<User> {

    Optional<User> findByEmail(String email);

    Optional<User> findByEmailAndDeletedFalse(String email);

    Optional<User> findByIdAndDeletedFalse(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.email = :email and u.deleted = false")
    Optional<User> findCurrentUserForEmailVerification(@Param("email") String email);

    // Login telemetry does not change the account snapshot used by Quick Edit.
    @Modifying
    @Query("""
            update User u set u.lastLoginAt = :time
            where u.id = :id and u.deleted = false
              and u.status = com.locnguyen.ecommerce.domains.user.enums.UserStatus.ACTIVE
            """)
    int recordSuccessfulLogin(@Param("id") UUID id, @Param("time") LocalDateTime time);

    boolean existsByEmail(String email);

    boolean existsByPhoneNumber(String phoneNumber);

    @Query("""
            select count(u) from User u join u.roles r
            where u.id = :id and u.deleted = false and u.status = :status and r.name in :roles
            """)
    long countByIdStatusAndRoles(@Param("id") UUID id,
                                 @Param("status") com.locnguyen.ecommerce.domains.user.enums.UserStatus status,
                                 @Param("roles") java.util.Set<RoleName> roles);

    /**
     * Count active (non-deleted) users that have the given role assigned.
     * Used to guard the "last SUPER_ADMIN" safety rule.
     */
    @Query("""
            select count(u) from User u join u.roles r
            where r.name = :roleName
              and u.deleted = false
              and u.status = com.locnguyen.ecommerce.domains.user.enums.UserStatus.ACTIVE
            """)
    long countActiveByRoleName(@Param("roleName") RoleName roleName);
}
