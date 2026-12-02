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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.address=127.0.0.1")
@ActiveProfiles("test")
@Testcontainers
class AdminUserSecurityIntegrationTest {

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

    private final HttpClient http = HttpClient.newHttpClient();
    private final Set<UUID> fixtures = new HashSet<>();

    @AfterEach
    void removeFixtures() {
        for (UUID id : fixtures) {
            jdbc.update("delete from customers where user_id = ?", id.toString());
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
        expect(call("DELETE", ownPath, lockedToken, Map.of("reason", REASON)), 403, "FORBIDDEN");
        assertThat(statusOf(admin.getId())).isEqualTo("ACTIVE");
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
            assertThat(List.of(a.get(30, TimeUnit.SECONDS).status(), b.get(30, TimeUnit.SECONDS).status()))
                    .containsExactlyInAnyOrder(200, 403);
            assertThat(users.countActiveByRoleName(RoleName.SUPER_ADMIN)).isEqualTo(1);
            long changes = List.of(first, second).stream().flatMap(user -> userAudits(user.getId()).stream())
                    .filter(action -> action.equals("USER_UPDATED") || action.equals("USER_DISABLED")).count();
            assertThat(changes).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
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
