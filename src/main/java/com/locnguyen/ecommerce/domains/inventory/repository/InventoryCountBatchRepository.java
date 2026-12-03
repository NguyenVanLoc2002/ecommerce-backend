package com.locnguyen.ecommerce.domains.inventory.repository;

import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Status;
import com.locnguyen.ecommerce.domains.inventory.entity.InventoryCountBatch;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface InventoryCountBatchRepository extends JpaRepository<InventoryCountBatch, UUID> {

    @Modifying
    @Query(value = """
            INSERT INTO inventory_count_batches (id, owner_id, preview_token, upload_hash, status, updated_at)
            VALUES (:id, :owner, :token, :hash, 'QUEUED', UTC_TIMESTAMP(6))
            ON DUPLICATE KEY UPDATE id = id
            """, nativeQuery = true)
    void claim(String id, String owner, String token, String hash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM InventoryCountBatch b WHERE b.id = :id")
    Optional<InventoryCountBatch> lock(UUID id);

    Optional<InventoryCountBatch> findByIdAndOwnerId(UUID id, UUID ownerId);

    interface JobStatus {
        UUID getId();
        UUID getPreviewToken();
        Status getStatus();
        String getSummary();
    }

    @Query("""
            SELECT b.id AS id, b.previewToken AS previewToken, b.status AS status, b.summary AS summary
            FROM InventoryCountBatch b WHERE b.id = :id AND b.ownerId = :owner
            """)
    Optional<JobStatus> findJob(UUID id, UUID owner);

    @Query("SELECT b.id FROM InventoryCountBatch b WHERE b.status = :status ORDER BY b.updatedAt, b.id")
    List<UUID> findJobs(Status status, Pageable limit);
}
