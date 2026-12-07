package com.locnguyen.ecommerce.domains.payment.config;

import com.locnguyen.ecommerce.common.config.ProviderEnvironment;
import com.locnguyen.ecommerce.common.config.payment.PaymentProperties;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.security.PaymentConfigCipher;
import com.locnguyen.ecommerce.domains.payment.entity.PaymentConfig;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentConfigRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;


@Component
@RequiredArgsConstructor
public class PaymentProviderConfigResolver {

    public static final String MOMO = "MOMO";
    public static final String PAYPAL = "PAYPAL";
    private static final int MIN_TIMEOUT_MS = 30_000;

    private final PaymentConfigRepository paymentConfigRepository;
    private final PaymentConfigCipher paymentConfigCipher;
    private final PaymentProperties paymentProperties;
    private final ProviderEnvironment environment;

    public MomoResolvedPaymentConfig resolveMomo() {
        return resolveMomo(true);
    }

    public MomoResolvedPaymentConfig resolveMomo(boolean requireEnabled) {
        PaymentConfig config = paymentConfigRepository.findByProviderIgnoreCase(MOMO).orElse(null);
        return resolveMomo(config, requireEnabled);
    }

    public MomoResolvedPaymentConfig resolveMomo(PaymentConfig config, boolean requireEnabled) {
        boolean enabled = config != null ? config.isEnabled() : paymentProperties.getMomo().isEnabled();

        if (requireEnabled && !enabled) {
            throw new AppException(ErrorCode.PAYMENT_CONFIG_DISABLED,
                    "MoMo payment configuration is disabled");
        }

        MomoResolvedPaymentConfig resolved = new MomoResolvedPaymentConfig(
                enabled,
                firstNonBlank(config != null ? config.getEnvironment() : null, paymentProperties.getMomo().getEnvironment()),
                firstNonBlank(decrypt(enabled && config != null ? config.getMomoPartnerCodeEnc() : null), paymentProperties.getMomo().getPartnerCode()),
                firstNonBlank(decrypt(enabled && config != null ? config.getMomoAccessKeyEnc() : null), paymentProperties.getMomo().getAccessKey()),
                firstNonBlank(decrypt(enabled && config != null ? config.getMomoSecretKeyEnc() : null), paymentProperties.getMomo().getSecretKey()),
                firstNonBlank(config != null ? config.getMomoCreateUrl() : null, paymentProperties.getMomo().getCreateUrl()),
                firstNonBlank(config != null ? config.getMomoRedirectUrl() : null, paymentProperties.getMomo().getRedirectUrl()),
                firstNonBlank(config != null ? config.getMomoIpnUrl() : null, paymentProperties.getMomo().getIpnUrl()),
                firstNonBlank(config != null ? config.getMomoRequestType() : null, paymentProperties.getMomo().getRequestType()),
                firstNonBlank(config != null ? config.getMomoLang() : null, paymentProperties.getMomo().getLang()),
                positiveOrDefault(config != null ? config.getConnectTimeoutMs() : null, paymentProperties.getMomo().getConnectTimeoutMs()),
                positiveOrDefault(config != null ? config.getReadTimeoutMs() : null, paymentProperties.getMomo().getReadTimeoutMs())
        );

        validateMomo(resolved);
        return resolved;
    }

    public PaypalResolvedPaymentConfig resolvePaypal() {
        return resolvePaypal(true);
    }

    public PaypalResolvedPaymentConfig resolvePaypal(boolean requireEnabled) {
        PaymentConfig config = paymentConfigRepository.findByProviderIgnoreCase(PAYPAL).orElse(null);
        return resolvePaypal(config, requireEnabled);
    }

    public PaypalResolvedPaymentConfig resolvePaypal(PaymentConfig config, boolean requireEnabled) {
        boolean enabled = config != null ? config.isEnabled() : paymentProperties.getPaypal().isEnabled();

        if (requireEnabled && !enabled) {
            throw new AppException(ErrorCode.PAYMENT_CONFIG_DISABLED,
                    "PayPal payment configuration is disabled");
        }

        PaypalResolvedPaymentConfig resolved = new PaypalResolvedPaymentConfig(
                enabled,
                firstNonBlank(config != null ? config.getEnvironment() : null, paymentProperties.getPaypal().getEnvironment()),
                firstNonBlank(decrypt(enabled && config != null ? config.getPaypalClientIdEnc() : null), paymentProperties.getPaypal().getClientId()),
                firstNonBlank(decrypt(enabled && config != null ? config.getPaypalClientSecretEnc() : null), paymentProperties.getPaypal().getClientSecret()),
                firstNonBlank(config != null ? config.getPaypalBaseUrl() : null, paymentProperties.getPaypal().getBaseUrl()),
                firstNonBlank(config != null ? config.getPaypalReturnUrl() : null, paymentProperties.getPaypal().getReturnUrl()),
                firstNonBlank(config != null ? config.getPaypalCancelUrl() : null, paymentProperties.getPaypal().getCancelUrl()),
                firstNonBlank(config != null ? config.getPaypalWebhookId() : null, paymentProperties.getPaypal().getWebhookId()),
                firstNonBlank(config != null ? config.getPaypalCurrency() : null, paymentProperties.getPaypal().getCurrency()),
                firstNonBlank(config != null ? config.getPaypalBrandName() : null, paymentProperties.getPaypal().getBrandName()),
                firstNonBlank(config != null ? config.getPaypalLocale() : null, paymentProperties.getPaypal().getLocale()),
                firstNonBlank(config != null ? config.getPaypalUserAction() : null, paymentProperties.getPaypal().getUserAction()),
                firstNonBlank(config != null ? config.getPaypalPaymentMethodPreference() : null,
                        paymentProperties.getPaypal().getPaymentMethodPreference()),
                firstNonBlank(config != null ? config.getPaypalShippingPreference() : null,
                        paymentProperties.getPaypal().getShippingPreference()),
                config != null && config.getPaypalConversionRateVndUsd() != null
                        ? config.getPaypalConversionRateVndUsd()
                        : paymentProperties.getPaypal().getConversionRateVndToUsd(),
                positiveOrDefault(config != null ? config.getConnectTimeoutMs() : null, paymentProperties.getPaypal().getConnectTimeoutMs()),
                positiveOrDefault(config != null ? config.getReadTimeoutMs() : null, paymentProperties.getPaypal().getReadTimeoutMs())
        );

        validatePaypal(resolved);
        return resolved;
    }

    private void validateMomo(MomoResolvedPaymentConfig config) {
        if (!config.enabled()) {
            return;
        }
        if (isBlank(config.partnerCode()) || isBlank(config.accessKey()) || isBlank(config.secretKey())
                || isBlank(config.createUrl()) || isBlank(config.redirectUrl()) || isBlank(config.ipnUrl())
                || isBlank(config.requestType()) || isBlank(config.lang())) {
            throw new AppException(ErrorCode.PAYMENT_CONFIG_MISSING,
                    "MoMo payment configuration is missing required fields");
        }
        validateTimeouts(config.connectTimeoutMs(), config.readTimeoutMs());
        environment.validateMomoEndpoint(config.createUrl(), config.environment());
        environment.validatePublicUrl(config.redirectUrl(), "MoMo redirect URL", ErrorCode.PAYMENT_CONFIG_MISSING);
        environment.validatePublicUrl(config.ipnUrl(), "MoMo IPN URL", ErrorCode.PAYMENT_CONFIG_MISSING);
        var confirmed = paymentProperties.getMomo();
        validateStagingValue(config.partnerCode(), confirmed.getPartnerCode(), "MoMo partner code");
        validateStagingValue(config.accessKey(), confirmed.getAccessKey(), "MoMo access key");
        validateStagingValue(config.secretKey(), confirmed.getSecretKey(), "MoMo secret key");
    }

    private void validatePaypal(PaypalResolvedPaymentConfig config) {
        if (!config.enabled()) {
            return;
        }
        if (isBlank(config.clientId()) || isBlank(config.clientSecret()) || isBlank(config.baseUrl())
                || isBlank(config.returnUrl()) || isBlank(config.cancelUrl())
                || isBlank(config.webhookId()) || (environment.isDeployed() && isBlank(config.brandName()))) {
            throw new AppException(ErrorCode.PAYMENT_CONFIG_MISSING,
                    "PayPal payment configuration is missing required fields");
        }
        if (!"USD".equalsIgnoreCase(config.currency())) {
            throw new AppException(ErrorCode.PAYMENT_CURRENCY_UNSUPPORTED,
                    "PayPal production payments support USD only");
        }
        if (config.conversionRateVndToUsd() == null || config.conversionRateVndToUsd().signum() <= 0) {
            throw new AppException(ErrorCode.PAYMENT_CURRENCY_UNSUPPORTED,
                    "PayPal VND to USD conversion rate must be configured");
        }
        validateTimeouts(config.connectTimeoutMs(), config.readTimeoutMs());
        environment.validatePaypalEndpoint(config.baseUrl(), config.environment());
        environment.validatePublicUrl(config.returnUrl(), "PayPal return URL", ErrorCode.PAYMENT_CONFIG_MISSING);
        environment.validatePublicUrl(config.cancelUrl(), "PayPal cancel URL", ErrorCode.PAYMENT_CONFIG_MISSING);
        var confirmed = paymentProperties.getPaypal();
        validateStagingValue(config.clientId(), confirmed.getClientId(), "PayPal client ID");
        validateStagingValue(config.clientSecret(), confirmed.getClientSecret(), "PayPal client secret");
        validateStagingValue(config.webhookId(), confirmed.getWebhookId(), "PayPal webhook ID");
    }

    public void validateReturnUrl(String returnUrl) {
        if (!isBlank(returnUrl)) {
            environment.validatePublicUrl(returnUrl.trim(), "Payment return URL", ErrorCode.VALIDATION_ERROR);
        }
    }

    private void validateStagingValue(String effective, String confirmed, String field) {
        environment.validateStagingValue(effective, confirmed, field, ErrorCode.PAYMENT_CONFIG_MISSING);
    }

    private static void validateTimeouts(int connectMs, int readMs) {
        if (connectMs < MIN_TIMEOUT_MS || readMs < MIN_TIMEOUT_MS) {
            throw new AppException(ErrorCode.PAYMENT_CONFIG_MISSING,
                    "Payment connect and read timeouts must be at least 30000 ms");
        }
    }

    private String decrypt(String ciphertext) {
        return isBlank(ciphertext) ? null : paymentConfigCipher.decrypt(ciphertext);
    }

    private static int positiveOrDefault(Integer value, int fallback) {
        return value != null && value > 0 ? value : fallback;
    }

    private static String firstNonBlank(String primary, String fallback) {
        return !isBlank(primary) ? primary.trim() : (!isBlank(fallback) ? fallback.trim() : null);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
