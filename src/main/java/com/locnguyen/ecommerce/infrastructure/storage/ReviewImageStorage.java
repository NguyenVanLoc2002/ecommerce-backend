package com.locnguyen.ecommerce.infrastructure.storage;

public interface ReviewImageStorage {
    boolean enabled();

    void put(String key, String contentType, byte[] bytes);

    byte[] read(String key, int sizeBytes);

    void delete(String key);
}
