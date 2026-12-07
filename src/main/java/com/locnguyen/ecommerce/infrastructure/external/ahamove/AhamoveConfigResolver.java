package com.locnguyen.ecommerce.infrastructure.external.ahamove;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.config.CarrierProperties;
import com.locnguyen.ecommerce.common.config.ProviderEnvironment;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.security.AesGcmTextCipher;
import com.locnguyen.ecommerce.domains.carrier.entity.CarrierConfig;
import com.locnguyen.ecommerce.domains.inventory.dto.WarehousePickupLocation;
import com.locnguyen.ecommerce.domains.inventory.service.WarehouseService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Component
@RequiredArgsConstructor
public class AhamoveConfigResolver {

    private final AesGcmTextCipher textCipher;
    private final AhamoveProperties properties;
    private final ObjectMapper objectMapper;
    private final WarehouseService warehouseService;
    private final CarrierProperties carrierProperties;
    private final ProviderEnvironment environment;

    public AhamoveResolvedConfig resolve(CarrierConfig config) {
        return resolve(config, true, true, true, false);
    }

    public AhamoveResolvedConfig resolveAllowDisabled(CarrierConfig config) {
        return resolve(config, false, true, true, false);
    }

    public AhamoveResolvedConfig resolveExplicit(CarrierConfig config) {
        return resolve(config, true, false, true, false);
    }

    public AhamoveResolvedConfig resolveAllowDisabledExplicit(CarrierConfig config) {
        return resolve(config, false, false, true, true);
    }

    public AhamoveResolvedConfig resolveForExistingShipment(CarrierConfig config) {
        return resolve(config, true, true, false, false);
    }

    private AhamoveResolvedConfig resolve(
            CarrierConfig config, boolean requireEnabled, boolean allowPropertyFallback, boolean requirePickup,
            boolean connectionTest) {
        if (config == null) {
            throw new AppException(ErrorCode.CARRIER_CONFIG_MISSING,
                    "AhaMove carrier config is missing");
        }
        if (requireEnabled && !config.isEnabled()) {
            throw new AppException(ErrorCode.CARRIER_CONFIG_DISABLED,
                    "AhaMove carrier config is disabled");
        }

        AhamoveConfigData data = parseConfigData(config.getConfigJson());
        WarehousePickupLocation pickupLocation = requirePickup ? resolvePickupLocation(config) : null;
        String baseUrl = firstNonBlank(config.getBaseUrl(), properties.getBaseUrl());
        String apiKey = allowPropertyFallback
                ? firstNonBlank(decrypt(config.getApiKeyEnc()), properties.getApiKey())
                : firstNonBlank(decrypt(config.getApiKeyEnc()));
        String phone = allowPropertyFallback
                ? firstNonBlank(config.getProviderAccountPhone(), data.getPhone(), properties.getPhone())
                : firstNonBlank(config.getProviderAccountPhone(), data.getPhone());
        String brandName = allowPropertyFallback
                ? firstNonBlank(config.getProviderBrandName(), data.getBrandName(), properties.getBrandName())
                : firstNonBlank(config.getProviderBrandName(), data.getBrandName());
        String storedWebhookToken = firstNonBlank(decrypt(config.getWebhookSecretEnc()),
                environment.isDeployed() ? null : data.getWebhookToken());
        String webhookToken = allowPropertyFallback
                ? firstNonBlank(storedWebhookToken, properties.getWebhookToken())
                : storedWebhookToken;
        String pickupAddress = pickupLocation != null
                ? pickupLocation.address()
                : firstNonBlank(config.getPickupAddress(), data.getPickupAddress());
        String pickupShortAddress = pickupLocation != null
                ? pickupLocation.shortAddress()
                : firstNonBlank(config.getPickupShortAddress(), data.getPickupShortAddress());
        String pickupName = pickupLocation != null
                ? pickupLocation.contactName()
                : firstNonBlank(config.getPickupName(), data.getPickupName(), brandName);
        String pickupPhone = pickupLocation != null
                ? pickupLocation.contactPhone()
                : firstNonBlank(config.getPickupPhone(), data.getPickupPhone(), phone);
        String groupServiceId = allowPropertyFallback
                ? firstNonBlank(config.getDefaultServiceCode(), data.getGroupServiceId(), properties.getGroupServiceId())
                : firstNonBlank(config.getDefaultServiceCode(), data.getGroupServiceId());
        String paymentMethod = allowPropertyFallback
                ? firstNonBlank(config.getDefaultPaymentMethod(), data.getPaymentMethod(), properties.getPaymentMethod())
                : firstNonBlank(config.getDefaultPaymentMethod(), data.getPaymentMethod());
        List<AhamoveConfigData.RequestOption> groupRequests = data.getGroupRequests() != null
                ? data.getGroupRequests()
                : new ArrayList<>();

        if (isBlank(baseUrl)) {
            throw new AppException(ErrorCode.CARRIER_CONFIG_MISSING,
                    "AhaMove baseUrl is not configured");
        }
        if (isBlank(apiKey)) {
            throw new AppException(ErrorCode.CARRIER_CONFIG_MISSING,
                    "AhaMove apiKey is not configured");
        }
        if (isBlank(phone)) {
            throw new AppException(ErrorCode.CARRIER_CONFIG_MISSING,
                    "AhaMove phone is not configured");
        }
        if (requirePickup && isBlank(pickupAddress)) {
            throw new AppException(ErrorCode.CARRIER_CONFIG_MISSING,
                    "AhaMove pickupAddress must be configured in carrier configJson");
        }

        AhamoveResolvedConfig resolved = new AhamoveResolvedConfig(
                normalizeBaseUrl(baseUrl),
                apiKey.trim(),
                phone.trim(),
                brandName != null ? brandName.trim() : null,
                trimToNull(webhookToken),
                trimToNull(pickupAddress),
                trimToNull(pickupShortAddress),
                pickupName != null ? pickupName.trim() : null,
                pickupPhone != null ? pickupPhone.trim() : null,
                pickupLocation != null ? pickupLocation.latitude() : firstNonNull(config.getPickupLat(), data.getPickupLat()),
                pickupLocation != null ? pickupLocation.longitude() : firstNonNull(config.getPickupLng(), data.getPickupLng()),
                groupServiceId != null ? groupServiceId.trim() : null,
                paymentMethod != null ? paymentMethod.trim() : null,
                groupRequests
        );
        validateEnvironment(resolved, requirePickup, connectionTest);
        return resolved;
    }

    private void validateEnvironment(AhamoveResolvedConfig config, boolean requirePickup, boolean connectionTest) {
        environment.validateAhamoveEndpoint(config.apiBaseUrl());
        environment.validateStagingValue(config.apiKey(), properties.getApiKey(), "AhaMove API key",
                ErrorCode.CARRIER_CONFIG_MISSING);
        environment.validateStagingValue(config.phone(), properties.getPhone(), "AhaMove phone",
                ErrorCode.CARRIER_CONFIG_MISSING);
        if (requirePickup && (outOfRange(config.pickupLat(), 90) || outOfRange(config.pickupLng(), 180))) {
            throw new AppException(ErrorCode.CARRIER_CONFIG_MISSING, "AhaMove pickup coordinates are out of range");
        }
        if (!environment.isDeployed() || connectionTest) {
            return;
        }
        if (isBlank(config.webhookToken()) || isBlank(config.brandName())) {
            throw new AppException(ErrorCode.CARRIER_CONFIG_MISSING,
                    "AhaMove brand name and webhook token are required");
        }
        if (requirePickup && (isBlank(config.pickupPhone()) || config.pickupLat() == null
                || config.pickupLng() == null || isBlank(config.groupServiceId()))) {
            throw new AppException(ErrorCode.CARRIER_CONFIG_MISSING,
                    "AhaMove pickup phone, coordinates and default service code are required");
        }
        environment.validatePublicBaseUrl(carrierProperties.getWebhookPublicBaseUrl(), "Carrier webhook public base URL",
                ErrorCode.CARRIER_CONFIG_MISSING);
        environment.validateStagingValue(config.webhookToken(), properties.getWebhookToken(), "AhaMove webhook token",
                ErrorCode.CARRIER_CONFIG_MISSING);
    }

    private static boolean outOfRange(BigDecimal coordinate, int limit) {
        return coordinate != null && coordinate.abs().compareTo(BigDecimal.valueOf(limit)) > 0;
    }

    private AhamoveConfigData parseConfigData(String configJson) {
        if (isBlank(configJson)) {
            return new AhamoveConfigData();
        }
        try {
            return objectMapper.readValue(configJson, AhamoveConfigData.class);
        } catch (Exception ex) {
            throw new AppException(ErrorCode.CARRIER_CONFIG_MISSING,
                    "AhaMove configJson is invalid");
        }
    }

    private WarehousePickupLocation resolvePickupLocation(CarrierConfig config) {
        if (config.getDefaultPickupWarehouseId() == null) {
            return null;
        }
        return warehouseService.getPickupLocation(config.getDefaultPickupWarehouseId());
    }

    private String decrypt(String encryptedValue) {
        if (isBlank(encryptedValue)) {
            return null;
        }
        return textCipher.decrypt(encryptedValue);
    }

    private String normalizeBaseUrl(String value) {
        String normalized = value.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.endsWith("/v3")) {
            normalized = normalized.substring(0, normalized.length() - 3);
        }
        return normalized;
    }

    private String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            String normalized = trimToNull(candidate);
            if (normalized != null) {
                return normalized;
            }
        }
        return null;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private <T> T firstNonNull(T first, T second) {
        return first != null ? first : second;
    }

    private boolean isBlank(String value) {
        return trimToNull(value) == null;
    }
}
