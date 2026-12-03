package com.locnguyen.ecommerce.domains.review.dto;

import java.util.UUID;

public record ReviewMediaResponse(UUID assetId, String type, String contentType, int sizeBytes,
                                  int width, int height, int position, String url, String thumbnailUrl) {
    public record Preview(UUID assetId, String thumbnailUrl) {}
    public record Upload(UUID assetId, java.time.Instant expiresAt) {}
}
