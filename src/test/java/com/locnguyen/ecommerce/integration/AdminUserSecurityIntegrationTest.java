package com.locnguyen.ecommerce.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.domains.auditlog.repository.AuditLogRepository;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.customer.repository.CustomerRepository;
import com.locnguyen.ecommerce.domains.user.entity.User;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.repository.RoleRepository;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.address=127.0.0.1")
@ActiveProfiles("test")
@Testcontainers
@Import(AdminUserSecurityIntegrationTest.ReservationCountConfiguration.class)
class AdminUserSecurityIntegrationTest {

    private static final String RESERVATIONS = "/api/v1/admin/inventories/reservations";
    private static final String RESERVATION_WAREHOUSES = "/api/v1/admin/permissions/me/reservation-warehouses";
    private static final String HOLD_INSERT = """
            INSERT INTO inventory_reservations
                (id, variant_id, warehouse_id, reference_type, reference_id, quantity, status, created_at, updated_at)
            VALUES (?, ?, ?, 'ORDER', 'WAREHOUSE-SCOPE-TEST', ?, 'PENDING',
                    TIMESTAMPADD(SECOND, ?, '2026-01-01 00:00:00'), NOW())
            """;
    private static final String USERS = "/api/v1/admin/users";
    private static final String PASSWORD = "FixturePassword123";
    private static final String REASON = "Phê duyệt phân công nhân viên";
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(25);

    @Container
    static final MariaDBContainer<?> MARIADB = new MariaDBContainer<>("mariadb:11.4")
            .withDatabaseName("staff_security_test").withUsername("test").withPassword("test");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MARIADB::getJdbcUrl);
        registry.add("spring.datasource.username", MARIADB::getUsername);
        registry.add("spring.datasource.password", MARIADB::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("app.jwt.secret", () -> "isolated-staff-integration-signing-key".repeat(2));
    }

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired AuditLogRepository audits;
    @Autowired CustomerRepository customers;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired JdbcTemplate jdbc;
    @Autowired ReservationCountInspector sqlInspector;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;

    private final HttpClient http = HttpClient.newHttpClient();
    private final Set<UUID> fixtures = new HashSet<>();

    @AfterEach
    void removeFixtures() {
        sqlInspector.beforeReservationCount.set(null);
        for (UUID id : fixtures) {
            jdbc.update("delete from customers where user_id = ?", id.toString());
            jdbc.update("delete from staff_permission_overrides where user_id = ?", id.toString());
            jdbc.update("delete from staff_permission_revisions where user_id = ?", id.toString());
            jdbc.update("delete from user_roles where user_id = ?", id.toString());
            jdbc.update("delete from users where id = ?", id.toString());
        }
    }

    @ParameterizedTest
    @CsvSource({
            "STAFF,STAFF,false",
            "STAFF,ADMIN,false",
            "STAFF,SUPER_ADMIN,false",
            "ADMIN,STAFF,true",
            "ADMIN,ADMIN,false",
            "ADMIN,SUPER_ADMIN,false",
            "SUPER_ADMIN,STAFF,true",
            "SUPER_ADMIN,ADMIN,true",
            "SUPER_ADMIN,SUPER_ADMIN,true"
    })
    void delegationControlsCreateWithRealLogin(RoleName actorRole, RoleName requestedRole, boolean allowed)
            throws Exception {
        User actor = fixture(actorRole);
        String authorization = login(actor);
        String email = email();
        Result result = call("POST", USERS, authorization, createBody(email, requestedRole, REASON));
        if (allowed) {
            expect(result, 201, null);
            UUID id = remember(result);
            assertThat(assignedRoles(id)).containsExactly(requestedRole.name());
            var audit = audit(id, "USER_CREATED");
            assertThat(audit.actor()).isEqualTo(actor.getEmail());
            assertThat(audit.details().at("/actorId").asText()).isEqualTo(actor.getId().toString());
            assertThat(audit.details().at("/before").isNull()).isTrue();
            assertThat(audit.details().at("/after/status").asText()).isEqualTo("ACTIVE");
            assertThat(audit.details().at("/after/roles/0").asText()).isEqualTo(requestedRole.name());
            assertThat(audit.details().at("/reason").asText()).isEqualTo(REASON);
        } else {
            expect(result, 403, "FORBIDDEN");
            assertThat(users.existsByEmail(email)).isFalse();
            assertThat(audits.findByActorOrderByCreatedAtDesc(actor.getEmail(), Pageable.unpaged()))
                    .noneMatch(entry -> entry.getAction().name().equals("USER_CREATED"));
        }
    }

    @ParameterizedTest
    @CsvSource({"STAFF,STAFF", "ADMIN,ADMIN", "ADMIN,SUPER_ADMIN"})
    void forbiddenTargetCannotBeEditedLockedOrDeleted(RoleName actorRole, RoleName targetRole) throws Exception {
        String authorization = login(fixture(actorRole));
        User target = fixture(RoleName.STAFF, targetRole);
        String path = USERS + "/" + target.getId();

        expect(call("PATCH", path, authorization, Map.of("firstName", "Forbidden edit")),
                403, "FORBIDDEN");
        expect(call("PATCH", path, authorization, Map.of("roles", List.of("STAFF"), "reason", REASON)),
                403, "FORBIDDEN");
        expect(call("PATCH", path, authorization, Map.of("status", "LOCKED", "reason", REASON)),
                403, "FORBIDDEN");
        expect(call("DELETE", path, authorization, Map.of("reason", REASON)), 403, "FORBIDDEN");

        User stored = users.findByIdAndDeletedFalse(target.getId()).orElseThrow();
        assertThat(stored.getFirstName()).isEqualTo(target.getFirstName());
        assertThat(stored.getStatus().name()).isEqualTo("ACTIVE");
        assertThat(assignedRoles(target.getId())).containsExactlyInAnyOrderElementsOf(
                target.getRoles().stream().map(role -> role.getName().name()).toList());
        assertThat(userAudits(target.getId())).isEmpty();
    }

    @Test
    void adminCannotGrantPeerRoleOrWriteSystemAccountThroughCustomerApi() throws Exception {
        String token = login(fixture(RoleName.ADMIN));
        User staff = fixture(RoleName.STAFF);
        expect(call("PATCH", USERS + "/" + staff.getId(), token,
                Map.of("roles", List.of("STAFF", "ADMIN"), "reason", REASON)), 403, "FORBIDDEN");
        assertThat(assignedRoles(staff.getId())).containsExactly("STAFF");
        assertThat(userAudits(staff.getId())).isEmpty();

        User superAdmin = fixture(RoleName.CUSTOMER, RoleName.SUPER_ADMIN);
        UUID customerId = customers.saveAndFlush(new Customer(superAdmin)).getId();
        String path = "/api/v1/admin/customers/" + customerId;
        expect(call("PATCH", path, token, Map.of("firstName", "Forbidden edit")), 403, "FORBIDDEN");
        expect(call("PATCH", path + "/status", token, Map.of("status", "LOCKED")), 403, "FORBIDDEN");
        expect(call("DELETE", path, token, null), 403, "FORBIDDEN");
        assertThat(customers.findByIdAndDeletedFalse(customerId)).isPresent();
        assertThat(statusOf(superAdmin.getId())).isEqualTo("ACTIVE");
        assertThat(users.findByIdAndDeletedFalse(superAdmin.getId()).orElseThrow().getFirstName())
                .isEqualTo(superAdmin.getFirstName());
        assertThat(userAudits(superAdmin.getId())).isEmpty();
    }

    @Test
    void validatesReasonsAndKeepsProfileOnlyPatchesCompatible() throws Exception {
        User actor = fixture(RoleName.ADMIN);
        String authorization = login(actor);
        User target = fixture(RoleName.STAFF);
        String path = USERS + "/" + target.getId();

        String newEmail = email();
        expect(call("POST", USERS, authorization, createBody(newEmail, RoleName.STAFF, "  ")),
                422, "VALIDATION_ERROR");
        assertThat(users.existsByEmail(newEmail)).isFalse();
        expect(call("PATCH", path, authorization, Map.of("status", "LOCKED")),
                422, "VALIDATION_ERROR");
        String superToken = login(fixture(RoleName.SUPER_ADMIN));
        expect(call("PATCH", path, superToken, Map.of("roles", List.of("ADMIN"))),
                422, "VALIDATION_ERROR");
        expect(call("PATCH", path, authorization, Map.of("status", "INACTIVE", "reason", "x".repeat(501))),
                422, "VALIDATION_ERROR");
        expect(call("DELETE", path, authorization, null), 422, "VALIDATION_ERROR");
        expect(call("DELETE", path, authorization, Map.of("reason", "  ")), 422, "VALIDATION_ERROR");
        assertThat(userAudits(target.getId())).isEmpty();
        assertThat(statusOf(target.getId())).isEqualTo("ACTIVE");

        expect(call("PATCH", path, authorization,
                Map.of("firstName", "Edited", "roles", List.of("STAFF"), "status", "ACTIVE")), 200, null);
        assertThat(users.findByIdAndDeletedFalse(target.getId()).orElseThrow().getFirstName()).isEqualTo("Edited");
        assertThat(audit(target.getId(), "USER_UPDATED").details().at("/reason").isNull()).isTrue();

        expect(call("PATCH", path, authorization, Map.of("status", "LOCKED", "reason", "  " + REASON + "  ")),
                200, null);
        assertThat(statusOf(target.getId())).isEqualTo("LOCKED");
        var locked = audit(target.getId(), "USER_UPDATED", REASON);
        assertThat(locked.details().at("/before/status").asText()).isEqualTo("ACTIVE");
        assertThat(locked.details().at("/after/status").asText()).isEqualTo("LOCKED");
        assertThat(locked.details().at("/reason").asText()).isEqualTo(REASON);

        expect(call("DELETE", path, authorization, Map.of("reason", REASON)), 200, null);
        assertThat(users.findByIdAndDeletedFalse(target.getId())).isEmpty();
        var removed = audit(target.getId(), "USER_DISABLED");
        assertThat(removed.details().at("/before/deleted").asBoolean()).isFalse();
        assertThat(removed.details().at("/after/deleted").asBoolean()).isTrue();
        assertThat(removed.details().at("/after/status").asText()).isEqualTo("INACTIVE");
        assertThat(removed.details().at("/reason").asText()).isEqualTo(REASON);
    }

    @Test
    void rejectsSelfGovernanceAndUsesCurrentActorStateForWrites() throws Exception {
        User admin = fixture(RoleName.ADMIN);
        String adminToken = login(admin);
        String ownPath = USERS + "/" + admin.getId();
        expect(call("PATCH", ownPath, adminToken, Map.of("roles", List.of("ADMIN", "SUPER_ADMIN"), "reason", REASON)),
                403, "FORBIDDEN");
        expect(call("PATCH", ownPath, adminToken, Map.of("status", "LOCKED", "reason", REASON)),
                403, "FORBIDDEN");
        expect(call("DELETE", ownPath, adminToken, Map.of("reason", REASON)), 403, "FORBIDDEN");
        assertThat(userAudits(admin.getId())).doesNotContain("USER_UPDATED", "USER_DISABLED");

        String superToken = login(fixture(RoleName.SUPER_ADMIN));
        expect(call("PATCH", ownPath, superToken, Map.of("roles", List.of("STAFF"), "reason", REASON)),
                200, null);
        var changed = audit(admin.getId(), "USER_UPDATED");
        assertThat(changed.details().at("/before/roles/0").asText()).isEqualTo("ADMIN");
        assertThat(changed.details().at("/after/roles/0").asText()).isEqualTo("STAFF");

        String newEmail = email();
        expect(call("POST", USERS, adminToken, createBody(newEmail, RoleName.STAFF, REASON)),
                403, "FORBIDDEN");
        assertThat(users.existsByEmail(newEmail)).isFalse();

        User lockedAdmin = fixture(RoleName.ADMIN);
        String lockedToken = login(lockedAdmin);
        expect(call("PATCH", USERS + "/" + lockedAdmin.getId(), superToken,
                Map.of("status", "LOCKED", "reason", REASON)), 200, null);
        expect(call("DELETE", ownPath, lockedToken, Map.of("reason", REASON)), 401, "UNAUTHORIZED");
        assertThat(statusOf(admin.getId())).isEqualTo("ACTIVE");
    }

    @Test
    void bothExistingSessionsUseCurrentRolesAndRejectLockedAccountsOnProtectedReads() throws Exception {
        User staff = fixture(RoleName.ADMIN, RoleName.STAFF);
        String first = login(staff);
        String second = login(staff);
        String manager = login(fixture(RoleName.SUPER_ADMIN));
        String target = USERS + "/" + staff.getId();
        String inventories = "/api/v1/admin/inventories";
        for (String session : List.of(first, second)) {
            expect(call("GET", USERS, session, null), 200, null);
        }

        expect(call("PATCH", target, manager, Map.of("roles", List.of("STAFF"), "reason", REASON)), 200, null);
        for (String session : List.of(first, second)) {
            expect(call("GET", USERS, session, null), 403, "FORBIDDEN");
            expect(call("GET", inventories, session, null), 200, null);
            expect(call("GET", inventories + "/reservations", session, null), 403, "FORBIDDEN");
        }

        expect(call("PATCH", target, manager, Map.of("status", "LOCKED", "reason", REASON)), 200, null);
        for (String session : List.of(first, second)) {
            expect(call("GET", inventories, session, null), 401, "UNAUTHORIZED");
        }
    }

    @Test
    void promotionAppliesToOldSessionWithoutElevatingItsDelegationAuthority() throws Exception {
        User staff = fixture(RoleName.STAFF);
        String session = login(staff);
        String manager = login(fixture(RoleName.SUPER_ADMIN));
        expect(call("PATCH", USERS + "/" + staff.getId(), manager,
                Map.of("roles", List.of("STAFF", "ADMIN"), "reason", REASON)), 200, null);
        expect(call("GET", "/api/v1/admin/products", session, null), 200, null);
        expect(call("GET", USERS, session, null), 403, "FORBIDDEN");
        expect(call("GET", USERS, login(staff), null), 200, null);
    }

    @Test
    void revokedSuperAdminRoleCannotBeUsedWithAnExistingMultiRoleToken() throws Exception {
        User other = fixture(RoleName.SUPER_ADMIN);
        User demoted = fixture(RoleName.ADMIN, RoleName.SUPER_ADMIN);
        String token = login(demoted);
        String otherToken = login(other);
        expect(call("PATCH", USERS + "/" + demoted.getId(), otherToken,
                Map.of("roles", List.of("ADMIN"), "reason", REASON)), 200, null);

        expect(call("PATCH", USERS + "/" + other.getId(), token,
                Map.of("status", "LOCKED", "reason", REASON)), 403, "FORBIDDEN");
        assertThat(statusOf(other.getId())).isEqualTo("ACTIVE");
        String email = email();
        var body = new HashMap<>(createBody(email, RoleName.STAFF, REASON));
        body.put("roles", List.of("STAFF", "SUPER_ADMIN"));
        expect(call("POST", USERS, token, body), 403, "FORBIDDEN");
        assertThat(users.existsByEmail(email)).isFalse();

        User staff = fixture(RoleName.STAFF);
        expect(call("PATCH", USERS + "/" + staff.getId(), token,
                Map.of("status", "LOCKED", "reason", REASON)), 200, null);
        assertThat(statusOf(staff.getId())).isEqualTo("LOCKED");
    }

    @ParameterizedTest
    @CsvSource({"LOCKED,DELETE", "DEMOTE,INACTIVE", "DELETE,DEMOTE"})
    void concurrentSuperAdminsCannotBothRemoveTheOther(String firstChange, String secondChange) throws Exception {
        User first = fixture(RoleName.SUPER_ADMIN);
        User second = fixture(RoleName.SUPER_ADMIN);
        String firstAuth = login(first);
        String secondAuth = login(second);
        var pool = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            var a = pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return removeSuperAdmin(firstAuth, second.getId(), firstChange);
            });
            var b = pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return removeSuperAdmin(secondAuth, first.getId(), secondChange);
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var statuses = List.of(a.get(30, TimeUnit.SECONDS).status(), b.get(30, TimeUnit.SECONDS).status());
            assertThat(statuses).contains(200).anyMatch(status -> status == 401 || status == 403);
            assertThat(users.countActiveByRoleName(RoleName.SUPER_ADMIN)).isEqualTo(1);
            long changes = List.of(first, second).stream().flatMap(user -> userAudits(user.getId()).stream())
                    .filter(action -> action.equals("USER_UPDATED") || action.equals("USER_DISABLED")).count();
            assertThat(changes).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void everyAdminHandlerHasCatalogAuthorizationOrAnExplicitControlPlaneCheck() {
        var codePattern = Pattern.compile("permission:([a-z.]+)");
        var catalog = jdbc.queryForList("SELECT code FROM staff_permissions", String.class);
        var loyaltyControllers = Set.of("LoyaltyAdminController", "LoyaltyMembershipAdminController");
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            if (mapping.getPatternValues().stream().noneMatch(path -> path.startsWith("/api/v1/admin/"))) {
                return;
            }
            String controller = handler.getBeanType().getSimpleName();
            if (loyaltyControllers.contains(controller)) {
                // The controller checks the staff session. The use case checks the pilot operation.
                PreAuthorize authorization = handler.getBeanType().getAnnotation(PreAuthorize.class);
                assertThat(authorization).as("%s", mapping).isNotNull();
                assertThat(authorization.value()).isEqualTo("hasAuthority('staff-session')");
                return;
            }
            PreAuthorize authorization = handler.getMethodAnnotation(PreAuthorize.class);
            assertThat(authorization).as("%s", mapping).isNotNull();
            if (mapping.getPatternValues().contains(RESERVATIONS) || controller.equals("ShipmentExceptionController")
                    || mapping.getPatternValues().contains("/api/v1/admin/refund-cases/capabilities")) {
                // Explicit control planes perform current scoped/per-account checks in the use case.
                assertThat(authorization.value()).isEqualTo("hasAuthority('staff-session')");
            } else if (!controller.equals("StaffPermissionController")) {
                var permission = codePattern.matcher(authorization.value());
                assertThat(permission.find()).as("%s", mapping).isTrue();
                assertThat(catalog).contains(permission.group(1));
            }
        });
    }

    @Test
    void denyBeatsMultipleRolesAndInheritRestoresAccessInBothExistingSessions() throws Exception {
        User target = fixture(RoleName.STAFF, RoleName.ADMIN);
        String first = login(target);
        String second = login(target);
        String manager = login(fixture(RoleName.SUPER_ADMIN));
        String path = USERS + "/" + target.getId() + "/permissions";
        String products = "/api/v1/admin/products";
        String reindex = products + "/search/reindex";
        Result start = call("GET", path, manager, null);
        expect(start, 200, null);
        assertThat(permission(start, "brand.read").path("inheritedFrom")).hasSize(2);
        expect(call("GET", products, first, null), 200, null);
        expect(call("POST", reindex, second, null), 200, null);
        assertThat(first).isNotEqualTo(second);

        Result deny = override(path, "product.read", manager, "DENY", start);
        expect(deny, 200, null);
        assertThat(permission(deny, "product.read").path("source").asText()).isEqualTo("DENY");
        Result blockBulk = override(path, "product.reindex", manager, "DENY", deny);
        expect(blockBulk, 200, null);
        for (String session : List.of(first, second)) {
            expect(call("GET", products, session, null), 403, "FORBIDDEN");
            expect(call("POST", reindex, session, null), 403, "FORBIDDEN");
        }
        var audit = audit(target.getId(), "STAFF_PERMISSION_OVERRIDE_CHANGED");
        assertThat(audit.details().at("/scope/type").asText()).isEqualTo("GLOBAL");
        assertThat(audit.details().at("/before/source").asText()).isEqualTo("ROLE");
        assertThat(audit.details().at("/after/source").asText()).isEqualTo("DENY");
        assertThat(audit.details().at("/reason").asText()).isEqualTo(REASON);

        Result restored = override(path, "product.read", manager, "INHERIT", blockBulk);
        expect(restored, 200, null);
        assertThat(permission(restored, "product.read").path("source").asText()).isEqualTo("ROLE");
        assertThat(permission(restored, "product.read").path("override").isNull()).isTrue();
        for (String session : List.of(first, second)) {
            expect(call("GET", products, session, null), 200, null);
        }
    }

    @Test
    void functionalGrantsCannotAssignScopeOrBypassDelegation() throws Exception {
        User target = fixture(RoleName.STAFF);
        String session = login(target);
        User admin = fixture(RoleName.ADMIN);
        String administrator = login(admin);
        String manager = login(fixture(RoleName.SUPER_ADMIN));
        String path = USERS + "/" + target.getId() + "/permissions";
        Result start = call("GET", path, manager, null);
        expect(start, 200, null);
        assertThat(permission(start, "product.read").path("source").asText()).isEqualTo("DEFAULT_DENY");

        expect(override(path, "product.read", administrator, "ALLOW", start), 403, "FORBIDDEN");
        expect(override(path, "inventory.reservations", manager, "ALLOW", start), 403, "FORBIDDEN");
        expect(override(path, "staff.accounts.write", manager, "ALLOW", start), 403, "FORBIDDEN");
        User root = fixture(RoleName.SUPER_ADMIN);
        String rootPath = USERS + "/" + root.getId() + "/permissions";
        Result rootAccess = call("GET", rootPath, manager, null);
        expect(rootAccess, 200, null);
        expect(override(rootPath, "staff.accounts.write", manager, "DENY", rootAccess), 403, "FORBIDDEN");
        expect(override(USERS + "/" + admin.getId() + "/permissions", "brand.read", administrator,
                "ALLOW", start), 403, "FORBIDDEN");
        expect(call("PUT", path + "/brand.read/override", manager, Map.of(
                "scope", Map.of("type", "WAREHOUSE", "key", UUID.randomUUID()),
                "mode", "ALLOW", "version", version(start), "reason", REASON)), 400, "BAD_REQUEST");
        expect(call("PUT", path + "/brand.read/override", manager, Map.of(
                "scope", Map.of("type", "GLOBAL", "key", UUID.randomUUID()),
                "mode", "ALLOW", "version", version(start), "reason", REASON)), 400, "BAD_REQUEST");
        assertThat(userAudits(target.getId())).doesNotContain("STAFF_PERMISSION_OVERRIDE_CHANGED");

        Result granted = override(path, "product.read", manager, "ALLOW", start);
        expect(granted, 200, null);
        assertThat(permission(granted, "product.read").path("source").asText()).isEqualTo("ALLOW");
        expect(call("GET", "/api/v1/admin/products", session, null), 200, null);
        expect(call("GET", USERS, session, null), 403, "FORBIDDEN");
        expect(call("GET", "/api/v1/admin/inventories/reservations", session, null), 403, "FORBIDDEN");
        expect(call("GET", "/api/v1/admin/permissions/me", session, null), 200, null);
    }

    @Test
    void administrativeSessionKeepsItsDelegationCeilingUntilRenewedAfterPromotion() throws Exception {
        User actor = fixture(RoleName.ADMIN);
        String oldSession = login(actor);
        String manager = login(fixture(RoleName.SUPER_ADMIN));
        User peer = fixture(RoleName.ADMIN);
        String peerAccount = USERS + "/" + peer.getId();
        String peerPermissions = peerAccount + "/permissions";
        String staffPermissions = USERS + "/" + fixture(RoleName.STAFF).getId() + "/permissions";
        String rolePermissions = "/api/v1/admin/roles/STAFF/permissions";

        expect(call("PATCH", USERS + "/" + actor.getId(), manager,
                Map.of("roles", List.of("ADMIN", "SUPER_ADMIN"), "reason", REASON)), 200, null);

        Result peerSnapshot = call("GET", peerPermissions, manager, null);
        Result staffSnapshot = call("GET", staffPermissions, oldSession, null);
        Result roleSnapshot = call("GET", rolePermissions, manager, null);
        expect(peerSnapshot, 200, null);
        expect(staffSnapshot, 200, null);
        expect(roleSnapshot, 200, null);

        var proposed = Map.<String, Object>of("roles", List.of("ADMIN", "STAFF"));
        expect(call("GET", peerPermissions, oldSession, null), 403, "FORBIDDEN");
        expect(call("POST", peerPermissions + "/preview", oldSession, proposed), 403, "FORBIDDEN");
        expect(override(peerPermissions, "brand.read", oldSession, "DENY", peerSnapshot), 403, "FORBIDDEN");
        expect(override(staffPermissions, "product.read", oldSession, "ALLOW", staffSnapshot), 403, "FORBIDDEN");
        expect(call("GET", rolePermissions, oldSession, null), 403, "FORBIDDEN");
        expect(changeGrant(rolePermissions, "brand.read", oldSession, false, roleSnapshot), 403, "FORBIDDEN");
        expect(call("PATCH", peerAccount, oldSession, Map.of("firstName", "Forbidden")), 403, "FORBIDDEN");

        assertThat(version(call("GET", peerPermissions, manager, null))).isEqualTo(version(peerSnapshot));
        assertThat(userAudits(peer.getId())).doesNotContain("USER_UPDATED", "STAFF_PERMISSION_OVERRIDE_CHANGED");

        String newSession = login(actor);
        expect(call("GET", peerPermissions, newSession, null), 200, null);
        expect(call("POST", peerPermissions + "/preview", newSession, proposed), 200, null);
        expect(override(peerPermissions, "brand.read", newSession, "DENY", peerSnapshot), 200, null);
        expect(call("GET", rolePermissions, newSession, null), 200, null);
        expect(call("PATCH", peerAccount, newSession, Map.of("firstName", "Approved")), 200, null);
    }

    @Test
    void roleGrantChangesInvalidateWarmSessionsAndUnionsOtherRoleGrants() throws Exception {
        String manager = login(fixture(RoleName.SUPER_ADMIN));
        String admin = login(fixture(RoleName.ADMIN));
        String staff = login(fixture(RoleName.STAFF));
        String multi = login(fixture(RoleName.ADMIN, RoleName.STAFF));
        String path = "/api/v1/admin/roles/STAFF/permissions";
        String brands = "/api/v1/admin/brands";
        String brand = brands + "/" + UUID.randomUUID();
        Result start = call("GET", path, manager, null);
        expect(start, 200, null);
        expect(call("GET", brands, staff, null), 200, null);
        expect(call("GET", brands, multi, null), 200, null);
        expect(call("GET", brand, staff, null), 404, "BRAND_NOT_FOUND");
        expect(changeGrant(path, "brand.read", admin, false, start), 403, "FORBIDDEN");
        expect(changeGrant(path, "inventory.reservations", manager, true, start), 403, "FORBIDDEN");
        Result changed = changeGrant(path, "brand.read", manager, false, start);
        expect(changed, 200, null);
        try {
            expect(call("GET", brands, staff, null), 403, "FORBIDDEN");
            expect(call("GET", brand, staff, null), 403, "FORBIDDEN");
            expect(call("GET", brands, multi, null), 200, null);
            expect(call("GET", brand, multi, null), 404, "BRAND_NOT_FOUND");
            expect(changeGrant(path, "brand.read", manager, true, start), 409, "CONCURRENT_MODIFICATION");
        } finally {
            expect(changeGrant(path, "brand.read", manager, true, changed), 200, null);
        }
        expect(call("GET", brands, staff, null), 200, null);
    }

    @Test
    void rolePreviewUsesVersionAndRevokesOnlyOutOfScopeAllows() throws Exception {
        String manager = login(fixture(RoleName.SUPER_ADMIN));
        User target = fixture(RoleName.ADMIN);
        String session = login(target);
        String user = USERS + "/" + target.getId();
        String path = user + "/permissions";
        Result start = call("GET", path, manager, null);
        Result granted = override(path, "inventory.reservations", manager, "ALLOW", start);
        expect(granted, 200, null);
        Result preview = call("POST", path + "/preview", manager, Map.of("roles", List.of("STAFF")));
        expect(preview, 200, null);
        assertThat(preview.body().at("/data/reviewRequired").toString()).contains("inventory.reservations");
        Result intervening = override(path, "brand.read", manager, "DENY", granted);
        expect(intervening, 200, null);
        var demotion = Map.<String, Object>of("roles", List.of("STAFF"), "reason", REASON,
                "permissionVersion", version(preview));
        expect(call("PATCH", user, manager, demotion), 409, "CONCURRENT_MODIFICATION");
        var refreshed = new HashMap<>(demotion);
        refreshed.put("permissionVersion", version(intervening));
        expect(call("PATCH", user, manager, refreshed), 200, null);
        expect(call("GET", "/api/v1/admin/inventories/reservations", session, null), 403, "FORBIDDEN");
        Result after = call("GET", path, manager, null);
        assertThat(permission(after, "inventory.reservations").path("override").isNull()).isTrue();
        assertThat(permission(after, "brand.read").path("source").asText()).isEqualTo("DENY");
        assertThat(audit(target.getId(), "USER_UPDATED").details().at("/revokedOverrides/0/code").asText())
                .isEqualTo("inventory.reservations");
    }

    @Test
    void overridePreviewUsesCurrentDecisionsWithoutChangingAccessRevisionOrAudit() throws Exception {
        User target = fixture(RoleName.STAFF, RoleName.ADMIN);
        User actor = fixture(RoleName.SUPER_ADMIN);
        String first = login(actor);
        String second = login(actor);
        String session = login(target);
        String path = USERS + "/" + target.getId() + "/permissions";
        String code = "brand.read";
        Result start = call("GET", path, first, null);
        expect(start, 200, null);

        Result deny = previewOverride(path, code, first, "DENY", start);
        Result allow = previewOverride(path, code, second, "ALLOW", start);
        expect(deny, 200, null);
        expect(allow, 200, null);
        assertThat(version(deny)).isEqualTo(version(start));
        assertThat(deny.body().at("/data/before")).isEqualTo(permission(start, code));
        assertThat(deny.body().at("/data/after/source").asText()).isEqualTo("DENY");
        assertThat(deny.body().at("/data/after/allowed").asBoolean()).isFalse();
        assertThat(allow.body().at("/data/after/source").asText()).isEqualTo("ALLOW");
        assertThat(call("GET", path, first, null).body().path("data")).isEqualTo(start.body().path("data"));
        assertThat(userAudits(target.getId())).doesNotContain("STAFF_PERMISSION_OVERRIDE_CHANGED");
        expect(call("GET", "/api/v1/admin/brands", session, null), 200, null);

        Result saved = override(path, code, first, "DENY", deny);
        expect(saved, 200, null);
        assertThat(permission(saved, code)).isEqualTo(deny.body().at("/data/after"));
        expect(call("GET", "/api/v1/admin/brands", session, null), 403, "FORBIDDEN");
        expect(previewOverride(path, code, second, "INHERIT", start), 409, "CONCURRENT_MODIFICATION");
        expect(override(path, code, second, "ALLOW", allow), 409, "CONCURRENT_MODIFICATION");

        Result inherit = previewOverride(path, code, second, "INHERIT", saved);
        expect(inherit, 200, null);
        assertThat(inherit.body().at("/data/before")).isEqualTo(permission(saved, code));
        assertThat(inherit.body().at("/data/after")).isEqualTo(permission(start, code));
        assertThat(userAudits(target.getId()).stream().filter("STAFF_PERMISSION_OVERRIDE_CHANGED"::equals))
                .hasSize(1);
    }

    @Test
    void overridePreviewEnforcesOwnAccountDelegationAndGlobalScope() throws Exception {
        User actor = fixture(RoleName.ADMIN);
        User target = fixture(RoleName.STAFF);
        String administrator = login(actor);
        String manager = login(fixture(RoleName.SUPER_ADMIN));
        String staff = login(target);
        String path = USERS + "/" + target.getId() + "/permissions";
        Result start = call("GET", path, administrator, null);
        expect(start, 200, null);
        expect(previewOverride(path, "brand.read", administrator, "DENY", start), 200, null);
        expect(previewOverride(path, "brand.read", staff, "ALLOW", start), 403, "FORBIDDEN");
        expect(previewOverride(path, "product.read", administrator, "ALLOW", start), 403, "FORBIDDEN");
        expect(previewOverride(path, "inventory.reservations", manager, "ALLOW", start), 403, "FORBIDDEN");
        expect(previewOverride(USERS + "/" + actor.getId() + "/permissions", "brand.read", administrator,
                "ALLOW", start), 403, "FORBIDDEN");
        expect(previewOverride(path, "unknown.permission", manager, "ALLOW", start), 400, "BAD_REQUEST");
        expect(call("POST", path + "/inventory.reservations/override/preview", manager, Map.of(
                "scope", Map.of("type", "WAREHOUSE", "key", UUID.randomUUID()),
                "mode", "ALLOW", "version", version(start))), 400, "BAD_REQUEST");
    }

    @Test
    void concurrentOverrideEditorsCannotBothCommitTheSameVersion() throws Exception {
        User target = fixture(RoleName.STAFF);
        User actor = fixture(RoleName.ADMIN);
        String first = login(actor);
        String second = login(actor);
        String path = USERS + "/" + target.getId() + "/permissions";
        Result start = call("GET", path, first, null);
        expect(start, 200, null);
        var pool = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        try {
            var a = pool.submit(() -> {
                ready.countDown();
                assertThat(go.await(5, TimeUnit.SECONDS)).isTrue();
                return override(path, "brand.read", first, "DENY", start);
            });
            var b = pool.submit(() -> {
                ready.countDown();
                assertThat(go.await(5, TimeUnit.SECONDS)).isTrue();
                return override(path, "brand.read", second, "ALLOW", start);
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            assertThat(List.of(a.get(30, TimeUnit.SECONDS).status(), b.get(30, TimeUnit.SECONDS).status()))
                    .containsExactlyInAnyOrder(200, 409);
            assertThat(userAudits(target.getId())).containsExactly("STAFF_PERMISSION_OVERRIDE_CHANGED");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void overrideAndItsVersionRollBackWhenAuditFails() throws Exception {
        User target = fixture(RoleName.STAFF);
        String session = login(target);
        String manager = login(fixture(RoleName.ADMIN));
        String path = USERS + "/" + target.getId() + "/permissions";
        Result start = call("GET", path, manager, null);
        expect(call("GET", "/api/v1/admin/brands", session, null), 200, null);
        jdbc.execute("""
                CREATE TRIGGER reject_override_audit BEFORE INSERT ON audit_logs FOR EACH ROW
                BEGIN
                  IF NEW.entity_id = '%s' AND NEW.action = 'STAFF_PERMISSION_OVERRIDE_CHANGED' THEN
                    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Permission audit test failure';
                  END IF;
                END
                """.formatted(target.getId()));
        try {
            expect(override(path, "brand.read", manager, "DENY", start), 500, "INTERNAL_SERVER_ERROR");
        } finally {
            jdbc.execute("DROP TRIGGER reject_override_audit");
        }
        Result after = call("GET", path, manager, null);
        assertThat(version(after)).isEqualTo(version(start));
        assertThat(permission(after, "brand.read").path("source").asText()).isEqualTo("ROLE");
        assertThat(userAudits(target.getId())).doesNotContain("STAFF_PERMISSION_OVERRIDE_CHANGED");
        expect(call("GET", "/api/v1/admin/brands", session, null), 200, null);
    }

    @Test
    void reservationsUseScopedSelectAndCountOnOneSnapshot() throws Exception {
        User account = fixture(RoleName.STAFF);
        UUID staffId = account.getId();
        String staff = login(account);
        String root = login(fixture(RoleName.SUPER_ADMIN));
        User adminAccount = fixture(RoleName.ADMIN);
        String admin = login(adminAccount);
        UUID a = warehouse(), b = warehouse(), outside = warehouse();
        UUID variant = variant();
        hold(variant, a, 10);
        hold(variant, b, 20);
        hold(variant, outside, 30);
        hold(variant, null, 40);
        String filter = RESERVATIONS + "?variantId=" + variant + "&status=ACTIVE&size=1";
        expect(call("GET", filter, staff, null), 403, "FORBIDDEN");

        Result aAssigned = assignment(staffId, a, true, root, assignments(staffId, root));
        expect(aAssigned, 200, null);
        expect(assignment(staffId, b, true, root, aAssigned), 200, null);

        assertThat(warehouseIds(call("GET", RESERVATION_WAREHOUSES, staff, null)))
                .containsExactlyInAnyOrder(a.toString(), b.toString());
        assertThat(items(call("GET", filter, staff, null)).get(0).path("warehouseId").asText())
                .isEqualTo(b.toString());
        assertThat(items(call("GET", filter + "&page=1", staff, null)).get(0).path("warehouseId").asText())
                .isEqualTo(a.toString());
        for (UUID inaccessible : List.of(outside, UUID.randomUUID())) {
            expect(call("GET", filter + "&warehouseId=" + inaccessible + "&orderId=" + UUID.randomUUID(),
                    staff, null), 403, "FORBIDDEN");
        }
        Result empty = call("GET", filter + "&warehouseId=" + a + "&orderId=" + UUID.randomUUID(), staff, null);
        expect(empty, 200, null);
        assertThat(total(empty)).isZero();
        assertThat(items(empty)).isEmpty();
        assertThat(total(call("GET", filter, admin, null))).isEqualTo(4);
        assertThat(total(call("GET", filter, root, null))).isEqualTo(4);
        String adminPermissions = USERS + "/" + adminAccount.getId() + "/permissions";
        expect(override(adminPermissions, "inventory.reservations", root, "DENY",
                call("GET", adminPermissions, root, null)), 200, null);
        expect(call("GET", filter + "&warehouseId=" + a, admin, null), 403, "FORBIDDEN");
        expect(call("POST", "/api/v1/admin/inventories/adjust", staff,
                Map.of("variantId", variant, "warehouseId", a, "quantity", 1, "movementType", "IMPORT")),
                403, "FORBIDDEN");

        sqlInspector.beforeReservationCount.set(() -> {
            try (var connection = DriverManager.getConnection(
                    MARIADB.getJdbcUrl(), MARIADB.getUsername(), MARIADB.getPassword());
                 var statement = connection.prepareStatement(HOLD_INSERT)) {
                statement.setString(1, UUID.randomUUID().toString());
                statement.setString(2, variant.toString());
                statement.setString(3, b.toString());
                statement.setInt(4, 50);
                statement.setInt(5, 50);
                statement.executeUpdate();
            } catch (SQLException exception) {
                throw new AssertionError(exception);
            }
        });
        Result snapshot = call("GET", filter, staff, null);
        assertThat(sqlInspector.beforeReservationCount.get()).isNull();
        assertThat(total(snapshot)).isEqualTo(2);
        assertThat(snapshot.body().at("/data/totalPages").asInt()).isEqualTo(2);
        assertThat(items(snapshot).get(0).path("quantity").asInt()).isEqualTo(20);
        Result afterCommit = call("GET", filter, staff, null);
        assertThat(total(afterCommit)).isEqualTo(3);
        assertThat(items(afterCommit).get(0).path("quantity").asInt()).isEqualTo(50);

        Result denied = scopedOverride(staffId, b, "DENY", root);
        expect(denied, 200, null);
        assertThat(total(call("GET", filter, staff, null))).isEqualTo(1);
        expect(call("GET", filter + "&warehouseId=" + b, staff, null), 403, "FORBIDDEN");
        expect(assignment(staffId, a, false, root, assignments(staffId, root)), 200, null);
        expect(call("GET", filter, staff, null), 403, "FORBIDDEN");
        expect(scopedOverride(staffId, b, "INHERIT", root), 200, null);
        assertThat(total(call("GET", filter, staff, null))).isEqualTo(2);

        String rolePath = "/api/v1/admin/roles/STAFF/permissions";
        String scopePath = rolePath + "/inventory.reservations?scope=WAREHOUSE";
        try {
            expect(call("PUT", scopePath, root, Map.of("granted", false,
                    "version", version(call("GET", rolePath, root, null)), "reason", REASON)), 200, null);
            expect(call("GET", filter, staff, null), 403, "FORBIDDEN");
            expect(scopedOverride(staffId, b, "ALLOW", root), 200, null);
            assertThat(total(call("GET", filter, staff, null))).isEqualTo(2);
            expect(assignment(staffId, b, false, root, assignments(staffId, root)), 200, null);
            expect(call("GET", filter, staff, null), 403, "FORBIDDEN");
            expect(assignment(staffId, b, true, root, assignments(staffId, root)), 200, null);
            expect(call("GET", filter, staff, null), 403, "FORBIDDEN");
        } finally {
            expect(call("PUT", scopePath, root, Map.of("granted", true,
                    "version", version(call("GET", rolePath, root, null)), "reason", REASON)), 200, null);
        }
        assertThat(total(call("GET", filter, staff, null))).isEqualTo(2);
    }

    @Test
    void assignmentManagementRequiresBothAdminPermissionAndWarehouseDelegation() throws Exception {
        User target = fixture(RoleName.STAFF);
        User administrator = fixture(RoleName.ADMIN);
        String staff = login(target);
        String admin = login(administrator);
        User rootUser = fixture(RoleName.SUPER_ADMIN);
        String root = login(rootUser);
        UUID a = warehouse(), b = warehouse();
        Result start = assignments(target.getId(), root);
        expect(assignment(target.getId(), a, true, staff, start), 403, "FORBIDDEN");
        expect(assignment(target.getId(), a, true, admin, start), 403, "FORBIDDEN");

        expect(assignment(administrator.getId(), a, true, root, assignments(administrator.getId(), root)), 200, null);
        expect(assignment(target.getId(), a, true, admin, assignments(target.getId(), root)), 403, "FORBIDDEN");
        String path = USERS + "/" + administrator.getId() + "/permissions";
        expect(override(path, "warehouse.assignments.manage", root, "ALLOW", call("GET", path, root, null)), 200, null);
        expect(assignment(target.getId(), b, true, admin, assignments(target.getId(), root)), 403, "FORBIDDEN");
        expect(assignment(target.getId(), a, true, admin, assignments(target.getId(), admin)), 200, null);
        expect(assignment(target.getId(), b, true, root, assignments(target.getId(), root)), 200, null);
        assertThat(warehouseIds(assignments(target.getId(), admin))).containsExactly(a.toString());
        expect(assignment(administrator.getId(), a, false, admin, assignments(administrator.getId(), root)),
                403, "FORBIDDEN");
        User peer = fixture(RoleName.ADMIN);
        expect(assignment(peer.getId(), a, true, admin, assignments(peer.getId(), root)), 403, "FORBIDDEN");
        expect(assignment(rootUser.getId(), a, true, root, start), 403, "FORBIDDEN");
        expect(assignment(target.getId(), UUID.randomUUID(), true, root, assignments(target.getId(), root)),
                403, "FORBIDDEN");

        expect(override(path, "warehouse.assignments.manage", root, "DENY", call("GET", path, root, null)), 200, null);
        expect(assignment(target.getId(), a, false, admin, assignments(target.getId(), root)), 403, "FORBIDDEN");
        expect(assignment(target.getId(), a, false, root, assignments(target.getId(), root)), 200, null);
        assertThat(userAudits(target.getId())).contains("STAFF_WAREHOUSE_ASSIGNMENT_CHANGED");

        User otherRoot = fixture(RoleName.SUPER_ADMIN);
        String rootPath = USERS + "/" + rootUser.getId() + "/permissions";
        String otherSession = login(otherRoot);
        expect(override(rootPath, "warehouse.assignments.manage", otherSession, "DENY",
                call("GET", rootPath, otherSession, null)), 200, null);
        expect(assignment(target.getId(), a, true, root, assignments(target.getId(), otherSession)),
                403, "FORBIDDEN");
    }

    @Test
    void warehouseCandidatesUseTheSameEffectiveScopeAsAssignmentWrites() throws Exception {
        User target = fixture(RoleName.STAFF);
        User delegate = fixture(RoleName.ADMIN);
        User peer = fixture(RoleName.ADMIN);
        String root = login(fixture(RoleName.SUPER_ADMIN));
        String admin = login(delegate);
        String staff = login(target);
        UUID assigned = warehouse(), available = warehouse(), outside = warehouse();
        String permissions = USERS + "/" + delegate.getId() + "/permissions";

        expect(assignments(target.getId(), staff), 403, "FORBIDDEN");
        expect(override(permissions, "warehouse.assignments.manage", root, "ALLOW",
                call("GET", permissions, root, null)), 200, null);
        expect(assignments(target.getId(), admin), 403, "FORBIDDEN");
        for (UUID id : List.of(assigned, available)) {
            expect(assignment(delegate.getId(), id, true, root, assignments(delegate.getId(), root)), 200, null);
        }
        expect(assignments(peer.getId(), admin), 403, "FORBIDDEN");

        Result visible = assignments(target.getId(), admin);
        expect(visible, 200, null);
        assertThat(warehouseIds(visible)).isEmpty();
        JsonNode rows = visible.body().path("data").path("candidates");
        assertThat(rows).hasSize(2).allSatisfy(row -> {
            assertThat(row.size()).isEqualTo(2);
            assertThat(row.path("name").asText()).isNotBlank();
        });
        assertThat(rows.findValuesAsText("id")).containsExactlyInAnyOrder(assigned.toString(), available.toString());
        expect(assignment(target.getId(), assigned, true, admin, visible), 200, null);
        expect(assignment(target.getId(), available, true, admin, visible), 409, "CONCURRENT_MODIFICATION");

        expect(assignment(target.getId(), outside, true, root, assignments(target.getId(), root)), 200, null);
        expect(assignment(target.getId(), outside, false, admin, assignments(target.getId(), admin)), 403, "FORBIDDEN");
        expect(assignment(target.getId(), assigned, false, admin, assignments(target.getId(), admin)), 200, null);
        assertThat(warehouseIds(assignments(target.getId(), root))).containsExactly(outside.toString());
        assertThat(warehouseIds(assignments(target.getId(), admin))).isEmpty();

        expect(assignment(delegate.getId(), available, false, root, assignments(delegate.getId(), root)), 200, null);
        expect(assignment(target.getId(), available, true, admin, assignments(target.getId(), admin)), 403, "FORBIDDEN");
        assertThat(assignments(target.getId(), admin).body().path("data").path("candidates").findValuesAsText("id"))
                .containsExactly(assigned.toString());
    }

    @Test
    void disablingWarehouseOrAccountRevokesAssignmentsWithoutRestoringThem() throws Exception {
        User target = fixture(RoleName.STAFF);
        String staff = login(target);
        String root = login(fixture(RoleName.SUPER_ADMIN));
        UUID a = warehouse();
        String warehouse = "/api/v1/admin/warehouses/" + a;
        String user = USERS + "/" + target.getId();
        expect(assignment(target.getId(), a, true, root, assignments(target.getId(), root)), 200, null);
        expect(call("PATCH", warehouse, root, Map.of("status", "INACTIVE")), 200, null);
        expect(call("GET", RESERVATIONS, staff, null), 403, "FORBIDDEN");
        expect(assignment(target.getId(), a, true, root, assignments(target.getId(), root)), 403, "FORBIDDEN");
        expect(call("PATCH", warehouse, root, Map.of("status", "ACTIVE")), 200, null);
        expect(call("GET", RESERVATIONS, staff, null), 403, "FORBIDDEN");

        expect(assignment(target.getId(), a, true, root, assignments(target.getId(), root)), 200, null);
        expect(call("PATCH", user, root, Map.of("status", "LOCKED", "reason", REASON)), 200, null);
        expect(call("GET", RESERVATIONS, staff, null), 401, "UNAUTHORIZED");
        expect(call("PATCH", user, root, Map.of("status", "ACTIVE", "reason", REASON)), 200, null);
        expect(call("GET", RESERVATIONS, staff, null), 403, "FORBIDDEN");
        expect(assignment(target.getId(), a, true, root, assignments(target.getId(), root)), 200, null);
        expect(call("PATCH", user, root, Map.of("roles", List.of("ADMIN"), "reason", REASON)), 200, null);
        expect(call("PATCH", user, root, Map.of("roles", List.of("STAFF"), "reason", REASON)), 200, null);
        expect(call("GET", RESERVATIONS, staff, null), 403, "FORBIDDEN");
        expect(assignment(target.getId(), a, true, root, assignments(target.getId(), root)), 200, null);
        expect(call("DELETE", warehouse, root, null), 200, null);
        expect(call("GET", RESERVATIONS + "?warehouseId=" + a, staff, null), 403, "FORBIDDEN");
    }

    @Test
    void assignmentRevocationIsVersionedAndRollsBackWithAudit() throws Exception {
        User target = fixture(RoleName.STAFF);
        String staff = login(target);
        String root = login(fixture(RoleName.SUPER_ADMIN));
        UUID a = warehouse(), b = warehouse();
        Result first = assignment(target.getId(), a, true, root, assignments(target.getId(), root));
        Result start = assignment(target.getId(), b, true, root, first);
        expect(start, 200, null);
        var gate = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var remove = pool.submit(() -> {
                gate.await();
                return assignment(target.getId(), a, false, root, start);
            });
            var replace = pool.submit(() -> {
                gate.await();
                return assignment(target.getId(), b, false, root, start);
            });
            gate.countDown();
            assertThat(List.of(remove.get(25, TimeUnit.SECONDS).status(), replace.get(25, TimeUnit.SECONDS).status()))
                    .containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }

        Result current = assignments(target.getId(), root);
        assertThat(warehouseIds(current)).hasSize(1);
        UUID remaining = UUID.fromString(warehouseIds(current).get(0));
        jdbc.execute("""
                CREATE TRIGGER reject_warehouse_assignment_audit BEFORE INSERT ON audit_logs FOR EACH ROW
                BEGIN
                  IF NEW.entity_id = '%s' AND NEW.action = 'STAFF_WAREHOUSE_ASSIGNMENT_CHANGED' THEN
                    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Warehouse assignment audit test failure';
                  END IF;
                END
                """.formatted(target.getId()));
        try {
            expect(assignment(target.getId(), remaining, false, root, current), 500, "INTERNAL_SERVER_ERROR");
        } finally {
            jdbc.execute("DROP TRIGGER reject_warehouse_assignment_audit");
        }
        assertThat(version(assignments(target.getId(), root))).isEqualTo(version(current));
        expect(call("GET", RESERVATIONS + "?warehouseId=" + remaining, staff, null), 200, null);
        expect(assignment(target.getId(), remaining, false, root, current), 200, null);
        expect(assignment(target.getId(), remaining, true, root, current), 409, "CONCURRENT_MODIFICATION");
        expect(call("GET", RESERVATIONS, staff, null), 403, "FORBIDDEN");
    }

    private Result assignments(UUID target, String token) throws Exception {
        return call("GET", USERS + "/" + target + "/warehouse-assignments", token, null);
    }

    private Result assignment(UUID target, UUID warehouse, boolean assigned, String token, Result snapshot) throws Exception {
        return call("PUT", USERS + "/" + target + "/warehouse-assignments/" + warehouse, token,
                Map.of("assigned", assigned, "version", version(snapshot), "reason", REASON));
    }

    private Result scopedOverride(UUID target, UUID warehouse, String mode, String token) throws Exception {
        String path = USERS + "/" + target + "/permissions";
        Result snapshot = call("GET", path + "?warehouseId=" + warehouse, token, null);
        expect(snapshot, 200, null);
        return call("PUT", path + "/inventory.reservations/override", token, Map.of(
                "scope", Map.of("type", "WAREHOUSE", "key", warehouse),
                "mode", mode, "version", version(snapshot), "reason", REASON));
    }

    private UUID warehouse() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO warehouses (id, name, code, status, created_at, updated_at)
                VALUES (?, 'Reservations scope fixture', ?, 'ACTIVE', NOW(), NOW())
                """, id.toString(), id.toString());
        return id;
    }

    private UUID variant() {
        UUID product = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO products (id, name, slug, status, created_at, updated_at)
                VALUES (?, 'Reservations scope fixture', ?, 'PUBLISHED', NOW(), NOW())
                """, product.toString(), product.toString());
        UUID variant = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO product_variants (id, product_id, sku, variant_name, base_price, status, created_at, updated_at)
                VALUES (?, ?, ?, 'Default', 100000, 'ACTIVE', NOW(), NOW())
                """, variant.toString(), product.toString(), variant.toString());
        return variant;
    }

    private void hold(UUID variant, UUID warehouse, int sequence) {
        jdbc.update(HOLD_INSERT, UUID.randomUUID().toString(), variant.toString(),
                warehouse == null ? null : warehouse.toString(), sequence, sequence);
    }

    private static List<String> warehouseIds(Result result) {
        expect(result, 200, null);
        List<String> ids = new ArrayList<>();
        result.body().at("/data/warehouseIds").forEach(node -> ids.add(node.asText()));
        return ids;
    }

    private static JsonNode items(Result result) {
        expect(result, 200, null);
        return result.body().at("/data/items");
    }

    private static int total(Result result) {
        expect(result, 200, null);
        return result.body().at("/data/totalItems").asInt();
    }

    @TestConfiguration
    static class ReservationCountConfiguration {
        @Bean
        ReservationCountInspector reservationCountInspector() {
            return new ReservationCountInspector();
        }

        @Bean
        HibernatePropertiesCustomizer inspectReservationCount(ReservationCountInspector inspector) {
            return properties -> properties.put("hibernate.session_factory.statement_inspector", inspector);
        }
    }

    static class ReservationCountInspector implements StatementInspector {
        private final AtomicReference<Runnable> beforeReservationCount = new AtomicReference<>();

        @Override
        public String inspect(String sql) {
            if (sql.startsWith("select count(") && sql.contains("from inventory_reservations")) {
                Runnable update = beforeReservationCount.getAndSet(null);
                if (update != null) {
                    update.run();
                }
            }
            return sql;
        }
    }

    private Result override(String path, String code, String token, String mode, Result snapshot) throws Exception {
        return call("PUT", path + "/" + code + "/override", token, Map.of(
                "scope", Map.of("type", "GLOBAL", "key", ""),
                "mode", mode, "version", version(snapshot), "reason", REASON));
    }

    private Result previewOverride(String path, String code, String token, String mode, Result snapshot) throws Exception {
        return call("POST", path + "/" + code + "/override/preview", token, Map.of(
                "scope", Map.of("type", "GLOBAL", "key", ""), "mode", mode, "version", version(snapshot)));
    }

    private Result changeGrant(String path, String code, String token, boolean granted, Result snapshot) throws Exception {
        return call("PUT", path + "/" + code, token,
                Map.of("granted", granted, "version", version(snapshot), "reason", REASON));
    }

    private static String version(Result snapshot) {
        return snapshot.body().at("/data/version").asText();
    }

    private static JsonNode permission(Result snapshot, String code) {
        for (JsonNode entry : snapshot.body().at("/data/permissions")) {
            if (entry.path("code").asText().equals(code)) {
                return entry;
            }
        }
        throw new AssertionError("Missing permission " + code + " in " + snapshot.body());
    }

    @Test
    void rollsBackUserStateWhenAuditInsertFails() throws Exception {
        String authorization = login(fixture(RoleName.SUPER_ADMIN));
        User target = fixture(RoleName.ADMIN);
        jdbc.execute("""
                create trigger reject_staff_audit before insert on audit_logs for each row
                begin
                  if NEW.entity_id = '%s' and NEW.action = 'USER_UPDATED' then
                    signal sqlstate '45000' set message_text = 'Staff audit test failure';
                  end if;
                end
                """.formatted(target.getId()));
        try {
            Result result = call("PATCH", USERS + "/" + target.getId(), authorization,
                    Map.of("status", "LOCKED", "roles", List.of("STAFF"), "reason", REASON));
            expect(result, 500, "INTERNAL_SERVER_ERROR");
        } finally {
            jdbc.execute("drop trigger reject_staff_audit");
        }
        assertThat(statusOf(target.getId())).isEqualTo("ACTIVE");
        assertThat(assignedRoles(target.getId())).containsExactly("ADMIN");
        assertThat(userAudits(target.getId())).isEmpty();
    }

    private Result removeSuperAdmin(String authorization, UUID target, String change) throws Exception {
        String path = USERS + "/" + target;
        if ("DELETE".equals(change)) {
            return call("DELETE", path, authorization, Map.of("reason", REASON));
        }
        Map<String, Object> body = "DEMOTE".equals(change)
                ? Map.of("roles", List.of("ADMIN"), "reason", REASON)
                : Map.of("status", change, "reason", REASON);
        return call("PATCH", path, authorization, body);
    }

    private User fixture(RoleName... names) {
        User user = new User();
        user.setEmail(email());
        user.setFirstName("Staff fixture");
        user.setPasswordHash(passwordEncoder.encode(PASSWORD));
        user.setRoles(roles.findByNameIn(new HashSet<>(List.of(names))));
        User saved = users.saveAndFlush(user);
        fixtures.add(saved.getId());
        return saved;
    }

    private static String email() {
        return UUID.randomUUID() + "@staff-test.example";
    }

    private String login(User user) throws Exception {
        Result result = call("POST", "/api/v1/auth/login", null,
                Map.of("email", user.getEmail(), "password", PASSWORD));
        expect(result, 200, null);
        String accessToken = result.body().at("/data/tokens/accessToken").asText();
        assertThat(accessToken).isNotBlank();
        return "Bearer " + accessToken;
    }

    private static Map<String, Object> createBody(String email, RoleName role, String reason) {
        return Map.of("email", email, "password", PASSWORD, "firstName", "New staff",
                "roles", List.of(role.name()), "reason", reason);
    }

    private UUID remember(Result result) {
        UUID id = UUID.fromString(result.body().at("/data/id").asText());
        fixtures.add(id);
        return id;
    }

    private Result call(String method, String path, String authorization, Map<String, Object> body)
            throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(REQUEST_TIMEOUT);
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        var publisher = HttpRequest.BodyPublishers.noBody();
        if (body != null) {
            builder.header("Content-Type", "application/json");
            publisher = HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        }
        var response = http.send(builder.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString());
        return new Result(response.statusCode(), json.readTree(response.body()));
    }

    private static void expect(Result result, int status, String code) {
        assertThat(result.status()).as("%s", result.body()).isEqualTo(status);
        if (code != null) {
            assertThat(result.body().path("code").asText()).isEqualTo(code);
        }
    }

    private List<String> assignedRoles(UUID id) {
        return users.findByIdAndDeletedFalse(id).orElseThrow().getRoles().stream()
                .map(role -> role.getName().name()).toList();
    }

    private String statusOf(UUID id) {
        return users.findByIdAndDeletedFalse(id).orElseThrow().getStatus().name();
    }

    private List<String> userAudits(UUID id) {
        return audits.findByEntityTypeAndEntityIdOrderByCreatedAtDesc("USER", id.toString(), Pageable.unpaged())
                .map(entry -> entry.getAction().name()).getContent();
    }

    private UserAudit audit(UUID id, String action) throws Exception {
        return audit(id, action, null);
    }

    private UserAudit audit(UUID id, String action, String reason) throws Exception {
        for (var entry : audits.findByEntityTypeAndEntityIdOrderByCreatedAtDesc("USER", id.toString(), Pageable.unpaged())) {
            if (entry.getAction().name().equals(action)) {
                JsonNode details = json.readTree(entry.getDetails());
                if (reason == null || reason.equals(details.path("reason").asText())) {
                    return new UserAudit(entry.getActor(), details);
                }
            }
        }
        throw new AssertionError("No matching audit for " + action + " on " + id);
    }

    private record Result(int status, JsonNode body) {}

    private record UserAudit(String actor, JsonNode details) {}
}
