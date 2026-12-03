package com.locnguyen.ecommerce.integration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.DriverManager;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class FlywayMigrationCheck {
    @Container
    private static final MariaDBContainer<?> DATABASE = new MariaDBContainer<>("mariadb:11.4");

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
    void upgradesAnExistingStaffAccountFromThePrePermissionSchema() throws Exception {
        try (var database = new MariaDBContainer<>("mariadb:11.4")) {
            database.start();
            Flyway.configure().dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                    .locations("classpath:db/migration").target("68").load().migrate();
            try (var connection = DriverManager.getConnection(database.getJdbcUrl(), database.getUsername(), database.getPassword());
                 var sql = connection.createStatement()) {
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

}
