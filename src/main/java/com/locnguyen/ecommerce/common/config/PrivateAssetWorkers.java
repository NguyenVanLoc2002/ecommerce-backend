package com.locnguyen.ecommerce.common.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("app.storage.private-assets.worker")
public record PrivateAssetWorkers(@Min(1) @Max(16) int scan,
                                  @Min(1) @Max(16) int cleanup,
                                  @Min(1) @Max(16) int poster) {}
