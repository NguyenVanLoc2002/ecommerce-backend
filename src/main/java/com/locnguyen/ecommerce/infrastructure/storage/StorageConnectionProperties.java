package com.locnguyen.ecommerce.infrastructure.storage;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
abstract class StorageConnectionProperties {
    private boolean enabled;
    private String endpoint;
    private String region = "auto";
    private String accessKeyId;
    private String secretAccessKey;
    private String bucket;
}
