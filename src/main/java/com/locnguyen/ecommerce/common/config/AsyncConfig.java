package com.locnguyen.ecommerce.common.config;

import java.util.concurrent.Executor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;



/**
 * Async execution configuration.
 *
 * <p>Two executors:
 * <ul>
 *   <li>{@code auditLogExecutor} — dedicated small pool for audit-log writes; isolated so
 *       a slow DB write never blocks business threads</li>
 *   <li>{@code notificationExecutor} — for sending notifications asynchronously</li>
 * </ul>
 */
@Configuration
@EnableAsync
public class AsyncConfig {

    /**
     * Executor for {@link com.locnguyen.ecommerce.domains.auditlog.service.AuditLogService}.
     * Small bounded pool: audit writes are lightweight and occasional.
     */
    @Bean("auditLogExecutor")
    public Executor auditLogExecutor(AsyncPools pools) {
        return executor(pools.audit(), "audit-");
    }

    @Bean("notificationExecutor")
    public Executor notificationExecutor(AsyncPools pools) {
        return executor(pools.notification(), "notify-");
    }

    private ThreadPoolTaskExecutor executor(AsyncPools.Pool settings, String prefix) {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(settings.coreSize());
        executor.setMaxPoolSize(settings.maxSize());
        executor.setQueueCapacity(settings.queueCapacity());
        executor.setThreadNamePrefix(prefix);
        executor.setWaitForTasksToCompleteOnShutdown(settings.waitOnShutdown());
        executor.setAwaitTerminationSeconds(settings.shutdownSeconds());
        return executor;
    }
}
