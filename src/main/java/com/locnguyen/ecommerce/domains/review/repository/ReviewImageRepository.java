package com.locnguyen.ecommerce.domains.review.repository;

import com.locnguyen.ecommerce.domains.review.entity.ReviewImage;
import com.locnguyen.ecommerce.domains.review.enums.ReviewStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface ReviewImageRepository extends JpaRepository<ReviewImage, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select image from ReviewImage image where image.id = :id")
    Optional<ReviewImage> lockById(UUID id);

    List<ReviewImage> findByReviewIdInOrderByDisplayOrder(Collection<UUID> reviewIds);

    long countByOrderItemIdAndReviewIdIsNullAndExpiresAtAfter(UUID orderItemId, Instant now);

    @Query("""
            select image.id from ReviewImage image
            where image.reviewId is null and image.expiresAt <= :now
            order by image.expiresAt, image.id
            """)
    List<UUID> findExpired(Instant now, Pageable pageable);

    @Query("""
            select image from ReviewImage image join Review review on review.id = image.reviewId
            where image.id = :id and image.reviewId = :reviewId and image.ready = true and review.deleted = false
              and (:customerId is null or review.customer.id = :customerId)
              and (:productId is null or (review.product.id = :productId and review.status = :approved))
            """)
    Optional<ReviewImage> findVisible(UUID id, UUID reviewId, UUID customerId, UUID productId, ReviewStatus approved);
}
