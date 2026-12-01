package com.locnguyen.ecommerce.integration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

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
}
