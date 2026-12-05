package com.locnguyen.ecommerce.domains.storedasset.dto;

import java.util.UUID;

public record AssetMetadata(UUID assetId, String filename, String contentType, long sizeBytes,
                            int position, Integer width, Integer height, Long durationMillis) {
}
