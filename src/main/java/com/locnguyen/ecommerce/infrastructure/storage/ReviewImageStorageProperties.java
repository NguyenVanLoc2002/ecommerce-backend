package com.locnguyen.ecommerce.infrastructure.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.storage.review-images")
public class ReviewImageStorageProperties extends StorageConnectionProperties {
}
