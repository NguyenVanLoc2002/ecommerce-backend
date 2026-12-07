package com.locnguyen.ecommerce;

import com.locnguyen.ecommerce.common.config.AppProperties;
import com.locnguyen.ecommerce.common.config.CarrierProperties;
import com.locnguyen.ecommerce.common.config.ProviderEnvironment;
import com.locnguyen.ecommerce.common.config.ProviderIsolationProperties;
import com.locnguyen.ecommerce.common.config.email.SmtpEmailProperties;
import com.locnguyen.ecommerce.common.config.payment.PaymentProperties;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.security.AesGcmTextCipher;
import com.locnguyen.ecommerce.common.security.PaymentConfigCipher;
import com.locnguyen.ecommerce.domains.carrier.entity.CarrierConfig;
import com.locnguyen.ecommerce.domains.carrier.enums.CarrierProviderType;
import com.locnguyen.ecommerce.domains.carrier.repository.CarrierConfigRepository;
import com.locnguyen.ecommerce.domains.inventory.service.WarehouseService;
import com.locnguyen.ecommerce.domains.payment.config.PaymentProviderConfigResolver;
import com.locnguyen.ecommerce.domains.payment.entity.PaymentConfig;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentConfigRepository;
import com.locnguyen.ecommerce.domains.payment.dto.MomoPaymentConfigRequest;
import com.locnguyen.ecommerce.domains.payment.service.impl.PaymentConfigServiceImpl;
import com.locnguyen.ecommerce.infrastructure.email.SmtpEmailSender;
import com.locnguyen.ecommerce.infrastructure.external.ahamove.AhamoveConfigResolver;
import com.locnguyen.ecommerce.infrastructure.external.ahamove.AhamoveProperties;
import com.locnguyen.ecommerce.infrastructure.payment.mock.MockPaymentProvider;
import com.locnguyen.ecommerce.infrastructure.shipment.mock.MockCarrierProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.math.BigDecimal;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class ProviderConfigurationStartupTest {
    private static final String STAGING_ORIGINS = "https://shop.stage-commerce.com,https://api.stage-commerce.com";
    private static final String COPY_SECRET = "copied-db-secret-sentinel";

    private final PaymentConfigRepository paymentRepository = mock(PaymentConfigRepository.class);
    private final CarrierConfigRepository carrierRepository = mock(CarrierConfigRepository.class);

    @ParameterizedTest
    @ValueSource(strings = {"dev", "staging", "prod", "test"})
    void disabledProvidersNeedNoCredentials(String profile) {
        context(profile).run(app -> {
            assertThat(app).hasNotFailed();
            assertThat(app).doesNotHaveBean(SmtpEmailSender.class);
            assertThat(app.getBean(PaymentProviderConfigResolver.class).resolveMomo(false).enabled()).isFalse();
        });
    }

    @Test
    void testAcceptsReservedCorsFixtureOrigin() {
        context("test").withPropertyValues("app.cors.allowed-origins=https://admin.example.test")
                .run(app -> assertThat(app).hasNotFailed());
    }

    @Test
    void devRegistersMocksOnlyWhenExplicitlyEnabled() {
        context("dev").withPropertyValues("APP_PAYMENT_MOCK_ENABLED=true", "APP_CARRIER_MOCK_ENABLED=true")
                .run(app -> {
                    assertThat(app).hasSingleBean(MockPaymentProvider.class);
                    assertThat(app).hasSingleBean(MockCarrierProvider.class);
                });
        context("dev").run(app -> {
            assertThat(app).doesNotHaveBean(MockPaymentProvider.class);
            assertThat(app).doesNotHaveBean(MockCarrierProvider.class);
        });
    }

    @Test
    void enabledMockPaymentRequiresCallbackBaseUrl() {
        context("dev").withPropertyValues("APP_PAYMENT_MOCK_ENABLED=true", "APP_PAYMENT_BASE_CALLBACK_URL=")
                .run(app -> assertThat(app.getStartupFailure()).hasMessageContaining("Payment callback base URL"));
    }

    @ParameterizedTest
    @CsvSource({"prod, APP_PAYMENT_MOCK_ENABLED", "prod, APP_CARRIER_MOCK_ENABLED",
            "staging, APP_PAYMENT_MOCK_ENABLED", "staging, APP_CARRIER_MOCK_ENABLED"})
    void deployedProfilesRejectMockFlags(String profile, String flag) {
        context(profile).withPropertyValues(flag + "=true").run(app ->
                assertThat(app.getStartupFailure()).hasMessageContaining("must be disabled"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "staging"})
    void enablesSandboxProvidersUsingConfirmedConfig(String profile) {
        var carrier = sandboxCarrier();
        when(carrierRepository.findByEnabledTrueAndCarrierProviderType(CarrierProviderType.AHAMOVE))
                .thenReturn(List.of(carrier));
        ahamove(paypal(momo(context(profile))))
                .run(app -> {
                    assertThat(app).hasNotFailed();
                    var payment = app.getBean(PaymentProviderConfigResolver.class);
                    assertThat(payment.resolveMomo().partnerCode()).isEqualTo("synthetic-merchant");
                    assertThat(payment.resolvePaypal().webhookId()).isEqualTo("synthetic-webhook-id");
                    assertThat(app.getBean(AhamoveConfigResolver.class).resolve(carrier).phone())
                            .isEqualTo("84987654321");
                });
    }

    @ParameterizedTest
    @CsvSource({
            "dev, APP_PAYMENT_MOMO_ENABLED=true, MoMo payment configuration is missing",
            "staging, APP_PAYMENT_PAYPAL_ENABLED=true, PayPal payment configuration is missing",
            "prod, APP_PAYMENT_PAYPAL_ENABLED=true, PayPal payment configuration is missing",
            "prod, APP_CARRIER_AHAMOVE_ENABLED=true, requires an enabled AhaMove database configuration",
            "staging, CORS_ALLOWED_ORIGINS=http://localhost:5173, app.cors.allowed-origins",
            "prod, CORS_ALLOWED_ORIGINS=https://app.example.com, app.cors.allowed-origins",
            "prod, APP_CARRIER_WEBHOOK_PUBLIC_BASE_URL=https://localhost/path, Carrier webhook public base URL",
            "prod, APP_PAYMENT_BASE_CALLBACK_URL=http://api.live-commerce.com, Payment callback base URL",
            "prod, APP_PAYMENT_DEFAULT_RETURN_URL=https://store.example.org/return, Payment default return URL",
            "staging, AUTH_REFRESH_COOKIE_SECURE=false, requires Secure and HttpOnly",
            "prod, AUTH_REFRESH_COOKIE_HTTP_ONLY=false, requires Secure and HttpOnly",
            "prod, JWT_SECRET=short-signing-key, app.jwt.secret"
    })
    void rejectsInvalidEffectiveConfiguration(String profile, String setting, String diagnostic) {
        context(profile).withPropertyValues(setting).run(app ->
                assertThat(app.getStartupFailure()).hasMessageContaining(diagnostic));
    }

    @Test
    void productionRejectsSandboxEvenIfPinnedAsLive() {
        momo(context("prod")).withPropertyValues(
                "APP_PAYMENT_MOMO_ENVIRONMENT=PROD",
                "APP_PROVIDERS_MOMO_LIVE_ENDPOINT=https://test-payment.momo.vn/v2/gateway/api/create")
                .run(app -> assertThat(app.getStartupFailure()).hasMessageContaining("MoMo create endpoint"));
        paypal(context("prod")).withPropertyValues(
                "APP_PAYMENT_PAYPAL_ENVIRONMENT=LIVE",
                "APP_PROVIDERS_PAYPAL_LIVE_ENDPOINT=https://api-m.sandbox.paypal.com")
                .run(app -> assertThat(app.getStartupFailure()).hasMessageContaining("PayPal API endpoint"));
    }

    @Test
    void productionUsesExplicitLiveEndpointAndIdentityWithoutNetworkAccess() {
        momo(context("prod")).withPropertyValues(
                "APP_PAYMENT_MOMO_ENVIRONMENT=PROD",
                "APP_PAYMENT_MOMO_CREATE_URL=https://payments.synthetic-commerce.com/v2/gateway/api/create",
                "APP_PROVIDERS_MOMO_LIVE_ENDPOINT=https://payments.synthetic-commerce.com/v2/gateway/api/create")
                .run(app -> assertThat(app).hasNotFailed());
    }

    @Test
    void copiedLivePaymentRowCannotOverrideSandboxEnvironmentAtStartup() {
        PaymentConfig config = new PaymentConfig();
        config.setEnabled(true);
        config.setEnvironment("PROD");
        config.setMomoCreateUrl("https://payments.live-commerce.com/create");
        when(paymentRepository.findByProviderIgnoreCase("MOMO")).thenReturn(Optional.of(config));

        momo(context("staging")).run(app ->
                assertThat(app.getStartupFailure()).hasMessageContaining("MoMo create endpoint"));
    }

    @Test
    void copiedLiveCarrierRowIsRejectedBeforeCredentialsCanBeUsed() {
        var config = sandboxCarrier();
        config.setBaseUrl("https://shipping.live-commerce.com");
        when(carrierRepository.findByEnabledTrueAndCarrierProviderType(CarrierProviderType.AHAMOVE))
                .thenReturn(List.of(config));
        context("staging").withPropertyValues(
                "APP_CARRIER_AHAMOVE_API_KEY=synthetic-carrier-api-key",
                "APP_CARRIER_AHAMOVE_PHONE=84987654321")
                .run(app -> assertThat(app.getStartupFailure()).hasMessageContaining("AhaMove API endpoint"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void stagingRejectsOutOfRangePickupCoordinatesFromDatabase(boolean legacyJson) {
        var config = sandboxCarrier();
        if (legacyJson) {
            config.setPickupLng(null);
            config.setConfigJson("{\"pickupLng\":181}");
        } else {
            config.setPickupLat(BigDecimal.valueOf(-91));
        }
        when(carrierRepository.findByEnabledTrueAndCarrierProviderType(CarrierProviderType.AHAMOVE))
                .thenReturn(List.of(config));
        ahamove(context("staging")).run(app ->
                assertThat(app.getStartupFailure()).hasMessageContaining("AhaMove pickup coordinates are out of range"));
    }

    @Test
    void stagingAcceptsTrailingSlashOnConfiguredOrigins() {
        momo(context("staging")).withPropertyValues(
                "CORS_ALLOWED_ORIGINS=https://shop.stage-commerce.com/",
                "APP_PROVIDERS_STAGING_PUBLIC_ORIGINS=https://shop.stage-commerce.com/,https://api.stage-commerce.com/")
                .run(app -> assertThat(app).hasNotFailed());
    }

    @Test
    void stagingRejectsCopiedCallbackOriginAndUnconfirmedSmtp() {
        momo(context("staging")).withPropertyValues(
                "APP_PAYMENT_MOMO_IPN_URL=https://api.prod-commerce.com/ipn")
                .run(app -> assertThat(app.getStartupFailure()).hasMessageContaining("MoMo IPN URL"));
        context("staging").withPropertyValues("APP_EMAIL_SMTP_ENABLED=true")
                .run(app -> assertThat(app.getStartupFailure())
                        .hasRootCauseMessage("app.email.smtp.sandbox-confirmed must explicitly confirm an isolated test SMTP account"));
    }

    @Test
    void stagingAdminAndRuntimeRejectChangedIdentityWithoutExposingCredentials(CapturedOutput output) {
        momo(context("staging")).run(app -> {
            var admin = app.getBean(PaymentConfigServiceImpl.class);
            var resolver = app.getBean(PaymentProviderConfigResolver.class);
            var cipher = app.getBean(PaymentConfigCipher.class);

            var request = new MomoPaymentConfigRequest();
            request.setEnabled(true);
            request.setSecretKey(COPY_SECRET);
            assertThatThrownBy(() -> admin.updateMomoConfig(request))
                    .isInstanceOf(AppException.class)
                    .hasMessageContaining("deployment-confirmed staging value")
                    .hasMessageNotContaining(COPY_SECRET);
            verify(paymentRepository, never()).save(any());

            var copied = new PaymentConfig();
            copied.setEnabled(true);
            copied.setMomoSecretKeyEnc(cipher.encrypt(COPY_SECRET));
            assertThat(copied.getMomoSecretKeyEnc()).doesNotContain(COPY_SECRET);
            assertThat(cipher.decrypt(copied.getMomoSecretKeyEnc())).isEqualTo(COPY_SECRET);
            when(paymentRepository.findByProviderIgnoreCase("MOMO")).thenReturn(Optional.of(copied));
            assertThatThrownBy(resolver::resolveMomo).hasMessageContaining("staging value")
                    .hasMessageNotContaining(COPY_SECRET);

            copied.setEnabled(false);
            copied.setMomoSecretKeyEnc("ciphertext-from-another-environment");
            assertThat(resolver.resolveMomo(false).enabled()).isFalse();
            assertThatThrownBy(() -> resolver.validateReturnUrl("https://shop.prod-commerce.com/return"))
                    .hasMessageContaining("Payment return URL");
        });
        assertThat(output.getAll()).doesNotContain(COPY_SECRET);
    }

    private ApplicationContextRunner context(String profile) {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(ProviderTestConfiguration.class)
                .withBean(PaymentConfigRepository.class, () -> paymentRepository)
                .withBean(CarrierConfigRepository.class, () -> carrierRepository)
                .withBean(WarehouseService.class, () -> mock(WarehouseService.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withPropertyValues(
                        "spring.profiles.active=" + profile,
                        "DB_URL=jdbc:mariadb://localhost:3306/synthetic",
                        "DB_USERNAME=synthetic-user",
                        "DB_PASSWORD=synthetic-password",
                        "JWT_SECRET=synthetic-provider-startup-signing-key",
                        "CORS_ALLOWED_ORIGINS=https://shop.stage-commerce.com",
                        "APP_PROVIDERS_STAGING_PUBLIC_ORIGINS=" + STAGING_ORIGINS,
                        "APP_PAYMENT_MOCK_ENABLED=false",
                        "APP_PAYMENT_CONFIG_ENCRYPTION_KEY=" + Base64.getEncoder().encodeToString(new byte[32]));
    }

    private static ApplicationContextRunner momo(ApplicationContextRunner context) {
        return context.withPropertyValues(
                "APP_PAYMENT_MOMO_ENABLED=true",
                "APP_PAYMENT_MOMO_PARTNER_CODE=synthetic-merchant",
                "APP_PAYMENT_MOMO_ACCESS_KEY=synthetic-access-key",
                "APP_PAYMENT_MOMO_SECRET_KEY=synthetic-momo-secret",
                "APP_PAYMENT_MOMO_REDIRECT_URL=https://shop.stage-commerce.com/return",
                "APP_PAYMENT_MOMO_IPN_URL=https://api.stage-commerce.com/ipn");
    }

    private static ApplicationContextRunner paypal(ApplicationContextRunner context) {
        return context.withPropertyValues(
                "APP_PAYMENT_PAYPAL_ENABLED=true",
                "APP_PAYMENT_PAYPAL_CLIENT_ID=synthetic-client-id",
                "APP_PAYMENT_PAYPAL_CLIENT_SECRET=synthetic-paypal-secret",
                "APP_PAYMENT_PAYPAL_WEBHOOK_ID=synthetic-webhook-id",
                "APP_PAYMENT_PAYPAL_BRAND_NAME=Synthetic Shop",
                "APP_PAYMENT_PAYPAL_CONVERSION_RATE_VND_TO_USD=25000",
                "APP_PAYMENT_PAYPAL_RETURN_URL=https://shop.stage-commerce.com/return",
                "APP_PAYMENT_PAYPAL_CANCEL_URL=https://shop.stage-commerce.com/cancel");
    }

    private static ApplicationContextRunner ahamove(ApplicationContextRunner context) {
        return context.withPropertyValues(
                "APP_CARRIER_AHAMOVE_ENABLED=true",
                "APP_CARRIER_AHAMOVE_API_KEY=synthetic-carrier-api-key",
                "APP_CARRIER_AHAMOVE_PHONE=84987654321",
                "APP_CARRIER_AHAMOVE_BRAND_NAME=Synthetic Shop",
                "APP_CARRIER_AHAMOVE_WEBHOOK_TOKEN=synthetic-webhook-token",
                "APP_CARRIER_WEBHOOK_PUBLIC_BASE_URL=https://api.stage-commerce.com");
    }

    private static CarrierConfig sandboxCarrier() {
        var carrier = new CarrierConfig();
        carrier.setEnabled(true);
        carrier.setPickupAddress("Synthetic warehouse");
        carrier.setPickupPhone("84987654321");
        carrier.setPickupLat(BigDecimal.TEN);
        carrier.setPickupLng(BigDecimal.valueOf(106));
        return carrier;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({AppProperties.class, CarrierProperties.class, PaymentProperties.class,
            AhamoveProperties.class, ProviderIsolationProperties.class, SmtpEmailProperties.class})
    @Import({ProviderEnvironment.class, ProviderConfigurationStartup.class, PaymentProviderConfigResolver.class,
            AhamoveConfigResolver.class, PaymentConfigServiceImpl.class, PaymentConfigCipher.class,
            AesGcmTextCipher.class, MockPaymentProvider.class, MockCarrierProvider.class, SmtpEmailSender.class})
    static class ProviderTestConfiguration {}
}
