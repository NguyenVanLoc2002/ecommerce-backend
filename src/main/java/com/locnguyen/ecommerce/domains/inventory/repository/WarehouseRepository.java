package com.locnguyen.ecommerce.domains.inventory.repository;

import com.locnguyen.ecommerce.domains.inventory.entity.Warehouse;
import com.locnguyen.ecommerce.domains.inventory.enums.WarehouseStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import java.util.UUID;
public interface WarehouseRepository extends JpaRepository<Warehouse, UUID>,
        JpaSpecificationExecutor<Warehouse> {

    boolean existsByCode(String code);

    Optional<Warehouse> findByCode(String code);

    Optional<Warehouse> findByIdAndDeletedFalse(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Warehouse w where w.id = :id and w.deleted = false")
    Optional<Warehouse> findByIdForUpdate(@Param("id") UUID id);

    @Query(value = """
            SELECT id FROM warehouses FORCE INDEX (PRIMARY)
            WHERE id IN (:ids) AND is_deleted = FALSE ORDER BY id LOCK IN SHARE MODE
            """, nativeQuery = true)
    List<String> lockVisibleCountWarehouses(@Param("ids") List<String> ids);

    @Query("select w.id from Warehouse w where w.id in :ids and w.status = :status and w.deleted = false")
    Set<UUID> findIdsByStatus(@Param("ids") Set<UUID> ids, @Param("status") WarehouseStatus status);

    boolean existsByIdAndDeletedFalse(UUID id);

    List<Warehouse> findByStatusOrderByCreatedAtAsc(WarehouseStatus status);

    List<Warehouse> findByStatusAndDeletedFalseOrderByCreatedAtAsc(WarehouseStatus status);
    interface AssignmentCandidate {
        UUID getId();
        String getName();
    }

    @Query("select w.id as id, w.name as name from Warehouse w where w.status = :status and w.deleted = false order by w.name, w.id")
    List<AssignmentCandidate> findAssignmentCandidates(@Param("status") WarehouseStatus status);

    @Query("select w.id as id, w.name as name from Warehouse w where w.id in :ids and w.status = :status and w.deleted = false order by w.name, w.id")
    List<AssignmentCandidate> findAssignmentCandidatesIn(@Param("ids") Set<UUID> ids,
                                                         @Param("status") WarehouseStatus status);
}
