package com.locnguyen.ecommerce.domains.shippingpolicy.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.domains.addresscatalog.repository.AddressCatalogRepository;
import com.locnguyen.ecommerce.domains.shippingpolicy.model.ShippingPolicyModels.*;
import com.locnguyen.ecommerce.domains.shippingpolicy.repository.ShippingPolicyRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@Testcontainers(disabledWithoutDocker = true)
class ShippingPolicyIntegrationTest {
    @Container
    private static final MariaDBContainer<?> DATABASE = new MariaDBContainer<>("mariadb:11.4");
    private static JdbcTemplate jdbc;
    private static final String DORMANT = UUID.randomUUID().toString();
    private static final String DENIED = UUID.randomUUID().toString();
    private static final String ELIGIBLE = UUID.randomUUID().toString();
    private static final String WAREHOUSE = UUID.randomUUID().toString();
    private static long oldPolicyRevision;
    private static java.util.List<java.util.Map<String, Object>> oldCatalog;
    private static java.util.List<java.util.Map<String, Object>> oldRoleGrants;
    private static java.util.List<java.util.Map<String, Object>> oldOverrides;
    private static TransactionTemplate transaction;
    private final UUID editor = UUID.randomUUID();
    private final UUID publisher = UUID.randomUUID();
    private final ShippingPolicyAccess access = mock(ShippingPolicyAccess.class);
    private ShippingPolicyService service;

    @BeforeAll
    static void migrate() {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(source).target("79").load().migrate();
        jdbc = new JdbcTemplate(source);
        oldPolicyRevision = jdbc.queryForObject("SELECT revision FROM staff_permission_policy WHERE id=1", Long.class);
        for (String id : java.util.List.of(DORMANT, DENIED, ELIGIBLE)) {
            jdbc.update("""
                    INSERT INTO users(id,email,password_hash,first_name,last_name,created_at,updated_at)
                    VALUES (?,?,'unused','Migration','Fixture',NOW(),NOW())
                    """, id, id + "@migration.example.test");
            jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name=?",
                    id, id.equals(ELIGIBLE) ? "ADMIN" : "STAFF");
            jdbc.update("""
                    INSERT INTO staff_permission_overrides(user_id,permission_code,scope_type,scope_key,effect)
                    VALUES (?,'shipping.policy.read','GLOBAL','',?)
                    """, id, id.equals(DENIED) ? "DENY" : "ALLOW");
        }
        jdbc.update("""
                INSERT INTO staff_role_permissions(role_id,permission_code)
                SELECT id,'shipping.policy.read' FROM roles WHERE name IN ('STAFF','CUSTOMER')
                """);
        // Use an otherwise eligible ADMIN to prove invalid scopes (not just the role ceiling)
        // are quarantined. Preserve the eligible global grant and unrelated rows.
        jdbc.update("""
                INSERT INTO staff_permission_overrides(user_id,permission_code,scope_type,scope_key,effect)
                VALUES (?,'shipping.policy.read','WAREHOUSE',?,'ALLOW'),
                       (?,'shipping.policy.read','GLOBAL','malformed','ALLOW'),
                       (?,'voucher.read','GLOBAL','','ALLOW')
                """, ELIGIBLE, WAREHOUSE, ELIGIBLE, DORMANT);
        oldCatalog = jdbc.queryForList("SELECT * FROM staff_permissions WHERE code <> 'shipping.policy.read' ORDER BY code");
        oldRoleGrants = jdbc.queryForList("SELECT * FROM staff_role_permissions WHERE permission_code <> 'shipping.policy.read' ORDER BY role_id, permission_code");
        oldOverrides = jdbc.queryForList("SELECT * FROM staff_permission_overrides WHERE permission_code <> 'shipping.policy.read' ORDER BY user_id, permission_code, scope_type, scope_key");
        // Isolate the V79 -> V80 upgrade contract from subsequent permission additions.
        Flyway.configure().dataSource(source).target("80").load().migrate();
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    @BeforeEach
    void prepare() {
        jdbc.update("DELETE FROM shipping_policy_history");
        jdbc.update("DELETE FROM shipping_policy_versions");
        when(access.requireEdit()).thenReturn(editor);
        when(access.requirePublish()).thenReturn(publisher);
        when(access.requireRead()).thenReturn(editor);
        when(access.canRead()).thenReturn(true);
        when(access.publicationEnabled()).thenReturn(true);
        service = new ShippingPolicyService(new ShippingPolicyRepository(JdbcClient.create(jdbc)), access);
    }

    @Test
    void upgradeRemovesDormantAllowsAndStaffGrantWithAuditButPreservesDenyAndEligibleAllow() {
        assertThat(jdbc.queryForObject("SELECT minimum_role FROM staff_permissions WHERE code='shipping.policy.read'", String.class)).isEqualTo("STAFF");
        assertThat(jdbc.queryForObject("SELECT staff_delegable FROM staff_permissions WHERE code='shipping.policy.read'", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff_permission_overrides WHERE user_id=? AND permission_code='shipping.policy.read'", Long.class, DORMANT)).isZero();
        assertThat(jdbc.queryForObject("SELECT effect FROM staff_permission_overrides WHERE user_id=? AND permission_code='shipping.policy.read'", String.class, DENIED)).isEqualTo("DENY");
        assertThat(jdbc.queryForList("""
                SELECT scope_type,scope_key,effect FROM staff_permission_overrides
                WHERE user_id=? AND permission_code='shipping.policy.read'
                """, ELIGIBLE)).hasSize(1);
        assertThat(jdbc.queryForObject("""
                SELECT effect FROM staff_permission_overrides WHERE user_id=? AND permission_code='shipping.policy.read'
                  AND scope_type='GLOBAL' AND scope_key=''
                """, String.class, ELIGIBLE)).isEqualTo("ALLOW");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff_role_permissions g JOIN roles r ON r.id=g.role_id WHERE r.name IN ('STAFF','CUSTOMER') AND g.permission_code='shipping.policy.read'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE actor='system' AND details LIKE '%V80%'", Long.class)).isEqualTo(5L);
        var discardedScopes = jdbc.queryForList("""
                SELECT CONCAT(JSON_UNQUOTE(JSON_EXTRACT(details,'$.scopeType')), ':',
                              JSON_UNQUOTE(JSON_EXTRACT(details,'$.scopeKey')))
                FROM audit_logs WHERE actor='system' AND action='STAFF_PERMISSION_OVERRIDE_CHANGED'
                  AND entity_type='USER' AND entity_id=?
                  AND JSON_UNQUOTE(JSON_EXTRACT(details,'$.migration'))='V80'
                  AND JSON_UNQUOTE(JSON_EXTRACT(details,'$.code'))='shipping.policy.read'
                  AND JSON_UNQUOTE(JSON_EXTRACT(details,'$.before'))='ALLOW'
                """, String.class, ELIGIBLE);
        assertThat(discardedScopes).containsExactlyInAnyOrder("WAREHOUSE:" + WAREHOUSE, "GLOBAL:malformed");
        var discardedRoles = jdbc.queryForList("""
                SELECT entity_id FROM audit_logs WHERE actor='system' AND action='STAFF_ROLE_PERMISSION_CHANGED'
                  AND entity_type='ROLE' AND JSON_UNQUOTE(JSON_EXTRACT(details,'$.migration'))='V80'
                  AND JSON_UNQUOTE(JSON_EXTRACT(details,'$.code'))='shipping.policy.read'
                """, String.class);
        assertThat(discardedRoles).containsExactlyInAnyOrder("STAFF", "CUSTOMER");
        assertThat(jdbc.queryForList("SELECT * FROM staff_permissions WHERE code <> 'shipping.policy.read' ORDER BY code")).isEqualTo(oldCatalog);
        assertThat(jdbc.queryForList("SELECT * FROM staff_role_permissions WHERE permission_code <> 'shipping.policy.read' ORDER BY role_id, permission_code")).isEqualTo(oldRoleGrants);
        assertThat(jdbc.queryForList("SELECT * FROM staff_permission_overrides WHERE permission_code <> 'shipping.policy.read' ORDER BY user_id, permission_code, scope_type, scope_key")).isEqualTo(oldOverrides);
        assertThat(jdbc.queryForObject("SELECT revision FROM staff_permission_policy WHERE id=1", Long.class)).isEqualTo(oldPolicyRevision + 1);
    }

    @Test
    void publishesOnlyEffectiveVersionAndKeepsImmutableRevisionHistory() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Draft first = new Draft("Chính sách giao hàng", "Giao hàng theo vùng phục vụ.", now.minusSeconds(60));
        MutationResult draft = transaction.execute(tx -> service.create(first));
        assertThatThrownBy(service::published).isInstanceOf(AppException.class);
        MutationResult edited = transaction.execute(tx -> service.edit(draft.version(), new Edit(draft.revision(),
                new Draft(first.title(), "Nội dung đã duyệt.", first.effectiveFrom()))));
        assertThatThrownBy(() -> transaction.execute(tx -> service.edit(draft.version(),
                new Edit(draft.revision(), first)))).isInstanceOf(AppException.class).hasMessageContaining("revision");
        MutationResult published = transaction.execute(tx -> service.publish(edited.version(), edited.revision()));
        assertThat(service.published().content()).isEqualTo("Nội dung đã duyệt.");
        assertThat(((Policy) published).publishedBy()).isEqualTo(publisher);
        assertThat(service.history(draft.version(), 0).items())
                .extracting(Change::actor).containsExactly(publisher, editor, editor);
        assertThatThrownBy(() -> transaction.execute(tx -> service.edit(published.version(),
                new Edit(published.revision(), first)))).isInstanceOf(AppException.class);

        MutationResult upcoming = transaction.execute(tx -> service.create(new Draft("Scheduled", "Future", now.plusSeconds(3600))));
        MutationResult scheduled = transaction.execute(tx -> service.publish(upcoming.version(), upcoming.revision()));
        assertThat(service.published().version()).isEqualTo(published.version());
        transaction.execute(tx -> service.archive(scheduled.version(), scheduled.revision()));
        assertThat(service.published().version()).isEqualTo(published.version());

        MutationResult next = transaction.execute(tx -> service.create(new Draft("Replacement", "Current", now)));
        MutationResult replacement = transaction.execute(tx -> service.publish(next.version(), next.revision()));
        assertThat(service.published().version()).isEqualTo(next.version());
        transaction.execute(tx -> service.archive(replacement.version(), replacement.revision()));
        assertThatThrownBy(service::published).isInstanceOf(AppException.class);
        assertThat(service.list(0).items()).hasSize(3);
    }

    @Test
    void sameLatestEditorCannotPublishAndMissingHistoryFailsClosed() {
        var draft = transaction.execute(tx -> service.create(new Draft("Title", "Content", Instant.now())));
        when(access.requirePublish()).thenReturn(editor);
        assertThatThrownBy(() -> transaction.execute(tx -> service.publish(draft.version(), draft.revision())))
                .isInstanceOf(AppException.class).hasMessageContaining("editor");
        var edited = transaction.execute(tx -> service.edit(draft.version(), new Edit(draft.revision(),
                new Draft("Title", "Edited", Instant.now()))));
        assertThatThrownBy(() -> transaction.execute(tx -> service.publish(draft.version(), draft.revision())))
                .isInstanceOf(AppException.class).hasMessageContaining("revision");
        when(access.requirePublish()).thenReturn(publisher);
        jdbc.update("DELETE FROM shipping_policy_history WHERE version=? AND revision=?", edited.version(), edited.revision());
        assertThatThrownBy(() -> transaction.execute(tx -> service.publish(edited.version(), edited.revision())))
                .isInstanceOf(AppException.class).hasMessageContaining("no verified editor");
        assertThat(service.get(edited.version()).status()).isEqualTo(Status.DRAFT);
    }

    @Test
    void rejectsPublicationWhenOperationsGateIsDisabled() {
        when(access.publicationEnabled()).thenReturn(false);
        var draft = transaction.execute(tx -> service.create(new Draft("Title", "Content", Instant.now())));
        assertThatThrownBy(() -> transaction.execute(tx -> service.publish(draft.version(), draft.revision())))
                .isInstanceOf(AppException.class).hasMessageContaining("disabled");
        assertThatThrownBy(service::published).isInstanceOf(AppException.class);
        assertThat(service.history(draft.version(), 0).items()).hasSize(1);
        // Archive is still available to existing publisher authority while flag is OFF.
        assertThat(transaction.execute(tx -> service.archive(draft.version(), draft.revision())).status()).isEqualTo(Status.ARCHIVED);
    }

    @Test
    void validatesProvinceWardMembershipAndRejectsInactiveCodes() {
        var catalog = new com.locnguyen.ecommerce.domains.addresscatalog.service.AddressCatalog(new AddressCatalogRepository(JdbcClient.create(jdbc)));
        assertThat(catalog.provinces()).hasSize(34);
        assertThat(catalog.wards("01")).contains(
                new com.locnguyen.ecommerce.domains.addresscatalog.model.AddressCatalogModels.Ward("00004", "Phường Ba Đình", "01"));
        assertThat(catalog.resolve("01", "00004").countryCode()).isEqualTo("VN");
        assertThatThrownBy(() -> catalog.resolve("01", "26740")).isInstanceOf(AppException.class);
        jdbc.update("UPDATE address_wards SET active=FALSE WHERE code='00004'");
        try {
            assertThat(catalog.wards("01")).noneMatch(ward -> "00004".equals(ward.code()));
            assertThatThrownBy(() -> catalog.resolve("01", "00004")).isInstanceOf(AppException.class);
        } finally {
            jdbc.update("UPDATE address_wards SET active=TRUE WHERE code='00004'");
        }
    }
}
