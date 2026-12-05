package com.locnguyen.ecommerce.domains.review.repository;

import com.locnguyen.ecommerce.domains.review.dto.RatingCount;
import com.locnguyen.ecommerce.domains.review.entity.Review;
import com.locnguyen.ecommerce.domains.review.enums.ReviewStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.domain.Specification;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReviewRepository extends JpaRepository<Review, UUID>, JpaSpecificationExecutor<Review> {

    /** Check whether an order item has already been reviewed (prevents duplicates). */
    boolean existsByOrderItemId(UUID orderItemId);

    Optional<Review> findByIdAndDeletedFalse(UUID id);

    Optional<Review> findByIdAndCustomerIdAndDeletedFalse(UUID id, UUID customerId);

    Optional<Review> findByIdAndProductIdAndStatusAndDeletedFalse(UUID id, UUID productId, ReviewStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Review r WHERE r.id = :id AND r.deleted = false")
    Optional<Review> findForModeration(@Param("id") UUID id);

    // The unique order-item constraint applies to every stored review, including soft-deleted reviews.
    @Query("SELECT r.orderItem.id FROM Review r WHERE r.customer.id = :customerId AND r.orderItem.order.id = :orderId")
    List<UUID> findReviewedItemIds(@Param("customerId") UUID customerId, @Param("orderId") UUID orderId);

    /** All reviews by a customer, newest first â€” for "my reviews" feed. */
    Page<Review> findByCustomerIdOrderByCreatedAtDesc(UUID customerId, Pageable pageable);

    @EntityGraph(attributePaths = {"customer", "customer.user", "product", "product.brand", "variant", "orderItem", "orderItem.order"})
    Page<Review> findByCustomerIdAndDeletedFalseOrderByCreatedAtDesc(UUID customerId, Pageable pageable);

    @EntityGraph(attributePaths = {"customer", "customer.user", "product", "product.brand", "variant", "orderItem", "orderItem.order"})
    Page<Review> findByCustomerIdAndDeletedFalseAndRatingOrderByCreatedAtDesc(UUID customerId, int rating, Pageable pageable);

    @Query("""
            SELECT new com.locnguyen.ecommerce.domains.review.dto.RatingCount(r.rating, COUNT(r))
            FROM Review r WHERE r.customer.id = :customerId AND r.deleted = false
            GROUP BY r.rating
            """)
    List<RatingCount> countRatings(@Param("customerId") UUID customerId);

    @Override
    @EntityGraph(attributePaths = {"customer", "customer.user", "product", "product.brand", "variant", "orderItem", "orderItem.order"})
    Page<Review> findAll(Specification<Review> specification, Pageable pageable);

    /** Approved reviews for a product â€” shown on the public product page. */
    Page<Review> findByProductIdAndStatusOrderByCreatedAtDesc(
            UUID productId, ReviewStatus status, Pageable pageable);

    /** Approved reviews for a specific variant. */
    Page<Review> findByVariantIdAndStatusOrderByCreatedAtDesc(
            UUID variantId, ReviewStatus status, Pageable pageable);

    /** All reviews pending moderation â€” for the admin moderation queue. */
    Page<Review> findByStatusOrderByCreatedAtAsc(ReviewStatus status, Pageable pageable);
}
