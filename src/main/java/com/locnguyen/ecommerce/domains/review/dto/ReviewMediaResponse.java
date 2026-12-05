package com.locnguyen.ecommerce.domains.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

public record ReviewMediaResponse(UUID assetId, String type, String contentType, int sizeBytes,
                                  int width, int height, int position, String url, String thumbnailUrl,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) Long durationMillis) {
    public ReviewMediaResponse(UUID assetId, String type, String contentType, int sizeBytes,
                               int width, int height, int position, String url, String thumbnailUrl) {
        this(assetId, type, contentType, sizeBytes, width, height, position, url, thumbnailUrl, null);
    }

    public record Preview(UUID assetId, String thumbnailUrl) {}
    public record Upload(UUID assetId, java.time.Instant expiresAt) {}
}
