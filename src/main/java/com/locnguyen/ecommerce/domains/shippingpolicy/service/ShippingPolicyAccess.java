package com.locnguyen.ecommerce.domains.shippingpolicy.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.shippingpolicy.model.ShippingPolicyModels;
import com.locnguyen.ecommerce.domains.user.service.AdminActorLookup;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(ShippingPolicyAccess.Settings.class)
public class ShippingPolicyAccess {
    @ConfigurationProperties(prefix = "app.shipping.policy")
    public record Settings(boolean publicationEnabled, Set<UUID> editors, Set<UUID> publishers) {
        public Settings {
            editors = editors == null ? Set.of() : Set.copyOf(editors);
            publishers = publishers == null ? Set.of() : Set.copyOf(publishers);
        }
    }

    private final Settings settings;
    private final AdminActorLookup actors;

    ShippingPolicyAccess(Settings settings, AdminActorLookup actors) {
        this.settings = settings;
        this.actors = actors;
    }

    public ShippingPolicyModels.Capabilities capabilities() {
        UUID actor = actor();
        return new ShippingPolicyModels.Capabilities(settings.editors().contains(actor),
                settings.publishers().contains(actor), settings.publicationEnabled());
    }

    UUID requireRead() {
        UUID actor = actor();
        if (settings.editors().contains(actor) || settings.publishers().contains(actor)) {
            return actor;
        }
        throw new AppException(ErrorCode.FORBIDDEN);
    }

    UUID requireEdit() {
        return require(settings.editors());
    }

    UUID requirePublish() {
        return require(settings.publishers());
    }

    boolean publicationEnabled() {
        return settings.publicationEnabled();
    }

    private UUID require(Set<UUID> allowed) {
        UUID actor = actor();
        if (!allowed.contains(actor)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return actor;
    }

    private UUID actor() {
        return actors.requireActiveAdmin();
    }
}
