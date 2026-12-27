package com.locnguyen.ecommerce.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.services.s3.S3Client;

class StorageConfigurationContractTest {
    private static final String CATALOG = "CATALOG_ASSETS";
    private static final String REVIEW = "REVIEW_IMAGES";
    private static final String PRIVATE = "PRIVATE_ASSETS";
    private static final String LEGACY = "R2";

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withPropertyValues("spring.config.location=classpath:config/storage.properties")
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(StorageConfiguration.class, R2StorageConfig.class, R2StorageService.class,
                    DisabledStorageService.class, ReviewImageStorageConfig.class, PrivateStorageConfig.class);

    static Stream<Arguments> flagCombinations() {
        return IntStream.range(0, 8).mapToObj(flags ->
                Arguments.of((flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0));
    }

    @ParameterizedTest
    @MethodSource("flagCombinations")
    void eachGroupStartsOnlyWhenItsFlagIsEnabled(boolean catalog, boolean review, boolean privateAssets) {
        Map<String, Object> env = new HashMap<>();
        configure(env, CATALOG, catalog);
        configure(env, REVIEW, review);
        configure(env, PRIVATE, privateAssets);
        withStorageEnvironment(env).run(application -> {
            assertThat(application).hasNotFailed().hasSingleBean(StorageService.class);
            assertThat(application.getBean(StorageService.class)).isInstanceOf(
                    catalog ? R2StorageService.class : DisabledStorageService.class);
            assertThat(application.getBean(ReviewImageStorage.class).enabled()).isEqualTo(review);
            assertThat(application.getBean(R2StorageProperties.class).isEnabled()).isEqualTo(catalog);
            assertThat(application.getBean(ReviewImageStorageProperties.class).isEnabled()).isEqualTo(review);
            assertThat(application.getBeansOfType(PrivateAssetStorageProperties.class)).hasSize(privateAssets ? 1 : 0);
            assertThat(application.getBeansOfType(PrivateObjectStorage.class)).hasSize(privateAssets ? 1 : 0);
            assertThat(application.getBeansOfType(ClamAvScanner.class)).hasSize(privateAssets ? 1 : 0);
        });
    }

    @Test
    void flagsDefaultToOffAndDisabledGroupsNeedNoConnectionSettings() {
        withStorageEnvironment(Map.of(key(PRIVATE, "CLAMAV_PORT"), "unused")).run(application -> {
            assertThat(application).hasNotFailed().hasSingleBean(DisabledStorageService.class);
            assertThat(application.getBean(ReviewImageStorage.class).enabled()).isFalse();
            assertThat(application).doesNotHaveBean(PrivateObjectStorage.class).doesNotHaveBean(S3Client.class);
        });
    }

    @Test
    void legacyEnvironmentAloneStillStartsCatalogStorage() {
        Map<String, Object> env = new HashMap<>();
        configure(env, LEGACY, true);
        withStorageEnvironment(env).run(application -> {
            assertThat(application).hasNotFailed().hasSingleBean(R2StorageService.class);
            assertClient(application.getBean(S3Client.class), "r2");
            assertThat(application.getBean(R2StorageProperties.class).getBucket()).isEqualTo("r2-bucket");
        });
    }

    @Test
    void canonicalCatalogValuesTakePrecedenceAndUnsetFieldsUseLegacyValues() {
        Map<String, Object> env = new HashMap<>();
        configure(env, LEGACY, true);
        env.put(key(CATALOG, "BUCKET"), "canonical-bucket");
        env.put(key(LEGACY, "CLEANUP_FIXED_DELAY_MS"), "1234");
        withStorageEnvironment(env).run(application -> {
            assertThat(application).hasNotFailed().hasSingleBean(R2StorageService.class);
            R2StorageProperties properties = application.getBean(R2StorageProperties.class);
            assertThat(properties.getBucket()).isEqualTo("canonical-bucket");
            assertThat(properties.getEndpoint()).isEqualTo("http://r2.example.test");
            assertThat(properties.getCleanupFixedDelayMs()).isEqualTo(1234);
            assertThat(application.getEnvironment().getProperty("app.storage.catalog-assets.cleanup-fixed-delay-ms"))
                    .isEqualTo("1234");
        });

        env.put(key(CATALOG, "ENABLED"), "false");
        withStorageEnvironment(env).run(application ->
                assertThat(application).hasNotFailed().hasSingleBean(DisabledStorageService.class));

        env.put(key(CATALOG, "ENABLED"), "true");
        env.put(key(CATALOG, "SECRET_ACCESS_KEY"), "");
        withStorageEnvironment(env).run(application -> assertThat(application)
                .getFailure().hasRootCauseMessage(
                        "app.storage.catalog-assets.secret-access-key must be configured when storage is enabled"));

        env.put(key(CATALOG, "SECRET_ACCESS_KEY"), "synthetic key");
        withStorageEnvironment(env).run(application -> assertThat(application)
                .getFailure().hasRootCauseMessage("app.storage.catalog-assets.secret-access-key must not contain whitespace"));
    }

    @ParameterizedTest
    @ValueSource(strings = {CATALOG, REVIEW, PRIVATE})
    void emptyFlagIsRejectedWithoutFallingBack(String group) {
        Map<String, Object> env = new HashMap<>();
        configure(env, LEGACY, true);
        env.put(key(group, "ENABLED"), "");
        withStorageEnvironment(env).run(application -> assertThat(application).getFailure()
                .hasRootCauseMessage("app.storage." + group.toLowerCase(Locale.ROOT).replace('_', '-')
                        + ".enabled must be true or false"));
    }

    @Test
    void legacySpringPropertyNamesStillBind() {
        Map<String, Object> env = new HashMap<>();
        configure(env, LEGACY, true);
        env.remove(key(LEGACY, "BUCKET"));
        withStorageEnvironment(env).withPropertyValues("app.storage.r2.bucket=legacy-spring-bucket")
                .run(application -> {
                    assertThat(application).hasNotFailed().hasSingleBean(R2StorageService.class);
                    assertThat(application.getBean(R2StorageProperties.class).getBucket())
                            .isEqualTo("legacy-spring-bucket");
                });
    }

    @Test
    void canonicalSpringPropertyOverridesCanonicalAndLegacyEnvironment() {
        Map<String, Object> env = new HashMap<>();
        configure(env, LEGACY, true);
        configure(env, CATALOG, true);
        withStorageEnvironment(env).withPropertyValues("app.storage.catalog-assets.enabled=false",
                        "app.storage.catalog-assets.bucket=spring-bucket")
                .run(application -> {
                    assertThat(application).hasNotFailed().hasSingleBean(DisabledStorageService.class);
                    assertThat(application.getBean(R2StorageProperties.class).getBucket()).isEqualTo("spring-bucket");
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {CATALOG, REVIEW, PRIVATE})
    void enabledGroupRejectsBlankCredentials(String group) {
        Map<String, Object> env = new HashMap<>();
        configure(env, group, true);
        env.put(key(group, "ACCESS_KEY_ID"), "");
        withStorageEnvironment(env).run(application -> assertThat(application).getFailure()
                .hasRootCauseMessage("app.storage." + group.toLowerCase(Locale.ROOT).replace('_', '-')
                        + ".access-key-id must be configured when storage is enabled"));
    }

    @ParameterizedTest
    @ValueSource(strings = {CATALOG, REVIEW, PRIVATE})
    void enabledGroupRejectsMissingCredentials(String group) {
        Map<String, Object> env = new HashMap<>();
        configure(env, group, true);
        env.remove(key(group, "SECRET_ACCESS_KEY"));
        withStorageEnvironment(env).run(application -> assertThat(application).getFailure()
                .hasRootCauseMessage("app.storage." + group.toLowerCase(Locale.ROOT).replace('_', '-')
                        + ".secret-access-key must be configured when storage is enabled"));
    }

    @Test
    void rejectsBucketCollisionsWithEnabledOrDisabledGroups() {
        Map<String, Object> env = new HashMap<>();
        configure(env, REVIEW, true);
        env.put(key(LEGACY, "BUCKET"), "review-images-bucket");
        withStorageEnvironment(env).run(application -> assertThat(application).getFailure()
                .hasRootCauseMessage("Review images require a dedicated R2 bucket"));

        configure(env, REVIEW, false);
        configure(env, PRIVATE, true);
        env.put(key(REVIEW, "BUCKET"), "private-assets-bucket");
        withStorageEnvironment(env).run(application -> assertThat(application).getFailure()
                .hasRootCauseMessage("Private assets require a dedicated R2 bucket"));
    }

    @ParameterizedTest
    @ValueSource(strings = {CATALOG, REVIEW})
    void enabledGroupRejectsReuseOfDisabledPrivateBucket(String group) {
        Map<String, Object> env = new HashMap<>();
        configure(env, group, true);
        env.put(key(PRIVATE, "BUCKET"), env.get(key(group, "BUCKET")));
        withStorageEnvironment(env).run(application -> assertThat(application).getFailure()
                .hasRootCauseMessage("Private assets require a dedicated R2 bucket"));
    }

    @Test
    void enabledLegacyCatalogRejectsReuseOfDisabledReviewBucket() {
        Map<String, Object> env = new HashMap<>();
        configure(env, LEGACY, true);
        env.put(key(REVIEW, "BUCKET"), "r2-bucket");
        withStorageEnvironment(env).run(application -> assertThat(application).getFailure()
                .hasRootCauseMessage("Review images require a dedicated R2 bucket"));
    }

    @Test
    void storageClientsAndPresignersUseTheirOwnEndpointAndCredentials() {
        Map<String, Object> env = new HashMap<>();
        configure(env, CATALOG, true);
        configure(env, REVIEW, true);
        configure(env, PRIVATE, true);
        withStorageEnvironment(env).run(application -> {
            assertThat(application).hasNotFailed();
            R2ReviewImageStorage review = application.getBean(R2ReviewImageStorage.class);
            R2PrivateObjectStorage privateStorage = application.getBean(R2PrivateObjectStorage.class);
            assertClient(application.getBean(S3Client.class), "catalog-assets");
            assertClient((S3Client) ReflectionTestUtils.getField(review, "client"), "review-images");
            assertClient((S3Client) ReflectionTestUtils.getField(privateStorage, "client"), "private-assets");
            assertThat(ReflectionTestUtils.getField(review, "bucket")).isEqualTo("review-images-bucket");

            Duration ttl = Duration.ofMinutes(1);
            String catalogUpload = application.getBean(StorageService.class)
                    .presignPut("synthetic", "image/png", ttl).url();
            String privateUpload = privateStorage.presignUpload("synthetic", "image/png", 1, ttl);
            assertThat(catalogUpload.contains("catalog-assets.example.test")
                    && catalogUpload.contains("catalog-assets-bucket")
                    && catalogUpload.contains("X-Amz-Credential=catalog-assets-key")).isTrue();
            assertThat(privateUpload.contains("private-assets.example.test/private-assets-bucket")
                    && privateUpload.contains("X-Amz-Credential=private-assets-key")).isTrue();
        });
    }

    private ApplicationContextRunner withStorageEnvironment(Map<String, Object> env) {
        return context.withInitializer(application -> application.getEnvironment().getPropertySources().replace(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, env)));
    }

    private static void configure(Map<String, Object> env, String group, boolean enabled) {
        env.put(key(group, "ENABLED"), Boolean.toString(enabled));
        if (enabled) {
            String name = group.toLowerCase(Locale.ROOT).replace('_', '-');
            env.put(key(group, "ENDPOINT"), "http://" + name + ".example.test");
            env.put(key(group, "BUCKET"), name + "-bucket");
            env.put(key(group, "ACCESS_KEY_ID"), name + "-key");
            env.put(key(group, "SECRET_ACCESS_KEY"), name + "-secret");
            if (PRIVATE.equals(group)) {
                env.put(key(group, "CLAMAV_HOST"), "localhost");
            }
            if (CATALOG.equals(group) || LEGACY.equals(group)) {
                env.put(key(group, "PUBLIC_BASE_URL"), "https://assets.example.test");
            }
        }
    }

    private static String key(String group, String suffix) {
        return "APP_STORAGE_" + group + "_" + suffix;
    }

    private static void assertClient(S3Client client, String group) {
        var config = client.serviceClientConfiguration();
        assertThat(config.endpointOverride()).hasValue(URI.create("http://" + group + ".example.test"));
        var identity = config.credentialsProvider().resolveIdentity().join();
        assertThat(identity.accessKeyId()).isEqualTo(group + "-key");
    }

    @Nested
    @SpringBootTest(classes = {StorageConfiguration.class, R2StorageConfig.class, R2StorageService.class},
            webEnvironment = SpringBootTest.WebEnvironment.NONE)
    @TestPropertySource(properties = {
            "spring.config.location=classpath:config/storage.properties",
            "APP_STORAGE_CATALOG_ASSETS_ENABLED=false",
            "APP_STORAGE_CATALOG_ASSETS_BUCKET=canonical-env-bucket",
            "APP_STORAGE_R2_ENDPOINT=http://r2.example.test",
            "APP_STORAGE_R2_ACCESS_KEY_ID=r2-key",
            "APP_STORAGE_R2_SECRET_ACCESS_KEY=r2-secret",
            "APP_STORAGE_R2_PUBLIC_BASE_URL=https://assets.example.test"
    })
    class DynamicOverrides {
        @DynamicPropertySource
        static void storageOverrides(DynamicPropertyRegistry registry) {
            registry.add("app.storage.catalog-assets.enabled", () -> true);
            registry.add("app.storage.catalog-assets.bucket", () -> "dynamic-bucket");
        }

        @Test
        void dynamicPropertiesOverrideEnvironmentAndDriveBeanConditions(
                @Autowired R2StorageService storage, @Autowired R2StorageProperties properties) {
            assertThat(properties.isEnabled()).isTrue();
            assertThat(properties.getBucket()).isEqualTo("dynamic-bucket");
            assertThat(storage.presignPut("synthetic", "image/png", Duration.ofMinutes(1)).url())
                    .contains("dynamic-bucket");
        }
    }
}
