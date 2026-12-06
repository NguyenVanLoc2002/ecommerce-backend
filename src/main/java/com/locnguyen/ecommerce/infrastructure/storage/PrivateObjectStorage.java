package com.locnguyen.ecommerce.infrastructure.storage;

import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

public interface PrivateObjectStorage {
    record Head(long size, String contentType, String etag) {}
    record Part(int number, long size, String etag) {}

    String initMultipart(String key, String contentType);
    String presignPart(String key, String uploadId, int part, long size, Duration ttl);
    String presignUpload(String key, String contentType, long size, Duration ttl);
    List<Part> parts(String key, String uploadId);
    void completeMultipart(String key, String uploadId, List<Part> parts);
    Optional<Head> head(String key);
    void seal(String stagingKey, String etag, String contentType, String finalKey);
    InputStream read(String key, String etag, String range);
    void put(String key, String contentType, byte[] bytes);
    void abortUploads(String key);
    void delete(String key);
}
