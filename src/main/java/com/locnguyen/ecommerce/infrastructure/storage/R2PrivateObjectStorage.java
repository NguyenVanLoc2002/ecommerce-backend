package com.locnguyen.ecommerce.infrastructure.storage;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.MetadataDirective;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

final class R2PrivateObjectStorage implements PrivateObjectStorage, AutoCloseable {
    private final S3Client client;
    private final S3Presigner presigner;
    private final String bucket;

    R2PrivateObjectStorage(S3Client client, S3Presigner presigner, String bucket) {
        this.client = client;
        this.presigner = presigner;
        this.bucket = bucket;
    }

    @Override
    public String initMultipart(String key, String contentType) {
        return operation(() -> client.createMultipartUpload(r -> r.bucket(bucket).key(key).contentType(contentType))
                .uploadId());
    }

    @Override
    public String presignPart(String key, String uploadId, int part, long size, Duration ttl) {
        var request = UploadPartRequest.builder().bucket(bucket).key(key).uploadId(uploadId)
                .partNumber(part).contentLength(size).build();
        return operation(() -> presigner.presignUploadPart(r -> r.signatureDuration(ttl).uploadPartRequest(request))
                .url().toExternalForm());
    }

    @Override
    public String presignUpload(String key, String contentType, long size, Duration ttl) {
        var request = PutObjectRequest.builder().bucket(bucket).key(key).contentType(contentType)
                .contentLength(size).build();
        return operation(() -> presigner.presignPutObject(r -> r.signatureDuration(ttl).putObjectRequest(request))
                .url().toExternalForm());
    }

    @Override
    public List<Part> parts(String key, String uploadId) {
        return operation(() -> client.listPartsPaginator(r -> r.bucket(bucket).key(key).uploadId(uploadId))
                .parts().stream().map(p -> new Part(p.partNumber(), p.size(), p.eTag())).toList());
    }

    @Override
    public void completeMultipart(String key, String uploadId, List<Part> parts) {
        var completed = CompletedMultipartUpload.builder().parts(parts.stream()
                .map(p -> CompletedPart.builder().partNumber(p.number()).eTag(p.etag()).build())
                .toList()).build();
        operation(() -> client.completeMultipartUpload(r -> r.bucket(bucket).key(key).uploadId(uploadId)
                .multipartUpload(completed)));
    }

    @Override
    public Optional<Head> head(String key) {
        try {
            var response = client.headObject(r -> r.bucket(bucket).key(key));
            return Optional.of(new Head(response.contentLength(), response.contentType(), response.eTag()));
        } catch (S3Exception e) {
            if (e.statusCode() == 404) return Optional.empty();
            throw unavailable();
        } catch (SdkException e) {
            throw unavailable();
        }
    }

    @Override
    public void seal(String stagingKey, String etag, String contentType, String finalKey) {
        operation(() -> client.copyObject(r -> r.sourceBucket(bucket).sourceKey(stagingKey)
                .copySourceIfMatch(etag).destinationBucket(bucket).destinationKey(finalKey)
                .contentType(contentType).metadataDirective(MetadataDirective.REPLACE)));
    }

    @Override
    public InputStream read(String key, String etag, String range) {
        var request = GetObjectRequest.builder().bucket(bucket).key(key).ifMatch(etag).range(range).build();
        try {
            return client.getObject(request);
        } catch (S3Exception e) {
            if (e.statusCode() == 404 || e.statusCode() == 412) {
                throw new AppException(ErrorCode.STORAGE_OBJECT_NOT_FOUND);
            }
            throw unavailable();
        } catch (SdkException e) {
            throw unavailable();
        }
    }

    @Override
    public void put(String key, String contentType, byte[] bytes) {
        operation(() -> client.putObject(r -> r.bucket(bucket).key(key).contentType(contentType),
                RequestBody.fromBytes(bytes)));
    }

    @Override
    public void abortUploads(String key) {
        operation(() -> {
            for (var upload : client.listMultipartUploadsPaginator(r -> r.bucket(bucket).prefix(key)).uploads()) {
                if (!key.equals(upload.key())) continue;
                try {
                    client.abortMultipartUpload(r -> r.bucket(bucket).key(key).uploadId(upload.uploadId()));
                } catch (S3Exception e) {
                    if (e.statusCode() != 404) throw e;
                }
            }
            return null;
        });
    }

    @Override
    public void delete(String key) {
        operation(() -> client.deleteObject(r -> r.bucket(bucket).key(key)));
    }

    @Override
    public void close() {
        try {
            presigner.close();
        } finally {
            client.close();
        }
    }

    private static <T> T operation(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (SdkException e) {
            // Provider errors may include signed request URLs and credentials.
            throw unavailable();
        }
    }

    private static AppException unavailable() {
        return new AppException(ErrorCode.STORAGE_OPERATION_FAILED);
    }
}
