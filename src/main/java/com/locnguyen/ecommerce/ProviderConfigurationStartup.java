package com.locnguyen.ecommerce;

import com.locnguyen.ecommerce.common.config.AppProperties;
import com.locnguyen.ecommerce.common.config.CarrierProperties;
import com.locnguyen.ecommerce.common.config.ProviderEnvironment;
import com.locnguyen.ecommerce.common.config.payment.PaymentProperties;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.carrier.enums.CarrierProviderType;
import com.locnguyen.ecommerce.domains.carrier.repository.CarrierConfigRepository;
import com.locnguyen.ecommerce.domains.payment.config.PaymentProviderConfigResolver;
import com.locnguyen.ecommerce.infrastructure.external.ahamove.AhamoveConfigResolver;
import com.locnguyen.ecommerce.infrastructure.external.ahamove.AhamoveProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Set;

import static com.locnguyen.ecommerce.common.config.ProviderEnvironment.require;

@Component
@RequiredArgsConstructor
class ProviderConfigurationStartup implements SmartInitializingSingleton {
    private static final Set<String> SAME_SITE = Set.of("Lax", "Strict", "None");

    private final AppProperties app;
    private final PaymentProperties payment;
    private final CarrierProperties carrier;
    private final AhamoveProperties ahamove;
    private final ProviderEnvironment environment;
    private final PaymentProviderConfigResolver paymentResolver;
    private final CarrierConfigRepository carrierRepository;
    private final AhamoveConfigResolver ahamoveResolver;

    @Override
    public void afterSingletonsInstantiated() {
        validateSecurity();
        if (payment.getMock().isEnabled()) {
            environment.requireMockAllowed("app.payment.mock.enabled");
        }
        if (carrier.getMock().isEnabled()) {
            environment.requireMockAllowed("app.carrier.mock.enabled");
        }
        if (environment.isDeployed() && !carrierRepository
                .findByEnabledTrueAndCarrierProviderType(CarrierProviderType.MOCK).isEmpty()) {
            environment.requireMockAllowed("Enabled Mock Carrier database configuration");
        }
        String callbackBaseUrl = payment.getBaseCallbackUrl();
        if (payment.getMock().isEnabled() || (callbackBaseUrl != null && !callbackBaseUrl.isBlank())) {
            environment.validatePublicBaseUrl(callbackBaseUrl, "Payment callback base URL", ErrorCode.VALIDATION_ERROR);
        }
        validateOptionalUrl(payment.getDefaultReturnUrl(), "Payment default return URL");
        validateOptionalBaseUrl(carrier.getWebhookPublicBaseUrl(), "Carrier webhook public base URL");

        validateEncryptionKey(payment.getConfigEncryptionKey(), "app.payment.config-encryption-key");
        validateEncryptionKey(carrier.getConfigEncryptionKey(), "app.carrier.config-encryption-key");
        paymentResolver.resolveMomo(false);
        paymentResolver.resolvePaypal(false);

        var ahamoveConfigs = carrierRepository.findByEnabledTrueAndCarrierProviderType(CarrierProviderType.AHAMOVE);
        require(!ahamove.isEnabled() || !ahamoveConfigs.isEmpty(), "app.carrier.ahamove.enabled",
                "requires an enabled AhaMove database configuration");
        ahamoveConfigs.forEach(ahamoveResolver::resolve);
    }

    private void validateSecurity() {
        var jwt = app.getJwt();
        require(jwt.getSecret() != null && !jwt.getSecret().isBlank()
                        && jwt.getSecret().getBytes(StandardCharsets.UTF_8).length >= 32,
                "app.jwt.secret", "must contain at least 32 bytes");
        require(jwt.getAccessTokenExpiration() > 0 && jwt.getRefreshTokenExpiration() > 0,
                "app.jwt", "requires positive token lifetimes");
        var cookie = app.getAuth().getRefreshCookie();
        require(cookie.getName() != null && cookie.getName().matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+"),
                "app.auth.refresh-cookie.name", "must be a valid cookie name");
        require(cookie.getPath() != null && cookie.getPath().matches("/[^;\\p{Cntrl}]*"),
                "app.auth.refresh-cookie.path", "must be a valid absolute cookie path");
        require(SAME_SITE.stream().anyMatch(value -> value.equalsIgnoreCase(cookie.getSameSite())),
                "app.auth.refresh-cookie.same-site", "must be Lax, Strict or None");
        require(cookie.isSecure() || !"None".equalsIgnoreCase(cookie.getSameSite()),
                "app.auth.refresh-cookie.secure", "is required with SameSite=None");
        require(!environment.isDeployed() || (cookie.isSecure() && cookie.isHttpOnly()),
                "app.auth.refresh-cookie", "requires Secure and HttpOnly in staging and production");
        String[] origins = app.getCors().getAllowedOrigins();
        require(origins != null && origins.length > 0, "app.cors.allowed-origins", "must be configured");
        for (String origin : origins) {
            environment.validateCorsOrigin(origin);
        }
    }

    private void validateOptionalUrl(String url, String field) {
        if (url != null && !url.isBlank()) {
            environment.validatePublicUrl(url.trim(), field, ErrorCode.VALIDATION_ERROR);
        }
    }

    private void validateOptionalBaseUrl(String url, String field) {
        if (url != null && !url.isBlank()) {
            environment.validatePublicBaseUrl(url.trim(), field, ErrorCode.VALIDATION_ERROR);
        }
    }

    private static void validateEncryptionKey(String value, String field) {
        if (value == null || value.isBlank()) {
            return;
        }
        int length;
        try {
            length = Base64.getDecoder().decode(value).length;
        } catch (IllegalArgumentException ignored) {
            length = 0;
        }
        require(length == 16 || length == 24 || length == 32, field, "must be a valid Base64 AES key");
    }
}
