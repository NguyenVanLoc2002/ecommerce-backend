package com.locnguyen.ecommerce.domains.review.dto;

import jakarta.validation.constraints.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.util.UUID;
@Getter
@Setter
@NoArgsConstructor
public class CreateReviewRequest {

    public static final int MAX_MEDIA_ASSETS = 8;

    @NotNull(message = "Order item ID is required")
    private UUID orderItemId;

    @NotNull(message = "Rating is required")
    @Min(value = 1, message = "Rating must be at least 1")
    @Max(value = 5, message = "Rating must be at most 5")
    private Integer rating;

    @Size(max = 2000, message = "Comment must not exceed 2000 characters")
    private String comment;

    @Size(max = MAX_MEDIA_ASSETS, message = "Too many review images")
    private List<@NotNull UUID> mediaAssetIds;

    @Size(max = MAX_MEDIA_ASSETS, message = "Too many review videos")
    private List<@NotNull UUID> videoAssetIds;
}
