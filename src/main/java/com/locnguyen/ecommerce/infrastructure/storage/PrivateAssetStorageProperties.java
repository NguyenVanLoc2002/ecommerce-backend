package com.locnguyen.ecommerce.infrastructure.storage;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties("app.storage.private-assets")
class PrivateAssetStorageProperties extends StorageConnectionProperties {
    private String clamavHost;
    private int clamavPort = 3310;
}
