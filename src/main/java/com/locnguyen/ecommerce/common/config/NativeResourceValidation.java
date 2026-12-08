package com.locnguyen.ecommerce.common.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.stereotype.Component;

/** Check bound settings before the drivers can silently normalize them. */
@Component
final class NativeResourceValidation implements BeanPostProcessor {
    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) {
        if (bean instanceof HikariDataSource pool) {
            int max = pool.getMaximumPoolSize() == -1 ? 10 : pool.getMaximumPoolSize();
            int min = pool.getMinimumIdle() == -1 ? max : pool.getMinimumIdle();
            require(min <= max, "Hikari minimum-idle exceeds maximum-pool-size");
            long lifetime = pool.getMaxLifetime();
            long keepalive = pool.getKeepaliveTime();
            require(lifetime == 0 || lifetime >= 30000, "Hikari max-lifetime must be zero or >= 30000ms");
            require(min == max || lifetime == 0 || pool.getIdleTimeout() <= lifetime - 1000,
                    "Hikari idle-timeout must leave 1000ms before max-lifetime in an elastic pool");
            require(keepalive == 0 || keepalive >= 30000 && (lifetime == 0 || keepalive < lifetime),
                    "Hikari keepalive-time must be zero or >= 30000ms and below finite max-lifetime");
            require(pool.getValidationTimeout() < pool.getConnectionTimeout(),
                    "Hikari validation-timeout must be below connection-timeout");
            require(pool.getIdleTimeout() == 0 || pool.getIdleTimeout() >= 10000,
                    "Hikari idle-timeout must be zero or >= 10000ms");
        } else if (bean instanceof RedisProperties redis) {
            var pool = redis.getLettuce().getPool();
            require(pool.getMaxActive() > 0 && pool.getMaxIdle() >= pool.getMinIdle()
                    && pool.getMinIdle() >= 0 && pool.getMaxIdle() <= pool.getMaxActive(),
                    "Lettuce requires 0 <= min-idle <= max-idle <= max-active and positive max-active");
            var wait = pool.getMaxWait();
            require(wait == null || !wait.isNegative() || java.time.Duration.ofMillis(-1).equals(wait),
                    "Lettuce max-wait must be -1ms or nonnegative");
            require(redis.getTimeout() == null || redis.getTimeout().toMillis() > 0, "Redis timeout must be positive");
            require(redis.getConnectTimeout() == null || (redis.getConnectTimeout().toMillis() > 0 && redis.getConnectTimeout().toMillis() <= Integer.MAX_VALUE),
                    "Redis connect-timeout must be positive");
        } else if (bean instanceof ServerProperties server) {
            var tomcat = server.getTomcat();
            require(tomcat.getThreads().getMinSpare() >= 1
                    && tomcat.getThreads().getMinSpare() <= tomcat.getThreads().getMax(),
                    "Tomcat requires 1 <= min-spare <= max threads");
            var timeout = tomcat.getConnectionTimeout();
            require(timeout == null || timeout.toMillis() > 0 && timeout.toMillis() <= Integer.MAX_VALUE,
                    "Tomcat connection-timeout must fit a positive signed 32-bit millisecond value");
            require(tomcat.getAcceptCount() > 0 && tomcat.getMaxConnections() > 0,
                    "Tomcat backlog and connection limit must be positive");
        }
        return bean;
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }
}
