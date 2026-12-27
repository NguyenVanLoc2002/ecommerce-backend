package com.locnguyen.ecommerce.domains.catalogasset.service;

public record CatalogAssetPolicy(String publicBaseUrl, String keyPrefix, long maxImageSizeBytes,
                                 long presignExpirySeconds, long orphanRetentionHours) {
}
