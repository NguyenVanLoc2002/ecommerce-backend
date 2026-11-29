package com.locnguyen.ecommerce.domains.review.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

public record CustomerReviewFilter(@Min(1) @Max(5) Integer rating) {
}
