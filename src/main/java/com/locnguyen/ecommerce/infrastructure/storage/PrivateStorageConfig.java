package com.locnguyen.ecommerce.infrastructure.storage;

import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.s3.S3Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PrivateAssetStorageProperties.class)
@ConditionalOnProperty(prefix = "app.storage.private-assets", name = "enabled", havingValue = "true")
class PrivateStorageConfig {
    @Bean
    R2PrivateObjectStorage privateObjectStorage(
            PrivateAssetStorageProperties properties, R2StorageProperties catalog, ReviewImageStorageProperties review) {
        String bucket = properties.getBucket();
        var target = S3StorageTarget.from(properties, "app.storage.private-assets");
        if (bucket.equals(catalog.getBucket()) || bucket.equals(review.getBucket())) {
            throw new IllegalStateException("Private assets require a dedicated R2 bucket");
        }
        var presigner = target.presignerBuilder()
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
        try {
            var client = target.clientBuilder()
                    .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(25)))
                    .build();
            return new R2PrivateObjectStorage(client, presigner, bucket);
        } catch (RuntimeException exception) {
            presigner.close();
            throw exception;
        }
    }

    @Bean
    ClamAvScanner privateAssetScanner(PrivateAssetStorageProperties properties) {
        String host = properties.getClamavHost();
        int port = properties.getClamavPort();
        if (host == null || host.isBlank() || port < 1 || port > 65535) {
            throw new IllegalStateException("Private asset storage requires a ClamAV endpoint");
        }
        return new ClamAvScanner(host, port, Duration.ofSeconds(90));
    }
}
