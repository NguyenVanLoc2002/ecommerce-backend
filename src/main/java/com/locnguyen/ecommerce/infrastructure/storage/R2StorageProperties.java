package com.locnguyen.ecommerce.infrastructure.storage;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = R2StorageProperties.PREFIX)
public class R2StorageProperties extends StorageConnectionProperties {

    static final String PREFIX = "app.storage.catalog-assets";

    private String publicBaseUrl;
    private String catalogPrefix = "catalog/products";
    private long maxImageSizeBytes = 10 * 1024 * 1024;
    private long presignExpirySeconds = 300;
    private long orphanRetentionHours = 24;
    private long cleanupFixedDelayMs = 300_000;
}
