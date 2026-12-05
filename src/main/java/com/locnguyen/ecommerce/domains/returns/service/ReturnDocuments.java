package com.locnguyen.ecommerce.domains.returns.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.order.service.OrderService;
import com.locnguyen.ecommerce.domains.returns.repository.OrderReturnRepository;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetDownload;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetMetadata;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetPurpose;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetScope;
import com.locnguyen.ecommerce.domains.storedasset.service.AssetAttachments;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ReturnDocuments {
    private static final AssetPurpose PURPOSE = AssetPurpose.RETURN_DOCUMENT;
    private static final Duration RETENTION = Duration.ofDays(90);
    private final OrderReturnRepository returns;
    private final OrderService orders;
    private final AssetAttachments assets;

    public AssetScope owner(UUID orderId, UUID returnId, UUID customerId) {
        var scope = new AssetScope(customerId, PURPOSE, returnId, false);
        authorize(orderId, scope, false);
        return scope;
    }

    public AssetScope staff(UUID orderId, UUID returnId, UUID userId) {
        var scope = new AssetScope(userId, PURPOSE, returnId, true);
        authorize(orderId, scope, false);
        return scope;
    }

    @Transactional
    public void requireWritable(UUID orderId, AssetScope scope) {
        // Return decisions and evidence mutations serialize on the same owning order.
        orders.lockOrderForReturn(orderId);
        authorize(orderId, scope, true);
    }

    @Transactional
    public AssetMetadata attach(UUID orderId, AssetScope scope, UUID assetId, UUID replaces) {
        requireWritable(orderId, scope);
        return assets.attachDocument(scope, assetId, replaces);
    }

    @Transactional
    public void delete(UUID orderId, AssetScope scope, UUID assetId) {
        requireWritable(orderId, scope);
        assets.deleteDocument(scope, assetId);
    }

    public Page<AssetMetadata> list(AssetScope scope, int page, int size) {
        if (page < 0 || size < 1 || size > 50) throw new AppException(ErrorCode.BAD_REQUEST, "Invalid document page");
        return assets.page(scope, PageRequest.of(page, size));
    }

    public AssetDownload download(AssetScope scope, UUID assetId) {
        return assets.download(scope, assetId);
    }

    public void close(UUID returnId) {
        assets.expireAttachments(PURPOSE, returnId, Instant.now().plus(RETENTION));
    }

    private void authorize(UUID orderId, AssetScope scope, boolean write) {
        var record = returns.findById(scope.subjectId())
                .filter(entry -> entry.getOrderId().equals(orderId))
                .filter(entry -> scope.administrator() || entry.getSubmittedByCustomerId().equals(scope.actorId()))
                .orElseThrow(() -> new AppException(ErrorCode.RETURN_NOT_FOUND));
        if (write && record.getStatus().closed()) throw new AppException(ErrorCode.RETURN_DECISION_INVALID);
    }
}
