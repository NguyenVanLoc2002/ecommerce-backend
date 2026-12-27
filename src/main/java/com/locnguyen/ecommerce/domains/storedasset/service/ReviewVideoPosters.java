package com.locnguyen.ecommerce.domains.storedasset.service;

import com.locnguyen.ecommerce.domains.storedasset.entity.StoredAsset;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetPurpose;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetState;
import com.locnguyen.ecommerce.domains.storedasset.repository.StoredAssetRepository;
import com.locnguyen.ecommerce.infrastructure.storage.PrivateObjectStorage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.storage.private-assets", name = "enabled", havingValue = "true")
class ReviewVideoPosters {
    private static final Duration LEASE = Duration.ofMinutes(3);
    private static final int MAX_ATTEMPTS = 3;
    // A slow local attempt can outlive its database lease. Keep overlapping polls
    // from starting that same work twice inside this replica.
    private final Set<UUID> generating = ConcurrentHashMap.newKeySet();
    private final StoredAssetRepository assets;
    private final PrivateObjectStorage storage;
    private final TransactionTemplate transactions;

    private record Job(UUID id, String key, String etag, long size, int attempt) {}

    void generateNext() {
        int remaining = 2;
        for (UUID id : assets.postersDue(AssetPurpose.REVIEW_VIDEO, AssetState.AVAILABLE,
                Instant.now(), PageRequest.of(0, remaining + generating.size()))) {
            if (!generating.add(id)) continue;
            try {
                Job job = transactions.execute(status -> assets.lock(id).map(this::claim).orElse(null));
                if (job != null) generate(job);
            } finally {
                generating.remove(id);
            }
            if (--remaining == 0) break;
        }
    }

    private Job claim(StoredAsset asset) {
        Instant now = Instant.now();
        if (!eligible(asset, now) || asset.getNextPosterAt().isAfter(now)) return null;
        if (asset.getPosterAttempts() >= MAX_ATTEMPTS) {
            asset.retryPoster(null);
            return null;
        }
        asset.claimPoster(now.plus(LEASE));
        return new Job(asset.getId(), asset.getObjectKey(), asset.getObjectEtag(), asset.getSizeBytes(),
                asset.getPosterAttempts());
    }

    private void generate(Job job) {
        Path source = null;
        try {
            source = Files.createTempFile("review-video-", ".mp4");
            try (var input = storage.read(job.key(), job.etag(), null); var output = Files.newOutputStream(source)) {
                var buffer = new byte[64 * 1024];
                long total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (total > job.size()) throw new IOException("Video size mismatch");
                    output.write(buffer, 0, count);
                }
                if (total != job.size()) throw new IOException("Video size mismatch");
            }
            byte[] jpeg = ReviewPosterFrame.extract(source);
            // Holding the asset row lock prevents a stale worker from recreating a retired poster.
            transactions.executeWithoutResult(status -> assets.lock(job.id()).filter(asset -> owns(asset, job))
                    .ifPresent(asset -> {
                        storage.put(asset.posterKey(), "image/jpeg", jpeg);
                        asset.finishPoster(jpeg.length);
                    }));
        } catch (IOException | RuntimeException e) {
            transactions.executeWithoutResult(status -> assets.lock(job.id()).filter(asset -> owns(asset, job))
                    .ifPresent(asset -> asset.retryPoster(job.attempt() >= MAX_ATTEMPTS ? null : Instant.now().plus(LEASE))));
            log.warn("Review video poster generation unsuccessful assetId={} attempt={} type={}",
                    job.id(), job.attempt(), e.getClass().getSimpleName());
        } finally {
            if (source != null) {
                try {
                    Files.deleteIfExists(source);
                } catch (IOException e) {
                    log.warn("Review video poster source cleanup unsuccessful assetId={}", job.id());
                }
            }
        }
    }

    private static boolean eligible(StoredAsset asset, Instant now) {
        return asset.getPurpose() == AssetPurpose.REVIEW_VIDEO && asset.getState() == AssetState.AVAILABLE
                && !asset.expired(now) && asset.getNextPosterAt() != null;
    }

    private static boolean owns(StoredAsset asset, Job job) {
        return eligible(asset, Instant.now()) && asset.getPosterAttempts() == job.attempt();
    }
}
