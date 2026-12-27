package com.locnguyen.ecommerce.domains.review.service.impl;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.auditlog.enums.AuditAction;
import com.locnguyen.ecommerce.domains.auditlog.service.AuditLogService;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.notification.enums.NotificationType;
import com.locnguyen.ecommerce.domains.notification.service.NotificationService;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.order.entity.OrderItem;
import com.locnguyen.ecommerce.domains.order.enums.OrderStatus;
import com.locnguyen.ecommerce.domains.order.repository.OrderItemRepository;
import com.locnguyen.ecommerce.domains.review.dto.CreateReviewRequest;
import com.locnguyen.ecommerce.domains.review.dto.ModerateReviewRequest;
import com.locnguyen.ecommerce.domains.review.dto.RatingCount;
import com.locnguyen.ecommerce.domains.review.dto.ReviewFilter;
import com.locnguyen.ecommerce.domains.review.dto.ReviewImageContent;
import com.locnguyen.ecommerce.domains.review.dto.ReviewMediaResponse;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetDownload;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetMetadata;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetScope;
import com.locnguyen.ecommerce.domains.storedasset.model.AssetPurpose;
import com.locnguyen.ecommerce.domains.storedasset.service.AssetAttachments;
import com.locnguyen.ecommerce.domains.review.dto.ReviewResponse;
import com.locnguyen.ecommerce.domains.review.dto.UpdateReviewStatusRequest;
import com.locnguyen.ecommerce.domains.review.entity.Review;
import com.locnguyen.ecommerce.domains.review.enums.ReviewStatus;
import com.locnguyen.ecommerce.domains.review.mapper.ReviewMapper;
import com.locnguyen.ecommerce.domains.review.repository.ReviewRepository;
import com.locnguyen.ecommerce.domains.review.service.ReviewService;
import com.locnguyen.ecommerce.domains.review.service.impl.ReviewMediaService.Audience;
import com.locnguyen.ecommerce.domains.review.specification.ReviewSpecification;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReviewServiceImpl implements ReviewService {

    private final ReviewRepository reviewRepository;
    private final OrderItemRepository orderItemRepository;
    private final ReviewMapper reviewMapper;
    private final NotificationService notificationService;
    private final AuditLogService auditLogService;
    private final ReviewMediaService reviewMedia;
    private final AssetAttachments privateAssets;
    private final TransactionTemplate transactions;

    // ─── Customer operations ─────────────────────────────────────────────────

    /**
     * Submit a review for an order item.
     *
     * <p>Eligibility rules enforced here:
     * <ol>
     *   <li>The order item must exist and belong to {@code customer}.</li>
     *   <li>The parent order must be in {@link OrderStatus#COMPLETED} status.</li>
     *   <li>No review must already exist for this order item.</li>
     * </ol>
     */
    @Transactional
    public ReviewResponse createReview(Customer customer, CreateReviewRequest request) {
        OrderItem orderItem = eligibleOrderItem(customer.getId(), request.getOrderItemId(), true);
        Customer author = orderItem.getOrder().getCustomer();
        var videoIds = request.getVideoAssetIds() == null ? List.<UUID>of() : request.getVideoAssetIds();
        int imageCount = request.getMediaAssetIds() == null ? 0 : request.getMediaAssetIds().size();
        if (imageCount + videoIds.size() > CreateReviewRequest.MAX_MEDIA_ASSETS) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Too many review attachments");
        }

        // 5. Persist review
        Review review = new Review();
        review.setCustomer(author);
        review.setProduct(orderItem.getVariant().getProduct());
        review.setVariant(orderItem.getVariant());
        review.setOrderItem(orderItem);
        review.setRating(request.getRating());
        review.setComment(request.getComment());
        review.setStatus(ReviewStatus.PENDING);

        review = reviewRepository.save(review);
        reviewMedia.attach(request.getMediaAssetIds(), review.getId(), author.getId(), orderItem.getId());
        privateAssets.attach(new AssetScope(author.getId(), AssetPurpose.REVIEW_VIDEO, orderItem.getId(), false),
                review.getId(), videoIds, imageCount);

        // 6. Notify customer that review is under moderation
        notificationService.send(
                author,
                NotificationType.REVIEW_SUBMITTED,
                "Review submitted",
                "Your review for \"" + orderItem.getProductName() + "\" has been submitted and is under review.",
                review.getId(),
                "REVIEW"
        );

        log.info("Review submitted: id={} customerId={} orderItemId={} rating={}",
                review.getId(), author.getId(), orderItem.getId(), request.getRating());
        auditLogService.log(AuditAction.REVIEW_SUBMITTED, "REVIEW", String.valueOf(review.getId()),
                "orderItemId=" + orderItem.getId() + " rating=" + request.getRating());

        return detail(review, Audience.OWNER);
    }

    @Override
    public ReviewMediaResponse.Upload uploadImage(Customer customer, UUID orderItemId, MultipartFile file) {
        UUID customerId = customer.getId();
        transactions.executeWithoutResult(status -> eligibleOrderItem(customerId, orderItemId, false));
        return reviewMedia.upload(customerId, orderItemId, file, () -> eligibleOrderItem(customerId, orderItemId, true));
    }

    @Override
    @Transactional
    public void requireVideoUpload(UUID customerId, UUID orderItemId) {
        eligibleOrderItem(customerId, orderItemId, true);
    }

    @Override
    public AssetDownload ownVideo(UUID customerId, UUID reviewId, UUID assetId) {
        reviewRepository.findByIdAndCustomerIdAndDeletedFalse(reviewId, customerId)
                .orElseThrow(() -> new AppException(ErrorCode.REVIEW_NOT_FOUND));
        return privateAssets.download(AssetPurpose.REVIEW_VIDEO, reviewId, assetId, "owner");
    }

    @Override
    public AssetDownload productVideo(UUID productId, UUID reviewId, UUID assetId) {
        reviewRepository.findByIdAndProductIdAndStatusAndDeletedFalse(reviewId, productId, ReviewStatus.APPROVED)
                .orElseThrow(() -> new AppException(ErrorCode.REVIEW_NOT_FOUND));
        return privateAssets.download(AssetPurpose.REVIEW_VIDEO, reviewId, assetId, "storefront");
    }

    @Override
    public AssetDownload moderationVideo(UUID reviewId, UUID assetId) {
        findOrThrow(reviewId);
        return privateAssets.download(AssetPurpose.REVIEW_VIDEO, reviewId, assetId, "moderator");
    }

    @Override
    public AssetDownload moderationVideoPoster(UUID reviewId, UUID assetId) {
        findOrThrow(reviewId);
        return privateAssets.downloadReviewPoster(reviewId, assetId);
    }

    @Override
    @Transactional(readOnly = true)
    public ReviewResponse getMyReview(Customer customer, UUID reviewId) {
        return detail(reviewRepository.findByIdAndCustomerIdAndDeletedFalse(reviewId, customer.getId())
                .orElseThrow(() -> new AppException(ErrorCode.REVIEW_NOT_FOUND)), Audience.OWNER);
    }

    @Override
    @Transactional(readOnly = true)
    public ReviewResponse getProductReview(UUID productId, UUID reviewId) {
        return detail(reviewRepository.findByIdAndProductIdAndStatusAndDeletedFalse(reviewId, productId, ReviewStatus.APPROVED)
                .orElseThrow(() -> new AppException(ErrorCode.REVIEW_NOT_FOUND)), Audience.STOREFRONT);
    }

    @Override
    public ReviewImageContent readOwnImage(Customer customer, UUID reviewId, UUID assetId, boolean thumbnail) {
        return reviewMedia.read(reviewId, assetId, customer.getId(), null, thumbnail);
    }

    @Override
    public ReviewImageContent readProductImage(UUID productId, UUID reviewId, UUID assetId, boolean thumbnail) {
        return reviewMedia.read(reviewId, assetId, null, productId, thumbnail);
    }

    @Override
    public ReviewImageContent readModerationImage(UUID reviewId, UUID assetId, boolean thumbnail) {
        return reviewMedia.read(reviewId, assetId, null, null, thumbnail);
    }

    // ─── Read operations ─────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public ReviewResponse getReviewById(UUID id) {
        return detail(findOrThrow(id), Audience.MODERATOR);
    }

    /** Returns active APPROVED reviews for a product. Supports rating filters. */
    @Transactional(readOnly = true)
    public PagedResponse<ReviewResponse> getProductReviews(UUID productId, ReviewFilter filter, Pageable pageable) {
        filter.setProductId(productId);
        filter.setStatus(ReviewStatus.APPROVED);
        filter.setIncludeDeleted(false);
        filter.setIsDeleted(false);
        Page<Review> page = reviewRepository.findAll(ReviewSpecification.withFilter(filter), pageable);
        return pageWithMedia(page, Audience.STOREFRONT);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> getReviewedItemIds(Customer customer, UUID orderId) {
        return reviewRepository.findReviewedItemIds(customer.getId(), orderId);
    }

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<ReviewResponse> getMyReviews(Customer customer, Integer rating, Pageable pageable) {
        Page<Review> page = rating == null
                ? reviewRepository.findByCustomerIdAndDeletedFalseOrderByCreatedAtDesc(customer.getId(), pageable)
                : reviewRepository.findByCustomerIdAndDeletedFalseAndRatingOrderByCreatedAtDesc(customer.getId(), rating, pageable);
        return pageWithMedia(page, Audience.OWNER);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RatingCount> getMyRatingCounts(Customer customer) {
        return reviewRepository.countRatings(customer.getId());
    }

    /** Returns reviews in the PENDING moderation queue — admin/staff only. Supports additional filtering. */
    @Transactional(readOnly = true)
    public PagedResponse<ReviewResponse> getPendingReviews(ReviewFilter filter, Pageable pageable) {
        if (filter.getStatus() == null) {
            filter.setStatus(ReviewStatus.PENDING);
        }
        Page<Review> page = reviewRepository.findAll(ReviewSpecification.withFilter(filter), pageable);
        return pageWithMedia(page, Audience.MODERATOR);
    }

    /** Admin list: any status, fully filterable. */
    @Transactional(readOnly = true)
    public PagedResponse<ReviewResponse> listReviews(ReviewFilter filter, Pageable pageable) {
        Page<Review> page = reviewRepository.findAll(ReviewSpecification.withFilter(filter), pageable);
        return pageWithMedia(page, Audience.MODERATOR);
    }

    /** Admin lookup by ID — alias for {@link #getReviewById(Long)}. */
    @Transactional(readOnly = true)
    public ReviewResponse adminGetById(UUID id) {
        return getReviewById(id);
    }

    /**
     * Status-update overload accepting {@link UpdateReviewStatusRequest}.
     * Delegates to the canonical moderation flow.
     */
    @Transactional
    public ReviewResponse moderateReview(UUID reviewId, UpdateReviewStatusRequest request) {
        ModerateReviewRequest delegate = new ModerateReviewRequest();
        delegate.setAction(request.getStatus());
        delegate.setAdminNote(request.getAdminNote());
        return moderateReview(reviewId, delegate);
    }

    // ─── Admin / Staff operations ────────────────────────────────────────────

    /**
     * Approve or reject a pending review.
     *
     * <p>Throws {@link ErrorCode#REVIEW_ALREADY_MODERATED} if the review is
     * not in {@link ReviewStatus#PENDING} state.
     */
    @Transactional
    public ReviewResponse moderateReview(UUID reviewId, ModerateReviewRequest request) {
        Review review = reviewRepository.findForModeration(reviewId)
                .orElseThrow(() -> new AppException(ErrorCode.REVIEW_NOT_FOUND));
        String actor = SecurityUtils.getCurrentUsernameOrSystem();

        if (review.getStatus() != ReviewStatus.PENDING) {
            throw new AppException(ErrorCode.REVIEW_ALREADY_MODERATED);
        }

        ReviewStatus newStatus = request.getAction();
        if (newStatus != ReviewStatus.APPROVED && newStatus != ReviewStatus.REJECTED) {
            throw new AppException(ErrorCode.BAD_REQUEST,
                    "Action must be APPROVED or REJECTED");
        }
        review.setStatus(newStatus);
        review.setAdminNote(request.getAdminNote());
        review.setModeratedAt(LocalDateTime.now());
        review.setModeratedBy(actor);

        review = reviewRepository.save(review);

        // Notify customer of the moderation outcome
        Customer customer = review.getCustomer();
        String productName = review.getVariant().getProduct().getName();

        if (newStatus == ReviewStatus.APPROVED) {
            notificationService.recordReviewModeration(
                    customer,
                    NotificationType.REVIEW_APPROVED,
                    "Review approved",
                    "Your review for \"" + productName + "\" has been approved and is now visible.",
                    review.getId()
            );
            auditLogService.logInTransaction(AuditAction.REVIEW_APPROVED, "REVIEW", String.valueOf(reviewId), null);
        } else {
            String noteDetail = request.getAdminNote() != null ? " Reason: " + request.getAdminNote() : "";
            notificationService.recordReviewModeration(
                    customer,
                    NotificationType.REVIEW_REJECTED,
                    "Review not published",
                    "Your review for \"" + productName + "\" could not be published." + noteDetail,
                    review.getId()
            );
            auditLogService.logInTransaction(AuditAction.REVIEW_REJECTED, "REVIEW", String.valueOf(reviewId),
                    "adminNote=" + request.getAdminNote());
        }

        log.info("Review moderated: id={} status={} by={}", reviewId, newStatus, actor);
        return detail(review, Audience.MODERATOR);
    }

    /**
     * Soft-delete a review — admin only.
     */
    @Transactional
    public void deleteReview(UUID reviewId) {
        Review review = reviewRepository.findForModeration(reviewId)
                .orElseThrow(() -> new AppException(ErrorCode.REVIEW_NOT_FOUND));
        String actor = SecurityUtils.getCurrentUsernameOrSystem();
        review.softDelete(actor);
        reviewRepository.save(review);
        privateAssets.expireAttachments(AssetPurpose.REVIEW_VIDEO, reviewId, java.time.Instant.now());
        log.info("Review soft-deleted: id={} by={}", reviewId, actor);
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    private OrderItem eligibleOrderItem(UUID customerId, UUID orderItemId, boolean lock) {
        OrderItem item = (lock ? orderItemRepository.lockById(orderItemId) : orderItemRepository.findById(orderItemId))
                .orElseThrow(() -> new AppException(ErrorCode.REVIEW_NOT_ELIGIBLE));
        Order order = item.getOrder();
        if (!order.getCustomer().getId().equals(customerId)) {
            throw new AppException(ErrorCode.ORDER_NOT_FOUND);
        }
        if (order.getStatus() != OrderStatus.COMPLETED) {
            throw new AppException(ErrorCode.REVIEW_NOT_ELIGIBLE);
        }
        if (reviewRepository.existsByOrderItemId(orderItemId)) {
            throw new AppException(ErrorCode.REVIEW_ALREADY_EXISTS);
        }
        return item;
    }

    private ReviewResponse detail(Review review, Audience audience) {
        var attachments = reviewMedia.findAttachments(List.of(review));
        var videos = privateAssets.list(AssetPurpose.REVIEW_VIDEO, List.of(review.getId()));
        var response = reviewMedia.addMetadata(reviewMapper.toResponse(review),
                attachments.getOrDefault(review.getId(), List.of()), audience, true);
        return addVideoMetadata(response, videos.getOrDefault(review.getId(), List.of()), audience, true);
    }

    private PagedResponse<ReviewResponse> pageWithMedia(Page<Review> page, Audience audience) {
        var attachments = reviewMedia.findAttachments(page.getContent());
        var videos = privateAssets.list(AssetPurpose.REVIEW_VIDEO,
                page.getContent().stream().filter(review -> !review.isDeleted()).map(Review::getId).toList());
        return PagedResponse.of(page.map(review -> addVideoMetadata(
                reviewMedia.addMetadata(reviewMapper.toResponse(review),
                        attachments.getOrDefault(review.getId(), List.of()), audience, false),
                videos.getOrDefault(review.getId(), List.of()), audience, false)));
    }

    private ReviewResponse addVideoMetadata(ReviewResponse response, List<AssetMetadata> videos,
                                            Audience audience, boolean detail) {
        response.setMediaCount(response.getMediaCount() + videos.size());
        if (!detail || videos.isEmpty()) return response;
        String prefix = switch (audience) {
            case OWNER -> "/reviews/my/";
            case MODERATOR -> "/admin/reviews/";
            case STOREFRONT -> "/reviews/product/" + response.getProductId() + "/";
        };
        var all = new java.util.ArrayList<>(response.getMedia());
        for (AssetMetadata item : videos) {
            String url = com.locnguyen.ecommerce.common.constants.AppConstants.API_V1 + prefix + response.getId()
                    + "/videos/" + item.assetId();
            String posterUrl = audience == Audience.MODERATOR && item.hasPoster() ? url + "/poster" : null;
            all.add(new ReviewMediaResponse(item.assetId(), "VIDEO", item.contentType(), Math.toIntExact(item.sizeBytes()),
                    item.width(), item.height(), item.position(), url, null, item.durationMillis(), posterUrl));
        }
        response.setMedia(List.copyOf(all));
        return response;
    }

    private Review findOrThrow(UUID id) {
        return reviewRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.REVIEW_NOT_FOUND));
    }
}
