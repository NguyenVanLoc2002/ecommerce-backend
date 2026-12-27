package com.locnguyen.ecommerce.domains.inventory.entity;

import com.locnguyen.ecommerce.domains.inventory.count.CountImport.Status;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "inventory_count_batches")
@Getter
@NoArgsConstructor
public class InventoryCountBatch {

    @Id
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;

    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID ownerId;

    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID previewToken;

    @Column(length = 64)
    @JdbcTypeCode(SqlTypes.CHAR)
    private String uploadHash;

    @Enumerated(EnumType.STRING)
    private Status status;

    @Column(columnDefinition = "LONGBLOB")
    private byte[] staging;

    @Column(columnDefinition = "LONGBLOB")
    private byte[] result;

    @Column(columnDefinition = "TEXT")
    private String summary;

    private LocalDateTime updatedAt;

    public void stage(UUID token, String hash, byte[] payload) {
        previewToken = token;
        uploadHash = hash;
        status = Status.QUEUED;
        staging = payload;
        result = null;
        summary = null;
        updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public void finish(Status nextStatus, byte[] payload, String resultSummary) {
        status = nextStatus;
        staging = null;
        result = payload;
        summary = resultSummary;
        updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }
}
