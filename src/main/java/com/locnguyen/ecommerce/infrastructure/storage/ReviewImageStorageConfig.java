package com.locnguyen.ecommerce.infrastructure.storage;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ReviewImageStorageConfig {
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "app.storage.review-images", name = "enabled", havingValue = "true")
    R2ReviewImageStorage r2ReviewImageStorage(
            ReviewImageStorageProperties properties, R2StorageProperties catalog) {
        String bucket = properties.getBucket();
        var target = S3StorageTarget.from(properties, "app.storage.review-images");
        if (bucket.equals(catalog.getBucket())) {
            throw new IllegalStateException("Review images require a dedicated R2 bucket");
        }
        var client = target.clientBuilder()
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(10)))
                .build();
        return new R2ReviewImageStorage(client, bucket);
    }

    @Bean
    @ConditionalOnProperty(prefix = "app.storage.review-images", name = "enabled", havingValue = "false", matchIfMissing = true)
    ReviewImageStorage disabledReviewImageStorage() {
        return new ReviewImageStorage() {
            @Override
            public boolean enabled() {
                return false;
            }

            @Override
            public void put(String key, String contentType, byte[] bytes) {
                throw new AppException(ErrorCode.STORAGE_CONFIGURATION_INVALID);
            }

            @Override
            public byte[] read(String key, int sizeBytes) {
                throw new AppException(ErrorCode.STORAGE_CONFIGURATION_INVALID);
            }

            @Override
            public void delete(String key) {
                throw new AppException(ErrorCode.STORAGE_CONFIGURATION_INVALID);
            }
        };
    }
}
