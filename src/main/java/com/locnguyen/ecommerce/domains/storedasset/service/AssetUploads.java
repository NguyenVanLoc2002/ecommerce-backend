package com.locnguyen.ecommerce.domains.storedasset.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetUploadRequest;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetUploadResponse;
import com.locnguyen.ecommerce.domains.storedasset.dto.CompleteAssetUploadRequest;
import com.locnguyen.ecommerce.domains.storedasset.entity.StoredAsset;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetScope;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetState;
import com.locnguyen.ecommerce.domains.storedasset.repository.StoredAssetRepository;
import com.locnguyen.ecommerce.infrastructure.storage.PrivateObjectStorage;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
@RequiredArgsConstructor
public class AssetUploads {
    private static final long MIB = 1024 * 1024L;
    private static final long MULTIPART_THRESHOLD = 16 * MIB;
    private static final int PART_BYTES = 8 * 1024 * 1024;
    private static final Duration SIGNATURE_TTL = Duration.ofMinutes(5);
    private final StoredAssetRepository assets;
    private final ObjectProvider<PrivateObjectStorage> storageProvider;
    private final TransactionTemplate transactions;

    public AssetUploadResponse begin(AssetScope scope, AssetUploadRequest request, Runnable authorize) {
        storage();
        validate(scope, request);
        UUID assetId = transactions.execute(transaction -> {
            authorize.run();
            assets.lockQuota(scope.actorId().toString());
            var previous = assets.findByOwnerIdAndPurposeAndSubjectIdAndRequestKey(
                    scope.actorId(), scope.purpose(), scope.subjectId(), request.requestKey());
            if (previous.isPresent()) {
                if (previous.get().getState() != AssetState.DELETED && !previous.get().sameUpload(request)) {
                    throw new AppException(ErrorCode.PRIVATE_ASSET_CONFLICT, "Upload key was already used with different metadata");
                }
                return previous.get().getId();
            }
            int partSize = request.sizeBytes() >= MULTIPART_THRESHOLD ? PART_BYTES : 0;
            validateQuota(scope, request.sizeBytes(), partSize == 0);
            var asset = new StoredAsset(scope.actorId(), scope.purpose(), scope.subjectId(), request,
                    partSize, Instant.now());
            assets.save(asset);
            log.info("Private asset reserved assetId={} actorId={} purpose={}", asset.getId(), scope.actorId(), scope.purpose());
            return asset.getId();
        });
        return status(scope, assetId);
    }

    private void validateQuota(AssetScope scope, long bytes, boolean singlePut) {
        var usage = assets.quotaUsage(scope.actorId().toString());
        long openBytes = (scope.administrator() ? 2048 : 512) * MIB;
        long physicalBytes = bytes * (singlePut ? 2 : 1);
        if (usage.getReservedBytes() > openBytes - bytes) {
            throw new AppException(ErrorCode.PRIVATE_ASSET_QUOTA_EXCEEDED, "Unattached upload byte quota exceeded");
        }
        if (usage.getUnattachedCount() >= (scope.administrator() ? 128 : 32)) {
            throw new AppException(ErrorCode.PRIVATE_ASSET_QUOTA_EXCEEDED, "Unattached upload session limit exceeded");
        }
        if (usage.getPhysicalBytes() > 4 * openBytes - physicalBytes
                || usage.getRetainedCount() >= (scope.administrator() ? 4096 : 1024)) {
            throw new AppException(ErrorCode.PRIVATE_ASSET_QUOTA_EXCEEDED, "Retained asset storage limit exceeded");
        }
    }

    public AssetUploadResponse status(AssetScope scope, UUID id) {
        var storage = storage();
        var asset = assets.findById(id).filter(a -> matches(a, scope)).orElseThrow(AssetUploads::notFound);
        List<PrivateObjectStorage.Part> parts = List.of();
        if (asset.getState() == AssetState.UPLOADING && !asset.expired(Instant.now()) && asset.getMultipartId() != null) {
            // Complete can invalidate the provider upload between this read and ListParts.
            try {
                parts = storage.parts(asset.getObjectKey(), asset.getMultipartId());
            } catch (AppException error) {
                asset = assets.findById(id).filter(a -> matches(a, scope)).orElseThrow(AssetUploads::notFound);
                if (asset.getState() == AssetState.UPLOADING && storage.head(asset.getObjectKey()).isEmpty()) throw error;
            }
        }
        return response(asset, parts);
    }

    public AssetUploadResponse.Target sign(AssetScope scope, UUID id, int partNumber, Runnable authorize) {
        var storage = storage();
        return transactions.execute(transaction -> {
            authorize.run();
            var asset = locked(scope, id);
            var now = Instant.now();
            requireUploadable(asset, now);
            if (partNumber < 1 || partNumber > asset.partCount()) {
                throw new AppException(ErrorCode.BAD_REQUEST, "Invalid upload part number");
            }
            if (asset.multipart() && asset.getMultipartId() == null) {
                // A previous attempt may have created a provider session before committing its ID.
                storage.abortUploads(asset.getObjectKey());
                asset.rememberMultipart(storage.initMultipart(asset.getObjectKey(), asset.getContentType()));
            }
            var ttl = Duration.between(now, asset.getExpiresAt());
            ttl = ttl.compareTo(SIGNATURE_TTL) < 0 ? ttl : SIGNATURE_TTL;
            if (ttl.toSeconds() < 1) throw new AppException(ErrorCode.PRIVATE_ASSET_CONFLICT, "Upload has expired");
            // If the SDK takes time signing, leave a margin for cleanup and URL expiry.
            var expires = now.plus(ttl);
            long length = asset.partLength(partNumber);
            String url = asset.multipart()
                    ? storage.presignPart(asset.getObjectKey(), asset.getMultipartId(), partNumber, length, ttl)
                    : storage.presignUpload(asset.stagingKey(), asset.getContentType(), length, ttl);
            asset.signedUntil(expires);
            return new AssetUploadResponse.Target(url, expires, length, asset.multipart() ? null : asset.getContentType());
        });
    }

    public AssetUploadResponse complete(AssetScope scope, UUID id, CompleteAssetUploadRequest request, Runnable authorize) {
        var storage = storage();
        return transactions.execute(transaction -> {
            authorize.run();
            var asset = locked(scope, id);
            var now = Instant.now();
            if (asset.getState() == AssetState.PENDING_SCAN || asset.getState() == AssetState.AVAILABLE
                    || asset.getState() == AssetState.QUARANTINED) return response(asset, List.of());
            requireUploadable(asset, now);
            var head = storage.head(asset.getObjectKey());
            if (head.isEmpty()) {
                if (asset.multipart()) {
                    if (asset.getMultipartId() == null) throw new AppException(ErrorCode.STORAGE_ASSET_NOT_VERIFIED);
                    var uploaded = storage.parts(asset.getObjectKey(), asset.getMultipartId());
                    storage.completeMultipart(asset.getObjectKey(), asset.getMultipartId(), verifiedParts(asset, request, uploaded));
                } else {
                    var staged = verifyHead(asset, storage.head(asset.stagingKey()).orElseThrow(AssetUploads::notFound));
                    storage.seal(asset.stagingKey(), staged.etag(), asset.getContentType(), asset.getObjectKey());
                }
                head = storage.head(asset.getObjectKey());
            }
            var sealed = verifyHead(asset, head.orElseThrow(AssetUploads::notFound));
            asset.completed(sealed.etag(), Instant.now());
            log.info("Private asset queued for scan assetId={} actorId={}", id, scope.actorId());
            return response(asset, List.of());
        });
    }

    public void abort(AssetScope scope, UUID id) {
        storage();
        transactions.executeWithoutResult(transaction -> {
            var asset = locked(scope, id);
            if (asset.getAttachedTo() != null) throw new AppException(ErrorCode.PRIVATE_ASSET_CONFLICT);
            if (asset.getState() == AssetState.DELETED || asset.getState() == AssetState.DELETE_PENDING) return;
            asset.retire(Instant.now());
            log.info("Private upload aborted assetId={} actorId={}", id, scope.actorId());
        });
    }

    private PrivateObjectStorage storage() {
        var storage = storageProvider.getIfAvailable();
        if (storage == null) throw new AppException(ErrorCode.STORAGE_CONFIGURATION_INVALID);
        return storage;
    }

    private StoredAsset locked(AssetScope scope, UUID id) {
        return assets.lock(id).filter(asset -> matches(asset, scope)).orElseThrow(AssetUploads::notFound);
    }

    private static boolean matches(StoredAsset asset, AssetScope scope) {
        return asset.getOwnerId().equals(scope.actorId()) && asset.getPurpose() == scope.purpose()
                && asset.getSubjectId().equals(scope.subjectId());
    }

    private static void validate(AssetScope scope, AssetUploadRequest request) {
        String filename = request.filename();
        if (request.sizeBytes() <= 0 || request.sizeBytes() > scope.purpose().maxBytes()
                || !scope.purpose().contentType().equals(request.contentType())
                || filename == null || filename.length() > 180 || !filename.equals(filename.strip())
                || !filename.toLowerCase(Locale.ROOT).endsWith(scope.purpose().extension())
                || filename.length() <= scope.purpose().extension().length()
                || filename.codePoints().anyMatch(c -> Character.isISOControl(c)
                        || Character.getType(c) == Character.FORMAT || c == '/' || c == '\\')
                || request.sha256() == null || !request.sha256().matches("[0-9a-f]{64}")) {
            throw new AppException(ErrorCode.STORAGE_METADATA_MISMATCH, "File does not match the allowed type, size or checksum");
        }
    }

    private static void requireUploadable(StoredAsset asset, Instant now) {
        if (asset.getState() != AssetState.UPLOADING || asset.expired(now)) {
            throw new AppException(ErrorCode.PRIVATE_ASSET_CONFLICT, "Upload is closed or expired");
        }
    }

    private static PrivateObjectStorage.Head verifyHead(StoredAsset asset, PrivateObjectStorage.Head head) {
        if (head.size() != asset.getSizeBytes() || !asset.getContentType().equals(head.contentType())
                || head.etag() == null || head.etag().isBlank()) {
            throw new AppException(ErrorCode.STORAGE_METADATA_MISMATCH);
        }
        return head;
    }

    private static List<PrivateObjectStorage.Part> verifiedParts(StoredAsset asset, CompleteAssetUploadRequest request,
                                                                 List<PrivateObjectStorage.Part> uploaded) {
        if (request == null || request.parts() == null || request.parts().size() != asset.partCount()) {
            throw new AppException(ErrorCode.STORAGE_ASSET_NOT_VERIFIED, "A complete multipart manifest is required");
        }
        var manifest = new HashMap<Integer, String>();
        for (var part : request.parts()) {
            if (part.number() < 1 || part.number() > asset.partCount()
                    || manifest.putIfAbsent(part.number(), normalizedEtag(part.etag())) != null) {
                throw new AppException(ErrorCode.STORAGE_METADATA_MISMATCH, "Invalid multipart manifest");
            }
        }
        var verified = new ArrayList<PrivateObjectStorage.Part>();
        for (int n = 1; n <= asset.partCount(); n++) {
            int number = n;
            String tag = manifest.get(number);
            long size = asset.partLength(number);
            verified.add(uploaded.stream().filter(p -> p.number() == number && p.size() == size
                            && p.etag() != null && normalizedEtag(p.etag()).equals(tag))
                    .findFirst().orElseThrow(() -> new AppException(ErrorCode.STORAGE_ASSET_NOT_VERIFIED,
                            "A part in the manifest is missing or has different metadata")));
        }
        return verified;
    }

    private static String normalizedEtag(String tag) {
        if (tag.length() >= 2 && tag.startsWith("\"") && tag.endsWith("\"")) return tag.substring(1, tag.length() - 1);
        return tag;
    }

    private static AssetUploadResponse response(StoredAsset asset, List<PrivateObjectStorage.Part> parts) {
        return new AssetUploadResponse(asset.getId(), asset.getState(), asset.multipart() ? "MULTIPART" : "SINGLE",
                asset.getExpiresAt(), asset.getPartSize(), asset.partCount(), parts.stream()
                .sorted(Comparator.comparingInt(PrivateObjectStorage.Part::number))
                .map(p -> new AssetUploadResponse.Part(p.number(), p.size(), p.etag())).distinct().toList());
    }

    private static AppException notFound() { return new AppException(ErrorCode.STORAGE_OBJECT_NOT_FOUND); }
}
