package com.locnguyen.ecommerce.common.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@Getter
@Setter
@ConfigurationProperties("app.providers")
public class ProviderIsolationProperties {
    private String momoLiveEndpoint;
    private String paypalLiveEndpoint;
    private String ahamoveLiveEndpoint;
    private List<String> stagingPublicOrigins = List.of();
}
