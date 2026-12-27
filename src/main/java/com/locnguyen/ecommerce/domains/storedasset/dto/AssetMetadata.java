package com.locnguyen.ecommerce.domains.storedasset.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.UUID;

public record AssetMetadata(UUID assetId, String filename, String contentType, long sizeBytes,
                            int position, Integer width, Integer height, Long durationMillis,
                            @JsonIgnore boolean hasPoster) {
}
