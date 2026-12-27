package com.locnguyen.ecommerce.domains.storedasset.dto;

import com.locnguyen.ecommerce.domains.storedasset.model.AssetState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AssetUploadResponse(UUID assetId, AssetState state, String uploadMode, Instant expiresAt,
                                  int partSize, int partCount, List<Part> uploadedParts) {
    public record Part(int number, long sizeBytes, String etag) {}
    public record Target(String uploadUrl, Instant expiresAt, long sizeBytes, String contentType) {
        @Override
        public String toString() {
            return "Target[expiresAt=" + expiresAt + ", sizeBytes=" + sizeBytes + ", contentType=" + contentType + "]";
        }
    }
}
