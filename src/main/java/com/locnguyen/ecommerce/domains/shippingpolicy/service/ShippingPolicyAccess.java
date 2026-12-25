package com.locnguyen.ecommerce.domains.shippingpolicy.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.shippingpolicy.model.ShippingPolicyModels;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Account;
import com.locnguyen.ecommerce.domains.user.permission.service.EffectivePermissions;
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
    private final EffectivePermissions permissions;

    ShippingPolicyAccess(Settings settings, AdminActorLookup actors, EffectivePermissions permissions) {
        this.settings = settings;
        this.actors = actors;
        this.permissions = permissions;
    }

    public ShippingPolicyModels.Capabilities capabilities() {
        Account account = readAccount();
        boolean write = canWrite(account);
        return new ShippingPolicyModels.Capabilities(true, write && settings.editors().contains(account.id()),
                write && settings.publishers().contains(account.id()), settings.publicationEnabled());
    }

    UUID requireRead() {
        return readAccount().id();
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

    boolean canPublishRevision(UUID editor) {
        if (!settings.publicationEnabled() || editor == null) return false;
        return SecurityUtils.getCurrentUsername().flatMap(permissions::activeAccount)
                .filter(this::canWrite)
                .filter(account -> settings.publishers().contains(account.id()) && !account.id().equals(editor))
                .isPresent();
    }

    boolean canRead() {
        return readableAccount().isPresent();
    }

    private Account readAccount() {
        return readableAccount().orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    private java.util.Optional<Account> readableAccount() {
        if (!SecurityUtils.hasAuthority("staff-session") || !SecurityUtils.hasPermission("shipping.policy.read")) {
            return java.util.Optional.empty();
        }
        return SecurityUtils.getCurrentUsername().flatMap(permissions::activeAccount)
                .filter(account -> account.roles().stream().anyMatch(role -> role != RoleName.CUSTOMER))
                .filter(account -> permissions.hasCurrentGlobalPermission(account.id(), "shipping.policy.read"));
    }

    private boolean canWrite(Account account) {
        return SecurityUtils.hasAuthority("staff-session")
                && (account.roles().contains(RoleName.ADMIN) || account.roles().contains(RoleName.SUPER_ADMIN))
                && SecurityUtils.hasPermission("shipping.policy.write")
                && permissions.hasCurrentGlobalPermission(account.id(), "shipping.policy.write");
    }

    private UUID require(Set<UUID> allowed) {
        UUID actor = actors.requireActiveAdmin();
        if (!SecurityUtils.hasPermission("shipping.policy.write")
                || !permissions.hasCurrentGlobalPermission(actor, "shipping.policy.write") || !allowed.contains(actor)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return actor;
    }
}
