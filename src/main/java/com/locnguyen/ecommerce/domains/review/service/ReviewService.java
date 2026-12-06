package com.locnguyen.ecommerce.domains.review.service;

import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.review.dto.CreateReviewRequest;
import com.locnguyen.ecommerce.domains.review.dto.ModerateReviewRequest;
import com.locnguyen.ecommerce.domains.review.dto.RatingCount;
import com.locnguyen.ecommerce.domains.review.dto.ReviewFilter;
import com.locnguyen.ecommerce.domains.review.dto.ReviewImageContent;
import com.locnguyen.ecommerce.domains.review.dto.ReviewMediaResponse;
import com.locnguyen.ecommerce.domains.review.dto.ReviewResponse;
import com.locnguyen.ecommerce.domains.review.dto.UpdateReviewStatusRequest;
import com.locnguyen.ecommerce.domains.storedasset.dto.AssetDownload;
import org.springframework.data.domain.Pageable;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

public interface ReviewService {

    ReviewResponse createReview(Customer customer, CreateReviewRequest request);

    ReviewMediaResponse.Upload uploadImage(Customer customer, UUID orderItemId, MultipartFile file);

    void requireVideoUpload(UUID customerId, UUID orderItemId);

    AssetDownload ownVideo(UUID customerId, UUID reviewId, UUID assetId);

    AssetDownload productVideo(UUID productId, UUID reviewId, UUID assetId);

    AssetDownload moderationVideo(UUID reviewId, UUID assetId);

    AssetDownload moderationVideoPoster(UUID reviewId, UUID assetId);

    ReviewResponse getMyReview(Customer customer, UUID reviewId);

    ReviewResponse getProductReview(UUID productId, UUID reviewId);

    ReviewImageContent readOwnImage(Customer customer, UUID reviewId, UUID assetId, boolean thumbnail);

    ReviewImageContent readProductImage(UUID productId, UUID reviewId, UUID assetId, boolean thumbnail);

    ReviewImageContent readModerationImage(UUID reviewId, UUID assetId, boolean thumbnail);

    ReviewResponse getReviewById(UUID id);

    PagedResponse<ReviewResponse> getProductReviews(UUID productId, ReviewFilter filter, Pageable pageable);

    PagedResponse<ReviewResponse> getMyReviews(Customer customer, Integer rating, Pageable pageable);

    List<RatingCount> getMyRatingCounts(Customer customer);

    List<UUID> getReviewedItemIds(Customer customer, UUID orderId);

    PagedResponse<ReviewResponse> getPendingReviews(ReviewFilter filter, Pageable pageable);

    PagedResponse<ReviewResponse> listReviews(ReviewFilter filter, Pageable pageable);

    ReviewResponse adminGetById(UUID id);

    ReviewResponse moderateReview(UUID reviewId, UpdateReviewStatusRequest request);

    ReviewResponse moderateReview(UUID reviewId, ModerateReviewRequest request);

    void deleteReview(UUID reviewId);
}
