package com.locnguyen.ecommerce.domains.user.permission;

import com.locnguyen.ecommerce.domains.user.enums.RoleName;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class PermissionModel {

    private PermissionModel() {}

    public enum Effect { ALLOW, DENY }

    public enum Source { INACTIVE, OUTSIDE_SCOPE, ROLE_LIMIT, DENY, ALLOW, ROLE, DEFAULT_DENY }

    public record Scope(String type, String key) {
        public static final Scope GLOBAL = new Scope("GLOBAL", "");

        public static Scope warehouse(UUID id) {
            return new Scope("WAREHOUSE", id.toString());
        }
    }

    public record Definition(String code, RoleName minimumRole, boolean staffDelegable,
                             RoleName warehouseMinimumRole) {}

    public record Rule(String code, Scope scope, Effect effect) {}

    public record Account(UUID id, boolean active, Set<RoleName> roles, long policyVersion, long userVersion) {
        public String version() {
            return policyVersion + ":" + userVersion;
        }
    }

    public record Decision(String code, boolean allowed, Source source, List<RoleName> inheritedFrom,
                           Effect override, boolean reviewRequired) {}

    public record Policy(long version, Map<String, Definition> definitions, Map<String, Set<RoleName>> grants) {}

    public record Access(Set<String> roles, boolean staffSession, Set<String> permissions) {}
}
