package com.locnguyen.ecommerce.infrastructure.storage;

import java.net.URI;
import java.time.Duration;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.storage.private-assets", name = "enabled", havingValue = "true")
class PrivateStorageConfig {
    @Bean
    R2PrivateObjectStorage privateObjectStorage(
            @Value("${app.storage.private-assets.endpoint}") String endpoint,
            @Value("${app.storage.private-assets.region}") String region,
            @Value("${app.storage.private-assets.access-key-id}") String key,
            @Value("${app.storage.private-assets.secret-access-key}") String secret,
            @Value("${app.storage.private-assets.bucket}") String bucket,
            @Value("${app.storage.r2.bucket:}") String catalogBucket,
            @Value("${app.storage.review-images.bucket:}") String imageBucket) {
        if (Stream.of(endpoint, region, key, secret, bucket).anyMatch(String::isBlank)
                || bucket.equals(catalogBucket) || bucket.equals(imageBucket)) {
            throw new IllegalStateException("Private asset storage requires credentials and a dedicated bucket");
        }
        var client = R2StorageConfig.clientBuilder(endpoint, region, key, secret)
                .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofSeconds(25))).build();
        var presigner = S3Presigner.builder().endpointOverride(URI.create(endpoint)).region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(key, secret)))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build()).build();
        return new R2PrivateObjectStorage(client, presigner, bucket);
    }

    @Bean
    ClamAvScanner privateAssetScanner(
            @Value("${app.storage.private-assets.clamav-host}") String host,
            @Value("${app.storage.private-assets.clamav-port}") int port) {
        if (host.isBlank() || port < 1 || port > 65535) {
            throw new IllegalStateException("Private asset storage requires a ClamAV endpoint");
        }
        return new ClamAvScanner(host, port, Duration.ofSeconds(90));
    }
}
