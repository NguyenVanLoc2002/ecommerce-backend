package com.locnguyen.ecommerce.common.config;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

class NativeResourceValidationTest {
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ServerProperties.class)
    @Import(NativeResourceValidation.class)
    static class Validation {}

    @ParameterizedTest
    @ValueSource(strings = {
            "spring.datasource.hikari.minimum-idle=11",
            "spring.datasource.hikari.keepalive-time=500",
            "spring.datasource.hikari.validation-timeout=35000",
            "spring.data.redis.lettuce.pool.min-idle=9",
            "spring.data.redis.lettuce.pool.max-wait=-3ms",
            "spring.data.redis.connect-timeout=0ms",
            "server.tomcat.threads.max=2",
            "server.tomcat.connection-timeout=365d"
    })
    void rejectsInvalidBoundNativeSettings(String property) {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                        RedisAutoConfiguration.class, DataSourceAutoConfiguration.class))
                .withUserConfiguration(Validation.class)
                .withPropertyValues(property, "spring.datasource.url=jdbc:h2:mem:native-validation")
                .run(ctx -> assertThat(ctx.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class));
    }
}
