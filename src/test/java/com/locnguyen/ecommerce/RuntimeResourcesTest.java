package com.locnguyen.ecommerce;

import com.locnguyen.ecommerce.common.config.AsyncConfig;
import com.locnguyen.ecommerce.common.config.AsyncPools;
import com.locnguyen.ecommerce.common.config.PrivateAssetWorkers;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettucePoolingClientConfiguration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import static org.assertj.core.api.Assertions.*;

class RuntimeResourcesTest {
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({AsyncPools.class, PrivateAssetWorkers.class})
    static class Binding {}

    private ApplicationContextRunner context(Map<String, Object> env) {
        return new ApplicationContextRunner().withUserConfiguration(Binding.class, AsyncConfig.class)
                .withInitializer(context -> {
                    var sources = context.getEnvironment().getPropertySources();
                    sources.addFirst(new SystemEnvironmentPropertySource("systemEnvironment", env));
                    for (String file : new String[]{"application.properties", "config/storage.properties", "config/deployed.properties"}) {
                        try {
                            sources.addLast(new ResourcePropertySource(new ClassPathResource(file)));
                        } catch (java.io.IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        }
                    }
                });
    }

    @Test
    void actualPools() {
        context(Map.of()).withConfiguration(AutoConfigurations.of(RedisAutoConfiguration.class)).run(ctx -> {
            var redis = ctx.getBean(LettuceConnectionFactory.class);
            var config = (LettucePoolingClientConfiguration) redis.getClientConfiguration();
            var pool = config.getPoolConfig();
            assertThat(pool.getMaxTotal()).isEqualTo(16);
            assertThat(pool.getMaxIdle()).isEqualTo(8);
            assertThat(pool.getMinIdle()).isEqualTo(4);
            assertThat(pool.getMaxWaitDuration()).isEqualTo(java.time.Duration.ofMillis(-1));
            assertThat(config.getCommandTimeout()).isEqualTo(java.time.Duration.ofSeconds(2));
            assertThat(ctx.getBean(PrivateAssetWorkers.class)).isEqualTo(new PrivateAssetWorkers(1,1,1));
            var audit = ctx.getBean("auditLogExecutor", ThreadPoolTaskExecutor.class);
            assertThat(audit.getCorePoolSize()).isEqualTo(2);
            assertThat(audit.getMaxPoolSize()).isEqualTo(4);
            assertThat(audit.getQueueCapacity()).isEqualTo(500);
        });
    }

    @Test
    void nativeHikariOverridesReachStartedPool() {
        context(Map.of("SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE", "7",
                "SPRING_DATASOURCE_HIKARI_MINIMUMIDLE", "2"))
                .withConfiguration(AutoConfigurations.of(org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration.class))
                .withPropertyValues("spring.datasource.url=jdbc:h2:mem:resource-test", "spring.datasource.driver-class-name=org.h2.Driver",
                        "spring.datasource.username=sa", "spring.datasource.password=")
                .run(ctx -> {
                    var pool = ctx.getBean(com.zaxxer.hikari.HikariDataSource.class);
                    try (var conn = pool.getConnection()) {
                        assertThat(conn.isClosed()).isFalse();
                        assertThat(pool.getMaximumPoolSize()).isEqualTo(7);
                        assertThat(pool.getMinimumIdle()).isEqualTo(2);
                        assertThat(pool.getConnectionTimeout()).isEqualTo(20000);
                        assertThat(pool.getIdleTimeout()).isEqualTo(600000);
                        assertThat(pool.getMaxLifetime()).isEqualTo(1800000);
                        assertThat(pool.getKeepaliveTime()).isEqualTo(60000);
                        assertThat(pool.getValidationTimeout()).isEqualTo(3000);
                    }
                });
    }

    @Test
    void boundedQueueRejectsAndDrainsAtShutdown() {
        var release = new CountDownLatch(1);
        var completed = new CountDownLatch(1);
        context(Map.of("APP_ASYNC_NOTIFICATION_CORE_SIZE","1", "APP_ASYNC_NOTIFICATION_MAX_SIZE","1",
                "APP_ASYNC_NOTIFICATION_QUEUE_CAPACITY","1")).run(ctx -> {
            var executor = ctx.getBean("notificationExecutor", ThreadPoolTaskExecutor.class);
            try {
                executor.execute(() -> {
                    try { release.await(5, TimeUnit.SECONDS); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                });
                executor.execute(completed::countDown);
                assertThatThrownBy(() -> executor.execute(() -> {})).isInstanceOf(TaskRejectedException.class);
            } finally {
                release.countDown();
            }
        });
        assertThat(completed.getCount()).isZero();
    }

    @Test
    void invalidConcurrencyFailsDuringBinding() {
        context(Map.of("APP_ASYNC_NOTIFICATION_CORE_SIZE", "9")).run(ctx -> assertThat(ctx).hasFailed());
        context(Map.of("APP_STORAGE_PRIVATE_ASSETS_WORKER_SCAN", "0")).run(ctx -> assertThat(ctx).hasFailed());
    }
}
