package com.locnguyen.ecommerce.domains.customer.repository;

import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface CustomerRepository
        extends JpaRepository<Customer, UUID>, JpaSpecificationExecutor<Customer> {

    @Override
    @EntityGraph(attributePaths = {
            "user.email", "user.firstName", "user.lastName", "user.phoneNumber", "user.status"
    })
    Page<Customer> findAll(Specification<Customer> specification, Pageable pageable);

    Optional<Customer> findByUserId(UUID userId);

    Optional<Customer> findByUserIdAndDeletedFalse(UUID userId);

    Optional<Customer> findByIdAndDeletedFalse(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Customer c where c.id = :id and c.deleted = false")
    Optional<Customer> findActiveProfileForUpdate(@Param("id") UUID id);

    boolean existsByIdAndDeletedFalse(UUID id);

    List<Customer> findAllByDeletedFalse();

    List<Customer> findByIdInAndDeletedFalse(List<UUID> ids);
}
