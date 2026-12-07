package com.locnguyen.ecommerce.infrastructure.storage;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(PrivateAssetStorageProperties.PREFIX)
class PrivateAssetStorageProperties extends StorageConnectionProperties {
    static final String PREFIX = "app.storage.private-assets";

    private String clamavHost;
    private int clamavPort = 3310;
}
