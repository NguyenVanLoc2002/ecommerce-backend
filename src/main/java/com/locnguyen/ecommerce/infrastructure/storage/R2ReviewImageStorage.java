package com.locnguyen.ecommerce.infrastructure.storage;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import java.io.IOException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

final class R2ReviewImageStorage implements ReviewImageStorage, AutoCloseable {
    private final S3Client client;
    private final String bucket;

    R2ReviewImageStorage(S3Client client, String bucket) {
        this.client = client;
        this.bucket = bucket;
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public void put(String key, String contentType, byte[] bytes) {
        try {
            client.putObject(r -> r.bucket(bucket).key(key).contentType(contentType), RequestBody.fromBytes(bytes));
        } catch (SdkException exception) {
            throw new AppException(ErrorCode.STORAGE_OPERATION_FAILED, "Unable to store review image");
        }
    }

    @Override
    public byte[] read(String key, int sizeBytes) {
        try (var stream = client.getObject(r -> r.bucket(bucket).key(key))) {
            byte[] bytes = stream.readNBytes(sizeBytes + 1);
            if (bytes.length != sizeBytes) {
                throw new AppException(ErrorCode.STORAGE_METADATA_MISMATCH);
            }
            return bytes;
        } catch (S3Exception exception) {
            if (exception.statusCode() == 404) {
                throw new AppException(ErrorCode.STORAGE_OBJECT_NOT_FOUND);
            }
            throw new AppException(ErrorCode.STORAGE_OPERATION_FAILED, "Unable to read review image");
        } catch (SdkException | IOException exception) {
            throw new AppException(ErrorCode.STORAGE_OPERATION_FAILED, "Unable to read review image");
        }
    }

    @Override
    public void delete(String key) {
        try {
            client.deleteObject(r -> r.bucket(bucket).key(key));
        } catch (SdkException exception) {
            throw new AppException(ErrorCode.STORAGE_OPERATION_FAILED, "Unable to remove review image");
        }
    }

    @Override
    public void close() {
        client.close();
    }
}
