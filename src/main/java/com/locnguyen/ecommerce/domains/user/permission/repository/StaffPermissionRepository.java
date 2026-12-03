package com.locnguyen.ecommerce.domains.user.permission.repository;

import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class StaffPermissionRepository {

    private static final String ACCOUNT = """
            SELECT u.id, u.status, r.name AS role_name, p.revision AS policy_revision,
                   COALESCE(v.revision, 0) AS user_revision
            FROM users u
            JOIN user_roles ur ON ur.user_id = u.id
            JOIN roles r ON r.id = ur.role_id
            CROSS JOIN staff_permission_policy p
            LEFT JOIN staff_permission_revisions v ON v.user_id = u.id
            WHERE p.id = 1 AND u.is_deleted = FALSE
            """;

    private final JdbcClient jdbc;

    public Optional<Account> accountByEmail(String email) {
        return account(jdbc.sql(ACCOUNT + " AND u.email = :email").param("email", email));
    }

    public Optional<Account> accountById(UUID userId) {
        return account(jdbc.sql(ACCOUNT + " AND u.id = :id").param("id", userId.toString()));
    }

    private Optional<Account> account(JdbcClient.StatementSpec statement) {
        return statement.query(rows -> {
            if (!rows.next()) {
                return Optional.empty();
            }
            UUID userId = UUID.fromString(rows.getString("id"));
            boolean active = "ACTIVE".equals(rows.getString("status"));
            long policyVersion = rows.getLong("policy_revision");
            long userVersion = rows.getLong("user_revision");
            Set<RoleName> roles = EnumSet.noneOf(RoleName.class);
            do {
                roles.add(RoleName.valueOf(rows.getString("role_name")));
            } while (rows.next());
            return Optional.of(new Account(userId, active, Set.copyOf(roles), policyVersion, userVersion));
        });
    }

    public Policy policy() {
        return jdbc.sql("""
                SELECT v.revision, p.code, p.minimum_role, p.staff_delegable, p.warehouse_minimum_role, r.name AS role_name
                FROM staff_permission_policy v
                CROSS JOIN staff_permissions p
                LEFT JOIN staff_role_permissions rp ON rp.permission_code = p.code
                LEFT JOIN roles r ON r.id = rp.role_id
                WHERE v.id = 1
                """).query(rows -> {
            Map<String, Definition> definitions = new TreeMap<>();
            Map<String, Set<RoleName>> grants = new HashMap<>();
            long version = 0;
            while (rows.next()) {
                version = rows.getLong("revision");
                String code = rows.getString("code");
                String warehouseRole = rows.getString("warehouse_minimum_role");
                definitions.putIfAbsent(code, new Definition(code, RoleName.valueOf(rows.getString("minimum_role")),
                        rows.getBoolean("staff_delegable"), warehouseRole == null ? null : RoleName.valueOf(warehouseRole)));
                String role = rows.getString("role_name");
                if (role != null) {
                    grants.computeIfAbsent(code, ignored -> EnumSet.noneOf(RoleName.class)).add(RoleName.valueOf(role));
                }
            }
            grants.replaceAll((code, roles) -> Set.copyOf(roles));
            return new Policy(version, Map.copyOf(definitions), Map.copyOf(grants));
        });
    }

    public List<Rule> overrides(UUID userId) {
        return jdbc.sql("""
                SELECT permission_code, scope_type, scope_key, effect
                FROM staff_permission_overrides
                WHERE user_id = :id
                """).param("id", userId.toString()).query((row, index) -> new Rule(row.getString("permission_code"),
                        new Scope(row.getString("scope_type"), row.getString("scope_key")),
                        Effect.valueOf(row.getString("effect")))).list();
    }

    public void setOverride(UUID userId, Rule rule) {
        jdbc.sql("""
                INSERT INTO staff_permission_overrides (user_id, scope_type, scope_key, permission_code, effect)
                VALUES (:id, :type, :key, :code, :effect)
                ON DUPLICATE KEY UPDATE effect = VALUES(effect)
                """).param("id", userId.toString()).param("type", rule.scope().type())
                .param("key", rule.scope().key()).param("code", rule.code())
                .param("effect", rule.effect().name()).update();
    }

    public void deleteOverride(UUID userId, String code, Scope scope) {
        jdbc.sql("""
                DELETE FROM staff_permission_overrides
                WHERE user_id = :id AND scope_type = :type AND scope_key = :key AND permission_code = :code
                """).param("id", userId.toString()).param("type", scope.type())
                .param("key", scope.key()).param("code", code).update();
    }

    public void deleteGlobalOverrides(UUID userId, List<String> codes) {
        jdbc.sql("""
                DELETE FROM staff_permission_overrides
                WHERE user_id = :id AND scope_type = 'GLOBAL' AND scope_key = '' AND permission_code IN (:codes)
                """).param("id", userId.toString()).param("codes", codes).update();
    }

    public void deleteScopeAllows(UUID userId, Scope scope) {
        jdbc.sql("""
                DELETE FROM staff_permission_overrides
                WHERE user_id = :id AND scope_type = :type AND scope_key = :key AND effect = 'ALLOW'
                """).param("id", userId.toString()).param("type", scope.type())
                .param("key", scope.key()).update();
    }

    public void bumpAccountVersion(UUID userId) {
        jdbc.sql("""
                INSERT INTO staff_permission_revisions (user_id, revision) VALUES (:id, 1)
                ON DUPLICATE KEY UPDATE revision = revision + 1
                """).param("id", userId.toString()).update();
    }

    public void setRoleGrant(RoleName role, String permission, boolean granted) {
        if (granted) {
            jdbc.sql("""
                    INSERT INTO staff_role_permissions (role_id, permission_code)
                    SELECT id, :code FROM roles WHERE name = :role
                    """).param("role", role.name()).param("code", permission).update();
        } else {
            jdbc.sql("""
                    DELETE FROM staff_role_permissions
                    WHERE role_id = (SELECT id FROM roles WHERE name = :role) AND permission_code = :code
                    """).param("role", role.name()).param("code", permission).update();
        }
        jdbc.sql("UPDATE staff_permission_policy SET revision = revision + 1 WHERE id = 1").update();
    }
}
