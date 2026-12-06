package com.locnguyen.ecommerce.domains.storedasset.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetDownload;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetMetadata;
import com.locnguyen.ecommerce.domains.storedasset.entity.StoredAsset;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetPurpose;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetScope;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetState;
import com.locnguyen.ecommerce.domains.storedasset.repository.StoredAssetRepository;
import com.locnguyen.ecommerce.infrastructure.storage.PrivateObjectStorage;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AssetAttachments {
    private final StoredAssetRepository assets;
    private final ObjectProvider<PrivateObjectStorage> storage;

    @Transactional(propagation = Propagation.MANDATORY)
    public void attach(AssetScope scope, UUID target, List<UUID> ids, int firstPosition) {
        if (ids.isEmpty()) return;
        requireConfigured();
        if (new HashSet<>(ids).size() != ids.size()) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Asset IDs must be distinct");
        }
        var locked = new HashMap<UUID, StoredAsset>();
        ids.stream().sorted().forEach(id -> locked.put(id, staged(scope, id)));
        for (int i = 0; i < ids.size(); i++) locked.get(ids.get(i)).attach(target, firstPosition + i);
        log.info("Private assets attached purpose={} reference={} actorId={} count={}",
                scope.purpose(), target, scope.actorId(), ids.size());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AssetMetadata attachDocument(AssetScope scope, UUID id, UUID replaced) {
        requireConfigured();
        // The owning return row serializes its attachments. Lock asset rows in ID order.
        UUID target = scope.subjectId();
        if (id.equals(replaced)) throw new AppException(ErrorCode.BAD_REQUEST, "Replacement IDs must differ");
        var ids = replaced == null ? List.of(id) : java.util.stream.Stream.of(id, replaced).sorted().toList();
        var locked = new HashMap<UUID, StoredAsset>();
        for (UUID key : ids) locked.put(key, assets.lock(key).orElseThrow(AssetAttachments::notFound));
        var asset = locked.get(id);
        requireOwner(asset, scope);
        if (target.equals(asset.getAttachedTo()) && asset.getState() == AssetState.AVAILABLE) {
            if (!Objects.equals(replaced, asset.getReplacesAssetId())) {
                throw new AppException(ErrorCode.PRIVATE_ASSET_CONFLICT, "Document is already attached with a different replacement");
            }
            requireAvailable(asset);
            return asset.metadata();
        }
        requireStaged(asset);
        if (replaced != null) {
            var prior = locked.get(replaced);
            requireAttached(prior, scope.purpose(), target);
            if (!scope.administrator() && !prior.getOwnerId().equals(scope.actorId())) throw notFound();
            prior.retire(Instant.now());
        }
        asset.attachDocument(target, replaced);
        log.info("Private document attached assetId={} replacedId={} reference={} actorId={}",
                id, replaced, target, scope.actorId());
        return asset.metadata();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteDocument(AssetScope scope, UUID id) {
        var asset = assets.lock(id).orElseThrow(AssetAttachments::notFound);
        if (!scope.administrator() && !asset.getOwnerId().equals(scope.actorId())) throw notFound();
        requireReference(asset, scope.purpose(), scope.subjectId());
        if (asset.getState() == AssetState.DELETE_PENDING || asset.getState() == AssetState.DELETED) return;
        requireAvailable(asset);
        asset.retire(Instant.now());
        log.info("Private document removed assetId={} actorId={}", id, scope.actorId());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void expireAttachments(AssetPurpose purpose, UUID reference, Instant deadline) {
        assets.lockAttachments(purpose, reference, AssetState.AVAILABLE).forEach(asset -> asset.retainUntil(deadline));
    }

    public Map<UUID, List<AssetMetadata>> list(AssetPurpose purpose, Collection<UUID> references) {
        if (references.isEmpty() || storage.getIfAvailable() == null) return Map.of();
        return assets.activeAttachments(purpose, references, AssetState.AVAILABLE, Instant.now()).stream()
                .collect(Collectors.groupingBy(StoredAsset::getAttachedTo,
                        Collectors.mapping(StoredAsset::metadata, Collectors.toList())));
    }

    public Page<AssetMetadata> page(AssetScope scope, Pageable pageable) {
        if (storage.getIfAvailable() == null) return Page.empty(pageable);
        return assets.pageAttachments(scope.purpose(), scope.subjectId(), scope.administrator() ? null : scope.actorId(),
                AssetState.AVAILABLE, Instant.now(), pageable)
                .map(StoredAsset::metadata);
    }

    public AssetDownload download(AssetPurpose purpose, UUID reference, UUID id, String audience) {
        return download(purpose, reference, id, audience, null);
    }

    public AssetDownload download(AssetScope scope, UUID id) {
        return download(scope.purpose(), scope.subjectId(), id, scope.administrator() ? "staff" : "owner",
                scope.administrator() ? null : scope.actorId());
    }

    public AssetDownload downloadReviewPoster(UUID reviewId, UUID id) {
        var adapter = storage.getIfAvailable();
        if (adapter == null) throw notFound();
        var asset = assets.findById(id).orElseThrow(AssetAttachments::notFound);
        requireAttached(asset, AssetPurpose.REVIEW_VIDEO, reviewId);
        Integer size = asset.getPosterSizeBytes();
        if (size == null) throw notFound();
        var metadata = new AssetMetadata(id, "review-poster.jpg", "image/jpeg", size,
                asset.getDisplayPosition(), null, null, null, true);
        return new AssetDownload(metadata, range -> adapter.read(asset.posterKey(), null, range));
    }

    private AssetDownload download(AssetPurpose purpose, UUID reference, UUID id, String audience, UUID owner) {
        var adapter = storage.getIfAvailable();
        if (adapter == null) throw notFound();
        var asset = assets.findById(id).filter(value -> owner == null || owner.equals(value.getOwnerId()))
                .orElseThrow(AssetAttachments::notFound);
        requireAttached(asset, purpose, reference);
        return new AssetDownload(asset.metadata(), range -> {
            var stream = adapter.read(asset.getObjectKey(), asset.getObjectEtag(), range);
            log.info("Private asset read authorized assetId={} reference={} purpose={} audience={}",
                    id, reference, purpose, audience);
            return stream;
        });
    }

    private StoredAsset staged(AssetScope scope, UUID id) {
        var asset = assets.lock(id).orElseThrow(AssetAttachments::notFound);
        requireOwner(asset, scope);
        requireStaged(asset);
        return asset;
    }

    private void requireConfigured() {
        if (storage.getIfAvailable() == null) throw new AppException(ErrorCode.STORAGE_CONFIGURATION_INVALID);
    }

    private static void requireOwner(StoredAsset asset, AssetScope scope) {
        if (!scope.actorId().equals(asset.getOwnerId()) || scope.purpose() != asset.getPurpose()
                || !scope.subjectId().equals(asset.getSubjectId())) throw notFound();
    }

    private static void requireStaged(StoredAsset asset) {
        if (asset.getState() != AssetState.AVAILABLE || asset.getAttachedTo() != null || asset.expired(Instant.now())) {
            throw new AppException(ErrorCode.STORAGE_ASSET_NOT_VERIFIED);
        }
    }

    private static void requireAttached(StoredAsset asset, AssetPurpose purpose, UUID reference) {
        requireReference(asset, purpose, reference);
        requireAvailable(asset);
    }

    private static void requireReference(StoredAsset asset, AssetPurpose purpose, UUID reference) {
        if (asset.getPurpose() != purpose || !reference.equals(asset.getAttachedTo())) throw notFound();
    }

    private static void requireAvailable(StoredAsset asset) {
        if (asset.getState() != AssetState.AVAILABLE || asset.expired(Instant.now())) throw notFound();
    }

    private static AppException notFound() { return new AppException(ErrorCode.STORAGE_OBJECT_NOT_FOUND); }
}
