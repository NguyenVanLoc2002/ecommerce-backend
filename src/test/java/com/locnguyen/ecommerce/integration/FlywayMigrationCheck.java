package com.locnguyen.ecommerce.integration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class FlywayMigrationCheck {
    @Container
    private static final MariaDBContainer<?> DATABASE = unicodeDatabase();

    @Test
    void migratesAndValidatesFreshDatabaseWithoutReapplyingMigrations() {
        Flyway flyway = Flyway.configure()
                .dataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())
                .locations("classpath:db/migration")
                .load();

        assertThat(flyway.info().applied()).isEmpty();
        int migrated = flyway.migrate().migrationsExecuted;
        assertThat(migrated).isPositive();
        flyway.validate();

        MigrationInfo[] applied = flyway.info().applied();
        assertThat(applied).hasSize(migrated)
                .allSatisfy(migration -> assertThat(migration.getState()).isEqualTo(MigrationState.SUCCESS));
        assertThat(flyway.info().pending()).isEmpty();
        System.out.printf("Verified %d Flyway history entries, through %s%n",
                migrated, applied[applied.length - 1].getVersion());

        assertThat(flyway.migrate().migrationsExecuted).isZero();
        flyway.validate();
        assertThat(flyway.info().applied()).hasSize(migrated);
    }

    @Test
    void upgradesExistingAddressesAndStaffPermissionsFromV64() throws Exception {
        try (var database = unicodeDatabase()) {
            database.start();
            Flyway.configure().dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                    .locations("classpath:db/migration").target("64").load().migrate();
            try (var connection = DriverManager.getConnection(database.getJdbcUrl(), database.getUsername(), database.getPassword());
                 var sql = connection.createStatement()) {
                try (var rows = sql.executeQuery("SELECT @@collation_database")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString(1)).isEqualTo("utf8mb4_unicode_ci");
                }
                sql.executeUpdate("""
                        INSERT INTO address_provinces (code, name, active)
                        VALUES ('01', 'Stale province', FALSE), ('98', 'Retired province', TRUE)
                        """);
                sql.executeUpdate("""
                        INSERT INTO address_wards (code, province_code, name, active)
                        VALUES ('00004', '98', 'Stale ward', FALSE), ('99999', '98', 'Retired ward', TRUE)
                        """);
                sql.executeUpdate("""
                        INSERT INTO users (id, email, password_hash, status, created_at, updated_at)
                        VALUES (UUID(), 'upgrade-staff@example.test', 'test-fixture', 'ACTIVE', NOW(), NOW())
                        """);
                sql.executeUpdate("""
                        INSERT INTO user_roles (user_id, role_id)
                        SELECT u.id, r.id FROM users u CROSS JOIN roles r
                        WHERE u.email = 'upgrade-staff@example.test' AND r.name = 'STAFF'
                        """);
                var latest = Flyway.configure().dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                        .locations("classpath:db/migration").load();
                assertThat(latest.migrate().migrationsExecuted).isPositive();
                latest.validate();
                assertAddressCatalog(sql);
                try (var rows = sql.executeQuery("""
                        SELECT p.code, p.minimum_role, p.warehouse_minimum_role
                        FROM users u
                        JOIN user_roles a ON a.user_id = u.id
                        JOIN staff_role_permissions rp ON rp.role_id = a.role_id
                        JOIN staff_permissions p ON p.code = rp.permission_code
                        WHERE u.email = 'upgrade-staff@example.test' AND p.code IN ('inventory.reservations', 'brand.read')
                        ORDER BY p.code
                        """)) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString(1)).isEqualTo("brand.read");
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString(1)).isEqualTo("inventory.reservations");
                    assertThat(rows.getString(2)).isEqualTo("ADMIN");
                    assertThat(rows.getString(3)).isEqualTo("STAFF");
                    assertThat(rows.next()).isFalse();
                }
                try (var rows = sql.executeQuery("SELECT COUNT(*) FROM staff_warehouse_assignments")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getLong(1)).isZero();
                }
            }
        }
    }

    private static MariaDBContainer<?> unicodeDatabase() {
        return new MariaDBContainer<>("mariadb:11.4")
                .withCommand("--character-set-server=utf8mb4", "--collation-server=utf8mb4_unicode_ci");
    }

    private static void assertAddressCatalog(Statement sql) throws SQLException {
        try (var rows = sql.executeQuery("""
                SELECT code, name, active FROM address_provinces WHERE code IN ('01', '98') ORDER BY code
                """)) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString("code")).isEqualTo("01");
            assertThat(rows.getString("name")).isEqualTo("Thành phố Hà Nội");
            assertThat(rows.getBoolean("active")).isTrue();
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString("code")).isEqualTo("98");
            assertThat(rows.getString("name")).isEqualTo("Retired province");
            assertThat(rows.getBoolean("active")).isFalse();
            assertThat(rows.next()).isFalse();
        }
        try (var rows = sql.executeQuery("""
                SELECT code, province_code, name, active FROM address_wards
                WHERE code IN ('00004', '99999') ORDER BY code
                """)) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString("code")).isEqualTo("00004");
            assertThat(rows.getString("province_code")).isEqualTo("01");
            assertThat(rows.getString("name")).isEqualTo("Phường Ba Đình");
            assertThat(rows.getBoolean("active")).isTrue();
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString("code")).isEqualTo("99999");
            assertThat(rows.getString("province_code")).isEqualTo("98");
            assertThat(rows.getString("name")).isEqualTo("Retired ward");
            assertThat(rows.getBoolean("active")).isFalse();
            assertThat(rows.next()).isFalse();
        }
    }

}
