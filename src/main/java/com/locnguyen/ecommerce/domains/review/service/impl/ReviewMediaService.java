package com.locnguyen.ecommerce.domains.review.service.impl;

import com.locnguyen.ecommerce.common.constants.AppConstants;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.review.dto.CreateReviewRequest;
import com.locnguyen.ecommerce.domains.review.dto.ReviewImageContent;
import com.locnguyen.ecommerce.domains.review.dto.ReviewMediaResponse;
import com.locnguyen.ecommerce.domains.review.dto.ReviewResponse;
import com.locnguyen.ecommerce.domains.review.entity.Review;
import com.locnguyen.ecommerce.domains.review.entity.ReviewImage;
import com.locnguyen.ecommerce.domains.review.enums.ReviewStatus;
import com.locnguyen.ecommerce.domains.review.repository.ReviewImageRepository;
import com.locnguyen.ecommerce.infrastructure.storage.ReviewImageStorage;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Service
class ReviewMediaService {
    private static final int MAX_STAGED_IMAGES = 12;
    private static final Duration UPLOAD_RETENTION = Duration.ofHours(24);
    private static final String THUMBNAIL_CONTENT_TYPE = "image/png";
    private static final Logger log = LoggerFactory.getLogger(ReviewMediaService.class);

    private final ReviewImageRepository images;
    private final ReviewImageStorage storage;
    private final TransactionTemplate transactions;

    ReviewMediaService(ReviewImageRepository images, ReviewImageStorage storage, TransactionTemplate transactions) {
        this.images = images;
        this.storage = storage;
        this.transactions = transactions;
    }

    ReviewMediaResponse.Upload upload(UUID customerId, UUID orderItemId, MultipartFile file, Runnable verifyAndLock) {
        if (!storage.enabled()) {
            throw new AppException(ErrorCode.STORAGE_CONFIGURATION_INVALID);
        }
        var image = process(file);
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        Instant expiresAt = now.plus(UPLOAD_RETENTION).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        // Commit the intent before object writes so a crash or partial upload can be cleaned up.
        transactions.executeWithoutResult(status -> {
            verifyAndLock.run();
            if (images.countByOrderItemIdAndReviewIdIsNullAndExpiresAtAfter(orderItemId, now) >= MAX_STAGED_IMAGES) {
                throw new AppException(ErrorCode.BAD_REQUEST, "Too many staged review images for this order item");
            }
            images.save(new ReviewImage(id, customerId, orderItemId, image.contentType(), image.image().length,
                    image.thumbnail().length, image.width(), image.height(), expiresAt));
        });
        transactions.executeWithoutResult(status -> {
            ReviewImage asset = images.lockById(id)
                    .filter(row -> row.getExpiresAt().isAfter(Instant.now()))
                    .orElseThrow(() -> new AppException(ErrorCode.STORAGE_ASSET_NOT_VERIFIED));
            storage.put(key(id, false), image.contentType(), image.image());
            storage.put(key(id, true), THUMBNAIL_CONTENT_TYPE, image.thumbnail());
            asset.markReady();
        });
        return new ReviewMediaResponse.Upload(id, expiresAt);
    }

    void attach(List<UUID> assetIds, UUID reviewId, UUID customerId, UUID orderItemId) {
        if (assetIds == null || assetIds.isEmpty()) {
            return;
        }
        if (assetIds.size() > CreateReviewRequest.MAX_MEDIA_ASSETS || assetIds.stream().anyMatch(Objects::isNull)
                || new HashSet<>(assetIds).size() != assetIds.size()) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Review images must be distinct and within the attachment limit");
        }
        Map<UUID, ReviewImage> locked = new HashMap<>();
        for (UUID id : assetIds.stream().sorted().toList()) {
            ReviewImage image = images.lockById(id)
                    .orElseThrow(() -> new AppException(ErrorCode.STORAGE_ASSET_NOT_VERIFIED));
            locked.put(id, image);
        }
        Instant now = Instant.now();
        for (int index = 0; index < assetIds.size(); index++) {
            ReviewImage image = locked.get(assetIds.get(index));
            if (!image.canAttach(customerId, orderItemId, now)) {
                throw new AppException(ErrorCode.STORAGE_ASSET_NOT_VERIFIED);
            }
            image.attach(reviewId, index);
        }
        images.flush();
    }

    Map<UUID, List<ReviewImage>> findAttachments(List<Review> reviews) {
        var reviewIds = reviews.stream().filter(review -> !review.isDeleted()).map(Review::getId).toList();
        if (reviewIds.isEmpty()) {
            return Map.of();
        }
        return images.findByReviewIdInOrderByDisplayOrder(reviewIds).stream()
                .collect(Collectors.groupingBy(ReviewImage::getReviewId));
    }

    ReviewResponse addMetadata(ReviewResponse response, List<ReviewImage> media, Audience audience, boolean detail) {
        response.setMediaCount(media.size());
        if (!media.isEmpty()) {
            UUID first = media.get(0).getId();
            response.setMediaPreview(new ReviewMediaResponse.Preview(first, url(response, audience, first) + "?thumbnail=true"));
        }
        if (detail) {
            response.setMedia(media.stream().map(image -> {
                String url = url(response, audience, image.getId());
                return new ReviewMediaResponse(image.getId(), "IMAGE", image.getContentType(), image.getSizeBytes(),
                        image.getWidth(), image.getHeight(), image.getDisplayOrder(), url, url + "?thumbnail=true");
            }).toList());
        }
        return response;
    }

    ReviewImageContent read(UUID reviewId, UUID assetId, UUID customerId, UUID productId, boolean thumbnail) {
        ReviewImage asset = images.findVisible(assetId, reviewId, customerId, productId, ReviewStatus.APPROVED)
                .orElseThrow(() -> new AppException(ErrorCode.STORAGE_OBJECT_NOT_FOUND));
        int size = thumbnail ? asset.getThumbnailSizeBytes() : asset.getSizeBytes();
        byte[] bytes = storage.read(key(assetId, thumbnail), size);
        return new ReviewImageContent(thumbnail ? THUMBNAIL_CONTENT_TYPE : asset.getContentType(), bytes);
    }

    @Scheduled(fixedDelayString = "${app.storage.review-images.cleanup-fixed-delay-ms:300000}")
    void removeExpiredUploads() {
        if (!storage.enabled()) {
            return;
        }
        Instant now = Instant.now();
        for (UUID id : images.findExpired(now, PageRequest.of(0, 50))) {
            try {
                transactions.executeWithoutResult(status -> images.lockById(id)
                        .filter(image -> image.getReviewId() == null && !image.getExpiresAt().isAfter(now))
                        .ifPresent(image -> {
                            storage.delete(key(id, true));
                            storage.delete(key(id, false));
                            images.delete(image);
                        }));
            } catch (RuntimeException exception) {
                log.warn("Review image cleanup failed; will retry assetId={}", id);
            }
        }
    }

    private static ReviewImageProcessor.ProcessedImage process(MultipartFile file) {
        try (var stream = file.getInputStream()) {
            return ReviewImageProcessor.process(stream, file.getContentType(), file.getSize());
        } catch (IOException exception) {
            throw new AppException(ErrorCode.STORAGE_METADATA_MISMATCH, "Unable to read review image upload");
        }
    }

    private static String key(UUID id, boolean thumbnail) {
        return "review-images/" + id + (thumbnail ? "/thumbnail.png" : "/image");
    }

    private static String url(ReviewResponse response, Audience audience, UUID assetId) {
        String prefix = switch (audience) {
            case MODERATOR -> "/admin/reviews/";
            case OWNER -> "/reviews/my/";
            case STOREFRONT -> "/reviews/product/" + response.getProductId() + "/";
        };
        return AppConstants.API_V1 + prefix + response.getId() + "/media/" + assetId;
    }

    enum Audience { MODERATOR, OWNER, STOREFRONT }
}
