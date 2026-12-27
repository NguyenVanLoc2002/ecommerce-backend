package com.locnguyen.ecommerce.common.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties("app.async")
@Validated
public record AsyncPools(@Valid @NotNull Pool audit, @Valid @NotNull Pool notification) {
    public record Pool(@Min(1) int coreSize, @Min(1) int maxSize, @Min(0) int queueCapacity,
                       @Min(0) int shutdownSeconds, boolean waitOnShutdown) {
        @AssertTrue(message = "core-size must be <= max-size")
        public boolean isPoolSizeValid() {
            return coreSize <= maxSize;
        }
    }
}
