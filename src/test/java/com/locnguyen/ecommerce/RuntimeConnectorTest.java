package com.locnguyen.ecommerce;

import org.apache.coyote.http11.AbstractHttp11Protocol;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.boot.autoconfigure.web.embedded.TomcatWebServerFactoryCustomizer;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.ResourcePropertySource;

import static org.assertj.core.api.Assertions.assertThat;

class RuntimeConnectorTest {
    @Test
    void deployedConnector() throws Exception {
        verifyConnector(java.util.Map.of(), 200, 10, 100, 8192, 60000);
    }

    @Test
    void nativeEnvironmentOverridesReachConnector() throws Exception {
        verifyConnector(java.util.Map.of("SERVER_TOMCAT_THREADS_MAX", "34",
                "SERVER_TOMCAT_THREADS_MINSPARE", "3", "SERVER_TOMCAT_ACCEPTCOUNT", "48",
                "SERVER_TOMCAT_MAXCONNECTIONS", "512", "SERVER_TOMCAT_CONNECTIONTIMEOUT", "3s"),
                34, 3, 48, 512, 3000);
    }

    private void verifyConnector(java.util.Map<String,Object> env, int max, int spare, int backlog,
                                 int connections, int timeout) throws Exception {
        var environment = new StandardEnvironment();
        environment.getPropertySources().replace("systemEnvironment",
                new org.springframework.core.env.SystemEnvironmentPropertySource("systemEnvironment", env));
        org.springframework.boot.context.properties.source.ConfigurationPropertySources.attach(environment);
        environment.getPropertySources().addLast(new ResourcePropertySource(new ClassPathResource("config/deployed.properties")));
        var properties = Binder.get(environment).bind("server", ServerProperties.class).get();
        var factory = new TomcatServletWebServerFactory(0);
        new TomcatWebServerFactoryCustomizer(environment, properties).customize(factory);
        var server = (org.springframework.boot.web.embedded.tomcat.TomcatWebServer) factory.getWebServer();
        try {
            server.start();
            var protocol = (AbstractHttp11Protocol<?>) server.getTomcat().getConnector().getProtocolHandler();
            System.out.printf("effective connector max=%d spare=%d backlog=%d connections=%d timeoutMs=%d%n",
                    protocol.getMaxThreads(), protocol.getMinSpareThreads(), protocol.getAcceptCount(),
                    protocol.getMaxConnections(), protocol.getConnectionTimeout());
            assertThat(protocol.getMaxThreads()).isEqualTo(max);
            assertThat(protocol.getMinSpareThreads()).isEqualTo(spare);
            assertThat(protocol.getAcceptCount()).isEqualTo(backlog);
            assertThat(protocol.getMaxConnections()).isEqualTo(connections);
            assertThat(protocol.getConnectionTimeout()).isEqualTo(timeout);
        } finally {
            server.stop();
            server.destroy();
        }
    }
}
