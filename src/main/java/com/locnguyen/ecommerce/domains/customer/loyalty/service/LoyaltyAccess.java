package com.locnguyen.ecommerce.domains.customer.loyalty.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.user.service.ActiveActorLookup;
import com.locnguyen.ecommerce.domains.user.service.ActiveActorLookup.Actor;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(LoyaltyAccess.StaffGroups.class)
public class LoyaltyAccess {
    private final ActiveActorLookup actors;
    private final StaffGroups groups;

    public LoyaltyAccess(ActiveActorLookup actors, StaffGroups groups) {
        this.actors = actors;
        this.groups = groups;
    }

    public enum Permission { CUSTOMER, READ, HISTORY, CATALOG, PUBLISH, HANDOVER, CANCEL, RESOLVE, APPROVE, ADJUST }

    public Actor require(Permission permission) {
        Actor actor = actors.current();
        if (!allowed(actor, permission)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return actor;
    }

    /** Advisory UI permissions from the same current-actor checks used by each command. */
    public Set<Permission> adminCapabilities() {
        Actor actor = require(Permission.READ);
        EnumSet<Permission> result = EnumSet.noneOf(Permission.class);
        for (Permission permission : Permission.values()) {
            if (permission != Permission.CUSTOMER && allowed(actor, permission)) {
                result.add(permission);
            }
        }
        return result;
    }

    private boolean allowed(Actor actor, Permission permission) {
        boolean admin = actor.roles().contains("ADMIN") || actor.roles().contains("SUPER_ADMIN");
        boolean staff = actor.roles().contains("STAFF");
        boolean support = staff && groups.support().contains(actor.id());
        boolean warehouse = staff && groups.warehouse().contains(actor.id());
        return switch (permission) {
            case CUSTOMER -> actor.roles().contains("CUSTOMER");
            case READ -> admin || support || warehouse;
            case HISTORY, CANCEL -> admin || support;
            case HANDOVER -> admin || warehouse;
            case CATALOG, PUBLISH, RESOLVE, ADJUST -> admin;
            case APPROVE -> actor.roles().contains("SUPER_ADMIN");
        };
    }

    @ConfigurationProperties("app.loyalty.staff")
    public record StaffGroups(Set<UUID> support, Set<UUID> warehouse) {
        public StaffGroups {
            support = support == null ? Set.of() : Set.copyOf(support);
            warehouse = warehouse == null ? Set.of() : Set.copyOf(warehouse);
        }
    }
}
