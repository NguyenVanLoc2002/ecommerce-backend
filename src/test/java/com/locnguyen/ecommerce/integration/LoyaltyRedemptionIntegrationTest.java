package com.locnguyen.ecommerce.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.locnguyen.ecommerce.common.security.JwtTokenProvider;
import com.locnguyen.ecommerce.domains.address.entity.Address;
import com.locnguyen.ecommerce.domains.address.repository.AddressRepository;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.customer.repository.CustomerRepository;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger.OrderDocument;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger.Source;
import com.locnguyen.ecommerce.domains.user.entity.User;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.repository.RoleRepository;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import org.flywaydb.core.Flyway;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class LoyaltyRedemptionIntegrationTest {
    private static final String CUSTOMER = "/api/v1/loyalty";
    private static final String ADMIN = "/api/v1/admin/loyalty";
    private static final String JWT_SECRET = UUID.randomUUID().toString() + UUID.randomUUID();
    private static final String LEGACY_CUSTOMER = UUID.randomUUID().toString();
    private static final String LEGACY_USER = UUID.randomUUID().toString();
    private static final String LEGACY_ORDER = UUID.randomUUID().toString();
    private static final String PRE_MEMBERSHIP_CUSTOMER = UUID.randomUUID().toString();
    private static final String PRE_MEMBERSHIP_ZERO_CUSTOMER = UUID.randomUUID().toString();
    private static final String PRE_MEMBERSHIP_ORDER = UUID.randomUUID().toString();
    private static final UUID SUPPORT_ACTOR = UUID.randomUUID();
    private static final UUID WAREHOUSE_ACTOR = UUID.randomUUID();

    @Container static final MariaDBContainer<?> DB = new MariaDBContainer<>("mariadb:11.4");
    @Container static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        seedV67();
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("app.jwt.secret", () -> JWT_SECRET);
        registry.add("app.email.smtp.enabled", () -> false);
        registry.add("app.payment.momo.enabled", () -> false);
        registry.add("app.payment.paypal.enabled", () -> false);
        registry.add("app.inventory.count-preview-delay-ms", () -> 600000);
        registry.add("app.loyalty.staff.support", SUPPORT_ACTOR::toString);
        registry.add("app.loyalty.staff.warehouse", WAREHOUSE_ACTOR::toString);
    }

    @Autowired private TestRestTemplate http;
    @Autowired private JwtTokenProvider tokens;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private CustomerRepository customers;
    @Autowired private AddressRepository addresses;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MembershipLedger orderLedger;
    @Autowired private TransactionTemplate transactions;

    @BeforeEach
    void setupHttp() {
        var factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(25));
        http.getRestTemplate().setRequestFactory(factory);
    }

    @Test
    void customerReplayCancelAndLedgerPreserveTierAndOrders() {
        Account account = customer(120, 600, 0, "79");
        Account unrelated = customer(120, 600, 0, "79");
        String admin = actor(RoleName.ADMIN);
        Gift gift = gift(admin, 1, 1);
        long orders = count("SELECT COUNT(*) FROM orders");

        String key = key();
        JsonNode accepted = data(redeem(account, gift, key), HttpStatus.CREATED);
        String id = accepted.path("redemptionId").asText();
        assertThat(accepted.path("availablePoints").asLong()).isEqualTo(40);
        assertThat(data(redeem(account, gift, key), HttpStatus.CREATED)).isEqualTo(accepted);
        expect(redeem(account, new Gift(gift.id(), gift.version() + 1, gift.program()), key),
                HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_CONFLICT");
        expect(call(HttpMethod.GET, CUSTOMER + "/redemptions/" + id, unrelated.token(), null, null),
                HttpStatus.NOT_FOUND, "NOT_FOUND");

        var cancel = Map.of("reason", "Customer cancelled before handing over");
        String cancelKey = key();
        JsonNode cancelled = data(call(HttpMethod.POST, CUSTOMER + "/redemptions/" + id + "/cancel",
                account.token(), cancelKey, cancel), HttpStatus.OK);
        assertThat(cancelled.path("availablePoints").asLong()).isEqualTo(120);
        assertThat(data(call(HttpMethod.POST, CUSTOMER + "/redemptions/" + id + "/cancel",
                account.token(), cancelKey, cancel), HttpStatus.OK)).isEqualTo(cancelled);
        expect(call(HttpMethod.POST, CUSTOMER + "/redemptions/" + id + "/cancel", account.token(), key(), cancel),
                HttpStatus.CONFLICT, "LOYALTY_INVALID_TRANSITION");
        assertThat(count("SELECT COUNT(*) FROM orders")).isEqualTo(orders);
        assertThat(count("SELECT qualifying_points FROM customers WHERE id = ?", account.customer())).isEqualTo(600);
        assertThat(count("SELECT COUNT(*) FROM customer_membership_ledger WHERE redemption_id = ? AND order_id IS NULL",
                id)).isEqualTo(2);
        var history = data(call(HttpMethod.GET, CUSTOMER + "/ledger?type=REDEMPTION_REVERSAL&page=0&size=1",
                account.token(), null, null), HttpStatus.OK);
        var reversal = history.path("items").get(0);
        assertThat(reversal.path("availableBefore").asLong()).isEqualTo(40);
        assertThat(reversal.path("availableAfter").asLong()).isEqualTo(120);
        assertThat(reversal.path("qualifyingDelta").asLong()).isZero();
        assertThat(reversal.path("orderId").isNull()).isTrue();
        assertThat(reversal.path("actor").isNull()).isTrue();
        assertThat(reversal.path("originalDebitId").asLong()).isPositive();
        expect(redeem(account, gift, key()), HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_STOCK_EXHAUSTED");
        var verification = data(action(admin, id, "CONFIRM_RESTOCK", null, false), HttpStatus.OK);
        assertThat(verification.path("restockPending").asBoolean()).isFalse();
        expect(action(admin, id, "CONFIRM_RESTOCK", null, false), HttpStatus.CONFLICT, "LOYALTY_INVALID_TRANSITION");
        data(redeem(account, gift, key()), HttpStatus.CREATED);
    }

    @Test
    void concurrentRequestsSerializeStockBalanceAndDuplicateClaims() throws Exception {
        String admin = actor(RoleName.ADMIN);
        Account first = customer(120, 600, 0, "79");
        Account second = customer(120, 600, 0, "79");
        Gift only = gift(admin, 1, 2);
        var lastStock = race(() -> redeem(first, only, key()), () -> redeem(second, only, key()));
        assertThat(lastStock.stream().map(ResponseEntity::getStatusCode))
                .containsExactlyInAnyOrder(HttpStatus.CREATED, HttpStatus.UNPROCESSABLE_ENTITY);
        expect(lastStock.stream().filter(r -> r.getStatusCode() != HttpStatus.CREATED).findFirst().orElseThrow(),
                HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_STOCK_EXHAUSTED");
        assertThat(count("SELECT available_stock FROM loyalty_rewards WHERE id = ?", only.id())).isZero();

        Account third = customer(120, 600, 0, "79");
        Gift more = gift(admin, 2, 2);
        var balance = race(() -> redeem(third, more, key()), () -> redeem(third, more, key()));
        assertThat(balance.stream().map(ResponseEntity::getStatusCode))
                .containsExactlyInAnyOrder(HttpStatus.CREATED, HttpStatus.UNPROCESSABLE_ENTITY);
        expect(balance.stream().filter(r -> r.getStatusCode() != HttpStatus.CREATED).findFirst().orElseThrow(),
                HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_INSUFFICIENT_POINTS");
        assertThat(count("SELECT loyalty_points FROM customers WHERE id = ?", third.customer())).isEqualTo(40);

        Account fourth = customer(120, 600, 0, "79");
        Gift replay = gift(admin, 2, 2);
        String same = key();
        var duplicate = race(() -> redeem(fourth, replay, same), () -> redeem(fourth, replay, same));
        assertThat(data(duplicate.get(0), HttpStatus.CREATED)).isEqualTo(data(duplicate.get(1), HttpStatus.CREATED));
        assertThat(count("SELECT COUNT(*) FROM customer_membership_ledger WHERE customer_id = ?", fourth.customer()))
                .isEqualTo(1);
    }

    @Test
    void domainFailureReplaysAndDatabaseFailureRollsBackAllSideEffects() {
        String admin = actor(RoleName.ADMIN);
        Account account = customer(79, 600, 0, "79");
        Gift gift = gift(admin, 2, 2);
        String key = key();
        expect(redeem(account, gift, key), HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_INSUFFICIENT_POINTS");
        jdbc.update("UPDATE customers SET loyalty_points = 120 WHERE id = ?", account.customer());
        expect(redeem(account, gift, key), HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_INSUFFICIENT_POINTS");

        String dbFailureKey = key();
        jdbc.execute("""
                CREATE TRIGGER fail_loyalty_event BEFORE INSERT ON loyalty_redemption_events FOR EACH ROW
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Forced audit failure'
                """);
        try {
            assertThat(redeem(account, gift, dbFailureKey).getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        } finally {
            jdbc.execute("DROP TRIGGER fail_loyalty_event");
        }
        assertThat(count("SELECT available_stock FROM loyalty_rewards WHERE id = ?", gift.id())).isEqualTo(2);
        assertThat(count("SELECT loyalty_points FROM customers WHERE id = ?", account.customer())).isEqualTo(120);
        assertThat(count("SELECT COUNT(*) FROM customer_membership_ledger WHERE customer_id = ?", account.customer()))
                .isZero();
        assertThat(count("SELECT COUNT(*) FROM loyalty_redemptions WHERE customer_id = ?", account.customer()))
                .isZero();
        data(redeem(account, gift, dbFailureKey), HttpStatus.CREATED);
    }

    @Test
    void authorizedHandoverRefundAndRecoveryKeepUsedQuota() throws Exception {
        String admin = actor(RoleName.ADMIN);
        String unsupported = actor(RoleName.STAFF);
        Account account = customer(120, 600, 0, "79");
        Gift gift = gift(admin, 2, 1);
        String id = data(redeem(account, gift, key()), HttpStatus.CREATED).path("redemptionId").asText();
        expect(action(unsupported, id, "FULFILL", Instant.now().minusSeconds(1), false),
                HttpStatus.FORBIDDEN, "FORBIDDEN");
        expect(action(admin, id, "EXCEPTIONAL_REFUND", null, false), HttpStatus.FORBIDDEN, "FORBIDDEN");

        Instant receivedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var handover = race(() -> action(admin, id, "FULFILL", receivedAt, false),
                () -> action(admin, id, "FULFILL", receivedAt, false));
        assertThat(handover.stream().map(ResponseEntity::getStatusCode))
                .containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
        claim(account, id);
        jdbc.update("UPDATE customers SET membership_recovery_points = 30 WHERE id = ?", account.customer());
        var refunds = race(() -> action(admin, id, "REFUND", null, true), () -> action(admin, id, "REFUND", null, true));
        assertThat(refunds.stream().map(ResponseEntity::getStatusCode))
                .containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
        assertThat(count("SELECT membership_recovery_points FROM customers WHERE id = ?", account.customer()))
                .isEqualTo(30);
        assertThat(count("SELECT loyalty_points FROM customers WHERE id = ?", account.customer())).isEqualTo(120);
        assertThat(count("SELECT COUNT(*) FROM customer_membership_ledger WHERE redemption_id = ?", id)).isEqualTo(2);
        expect(redeem(account, gift, key()), HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_LIMIT_REACHED");
        Gift different = gift(admin, 2, 1);
        expect(redeem(account, different, key()), HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_RECOVERY_PENDING");
    }

    @Test
    void invalidReceiptTimesDoNotChangeAcceptedRedemption() {
        String admin = actor(RoleName.ADMIN);
        Account account = customer(120, 600, 0, "79");
        Gift gift = gift(admin, 2, 1);
        String id = data(redeem(account, gift, key()), HttpStatus.CREATED).path("redemptionId").asText();
        expect(action(admin, id, "FULFILL", Instant.now().minus(1, ChronoUnit.DAYS), false),
                HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        expect(action(admin, id, "FULFILL", Instant.now().plus(1, ChronoUnit.DAYS), false),
                HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertThat(jdbc.queryForObject("SELECT status FROM loyalty_redemptions WHERE id = ?", String.class, id))
                .isEqualTo("ACCEPTED");
        assertThat(count("SELECT COUNT(*) FROM customer_membership_ledger WHERE redemption_id = ?", id))
                .isEqualTo(1);
        assertThat(count("SELECT loyalty_points FROM customers WHERE id = ?", account.customer())).isEqualTo(40);
    }

    @Test
    void replacementAndRefundRaceDoesNotCreateFurtherDebits() throws Exception {
        String admin = actor(RoleName.ADMIN);
        Account account = customer(120, 600, 0, "79");
        Gift gift = gift(admin, 2, 2);
        String id = data(redeem(account, gift, key()), HttpStatus.CREATED).path("redemptionId").asText();
        data(action(admin, id, "FULFILL", Instant.now().truncatedTo(ChronoUnit.MILLIS), false), HttpStatus.OK);
        claim(account, id);
        var results = race(() -> action(admin, id, "REPLACE", null, false),
                () -> action(admin, id, "REFUND", null, false));
        assertThat(results.stream().map(ResponseEntity::getStatusCode))
                .containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
        assertThat(count("SELECT COUNT(*) FROM customer_membership_ledger WHERE redemption_id = ? "
                + "AND source_type = 'REDEMPTION_DEBIT'", id)).isEqualTo(1);
    }

    @Test
    void rejectsOutsidePilotAndCanFulfillAcceptedRedemptionAfterProgramEnds() {
        String admin = actor(RoleName.ADMIN);
        Account outside = customer(120, 600, 0, "01");
        Account inside = customer(120, 600, 0, "79");
        Gift gift = gift(admin, 2, 2);
        expect(redeem(outside, gift, key()), HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_OUTSIDE_PILOT");
        String id = data(redeem(inside, gift, key()), HttpStatus.CREATED).path("redemptionId").asText();
        jdbc.update("UPDATE loyalty_programs SET ends_at = UTC_TIMESTAMP(6) WHERE id = ?", gift.program());
        jdbc.update("UPDATE loyalty_redemptions SET accepted_at = DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 16 DAY) "
                + "WHERE id = ?", id);
        assertThat(data(call(HttpMethod.GET, ADMIN + "/redemptions/" + id, admin, null, null),
                HttpStatus.OK).path("reviewRequired").asBoolean()).isTrue();
        expect(redeem(inside, gift, key()), HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_INACTIVE");
        data(action(admin, id, "FULFILL", Instant.now().minus(15, ChronoUnit.DAYS), false), HttpStatus.OK);
        expect(call(HttpMethod.POST, CUSTOMER + "/redemptions/" + id + "/claims", inside.token(), key(),
                Map.of("reason", "Damaged gift", "claimType", "DAMAGED", "documentRef", "claim-pic")),
                HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_CLAIM_WINDOW_EXPIRED");
    }

    @Test
    void anOrderReversalAndRedemptionShareTheAccountLock() throws Exception {
        String admin = actor(RoleName.ADMIN);
        Account account = customer(200, 600, 0, "79");
        Gift gift = gift(admin, 2, 2);
        UUID orderId = UUID.randomUUID();
        insertOrder(jdbc, orderId.toString(), account.customer(), "QC-" + orderId);
        UUID customerId = UUID.fromString(account.customer());

        List<Boolean> results = race(
                () -> redeem(account, gift, key()).getStatusCode() == HttpStatus.CREATED,
                () -> transactions.execute(tx -> orderLedger.record(customers.findById(customerId).orElseThrow(),
                        orderId, "test-order-v1", Source.REFUND_SETTLED, orderId.toString(), -70,
                        BigDecimal.ZERO, new OrderDocument("REFUND", orderId.toString(), null))));
        assertThat(results).containsExactly(true, true);
        assertThat(count("SELECT loyalty_points FROM customers WHERE id = ?", account.customer())).isEqualTo(50);
        assertThat(count("SELECT qualifying_points FROM customers WHERE id = ?", account.customer())).isEqualTo(530);
        assertThat(count("SELECT COUNT(*) FROM customer_membership_ledger WHERE customer_id = ?", account.customer()))
                .isEqualTo(2);
    }

    @Test
    void cancellationAndHandoverCannotBothWin() throws Exception {
        String admin = actor(RoleName.ADMIN);
        Account account = customer(120, 600, 0, "79");
        Gift gift = gift(admin, 2, 2);
        String id = data(redeem(account, gift, key()), HttpStatus.CREATED).path("redemptionId").asText();
        var results = race(() -> call(HttpMethod.POST, CUSTOMER + "/redemptions/" + id + "/cancel", account.token(),
                        key(), Map.of("reason", "Cancel before handing over")),
                () -> action(admin, id, "FULFILL", Instant.now().truncatedTo(ChronoUnit.MILLIS), false));
        assertThat(results.stream().map(ResponseEntity::getStatusCode))
                .containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT);
        String status = jdbc.queryForObject("SELECT status FROM loyalty_redemptions WHERE id = ?", String.class, id);
        assertThat(status).isIn("CANCELLED", "FULFILLED");
        long expectedBalance = status.equals("CANCELLED") ? 120 : 40;
        assertThat(count("SELECT loyalty_points FROM customers WHERE id = ?", account.customer()))
                .isEqualTo(expectedBalance);
    }

    @Test
    void v67HistoryRetainsOriginalOrderAndUnknownBalancesAfterUpgrade() {
        String admin = actor(RoleName.ADMIN);
        var history = data(call(HttpMethod.GET, "/api/v1/admin/customers/" + LEGACY_CUSTOMER + "/membership/ledger",
                admin, null, null), HttpStatus.OK);
        var old = history.path("items").get(0);
        assertThat(old.path("orderId").asText()).isEqualTo(LEGACY_ORDER);
        assertThat(old.path("availableDelta").asLong()).isEqualTo(5);
        assertThat(old.path("availableBefore").isNull()).isTrue();
        assertThat(old.path("availableAfter").isNull()).isTrue();
        assertThat(old.path("redemptionId").isNull()).isTrue();
        assertThat(count("SELECT loyalty_points FROM customers WHERE id = ?", LEGACY_CUSTOMER)).isEqualTo(31);
        assertThat(count("SELECT qualifying_points FROM customers WHERE id = ?", LEGACY_CUSTOMER)).isEqualTo(5);
        assertThat(count("SELECT COUNT(*) FROM flyway_schema_history WHERE version IN ('67', '70', '73') AND success"))
                .isEqualTo(3);
    }

    @Test
    void v67PreservesLegacyBalancesWithoutAwardingForPreviouslyCompletedOrders() {
        String admin = actor(RoleName.ADMIN);
        for (String customer : List.of(PRE_MEMBERSHIP_CUSTOMER, PRE_MEMBERSHIP_ZERO_CUSTOMER)) {
            String route = "/api/v1/admin/customers/" + customer;
            var profile = data(call(HttpMethod.GET, route, admin, null, null), HttpStatus.OK);
            int legacy = customer.equals(PRE_MEMBERSHIP_CUSTOMER) ? 42 : 0;
            assertThat(profile.path("loyaltyPoints").asLong()).isEqualTo(legacy);
            assertThat(profile.path("membership").path("availablePoints").asLong()).isEqualTo(legacy);
            assertThat(profile.path("membership").path("qualifyingPoints").asLong()).isZero();
            assertThat(profile.path("membership").path("tier").asText()).isEqualTo("BRONZE");
            assertThat(data(call(HttpMethod.GET, route + "/membership/ledger", admin, null, null), HttpStatus.OK)
                    .path("items")).isEmpty();
        }
        assertThat(count("SELECT COUNT(*) FROM orders WHERE id = ? AND membership_policy_version IS NULL",
                PRE_MEMBERSHIP_ORDER)).isEqualTo(1);
    }

    @Test
    void staffGroupsEnforceDistinctPermissionsAndAdjustmentNeedsSeparateApprover() {
        String admin = actor(RoleName.ADMIN);
        String superAdmin = actor(RoleName.SUPER_ADMIN);
        String support = staff(SUPPORT_ACTOR);
        String warehouse = staff(WAREHOUSE_ACTOR);
        Account account = customer(120, 600, 0, "79");
        String capabilities = ADMIN + "/capabilities";
        assertThat(capabilities(support)).containsExactlyInAnyOrder("READ", "HISTORY", "CANCEL");
        assertThat(capabilities(warehouse)).containsExactlyInAnyOrder("READ", "HANDOVER");
        assertThat(capabilities(admin)).containsExactlyInAnyOrder(
                "READ", "HISTORY", "CATALOG", "PUBLISH", "HANDOVER", "CANCEL", "RESOLVE", "ADJUST");
        assertThat(capabilities(superAdmin)).containsExactlyInAnyOrder(
                "READ", "HISTORY", "CATALOG", "PUBLISH", "HANDOVER", "CANCEL", "RESOLVE", "APPROVE", "ADJUST");
        expect(call(HttpMethod.GET, capabilities, actor(RoleName.STAFF), null, null),
                HttpStatus.FORBIDDEN, "FORBIDDEN");
        assertThat(call(HttpMethod.GET, capabilities, account.token(), null, null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        expect(call(HttpMethod.GET, capabilities, null, null, null),
                HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
        Gift gift = gift(admin, 2, 2);
        String id = data(redeem(account, gift, key()), HttpStatus.CREATED).path("redemptionId").asText();
        expect(action(support, id, "BEGIN_HANDOVER", null, false), HttpStatus.FORBIDDEN, "FORBIDDEN");
        expect(action(warehouse, id, "CANCEL", null, true), HttpStatus.FORBIDDEN, "FORBIDDEN");
        data(action(warehouse, id, "BEGIN_HANDOVER", null, false), HttpStatus.OK);
        expect(action(support, id, "CANCEL", null, true), HttpStatus.CONFLICT, "LOYALTY_INVALID_TRANSITION");
        data(action(admin, id, "SHOP_UNABLE", null, false), HttpStatus.OK);
        String ledger = "/api/v1/admin/customers/" + account.customer() + "/membership/ledger";
        data(call(HttpMethod.GET, ledger, support, null, null), HttpStatus.OK);
        expect(call(HttpMethod.GET, ledger, warehouse, null, null), HttpStatus.FORBIDDEN, "FORBIDDEN");
        expect(call(HttpMethod.GET, CUSTOMER + "/ledger", null, null, null), HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");

        String adjustments = "/api/v1/admin/customers/" + account.customer() + "/membership/adjustments";
        String adjustmentId = data(call(HttpMethod.POST, adjustments, superAdmin, key(), Map.of(
                "availableDelta", 5, "qualifyingDelta", -110, "reason", "Verified request", "documentRef", "REQ-1")),
                HttpStatus.CREATED).path("id").asText();
        assertThat(data(call(HttpMethod.GET, adjustments, superAdmin, null, null), HttpStatus.OK)
                .path("items").get(0).path("id").asText()).isEqualTo(adjustmentId);
        String approval = adjustments + "/" + adjustmentId + "/approval";
        var proof = Map.of("reason", "Reconciled", "documentRef", "APP-1");
        expect(call(HttpMethod.POST, approval, superAdmin, key(), proof), HttpStatus.FORBIDDEN, "FORBIDDEN");
        expect(call(HttpMethod.POST, approval, admin, key(), proof), HttpStatus.FORBIDDEN, "FORBIDDEN");
        String approver = actor(RoleName.SUPER_ADMIN);
        data(call(HttpMethod.POST, approval, approver, key(), proof), HttpStatus.OK);
        assertThat(count("SELECT loyalty_points FROM customers WHERE id = ?", account.customer())).isEqualTo(125);
        assertThat(count("SELECT qualifying_points FROM customers WHERE id = ?", account.customer())).isEqualTo(490);
        var entries = data(call(HttpMethod.GET, ledger + "?documentRef=APP-1", support, null, null), HttpStatus.OK);
        var entry = entries.path("items").get(0);
        assertThat(entry.path("type").asText()).isEqualTo("MANUAL_ADJUSTMENT");
        assertThat(entry.path("tierBefore").asText()).isEqualTo("SILVER");
        assertThat(entry.path("tierAfter").asText()).isEqualTo("BRONZE");

        // The configured support UUID alone does not grant access after its role is revoked.
        jdbc.update("DELETE FROM user_roles WHERE user_id = ?", SUPPORT_ACTOR.toString());
        assertThat(call(HttpMethod.GET, capabilities, support, null, null).getStatusCode().is4xxClientError())
                .isTrue();
    }

    private List<String> capabilities(String token) {
        JsonNode response = data(call(HttpMethod.GET, ADMIN + "/capabilities", token, null, null), HttpStatus.OK);
        assertThat(response.isArray()).isTrue();
        return java.util.stream.StreamSupport.stream(response.spliterator(), false).map(JsonNode::asText).toList();
    }

    @Test
    void stockVersionProtectsAdminWritesAndHistoryQueryCountDoesNotGrowWithPageSize() {
        String admin = actor(RoleName.ADMIN);
        Account account = customer(600, 600, 0, "79");
        Gift gift = gift(admin, 6, 6);
        for (int i = 0; i < 6; i++) {
            data(redeem(account, gift, key()), HttpStatus.CREATED);
        }
        var update = Map.of("programId", gift.program(), "name", "Test gift", "points", 80,
                "availableStock", 6, "customerLimit", 6, "version", gift.version());
        expect(call(HttpMethod.PUT, ADMIN + "/rewards/" + gift.id(), admin, key(), update),
                HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION");
        assertThat(count("SELECT available_stock FROM loyalty_rewards WHERE id = ?", gift.id())).isZero();
        String history = CUSTOMER + "/ledger?size=";
        // Warm the route and use MariaDB's SELECT counter for JDBC and JPA together.
        data(call(HttpMethod.GET, history + "1", account.token(), null, null), HttpStatus.OK);
        long start = selectCount();
        assertThat(data(call(HttpMethod.GET, history + "1", account.token(), null, null),
                HttpStatus.OK).path("items").size()).isEqualTo(1);
        long afterOne = selectCount();
        assertThat(data(call(HttpMethod.GET, history + "20", account.token(), null, null),
                HttpStatus.OK).path("items").size()).isEqualTo(6);
        long afterMany = selectCount();
        assertThat(afterOne - start).isBetween(2L, 8L);
        assertThat(afterMany - afterOne).isEqualTo(afterOne - start);
        System.out.printf("Loyalty history SELECT count: %d for one row, %d for six rows%n",
                afterOne - start, afterMany - afterOne);
    }

    private long selectCount() {
        return jdbc.queryForObject("SHOW GLOBAL STATUS LIKE 'Com_select'", (rs, i) -> rs.getLong("Value"));
    }

    private String staff(UUID id) {
        String email = id + "@staff-loyalty.example.test";
        jdbc.update("""
                INSERT INTO users (id, email, password_hash, created_at, updated_at)
                VALUES (?, ?, 'test-only', UTC_TIMESTAMP(), UTC_TIMESTAMP())
                """, id.toString(), email);
        jdbc.update("INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = 'STAFF'",
                id.toString());
        return tokens.generateAccessToken(email, List.of("STAFF"));
    }

    private static void seedV67() {
        Flyway.configure().dataSource(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword()).target("66")
                .load().migrate();
        try (var connection = DriverManager.getConnection(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword())) {
            var jdbc = new JdbcTemplate(new org.springframework.jdbc.datasource.SingleConnectionDataSource(connection, true));
            for (String customer : List.of(PRE_MEMBERSHIP_CUSTOMER, PRE_MEMBERSHIP_ZERO_CUSTOMER)) {
                String user = UUID.randomUUID().toString();
                jdbc.update("""
                        INSERT INTO users (id, email, password_hash, created_at, updated_at)
                        VALUES (?, ?, 'test-only', UTC_TIMESTAMP(), UTC_TIMESTAMP())
                        """, user, user + "@example.test");
                jdbc.update("""
                        INSERT INTO customers (id, user_id, loyalty_points, created_at, updated_at)
                        VALUES (?, ?, ?, UTC_TIMESTAMP(), UTC_TIMESTAMP())
                        """, customer, user, customer.equals(PRE_MEMBERSHIP_CUSTOMER) ? 42 : 0);
            }
            insertOrder(jdbc, PRE_MEMBERSHIP_ORDER, PRE_MEMBERSHIP_CUSTOMER, "PRE-MEMBERSHIP");
            jdbc.update("""
                    UPDATE orders SET status = 'COMPLETED', payment_status = 'PAID', paid_at = UTC_TIMESTAMP()
                    WHERE id = ?
                    """, PRE_MEMBERSHIP_ORDER);
        } catch (SQLException failure) {
            throw new IllegalStateException("Could not seed data before V67", failure);
        }
        Flyway.configure().dataSource(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword()).target("67")
                .load().migrate();
        try (var connection = DriverManager.getConnection(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword())) {
            var jdbc = new JdbcTemplate(new org.springframework.jdbc.datasource.SingleConnectionDataSource(connection, true));
            jdbc.update("""
                    INSERT INTO users (id, email, password_hash, created_at, updated_at)
                    VALUES (?, 'loyalty-legacy@example.test', 'test-only', UTC_TIMESTAMP(), UTC_TIMESTAMP())
                    """, LEGACY_USER);
            jdbc.update("""
                    INSERT INTO customers (id, user_id, loyalty_points, qualifying_points, created_at, updated_at)
                    VALUES (?, ?, 31, 5, UTC_TIMESTAMP(), UTC_TIMESTAMP())
                    """, LEGACY_CUSTOMER, LEGACY_USER);
            insertOrder(jdbc, LEGACY_ORDER, LEGACY_CUSTOMER, "LEGACY-LOYALTY");
            jdbc.update("""
                    INSERT INTO customer_membership_ledger (customer_id, order_id, policy_version, source_type,
                        source_ref, available_delta, qualifying_delta, recovery_delta, retained_net_amount,
                        tier_before, tier_after, actor, occurred_at)
                    VALUES (?, ?, 'legacy', 'ORDER_COMPLETED', ?, 5, 5, 0, 50000, 'BRONZE', 'BRONZE',
                        'system', UTC_TIMESTAMP(6))
                    """, LEGACY_CUSTOMER, LEGACY_ORDER, LEGACY_ORDER);
        } catch (SQLException failure) {
            throw new IllegalStateException("Could not seed V67 legacy Loyalty history", failure);
        }
    }

    private static void insertOrder(JdbcTemplate jdbc, String orderId, String customer, String code) {
        jdbc.update("""
                INSERT INTO orders (id, customer_id, order_code, receiver_name, receiver_phone,
                    shipping_street, shipping_ward, shipping_city, sub_total, total_amount, created_at, updated_at)
                VALUES (?, ?, ?, 'QC Customer', '0900000000',
                    '100 Test Street', 'QC Ward', 'QC City', 50000, 50000, UTC_TIMESTAMP(), UTC_TIMESTAMP())
                """, orderId, customer, code);
    }

    private Gift gift(String admin, long stock, long limit) {
        String program = data(call(HttpMethod.POST, ADMIN + "/programs", admin, key(), Map.of(
                "name", "Pilot program", "provinceCodes", List.of("79"),
                "startsAt", Instant.now().minus(1, ChronoUnit.DAYS).toString(),
                "endsAt", Instant.now().plus(1, ChronoUnit.DAYS).toString())), HttpStatus.CREATED).path("id").asText();
        data(call(HttpMethod.PUT, ADMIN + "/programs/" + program + "/publication", admin, key(),
                Map.of("version", 0, "published", true)), HttpStatus.OK);
        String reward = data(call(HttpMethod.POST, ADMIN + "/rewards", admin, key(), Map.of(
                "name", "Test gift", "programId", program, "points", 80, "availableStock", stock,
                "customerLimit", limit)), HttpStatus.CREATED).path("id").asText();
        long version = data(call(HttpMethod.PUT, ADMIN + "/rewards/" + reward + "/publication", admin, key(),
                Map.of("version", 0, "published", true)), HttpStatus.OK).path("version").asLong();
        return new Gift(reward, version, program);
    }

    private Account customer(long available, long qualifying, long recovery, String province) {
        User user = user(RoleName.CUSTOMER);
        var customer = new Customer(user);
        customer.setLoyaltyPoints(available);
        customer.setQualifyingPoints(qualifying);
        customer.setMembershipRecoveryPoints(recovery);
        customer = customers.saveAndFlush(customer);
        var address = new Address();
        address.setCustomer(customer);
        address.setReceiverName("QC Customer");
        address.setPhoneNumber("0900000000");
        address.setStreetAddress("100 Test Street");
        address.setWard("QC Ward");
        address.setCity("QC City");
        address.setProvinceCode(province);
        address.setWardCode("00001");
        UUID delivery = addresses.saveAndFlush(address).getId();
        return new Account(customer.getId().toString(), delivery.toString(), token(user, RoleName.CUSTOMER));
    }

    private User user(RoleName role) {
        var user = new User();
        user.setEmail(key() + "@loyalty.example.test");
        user.setFirstName("QC");
        user.setPasswordHash("test-only");
        user.setRoles(roles.findByNameIn(Set.of(role)));
        return users.saveAndFlush(user);
    }

    private String actor(RoleName role) {
        return token(user(role), role);
    }

    private String token(User user, RoleName role) {
        return tokens.generateAccessToken(user.getEmail(), List.of(role.name()));
    }

    private ResponseEntity<JsonNode> redeem(Account account, Gift gift, String key) {
        return call(HttpMethod.POST, CUSTOMER + "/redemptions", account.token(), key,
                Map.of("rewardId", gift.id(), "rewardVersion", gift.version(), "addressId", account.address()));
    }

    private void claim(Account account, String id) {
        data(call(HttpMethod.POST, CUSTOMER + "/redemptions/" + id + "/claims", account.token(), key(),
                Map.of("reason", "Damaged in shipping", "claimType", "DAMAGED", "documentRef", "evidence")),
                HttpStatus.OK);
    }

    private ResponseEntity<JsonNode> action(String token, String id, String action, Instant receivedAt, boolean restock) {
        var body = new java.util.HashMap<String, Object>();
        body.put("action", action);
        body.put("reason", "Verified QC operation");
        body.put("documentRef", "evidence-" + key());
        body.put("restockConfirmed", restock);
        if (receivedAt != null) {
            body.put("receivedAt", receivedAt.toString());
        }
        return call(HttpMethod.POST, ADMIN + "/redemptions/" + id + "/actions", token, key(), body);
    }

    private ResponseEntity<JsonNode> call(HttpMethod method, String path, String token, String key, Object body) {
        var headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        if (key != null) {
            headers.set("Idempotency-Key", key);
        }
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private static JsonNode data(ResponseEntity<JsonNode> result, HttpStatus status) {
        assertThat(result.getStatusCode()).withFailMessage("%s", result).isEqualTo(status);
        return result.getBody().path("data");
    }

    private static void expect(ResponseEntity<JsonNode> result, HttpStatus status, String code) {
        assertThat(result.getStatusCode()).withFailMessage("%s", result).isEqualTo(status);
        assertThat(result.getBody().path("code").asText()).isEqualTo(code);
    }

    private long count(String sql, Object... parameters) {
        return jdbc.queryForObject(sql, Long.class, parameters);
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private static <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        try {
            var a = executor.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return first.call();
            });
            var b = executor.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return second.call();
            });
            return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }


    // QA-only: keep baseline production application unchanged.
    @Test
    void f12ActualLoyaltyWriterUtcProvenanceAndReceiptPrecision() throws Exception {
        var zone = java.time.ZoneId.systemDefault().getId();
        assertThat(zone).isEqualTo(System.getenv("LOYALTY_PROBE_ZONE"));
        var clockBefore = Instant.now().minusSeconds(1);
        var account = customer(500, 600, 0, "79");
        String admin = actor(RoleName.ADMIN);
        Gift gift = gift(admin, 3, 1);
        JsonNode accepted = data(redeem(account, gift, key()), HttpStatus.CREATED);
        String id = accepted.path("redemptionId").asText();
        Instant acceptedAt = Instant.parse(accepted.path("acceptedAt").asText());
        Instant targetAt = Instant.parse(accepted.path("targetAt").asText());
        assertThat(acceptedAt.isBefore(clockBefore)).isFalse();
        assertThat(acceptedAt.isAfter(Instant.now())).isFalse();
        assertThat(acceptedAt.getNano() % 1000).isZero();
        assertThat(targetAt.getNano() % 1000).isZero();
        f12AssertRaw("SELECT DATE_FORMAT(accepted_at,'%Y-%m-%d %H:%i:%s.%f') FROM loyalty_redemptions WHERE id=?", acceptedAt, id);
        f12AssertRaw("SELECT DATE_FORMAT(target_at,'%Y-%m-%d %H:%i:%s.%f') FROM loyalty_redemptions WHERE id=?", targetAt, id);
        assertThat(Instant.parse(accepted.path("events").get(0).path("occurredAt").asText())).isEqualTo(acceptedAt);

        data(action(admin, id, "BEGIN_HANDOVER", null, false), HttpStatus.OK);
        // Deliberate nonzero six-digit fraction; actual API receives an explicit ICT offset.
        Instant receiptOne = Instant.now().plusSeconds(1).truncatedTo(ChronoUnit.SECONDS).plus(123456, ChronoUnit.MICROS);
        Thread.sleep(Math.max(1, Duration.between(Instant.now(), receiptOne).toMillis() + 20));
        JsonNode fulfilled = f12Receipt(admin, id, "FULFILL", receiptOne);
        assertThat(Instant.parse(fulfilled.path("receivedAt").asText())).isEqualTo(receiptOne);
        String rawOne = f12AssertRaw("SELECT DATE_FORMAT(received_at,'%Y-%m-%d %H:%i:%s.%f') FROM loyalty_redemptions WHERE id=?", receiptOne, id);
        claim(account, id);
        data(action(admin, id, "REPLACE", null, false), HttpStatus.OK);
        Instant receiptTwo = Instant.now().plusSeconds(1).truncatedTo(ChronoUnit.SECONDS).plus(654321, ChronoUnit.MICROS);
        Thread.sleep(Math.max(1, Duration.between(Instant.now(), receiptTwo).toMillis() + 20));
        JsonNode replacement = f12Receipt(admin, id, "FULFILL_REPLACEMENT", receiptTwo);
        assertThat(Instant.parse(replacement.path("receivedAt").asText())).isEqualTo(receiptTwo);
        String rawTwo = f12AssertRaw("SELECT DATE_FORMAT(received_at,'%Y-%m-%d %H:%i:%s.%f') FROM loyalty_redemptions WHERE id=?", receiptTwo, id);
        claim(account, id);
        data(action(admin, id, "REFUND", null, false), HttpStatus.OK);

        JsonNode detail = data(call(HttpMethod.GET, ADMIN + "/redemptions/" + id, admin, null, null), HttpStatus.OK);
        assertThat(detail.path("status").asText()).isEqualTo("REFUNDED");
        JsonNode events = detail.path("events");
        var expected = List.of("ACCEPTED", "BEGIN_HANDOVER", "FULFILL", "CLAIM_DAMAGED", "REPLACE",
                "FULFILL_REPLACEMENT", "CLAIM_DAMAGED", "REFUND");
        List<String> actions = new java.util.ArrayList<>();
        List<String> rawEvents = jdbc.queryForList("""
                SELECT DATE_FORMAT(occurred_at,'%Y-%m-%d %H:%i:%s.%f') FROM loyalty_redemption_events
                WHERE redemption_id=? ORDER BY id
                """, String.class, id);
        assertThat(rawEvents).hasSize(expected.size());
        assertThat(events.size()).isEqualTo(expected.size());
        Instant clockAfter = Instant.now().plusSeconds(1);
        for (int i=0;i<events.size();i++) {
            JsonNode event = events.get(i);
            actions.add(event.path("action").asText());
            Instant observed = Instant.parse(event.path("occurredAt").asText());
            assertThat(observed.getNano() % 1000).isZero();
            assertThat(observed.isBefore(clockBefore)).isFalse();
            assertThat(observed.isAfter(clockAfter)).isFalse();
            assertThat(rawEvents.get(i)).isEqualTo(f12Raw(observed));
        }
        assertThat(actions).containsExactlyElementsOf(expected);
        assertThat(Instant.parse(events.get(2).path("occurredAt").asText()).isBefore(receiptOne)).isFalse();
        assertThat(Instant.parse(events.get(5).path("occurredAt").asText()).isBefore(receiptTwo)).isFalse();

        JsonNode ledger = data(call(HttpMethod.GET, CUSTOMER + "/ledger?page=0&size=20", account.token(),
                null, null), HttpStatus.OK).path("items");
        assertThat(ledger.size()).isEqualTo(2);
        List<String> rawLedger = new java.util.ArrayList<>();
        for (JsonNode entry : ledger) {
            assertThat(entry.path("redemptionId").asText()).isEqualTo(id);
            Instant occurredAt = Instant.parse(entry.path("occurredAt").asText());
            assertThat(occurredAt.isBefore(clockBefore)).isFalse();
            assertThat(occurredAt.isAfter(clockAfter)).isFalse();
            assertThat(occurredAt.getNano() % 1000).isZero();
            rawLedger.add(f12AssertRaw("SELECT DATE_FORMAT(occurred_at,'%Y-%m-%d %H:%i:%s.%f') FROM customer_membership_ledger WHERE id=?",
                    occurredAt, entry.path("id").asLong()));
        }
        assertThat(count("SELECT SUM(available_delta) FROM customer_membership_ledger WHERE redemption_id=?", id)).isZero();
        assertThat(count("SELECT SUM(qualifying_delta) FROM customer_membership_ledger WHERE redemption_id=?", id)).isZero();
        assertThat(count("SELECT SUM(recovery_delta) FROM customer_membership_ledger WHERE redemption_id=?", id)).isZero();
        String dbZone = jdbc.queryForObject("SELECT CONCAT(@@global.time_zone,'/',@@session.time_zone,'/',@@system_time_zone)",
                String.class);
        String dbVersion = jdbc.queryForObject("SELECT VERSION()", String.class);
        var probe = new java.util.LinkedHashMap<String,Object>();
        probe.put("kind", "actual_http_writers");
        probe.put("jvmZone", zone); probe.put("dbZonesGlobalSessionSystem", dbZone); probe.put("dbVersion",dbVersion);
        probe.put("beforeInstant", clockBefore.toString()); probe.put("afterInstant", clockAfter.toString());
        probe.put("acceptedApi", acceptedAt.toString()); probe.put("acceptedRaw", f12Raw(acceptedAt));
        probe.put("targetApi", targetAt.toString()); probe.put("targetRaw", f12Raw(targetAt));
        probe.put("receiptOneApi", receiptOne.toString()); probe.put("receiptOneRaw", rawOne);
        probe.put("receiptTwoApi", receiptTwo.toString()); probe.put("receiptTwoRaw", rawTwo);
        probe.put("eventActions", actions); probe.put("eventRawUtc", rawEvents); probe.put("ledgerRawUtc", rawLedger);
        probe.put("ledgerRows", ledger.size()); probe.put("qualifyingRecoveryAndNetPointsDelta", 0);
        System.out.println("LOYALTY_TIME_SAFE_PROOF=" + new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(probe));
    }

    @Test
    void f12VietnamDayBoundariesPreserveMicrosecondPrecisionAndExcludeUpperBound() throws Exception {
        var zone = java.time.ZoneId.of("Asia/Ho_Chi_Minh");
        assertThat(java.time.ZoneId.systemDefault().getId()).isEqualTo(System.getenv("LOYALTY_PROBE_ZONE"));
        Instant lower = java.time.LocalDate.of(2026, 1, 16).atStartOfDay(zone).toInstant();
        Instant upper = java.time.LocalDate.of(2026, 1, 17).atStartOfDay(zone).toInstant();
        assertThat(lower.toString()).isEqualTo("2026-01-15T17:00:00Z");
        assertThat(upper.toString()).isEqualTo("2026-01-16T17:00:00Z");
        List<Instant> instants = List.of(lower.minus(1,ChronoUnit.MICROS), lower,
                upper.minus(1,ChronoUnit.MICROS), upper);
        String admin = actor(RoleName.ADMIN);

        // A real program API write at the exact VN midnight boundary demonstrates deterministic microsecond input persistence.
        JsonNode program = data(call(HttpMethod.POST, ADMIN + "/programs", admin, key(), Map.of(
                "name", "F12 fixed boundary QA only", "provinceCodes", List.of("79"),
                "startsAt", instants.get(0).atZone(zone).toOffsetDateTime().toString(),
                "endsAt", lower.plus(1, ChronoUnit.MICROS).atZone(zone).toOffsetDateTime().toString())),
                HttpStatus.CREATED);
        String programId = program.path("id").asText();
        Instant programStart = Instant.parse(program.path("startsAt").asText());
        Instant programEnd = Instant.parse(program.path("endsAt").asText());
        assertThat(programStart).isEqualTo(instants.get(0));
        assertThat(programEnd).isEqualTo(lower.plus(1,ChronoUnit.MICROS));
        f12AssertRaw("SELECT DATE_FORMAT(starts_at,'%Y-%m-%d %H:%i:%s.%f') FROM loyalty_programs WHERE id=?",
                programStart, programId);
        f12AssertRaw("SELECT DATE_FORMAT(ends_at,'%Y-%m-%d %H:%i:%s.%f') FROM loyalty_programs WHERE id=?",
                programEnd, programId);

        // Controlled QA fixture only: generate four genuine API redemptions first, then position
        // their synthetic timestamps at exact boundary points. Never claim these forced clock
        // values were emitted by the writer. Actual wall-clock provenance is the previous test.
        Account account = customer(500, 600, 0, "79");
        Gift gift = gift(admin, 4, 4);
        List<String> ids = new java.util.ArrayList<>();
        List<String> raw = new java.util.ArrayList<>();
        for (Instant edge : instants) {
            String id = data(redeem(account, gift, key()), HttpStatus.CREATED).path("redemptionId").asText();
            ids.add(id);
            var utc = java.time.LocalDateTime.ofInstant(edge, java.time.ZoneOffset.UTC);
            jdbc.update("UPDATE loyalty_redemptions SET accepted_at=? WHERE id=?", utc,id);
            jdbc.update("UPDATE loyalty_redemption_events SET occurred_at=? WHERE redemption_id=?",utc,id);
            jdbc.update("UPDATE customer_membership_ledger SET occurred_at=? WHERE redemption_id=?",utc,id);
            raw.add(f12AssertRaw("SELECT DATE_FORMAT(accepted_at,'%Y-%m-%d %H:%i:%s.%f') FROM loyalty_redemptions WHERE id=?",edge,id));
            f12AssertRaw("SELECT DATE_FORMAT(occurred_at,'%Y-%m-%d %H:%i:%s.%f') FROM loyalty_redemption_events WHERE redemption_id=?",edge,id);
            f12AssertRaw("SELECT DATE_FORMAT(occurred_at,'%Y-%m-%d %H:%i:%s.%f') FROM customer_membership_ledger WHERE redemption_id=?",edge,id);
            JsonNode row = data(call(HttpMethod.GET, CUSTOMER + "/redemptions/" + id, account.token(),null,null),HttpStatus.OK);
            assertThat(Instant.parse(row.path("acceptedAt").asText())).isEqualTo(edge);
            assertThat(Instant.parse(row.path("events").get(0).path("occurredAt").asText())).isEqualTo(edge);
        }
        var from = java.time.LocalDateTime.ofInstant(lower,java.time.ZoneOffset.UTC);
        var to = java.time.LocalDateTime.ofInstant(upper,java.time.ZoneOffset.UTC);
        List<String> cohort = jdbc.queryForList("""
                SELECT id FROM loyalty_redemptions WHERE customer_id=? AND accepted_at>=? AND accepted_at<?
                """, String.class, account.customer(), from, to);
        List<String> workload = jdbc.queryForList("""
                SELECT e.redemption_id FROM loyalty_redemption_events e JOIN loyalty_redemptions r ON r.id=e.redemption_id
                WHERE r.customer_id=? AND e.occurred_at>=? AND e.occurred_at<?
                """, String.class, account.customer(), from, to);
        List<String> ledgerDB = jdbc.queryForList("""
                SELECT redemption_id FROM customer_membership_ledger WHERE customer_id=? AND occurred_at>=? AND occurred_at<?
                """, String.class, account.customer(), from, to);
        assertThat(cohort).containsExactlyInAnyOrder(ids.get(1),ids.get(2));
        assertThat(workload).containsExactlyInAnyOrder(ids.get(1),ids.get(2));
        assertThat(ledgerDB).containsExactlyInAnyOrder(ids.get(1),ids.get(2));
        JsonNode ledger = data(call(HttpMethod.GET, CUSTOMER + "/ledger?from=" + lower + "&to=" + upper
                + "&page=0&size=20", account.token(),null,null),HttpStatus.OK).path("items");
        List<String> ledgerApi = new java.util.ArrayList<>();
        for (var item: ledger) ledgerApi.add(item.path("redemptionId").asText());
        assertThat(ledgerApi).containsExactly(ids.get(2),ids.get(1));
        assertThat(Instant.parse(ledger.get(0).path("occurredAt").asText())).isEqualTo(instants.get(2));
        assertThat(Instant.parse(ledger.get(1).path("occurredAt").asText())).isEqualTo(instants.get(1));
        var evidence = new java.util.LinkedHashMap<String,Object>();
        evidence.put("kind","controlled_boundary_fixture_plus_actual_program_and_ledger_api");
        evidence.put("jvmZone",java.time.ZoneId.systemDefault().getId());
        evidence.put("vnDate","2026-01-16"); evidence.put("from",lower.toString()); evidence.put("to",upper.toString());
        evidence.put("rawUtcEdges",raw); evidence.put("membership",List.of(false,true,true,false));
        evidence.put("cohortCount",cohort.size()); evidence.put("workloadCount",workload.size());
        evidence.put("ledgerDbCount",ledgerDB.size()); evidence.put("ledgerApiCount",ledgerApi.size());
        evidence.put("actualProgramStart",programStart.toString()); evidence.put("actualProgramEnd",programEnd.toString());
        System.out.println("LOYALTY_TIME_SAFE_PROOF=" + new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(evidence));
    }

    private JsonNode f12Receipt(String admin, String id, String event, Instant receipt) {
        String offsetReceipt = receipt.atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toOffsetDateTime().toString();
        return data(call(HttpMethod.POST, ADMIN + "/redemptions/" + id + "/actions", admin, key(),
                Map.of("action",event,"reason","F12 timezone probe","documentRef","F12-QA-RECEIPT",
                        "restockConfirmed",false,"receivedAt",offsetReceipt)),HttpStatus.OK);
    }

    private static String f12Raw(Instant value) {
        return java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSS",java.util.Locale.ROOT)
                .withZone(java.time.ZoneOffset.UTC).format(value);
    }

    private String f12AssertRaw(String sql, Instant expected, Object arg) {
        String raw = jdbc.queryForObject(sql,String.class,arg);
        assertThat(raw).isEqualTo(f12Raw(expected));
        return raw;
    }

    private record Account(String customer, String address, String token) {}
    private record Gift(String id, long version, String program) {}
}
