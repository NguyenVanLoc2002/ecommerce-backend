package com.locnguyen.ecommerce.domains.customer.loyalty.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.user.service.ActiveActorLookup;
import com.locnguyen.ecommerce.domains.user.service.ActiveActorLookup.Actor;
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
        boolean admin = actor.roles().contains("ADMIN") || actor.roles().contains("SUPER_ADMIN");
        boolean staff = actor.roles().contains("STAFF");
        boolean support = staff && groups.support().contains(actor.id());
        boolean warehouse = staff && groups.warehouse().contains(actor.id());
        boolean allowed = switch (permission) {
            case CUSTOMER -> actor.roles().contains("CUSTOMER");
            case READ -> admin || support || warehouse;
            case HISTORY, CANCEL -> admin || support;
            case HANDOVER -> admin || warehouse;
            case CATALOG, PUBLISH, RESOLVE, ADJUST -> admin;
            case APPROVE -> actor.roles().contains("SUPER_ADMIN");
        };
        if (!allowed) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return actor;
    }

    @ConfigurationProperties("app.loyalty.staff")
    public record StaffGroups(Set<UUID> support, Set<UUID> warehouse) {
        public StaffGroups {
            support = support == null ? Set.of() : Set.copyOf(support);
            warehouse = warehouse == null ? Set.of() : Set.copyOf(warehouse);
        }
    }
}
