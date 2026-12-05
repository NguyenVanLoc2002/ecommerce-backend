package com.locnguyen.ecommerce.domains.storedasset.repository;

import com.locnguyen.ecommerce.domains.storedasset.entity.StoredAsset;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetPurpose;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetState;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface StoredAssetRepository extends JpaRepository<StoredAsset, UUID> {
    @Modifying
    @Query(value = "INSERT INTO stored_asset_quota_locks(actor_id) VALUES (:actorId) ON DUPLICATE KEY UPDATE actor_id = actor_id",
            nativeQuery = true)
    void lockQuota(String actorId);

    // A locking current read sees reservations committed while this transaction waited for the quota row.
    @Query(value = """
            SELECT coalesce(sum(size_bytes), 0) FROM stored_assets
            WHERE owner_id = :owner AND attached_to IS NULL
              AND state IN ('UPLOADING', 'PENDING_SCAN', 'AVAILABLE', 'QUARANTINED')
            FOR UPDATE
            """, nativeQuery = true)
    long reservedBytes(String owner);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<StoredAsset> findByOwnerIdAndPurposeAndSubjectIdAndRequestKey(
            UUID owner, AssetPurpose purpose, UUID subject, UUID key);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM StoredAsset a WHERE a.id = :id")
    Optional<StoredAsset> lock(UUID id);

    @Query("""
            SELECT a FROM StoredAsset a
            WHERE a.purpose = :purpose AND a.attachedTo IN :references AND a.state = :state
              AND (a.expiresAt IS NULL OR a.expiresAt > :now)
            ORDER BY a.displayPosition, a.id
            """)
    List<StoredAsset> activeAttachments(AssetPurpose purpose, Collection<UUID> references, AssetState state, Instant now);

    @Query("""
            SELECT a FROM StoredAsset a
            WHERE a.purpose = :purpose AND a.attachedTo = :reference AND a.state = :state
              AND (:owner IS NULL OR a.ownerId = :owner)
              AND (a.expiresAt IS NULL OR a.expiresAt > :now)
            ORDER BY a.createdAt DESC, a.id DESC
            """)
    Page<StoredAsset> pageAttachments(AssetPurpose purpose, UUID reference, UUID owner, AssetState state,
                                      Instant now, Pageable page);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT a FROM StoredAsset a
            WHERE a.purpose = :purpose AND a.attachedTo = :reference AND a.state = :state
            ORDER BY a.id
            """)
    List<StoredAsset> lockAttachments(AssetPurpose purpose, UUID reference, AssetState state);

    @Query("SELECT a.id FROM StoredAsset a WHERE a.nextScanAt <= :now ORDER BY a.nextScanAt, a.id")
    List<UUID> scansDue(Instant now, Pageable maximum);

    @Query("SELECT a.id FROM StoredAsset a WHERE a.expiresAt <= :now ORDER BY a.expiresAt, a.id")
    List<UUID> expirationsDue(Instant now, Pageable maximum);

    @Query("SELECT a.id FROM StoredAsset a WHERE a.nextDeleteAt <= :now ORDER BY a.nextDeleteAt, a.id")
    List<UUID> deletionsDue(Instant now, Pageable maximum);

    @Query("SELECT a.id FROM StoredAsset a WHERE a.stagingCleanupAt <= :now ORDER BY a.stagingCleanupAt, a.id")
    List<UUID> stagesDue(Instant now, Pageable maximum);
}
