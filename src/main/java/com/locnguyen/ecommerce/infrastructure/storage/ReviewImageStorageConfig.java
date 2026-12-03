package com.locnguyen.ecommerce.infrastructure.storage;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import java.time.Duration;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ReviewImageStorageConfig {
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "app.storage.review-images", name = "enabled", havingValue = "true")
    R2ReviewImageStorage r2ReviewImageStorage(
            @Value("${app.storage.review-images.endpoint}") String endpoint,
            @Value("${app.storage.review-images.region:auto}") String region,
            @Value("${app.storage.review-images.access-key-id}") String accessKeyId,
            @Value("${app.storage.review-images.secret-access-key}") String secretAccessKey,
            @Value("${app.storage.review-images.bucket}") String bucket,
            @Value("${app.storage.r2.bucket:}") String catalogBucket) {
        if (bucket.isBlank() || bucket.equals(catalogBucket)) {
            throw new IllegalStateException("Review images require a dedicated R2 bucket");
        }
        if (Stream.of(endpoint, region, accessKeyId, secretAccessKey).anyMatch(String::isBlank)) {
            throw new IllegalStateException("Review image storage requires an R2 endpoint, region and credentials");
        }
        var client = R2StorageConfig.clientBuilder(endpoint, region, accessKeyId, secretAccessKey)
                .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofSeconds(10)))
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
