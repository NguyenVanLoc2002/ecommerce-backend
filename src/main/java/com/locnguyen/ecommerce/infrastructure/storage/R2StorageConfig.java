package com.locnguyen.ecommerce.infrastructure.storage;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = R2StorageProperties.PREFIX, name = "enabled", havingValue = "true")
public class R2StorageConfig {

    @Bean
    S3Client r2S3Client(S3StorageTarget catalogStorageTarget) {
        return catalogStorageTarget.clientBuilder().build();
    }

    @Bean
    S3Presigner r2S3Presigner(S3StorageTarget catalogStorageTarget) {
        return catalogStorageTarget.presignerBuilder().build();
    }

    @Bean
    S3StorageTarget catalogStorageTarget(R2StorageProperties properties) {
        S3StorageTarget.required(properties.getPublicBaseUrl(), R2StorageProperties.PREFIX + ".public-base-url");
        return S3StorageTarget.from(properties, R2StorageProperties.PREFIX);
    }
}
