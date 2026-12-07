package com.locnguyen.ecommerce.infrastructure.storage;

import java.net.URI;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

final class S3StorageTarget {
    private final URI endpoint;
    private final Region region;
    private final StaticCredentialsProvider credentials;

    private S3StorageTarget(URI endpoint, Region region, StaticCredentialsProvider credentials) {
        this.endpoint = endpoint;
        this.region = region;
        this.credentials = credentials;
    }

    static S3StorageTarget from(StorageConnectionProperties properties, String prefix) {
        String endpoint = required(properties.getEndpoint(), prefix + ".endpoint");
        URI endpointUri;
        try {
            endpointUri = URI.create(endpoint);
        } catch (IllegalArgumentException ignored) {
            throw invalidEndpoint(prefix);
        }
        if (endpointUri.getHost() == null || endpointUri.getUserInfo() != null
                || endpointUri.getQuery() != null || endpointUri.getFragment() != null
                || !("http".equalsIgnoreCase(endpointUri.getScheme()) || "https".equalsIgnoreCase(endpointUri.getScheme()))) {
            throw invalidEndpoint(prefix);
        }
        String region = required(properties.getRegion(), prefix + ".region");
        String accessKeyId = credential(properties.getAccessKeyId(), prefix + ".access-key-id");
        String secret = credential(properties.getSecretAccessKey(), prefix + ".secret-access-key");
        required(properties.getBucket(), prefix + ".bucket");
        return new S3StorageTarget(endpointUri, Region.of(region),
                StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKeyId, secret)));
    }

    S3ClientBuilder clientBuilder() {
        return S3Client.builder().endpointOverride(endpoint).region(region)
                .credentialsProvider(credentials).forcePathStyle(true);
    }

    S3Presigner.Builder presignerBuilder() {
        return S3Presigner.builder().endpointOverride(endpoint).region(region).credentialsProvider(credentials);
    }

    static String required(String value, String property) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(property + " must be configured when storage is enabled");
        }
        return value;
    }

    private static String credential(String value, String property) {
        String credential = required(value, property);
        if (credential.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalStateException(property + " must not contain whitespace");
        }
        return credential;
    }

    private static IllegalStateException invalidEndpoint(String prefix) {
        return new IllegalStateException(prefix + ".endpoint must be an HTTP or HTTPS service URL");
    }
}
