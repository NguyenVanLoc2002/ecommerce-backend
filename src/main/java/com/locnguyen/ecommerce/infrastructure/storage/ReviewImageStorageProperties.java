package com.locnguyen.ecommerce.infrastructure.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(ReviewImageStorageProperties.PREFIX)
public class ReviewImageStorageProperties extends StorageConnectionProperties {
    static final String PREFIX = "app.storage.review-images";
}
