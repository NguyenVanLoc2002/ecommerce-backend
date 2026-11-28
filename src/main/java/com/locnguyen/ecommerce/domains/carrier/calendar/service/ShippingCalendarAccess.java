package com.locnguyen.ecommerce.domains.carrier.calendar.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.user.service.AdminActorLookup;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@EnableConfigurationProperties(ShippingCalendarAccess.Settings.class)
public class ShippingCalendarAccess {
    @ConfigurationProperties(prefix = "app.shipping.calendars")
    public record Settings(Set<UUID> managers) {
        public Settings {
            managers = managers == null ? Set.of() : Set.copyOf(managers);
        }
    }

    private final AdminActorLookup actors;
    private final Settings settings;

    UUID requireManager() {
        UUID actor = actors.requireActiveAdmin();
        if (!settings.managers().contains(actor)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return actor;
    }
}
