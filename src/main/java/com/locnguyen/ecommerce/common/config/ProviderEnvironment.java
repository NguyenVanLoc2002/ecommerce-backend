package com.locnguyen.ecommerce.common.config;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

@Component
public class ProviderEnvironment {
    private static final Set<String> PLACEHOLDER_SUFFIXES = Set.of(
            "localhost", "local", "localdomain", "internal", "test", "example", "invalid",
            "example.com", "example.net", "example.org");
    private static final Set<String> SANDBOX_MARKERS = Set.of("sandbox", "test", "stg", "staging", "uat", "cert");

    private final ProviderIsolationProperties properties;
    private final boolean production;
    private final boolean staging;
    private final boolean test;

    public ProviderEnvironment(Environment environment, ProviderIsolationProperties properties) {
        this.properties = properties;
        this.production = environment.acceptsProfiles(Profiles.of("prod"));
        this.staging = environment.acceptsProfiles(Profiles.of("staging"));
        this.test = environment.acceptsProfiles(Profiles.of("test"));
    }

    public boolean isDeployed() {
        return production || staging;
    }

    public void requireMockAllowed(String setting) {
        require(!isDeployed(), setting, "must be disabled in staging and production");
    }

    public void validateMomoEndpoint(String endpoint, String label) {
        validateEndpoint(endpoint, label, "TEST", "PROD",
                "https://test-payment.momo.vn/v2/gateway/api/create",
                properties.getMomoLiveEndpoint(), "MoMo create endpoint", ErrorCode.PAYMENT_CONFIG_MISSING);
    }

    public void validatePaypalEndpoint(String endpoint, String label) {
        validateEndpoint(endpoint, label, "SANDBOX", "LIVE",
                "https://api-m.sandbox.paypal.com",
                properties.getPaypalLiveEndpoint(), "PayPal API endpoint", ErrorCode.PAYMENT_CONFIG_MISSING);
    }

    public void validateAhamoveEndpoint(String endpoint) {
        validateEndpoint(endpoint, null, null, null, "https://partner-apistg.ahamove.com",
                properties.getAhamoveLiveEndpoint(), "AhaMove API endpoint", ErrorCode.CARRIER_CONFIG_MISSING);
    }

    private void validateEndpoint(String value, String label, String sandboxLabel, String liveLabel,
                                  String sandboxEndpoint, String liveEndpoint, String field, ErrorCode code) {
        URI endpoint = parseUrl(value);
        if (endpoint != null && endpoint.getRawQuery() == null) {
            if (production) {
                URI approved = parseUrl(liveEndpoint);
                if (isPublicHttps(endpoint) && sameEndpoint(endpoint, approved)
                        && !containsSandboxMarker(endpoint.getHost() + "/" + endpoint.getPath())
                        && (liveLabel == null || liveLabel.equalsIgnoreCase(label))) {
                    return;
                }
            } else if ((sandboxLabel == null || sandboxLabel.equalsIgnoreCase(label))
                    && (sameEndpoint(endpoint, URI.create(sandboxEndpoint))
                            || (test && isLoopback(endpoint.getHost())))) {
                return;
            }
        }
        throw new AppException(code, field + " or environment is incompatible with the active profile");
    }

    public void validatePublicUrl(String value, String field, ErrorCode code) {
        validatePublicUrl(value, field, code, false);
    }

    public void validatePublicBaseUrl(String value, String field, ErrorCode code) {
        validatePublicUrl(value, field, code, true);
    }

    private void validatePublicUrl(String value, String field, ErrorCode code, boolean baseUrl) {
        URI url = parseUrl(value);
        boolean valid = isPublicHttps(url)
                || (!isDeployed() && url != null && isLoopback(url.getHost()));
        if (!valid || (baseUrl && url.getRawQuery() != null) || (staging && properties.getStagingPublicOrigins().stream()
                .map(ProviderEnvironment::parseUrl)
                .noneMatch(allowed -> isOrigin(allowed) && sameOrigin(url, allowed)))) {
            throw new AppException(code, field + " must use an approved URL for the active profile");
        }
    }

    public void validateCorsOrigin(String value) {
        URI url = parseUrl(value);
        require(isOrigin(url) && (isPublicHttps(url)
                        || (!isDeployed() && isLoopback(url.getHost()))
                        || (test && "https".equalsIgnoreCase(url.getScheme())
                                && url.getHost().toLowerCase(Locale.ROOT).endsWith(".test"))),
                "app.cors.allowed-origins", "must contain valid frontend origins for the active profile");
    }

    public void validateStagingValue(String effective, String confirmed, String field, ErrorCode code) {
        if (staging && (confirmed == null || confirmed.isBlank() || !confirmed.trim().equals(effective))) {
            throw new AppException(code, field + " must match the deployment-confirmed staging value");
        }
    }

    public void validateSmtpTransport(boolean sandboxConfirmed, boolean auth, boolean starttls) {
        require(production || test || sandboxConfirmed, "app.email.smtp.sandbox-confirmed",
                "must explicitly confirm an isolated test SMTP account");
        require(!isDeployed() || (auth && starttls), "app.email.smtp",
                "requires authentication and STARTTLS in staging and production");
    }

    private static URI parseUrl(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(value);
            if (uri.getHost() != null && uri.getUserInfo() == null && uri.getRawFragment() == null
                    && (uri.getPort() == -1 || uri.getPort() >= 1 && uri.getPort() <= 65_535)
                    && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
                return uri;
            }
        } catch (IllegalArgumentException ignored) {
            // Errors report the configuration field only.
        }
        return null;
    }

    private static boolean isPublicHttps(URI url) {
        if (url == null || !"https".equalsIgnoreCase(url.getScheme())) {
            return false;
        }
        String host = url.getHost().toLowerCase(Locale.ROOT).replaceFirst("\\.$", "");
        return host.contains(".") && !host.matches("[0-9.]+") && !host.contains(":")
                && PLACEHOLDER_SUFFIXES.stream().noneMatch(suffix -> host.equals(suffix) || host.endsWith("." + suffix));
    }

    private static boolean isLoopback(String host) {
        return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "[::1]".equals(host);
    }

    private static boolean isOrigin(URI uri) {
        return uri != null && (uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))
                && uri.getRawQuery() == null;
    }

    private static boolean sameEndpoint(URI first, URI second) {
        return second != null && second.getRawQuery() == null && sameOrigin(first, second)
                && first.getRawPath().replaceFirst("/$", "").equals(second.getRawPath().replaceFirst("/$", ""));
    }

    private static boolean sameOrigin(URI first, URI second) {
        return first.getScheme().equalsIgnoreCase(second.getScheme())
                && first.getHost().equalsIgnoreCase(second.getHost()) && port(first) == port(second);
    }

    private static int port(URI uri) {
        return uri.getPort() == -1 ? ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80) : uri.getPort();
    }

    private static boolean containsSandboxMarker(String hostAndPath) {
        String[] parts = hostAndPath.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
        for (String part : parts) {
            if (SANDBOX_MARKERS.contains(part) || part.endsWith("apistg")) {
                return true;
            }
        }
        return false;
    }

    public static void require(boolean valid, String field, String requirement) {
        if (!valid) {
            throw new IllegalStateException(field + " " + requirement);
        }
    }
}
