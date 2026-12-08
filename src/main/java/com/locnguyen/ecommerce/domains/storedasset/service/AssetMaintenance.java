package com.locnguyen.ecommerce.domains.storedasset.service;

import com.locnguyen.ecommerce.domains.storedasset.entity.StoredAsset;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetPurpose;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetState;
import com.locnguyen.ecommerce.domains.storedasset.repository.StoredAssetRepository;
import com.locnguyen.ecommerce.infrastructure.storage.MalwareScanner;
import com.locnguyen.ecommerce.infrastructure.storage.PrivateObjectStorage;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.PostConstruct;
import com.locnguyen.ecommerce.common.config.PrivateAssetWorkers;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ExecutorService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.storage.private-assets", name = "enabled", havingValue = "true")
class AssetMaintenance {
    private static final Duration SCAN_LEASE = Duration.ofMinutes(3);
    private static final Duration DELETE_RETRY = Duration.ofMinutes(2);
    private static final PageRequest CLEANUP_BATCH = PageRequest.of(0, 20);
    private static final PrivateFileFormat.Metadata EMPTY = new PrivateFileFormat.Metadata(null, null, null);
    // A slow local attempt can outlive its database lease. Keep overlapping polls
    // from starting that same work twice inside this replica.
    private final Set<UUID> scanning = ConcurrentHashMap.newKeySet();
    private final StoredAssetRepository assets;
    private final PrivateObjectStorage storage;
    private final MalwareScanner scanner;
    private final TransactionTemplate transactions;
    private final ReviewVideoPosters posters;
    private final PrivateAssetWorkers limits;
    private Semaphore scanSlots;
    private Semaphore cleanupSlots;
    private Semaphore posterSlots;
    private ExecutorService workers;

    @PostConstruct
    void start() {
        scanSlots = new Semaphore(limits.scan());
        cleanupSlots = new Semaphore(limits.cleanup());
        posterSlots = new Semaphore(limits.poster());
        workers = Executors.newFixedThreadPool(limits.scan() + limits.cleanup() + limits.poster());
    }

    private record Scan(UUID assetId, UUID claim, AssetPurpose purpose, String key, String etag,
                        long size, String sha256) {}

    @Scheduled(fixedDelayString = "${app.storage.private-assets.scan-delay-ms:10000}")
    void pollScans() { enqueue(scanSlots, this::scanNext); }

    @Scheduled(fixedDelayString = "${app.storage.private-assets.cleanup-delay-ms:60000}")
    void pollCleanup() { enqueue(cleanupSlots, this::cleanup); }

    @Scheduled(fixedDelayString = "${app.storage.private-assets.scan-delay-ms:10000}")
    void pollPosters() { enqueue(posterSlots, posters::generateNext); }

    private void enqueue(Semaphore slots, Runnable job) {
        if (workers.isShutdown() || !slots.tryAcquire()) return;
        try {
            workers.execute(() -> {
                try {
                    job.run();
                } catch (RuntimeException e) {
                    log.warn("Private asset worker interrupted type={}", e.getClass().getSimpleName());
                } finally {
                    slots.release();
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            slots.release();
        }
    }

    void scanNext() {
        int remaining = 4;
        for (UUID id : assets.scansDue(Instant.now(), PageRequest.of(0, remaining + scanning.size()))) {
            if (!scanning.add(id)) continue;
            try {
                var job = transactions.execute(transaction -> assets.lock(id).map(this::claim).orElse(null));
                if (job != null) scan(job);
            } finally {
                scanning.remove(id);
            }
            if (--remaining == 0) break;
        }
    }

    private Scan claim(StoredAsset asset) {
        Instant now = Instant.now();
        if (!due(asset.getNextScanAt(), now) || asset.getState() != AssetState.PENDING_SCAN) return null;
        if (due(asset.getScanDeadline(), now)) {
            quarantine(asset, now, "scan-deadline");
            return null;
        }
        var claim = asset.claimScan(now, SCAN_LEASE);
        return new Scan(asset.getId(), claim, asset.getPurpose(), asset.getObjectKey(),
                asset.getObjectEtag(), asset.getSizeBytes(), asset.getSha256());
    }

    private void scan(Scan job) {
        Path file = null;
        try {
            file = Files.createTempFile("private-asset-", ".scan");
            verifyAndStage(job, file);
            PrivateFileFormat.Metadata metadata = PrivateFileFormat.inspect(file, job.purpose());
            try (var input = Files.newInputStream(file)) {
                switch (scanner.scan(input)) {
                    case CLEAN -> finishScan(job, metadata, null);
                    case INFECTED -> finishScan(job, EMPTY, "malware-detected");
                    case UNSCANNABLE -> finishScan(job, EMPTY, "scan-incomplete");
                }
            }
        } catch (PrivateFileFormat.InvalidFormat e) {
            finishScan(job, EMPTY, "content-or-checksum-invalid");
        } catch (IOException | RuntimeException e) {
            retryScan(job);
        } finally {
            if (file != null) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException e) {
                    log.warn("Private scan temporary-file cleanup failed assetId={}", job.assetId());
                }
            }
        }
    }

    private void verifyAndStage(Scan job, Path target) throws IOException, PrivateFileFormat.InvalidFormat {
        var digest = sha256();
        long total = 0;
        var buffer = new byte[64 * 1024];
        try (var input = storage.read(job.key(), job.etag(), null); var output = Files.newOutputStream(target)) {
            int count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > job.size()) throw new PrivateFileFormat.InvalidFormat();
                digest.update(buffer, 0, count);
                output.write(buffer, 0, count);
            }
        }
        if (total != job.size() || !HexFormat.of().formatHex(digest.digest()).equals(job.sha256())) {
            throw new PrivateFileFormat.InvalidFormat();
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private void finishScan(Scan job, PrivateFileFormat.Metadata metadata, String quarantineReason) {
        transactions.executeWithoutResult(transaction -> assets.lock(job.assetId()).filter(a -> owns(a, job)).ifPresent(asset -> {
            var now = Instant.now();
            if (due(asset.getScanDeadline(), now)) {
                quarantine(asset, now, "scan-deadline");
            } else if (quarantineReason != null) {
                quarantine(asset, now, quarantineReason);
            } else {
                asset.finishScan(AssetState.AVAILABLE, now, metadata.width(), metadata.height(), metadata.durationMillis());
                log.info("Private asset scan passed assetId={} attempts={}", asset.getId(), asset.getScanAttempts());
            }
        }));
    }

    private void retryScan(Scan job) {
        transactions.executeWithoutResult(transaction -> assets.lock(job.assetId()).filter(a -> owns(a, job)).ifPresent(asset -> {
            var now = Instant.now();
            if (due(asset.getScanDeadline(), now)) {
                quarantine(asset, now, "scan-deadline");
                return;
            }
            long delay = 15L << Math.min(6, asset.getScanAttempts() - 1);
            var next = now.plusSeconds(delay);
            asset.retryScan(next.isBefore(asset.getScanDeadline()) ? next : asset.getScanDeadline());
            log.warn("Private asset scan will retry assetId={} attempts={}", asset.getId(), asset.getScanAttempts());
        }));
    }

    private static boolean owns(StoredAsset asset, Scan job) {
        return asset.getState() == AssetState.PENDING_SCAN && job.claim().equals(asset.getScanClaim());
    }

    private static void quarantine(StoredAsset asset, Instant now, String reason) {
        asset.finishScan(AssetState.QUARANTINED, now, null, null, null);
        log.warn("Private asset quarantined assetId={} reason={}", asset.getId(), reason);
    }

    void cleanup() {
        for (UUID id : assets.expirationsDue(Instant.now(), CLEANUP_BATCH)) {
            transactions.executeWithoutResult(transaction -> assets.lock(id).ifPresent(asset -> {
                if (asset.expired(Instant.now())) asset.retire(Instant.now());
            }));
        }
        for (UUID id : assets.deletionsDue(Instant.now(), CLEANUP_BATCH)) {
            transactions.executeWithoutResult(transaction -> assets.lock(id).ifPresent(this::delete));
        }
        for (UUID id : assets.stagesDue(Instant.now(), CLEANUP_BATCH)) {
            transactions.executeWithoutResult(transaction -> assets.lock(id).ifPresent(this::deleteStage));
        }
    }

    private void delete(StoredAsset asset) {
        if (!due(asset.getNextDeleteAt(), Instant.now()) || asset.getState() != AssetState.DELETE_PENDING) return;
        try {
            if (asset.multipart()) {
                storage.abortUploads(asset.getObjectKey());
            } else {
                storage.delete(asset.stagingKey());
            }
            storage.delete(asset.getObjectKey());
            if (asset.getPurpose() == AssetPurpose.REVIEW_VIDEO) storage.delete(asset.posterKey());
            asset.deleted();
            log.info("Private asset storage removed assetId={}", asset.getId());
        } catch (RuntimeException e) {
            asset.retryDelete(Instant.now().plus(DELETE_RETRY));
            log.warn("Private asset storage cleanup will retry assetId={}", asset.getId());
        }
    }

    private void deleteStage(StoredAsset asset) {
        if (!due(asset.getStagingCleanupAt(), Instant.now())) return;
        try {
            storage.delete(asset.stagingKey());
            asset.retryStageCleanup(null);
        } catch (RuntimeException e) {
            asset.retryStageCleanup(Instant.now().plus(DELETE_RETRY));
            log.warn("Private staging cleanup will retry assetId={}", asset.getId());
        }
    }

    private static boolean due(Instant time, Instant now) { return time != null && !time.isAfter(now); }

    @PreDestroy
    void stop() { workers.shutdownNow(); }
}
