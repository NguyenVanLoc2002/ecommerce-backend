package com.locnguyen.ecommerce.infrastructure.storage;

import com.locnguyen.ecommerce.domains.catalogasset.service.CatalogAssetPolicy;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({R2StorageProperties.class, ReviewImageStorageProperties.class})
class StorageConfiguration {
    StorageConfiguration(Environment environment) {
        boolean catalogEnabled = enabled(environment, R2StorageProperties.PREFIX);
        boolean reviewEnabled = enabled(environment, ReviewImageStorageProperties.PREFIX);
        boolean privateEnabled = enabled(environment, PrivateAssetStorageProperties.PREFIX);
        if (!catalogEnabled && !reviewEnabled && !privateEnabled) {
            return;
        }

        Binder binder = Binder.get(environment);
        String catalog = bucket(binder, R2StorageProperties.PREFIX);
        String review = bucket(binder, ReviewImageStorageProperties.PREFIX);
        String privateAssets = bucket(binder, PrivateAssetStorageProperties.PREFIX);
        if ((catalogEnabled || reviewEnabled) && !catalog.isBlank() && catalog.equals(review)) {
            throw new IllegalStateException("Review images require a dedicated R2 bucket");
        }
        if (!privateAssets.isBlank() && ((privateEnabled || catalogEnabled) && privateAssets.equals(catalog)
                || (privateEnabled || reviewEnabled) && privateAssets.equals(review))) {
            throw new IllegalStateException("Private assets require a dedicated R2 bucket");
        }
    }

    @Bean
    CatalogAssetPolicy catalogAssetPolicy(R2StorageProperties properties) {
        return new CatalogAssetPolicy(properties.getPublicBaseUrl(), properties.getCatalogPrefix(),
                properties.getMaxImageSizeBytes(), properties.getPresignExpirySeconds(),
                properties.getOrphanRetentionHours());
    }

    private static boolean enabled(Environment environment, String prefix) {
        String property = prefix + ".enabled";
        String value = environment.getProperty(property, "false");
        if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
            throw new IllegalStateException(property + " must be true or false");
        }
        return Boolean.parseBoolean(value);
    }

    private static String bucket(Binder binder, String prefix) {
        return binder.bind(prefix + ".bucket", String.class).orElse("");
    }
}
