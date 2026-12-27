package com.locnguyen.ecommerce.domains.storedasset.entity;

import com.locnguyen.ecommerce.domains.storedasset.dto.AssetMetadata;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetUploadRequest;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetPurpose;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetState;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetVisibility;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "stored_assets")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StoredAsset {
    @Id
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID id;
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID ownerId;
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID subjectId;
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID requestKey;
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID attachedTo;
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID replacesAssetId;
    @Enumerated(EnumType.STRING)
    private AssetPurpose purpose;
    @Enumerated(EnumType.STRING)
    private AssetVisibility visibility;
    @Enumerated(EnumType.STRING)
    private AssetState state;
    private String objectKey;
    private String filename;
    private String contentType;
    private long sizeBytes;
    @Column(length = 64)
    @JdbcTypeCode(SqlTypes.CHAR)
    private String sha256;
    private String objectEtag;
    @Column(columnDefinition = "TEXT")
    private String multipartId;
    private int partSize;
    private Integer displayPosition;
    private Integer videoWidth;
    private Integer videoHeight;
    private Long durationMillis;
    private Instant createdAt;
    private Instant expiresAt;
    private Instant lastSignatureExpiresAt;
    private Instant stagingCleanupAt;
    private Instant scanDeadline;
    private Instant nextScanAt;
    @JdbcTypeCode(SqlTypes.CHAR)
    private UUID scanClaim;
    private int scanAttempts;
    private Instant nextDeleteAt;
    private Integer posterSizeBytes;
    private Instant nextPosterAt;
    private int posterAttempts;

    public StoredAsset(UUID owner, AssetPurpose purpose, UUID subject, AssetUploadRequest request,
                       int partSize, Instant now) {
        id = UUID.randomUUID();
        ownerId = owner;
        subjectId = subject;
        requestKey = request.requestKey();
        this.purpose = purpose;
        visibility = purpose.visibility();
        state = AssetState.UPLOADING;
        objectKey = "private/assets/" + id;
        filename = request.filename();
        contentType = purpose.contentType();
        sizeBytes = request.sizeBytes();
        sha256 = request.sha256();
        this.partSize = partSize;
        createdAt = now;
        expiresAt = now.plus(Duration.ofHours(24));
    }

    public boolean multipart() { return partSize > 0; }
    public String stagingKey() { return "private/staging/" + id; }
    public String posterKey() { return "private/posters/" + id + ".jpg"; }
    public int partCount() { return multipart() ? (int) ((sizeBytes + partSize - 1) / partSize) : 1; }
    public long partLength(int n) { return multipart() ? Math.min(partSize, sizeBytes - (n - 1L) * partSize) : sizeBytes; }
    public boolean expired(Instant now) { return expiresAt != null && !expiresAt.isAfter(now); }

    public boolean sameUpload(AssetUploadRequest request) {
        return filename.equals(request.filename()) && contentType.equals(request.contentType())
                && sizeBytes == request.sizeBytes() && sha256.equals(request.sha256());
    }

    public void rememberMultipart(String uploadId) { multipartId = uploadId; }

    public void signedUntil(Instant until) {
        if (lastSignatureExpiresAt == null || lastSignatureExpiresAt.isBefore(until)) lastSignatureExpiresAt = until;
    }

    public void completed(String etag, Instant now) {
        objectEtag = etag;
        multipartId = null;
        state = AssetState.PENDING_SCAN;
        nextScanAt = now;
        scanDeadline = now.plus(Duration.ofHours(24));
        expiresAt = null;
        if (multipart()) {
            lastSignatureExpiresAt = null;
        } else {
            stagingCleanupAt = cleanupAfterSignatures(now);
        }
    }

    public UUID claimScan(Instant now, Duration lease) {
        scanClaim = UUID.randomUUID();
        scanAttempts++;
        nextScanAt = now.plus(lease);
        return scanClaim;
    }

    public void finishScan(AssetState outcome, Instant now, Integer width, Integer height, Long duration) {
        state = outcome;
        scanClaim = null;
        nextScanAt = null;
        expiresAt = now.plus(outcome == AssetState.AVAILABLE ? Duration.ofHours(24) : Duration.ofDays(7));
        videoWidth = width;
        videoHeight = height;
        durationMillis = duration;
        if (outcome == AssetState.AVAILABLE && purpose == AssetPurpose.REVIEW_VIDEO) nextPosterAt = now;
    }

    public void claimPoster(Instant next) {
        posterAttempts++;
        nextPosterAt = next;
    }

    public void finishPoster(int size) {
        posterSizeBytes = size;
        nextPosterAt = null;
    }

    public void retryPoster(Instant next) { nextPosterAt = next; }

    public void retryScan(Instant next) {
        scanClaim = null;
        nextScanAt = next;
    }

    public void attach(UUID target, int position) {
        attachedTo = target;
        displayPosition = position;
        expiresAt = null;
    }

    public void attachDocument(UUID target, UUID replaces) {
        attach(target, 0);
        replacesAssetId = replaces;
    }

    public void retainUntil(Instant deadline) {
        if (expiresAt == null || expiresAt.isAfter(deadline)) expiresAt = deadline;
    }

    public void retire(Instant now) {
        state = AssetState.DELETE_PENDING;
        expiresAt = null;
        nextScanAt = null;
        scanClaim = null;
        nextPosterAt = null;
        nextDeleteAt = cleanupAfterSignatures(now);
    }

    public void deleted() {
        state = AssetState.DELETED;
        nextDeleteAt = null;
        stagingCleanupAt = null;
        multipartId = null;
        filename = "";
        sha256 = "";
        objectEtag = null;
        videoWidth = null;
        videoHeight = null;
        durationMillis = null;
        posterSizeBytes = null;
    }

    public void retryDelete(Instant at) { nextDeleteAt = at; }
    public void retryStageCleanup(Instant at) { stagingCleanupAt = at; }

    public AssetMetadata metadata() {
        return new AssetMetadata(id, filename, contentType, sizeBytes,
                displayPosition == null ? 0 : displayPosition, videoWidth, videoHeight, durationMillis,
                posterSizeBytes != null);
    }

    private Instant cleanupAfterSignatures(Instant now) {
        return lastSignatureExpiresAt != null && lastSignatureExpiresAt.isAfter(now)
                ? lastSignatureExpiresAt.plusSeconds(30) : now;
    }
}
