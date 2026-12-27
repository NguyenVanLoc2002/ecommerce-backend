package com.locnguyen.ecommerce.domains.storedasset.dto;

import java.io.InputStream;

public record AssetDownload(AssetMetadata metadata, Stream stream) {
    @FunctionalInterface
    public interface Stream {
        InputStream open(String range);
    }
}
