package com.locnguyen.ecommerce.support;

import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MariaDBContainer;

@ActiveProfiles("test")
public abstract class MariaDbApplicationTestSupport {
    // These Spring contexts share a database URL and may stay cached through the suite.
    private static final MariaDBContainer<?> DATABASE = new MariaDBContainer<>("mariadb:11.4");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        if (!DATABASE.isRunning()) {
            DATABASE.start();
        }
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
    }
}
