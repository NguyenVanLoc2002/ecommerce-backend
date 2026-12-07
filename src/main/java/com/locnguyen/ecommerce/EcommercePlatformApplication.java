package com.locnguyen.ecommerce;

import com.locnguyen.ecommerce.infrastructure.storage.R2StorageProperties;
import com.locnguyen.ecommerce.infrastructure.storage.ReviewImageStorageProperties;
import java.util.Arrays;
import java.util.Set;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan("com.locnguyen.ecommerce.common.config")
@EnableConfigurationProperties({R2StorageProperties.class, ReviewImageStorageProperties.class})
@EnableScheduling
public class EcommercePlatformApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(EcommercePlatformApplication.class);
        application.addInitializers(context -> {
            Set<String> environments = Set.of("dev", "staging", "prod", "test");
            long selected = Arrays.stream(context.getEnvironment().getActiveProfiles())
                    .filter(environments::contains)
                    .count();
            if (selected != 1) {
                throw new IllegalStateException("Select exactly one environment profile: dev, staging, prod or test");
            }
        });
        application.run(args);
    }

}
