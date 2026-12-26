package com.locnguyen.ecommerce.integration;

import com.locnguyen.ecommerce.common.time.RecordedEventClock;
import com.locnguyen.ecommerce.common.time.RecordedEventSource;
import com.locnguyen.ecommerce.common.time.UtcEpochMicrosConverter;
import org.springframework.boot.test.mock.mockito.SpyBean;
import java.time.Instant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.customer.repository.CustomerRepository;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.order.enums.OrderStatus;
import com.locnguyen.ecommerce.domains.order.enums.PaymentMethod;
import com.locnguyen.ecommerce.domains.order.enums.PaymentStatus;
import com.locnguyen.ecommerce.domains.order.repository.OrderRepository;
import com.locnguyen.ecommerce.domains.payment.entity.Payment;
import com.locnguyen.ecommerce.domains.payment.entity.PaymentTransaction;
import com.locnguyen.ecommerce.domains.payment.enums.PaymentRecordStatus;
import com.locnguyen.ecommerce.domains.payment.enums.TransactionStatus;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentRepository;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentRefundRepository;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentTransactionRepository;
import com.locnguyen.ecommerce.domains.payment.service.PaymentRefundService;
import com.locnguyen.ecommerce.domains.returns.entity.OrderReturn;
import com.locnguyen.ecommerce.domains.returns.entity.ReturnHandling;
import com.locnguyen.ecommerce.domains.returns.entity.ReturnHandlingLine;
import com.locnguyen.ecommerce.domains.returns.entity.ReturnLine;
import com.locnguyen.ecommerce.domains.returns.enums.ReturnReason;
import com.locnguyen.ecommerce.domains.returns.enums.ReturnStatus;
import com.locnguyen.ecommerce.domains.returns.repository.OrderReturnRepository;
import com.locnguyen.ecommerce.domains.returns.repository.ReturnHandlingRepository;
import com.locnguyen.ecommerce.domains.user.entity.User;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import com.locnguyen.ecommerce.domains.address.entity.Address;
import com.locnguyen.ecommerce.domains.address.repository.AddressRepository;
import com.locnguyen.ecommerce.domains.cart.dto.AddCartItemRequest;
import com.locnguyen.ecommerce.domains.cart.service.CartService;
import com.locnguyen.ecommerce.domains.inventory.entity.Inventory;
import com.locnguyen.ecommerce.domains.inventory.entity.Warehouse;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryRepository;
import com.locnguyen.ecommerce.domains.inventory.repository.WarehouseRepository;
import com.locnguyen.ecommerce.domains.order.dto.CreateOrderRequest;
import com.locnguyen.ecommerce.domains.order.service.OrderService;
import com.locnguyen.ecommerce.domains.payment.service.PaymentService;
import com.locnguyen.ecommerce.domains.product.entity.Product;
import com.locnguyen.ecommerce.domains.product.enums.ProductStatus;
import com.locnguyen.ecommerce.domains.product.repository.ProductRepository;
import com.locnguyen.ecommerce.domains.productvariant.entity.ProductVariant;
import com.locnguyen.ecommerce.domains.productvariant.repository.ProductVariantRepository;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.repository.RoleRepository;
import com.locnguyen.ecommerce.domains.invoice.service.InvoiceService;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import com.locnguyen.ecommerce.domains.payment.service.IndependentRefundCaseService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties={"server.address=127.0.0.1","app.payment.independent-refunds.enabled=true",
                "app.carrier.mock.enabled=true","app.membership.effective-at=2020-01-01T00:00:00",
                "app.tax.order-estimates-enabled=true","app.tax.storefront-vat-inclusive=true",
                "app.tax.shipping-category=STANDARD_REDUCIBLE"})
@ActiveProfiles("test")
@Testcontainers
class IndependentRefundCaseIntegrationTest {
    private static final String BASE="/api/v1/admin/refund-cases";
    private static final String LEGACY="/api/v1/admin/payments";
    private static final String PREFIX="payment.refund.cases.";
    private static final String USERS="/api/v1/admin/users/";
    private static final String PASSWORD="RefundFixture123!";
    private static final BigDecimal TOTAL=new BigDecimal("100.00");
    @Container static final MariaDBContainer<?> DB=new MariaDBContainer<>("mariadb:11.4");
    @Container static final GenericContainer<?> REDIS=new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",DB::getJdbcUrl);
        registry.add("spring.datasource.username",DB::getUsername);
        registry.add("spring.datasource.password",DB::getPassword);
        registry.add("spring.data.redis.host",REDIS::getHost);
        registry.add("spring.data.redis.port",()->REDIS.getMappedPort(6379));
        registry.add("app.jwt.secret",()->"isolated-refund-case-fixture-secret".repeat(2));
        registry.add("app.carrier.config-encryption-key",()->java.util.Base64.getEncoder().encodeToString(new byte[32]));
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    @Autowired UserRepository users;
    @Autowired CustomerRepository customers;
    @Autowired OrderRepository orders;
    @Autowired PaymentRepository payments;
    @Autowired PaymentTransactionRepository transactions;
    @Autowired PaymentRefundRepository reservations;
    @Autowired PaymentRefundService refundService;
    @Autowired OrderReturnRepository returns;
    @Autowired ReturnHandlingRepository returnHandling;
    @Autowired IndependentRefundCaseService caseService;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired RoleRepository roles;
    @Autowired AddressRepository addresses;
    @Autowired ProductRepository products;
    @Autowired ProductVariantRepository variants;
    @Autowired WarehouseRepository warehouses;
    @Autowired InventoryRepository inventories;
    @Autowired CartService cartService;
    @Autowired OrderService orderService;
    @Autowired PaymentService paymentService;
    @Autowired InvoiceService invoiceService;
    private final HttpClient http=HttpClient.newHttpClient();
    private Actor root,maker,checker,executor,verifier;

    @SpyBean RecordedEventClock recordedEventClock;
    private static final Instant FIN_BOUNDARY = Instant.parse("2026-12-25T17:00:00.000001Z");
    private void finClock(Instant instant) {
        org.mockito.Mockito.doReturn(instant).when(recordedEventClock).now();
    }
    private Long finRefundMicros(String refundCode) {
        return jdbc.queryForObject("SELECT completion_recorded_at_utc_us FROM payment_refunds WHERE refund_code=?",
                (row, n) -> row.getObject(1, Long.class), refundCode);
    }
    private void finAssertRefund(String refundCode, Instant expected) {
        assertThat(finRefundMicros(refundCode)).isEqualTo(new UtcEpochMicrosConverter().convertToDatabaseColumn(expected));
        assertThat(jdbc.queryForObject("SELECT completion_recorded_source FROM payment_refunds WHERE refund_code=?",
                String.class, refundCode)).isEqualTo(expected == null ? null : RecordedEventSource.REFUND_FINALIZE_V1.name());
    }

    @BeforeEach
    void fixture() throws Exception {
        root=actor("SUPER_ADMIN");
        maker=actor("ADMIN"); checker=actor("ADMIN"); executor=actor("ADMIN"); verifier=actor("ADMIN");
        for (Actor a: List.of(maker,checker,executor,verifier)) {
            expect(403,send("GET",BASE,a,null));
            for(String permission: List.of("read","request","approve","execute","verify")) grant(root,a,permission,"ALLOW",200);
        }
        expect(403,send("GET",BASE,root,null));
        if(Boolean.FALSE.equals(jdbc.queryForObject("SELECT enabled FROM independent_refund_control WHERE id=1",Boolean.class))) {
            // Real legacy HTTP before activation. No external provider or cash transfer.
            Payment legacy=paid(false,true);
            JsonNode pending=expect(200,send("POST",LEGACY+"/"+legacy.getId()+"/refund",root,
                    Map.of("amount",10,"reason","Legacy synthetic evidence"))).path("data");
            assertThatThrownBy(()->jdbc.update("UPDATE independent_refund_control SET enabled=TRUE,legacy_reconciled=TRUE,activation_receipt='fixture-gate' WHERE id=1"))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            expect(200,send("POST",LEGACY+"/refunds/"+pending.path("refundCode").asText()+"/complete?providerRefundId=legacy-fixture-transfer",root,null));
            // Historical completed record with no authoritative actual reference blocks activation.
            // Inject only a synthetic old-writer row inside a rolled-back fixture transaction;
            // never backfill or delete any committed financial history.
            new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                jdbc.update("INSERT INTO payment_refunds(id,payment_id,refund_code,amount,status,created_at,updated_at) VALUES(?,?,?,?, 'COMPLETED', NOW(), NOW())",
                        UUID.randomUUID().toString(),legacy.getId().toString(),"UNKNOWN-"+UUID.randomUUID(),BigDecimal.ONE);
                assertThatThrownBy(()->jdbc.update("UPDATE independent_refund_control SET enabled=TRUE,legacy_reconciled=TRUE,activation_receipt='fixture-gate' WHERE id=1"))
                        .isInstanceOf(org.springframework.dao.DataAccessException.class);
                tx.setRollbackOnly();
            });
            jdbc.update("UPDATE independent_refund_control SET enabled=TRUE,legacy_reconciled=TRUE,activation_receipt='fixture-gate' WHERE id=1");
        }
    }

    @Test
    void currentPermissionsPerAccountAndMakerCheckerVerifierSeparation() throws Exception {
        Payment p=paid(false,true);
        JsonNode c=create(p,40);
        expect(403,send("POST",path(c,"approve"),maker,command(c)));
        expect(409,send("POST",LEGACY+"/refunds/"+c.path("refundCode").asText()+"/complete",root,null));
        JsonNode approved=act(c,"approve",checker);
        assertThat(detail(approved).path("allowedActions").toString()).contains("begin");
        JsonNode executing=act(approved,"begin",maker);
        JsonNode pending=expect(200,send("POST",path(executing,"submit-evidence"),maker,
                evidence(executing,"two-actor-"+UUID.randomUUID(),"VND","40.00"))).path("data");
        assertThat(detail(pending).path("allowedActions").toString()).doesNotContain("verify");
        expect(403,send("POST",path(pending,"verify"),maker,verifyCommand(pending)));
        assertThat(expect(200,send("GET",BASE+"/"+pending.path("id").asText(),checker,null))
                .at("/data/allowedActions").toString()).contains("verify");
        grant(root,checker,"verify","DENY",200);
        expect(403,send("POST",path(pending,"verify"),checker,verifyCommand(pending)));
        assertThat(expect(200,send("GET",BASE+"/"+pending.path("id").asText(),checker,null))
                .at("/data/allowedActions").toString()).doesNotContain("verify");
        grant(root,checker,"verify","ALLOW",200);
        JsonNode settled=act(pending,"verify",checker);
        assertThat(settled.path("makerId")).isEqualTo(settled.path("executorId"));
        assertThat(settled.path("checkerId")).isEqualTo(settled.path("verifierId"));
        assertThat(settled.path("state").asText()).isEqualTo("SETTLED");
        assertThat(paymentStatus(p)).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(orderState(p)).isEqualTo("DELIVERED");
        assertThat(refundEvents(p)).isEqualTo(1);
        assertThat(expect(200,send("GET",BASE+"/"+settled.path("id").asText()+"/history",maker,null))
                .at("/data/totalItems").asInt()).isEqualTo(5);
        Actor denied=actor("ADMIN");
        grant(maker,denied,"read","ALLOW",403);
        expect(403,send("GET",BASE+"/"+settled.path("id").asText(),denied,null));
        Actor staff=actor("STAFF");
        grant(root,staff,"read","ALLOW",403);
        expect(403,send("GET",BASE,staff,null));
        String rolePath="/api/v1/admin/roles/ADMIN/permissions";
        String policyVersion=expect(200,send("GET",rolePath,root,null)).at("/data/version").asText();
        expect(403,send("PUT",rolePath+"/"+PREFIX+"read?scope=GLOBAL",root,Map.of("granted",true,"version",policyVersion,"reason","Role-wide grant must fail")));
    }

    @Test
    void immutableTransferProvenanceRequiresSourceOffsetAndExactRevision() throws Exception {
        Payment p=paid(false,true);
        JsonNode executing=act(act(create(p,20),"approve",checker),"begin",executor);
        var valid=evidence(executing,"dated-"+UUID.randomUUID(),"VND","20.00");
        var missing=new HashMap<>(valid);missing.remove("evidenceSource");
        expect(400,send("POST",path(executing,"submit-evidence"),executor,missing));
        missing=new HashMap<>(valid);missing.remove("actualTransferAt");
        expect(400,send("POST",path(executing,"submit-evidence"),executor,missing));
        for(String invalid:List.of("2025-01-02T09:15:00","2025-02-30T09:15:00+07:00","2025-01-02T09:15:00-00:00","9999-01-01T00:00:00Z")){
            var bad=new HashMap<>(valid);bad.put("actualTransferAt",invalid);
            expect(400,send("POST",path(executing,"submit-evidence"),executor,bad));
        }
        var badSource=new HashMap<>(valid);badSource.put("evidenceSource","https://sensitive.example.test");
        expect(400,send("POST",path(executing,"submit-evidence"),executor,badSource));
        // Explicitly discard committed HTTP response; same exact intent recovers immutable receipt.
        assertThat(http.send(request("POST",path(executing,"submit-evidence"),executor,valid),
                HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
        JsonNode pending=expect(200,send("POST",path(executing,"submit-evidence"),executor,valid)).path("data");
        assertThat(pending.path("actualTransferAt").asText()).isEqualTo(valid.get("actualTransferAt"));
        assertThat(pending.path("evidenceSource").asText()).isEqualTo("BANK_TRANSFER_RECEIPT");
        assertThat(pending.path("evidenceRevision")).isEqualTo(pending.path("writeVersion"));
        assertThat(pending.path("verifiedAt").isNull() || pending.path("verifiedAt").isMissingNode()).isTrue();
        assertThat(Instant.parse(pending.path("evidenceRecordedAt").asText()))
                .isAfter(OffsetDateTime.parse(pending.path("actualTransferAt").asText()).toInstant());
        var changed=new HashMap<>(valid);changed.put("actualTransferAt","2025-01-03T09:15:00+07:00");
        expect(409,send("POST",path(executing,"submit-evidence"),executor,changed));
        var override=verifyCommand(pending);override.put("actualTransferAt","2025-01-03T09:15:00+07:00");
        expect(400,send("POST",path(pending,"verify"),verifier,override));
        expect(409,send("POST",path(executing,"verify"),verifier,verifyCommand(executing)));
        assertThatThrownBy(()->jdbc.update("UPDATE independent_refund_cases SET actual_transfer_at='2025-01-04T09:15:00Z' WHERE id=?",
                pending.path("id").asText())).isInstanceOf(org.springframework.dao.DataAccessException.class);
        var verify=verifyCommand(pending);
        var unconfirmed=new HashMap<>(verify);unconfirmed.remove("confirmedCollectionBeforeTransfer");
        expect(400,send("POST",path(pending,"verify"),verifier,unconfirmed));
        assertThat(pending.path("chronologyStatus").asText()).isEqualTo("DOCUMENTARY_CONFIRMATION_REQUIRED");
        jdbc.execute("CREATE TRIGGER f08_fixture_provenance_fail BEFORE INSERT ON independent_refund_history FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='F08 synthetic provenance rollback'");
        try {
            assertThat(send("POST",path(pending,"verify"),verifier,verify).statusCode()).isGreaterThanOrEqualTo(400);
            assertThat(detail(pending).path("actualTransferAt")).isEqualTo(pending.path("actualTransferAt"));
            assertThat(detail(pending).path("verifiedAt").isNull() || detail(pending).path("verifiedAt").isMissingNode()).isTrue();
            assertThat(refundEvents(p)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM independent_refund_settlements WHERE case_id=?",Integer.class,pending.path("id").asText())).isZero();
        } finally {jdbc.execute("DROP TRIGGER IF EXISTS f08_fixture_provenance_fail");}
        JsonNode settled=expect(200,send("POST",path(pending,"verify"),verifier,verify)).path("data");
        expect(200,send("POST",path(pending,"verify"),verifier,verify));
        JsonNode rebound=detail(settled);
        for(String field:List.of("actualTransferAt","evidenceSource","evidenceRecordedAt","evidenceRevision","collectionObservedAt","approvedAt")) {
            assertThat(rebound.path(field)).isEqualTo(pending.path(field));
        }
        assertThat(Instant.parse(rebound.path("verifiedAt").asText()))
                .isAfterOrEqualTo(Instant.parse(rebound.path("evidenceRecordedAt").asText()));
        JsonNode history=expect(200,send("GET",BASE+"/"+settled.path("id").asText()+"/history",maker,null)).path("data");
        assertThat(history.at("/items/0/action").asText()).isEqualTo("verify");
        assertThat(history.at("/items/0/confirmedCollectionBeforeTransfer").asBoolean()).isTrue();
        assertThat(rebound.path("confirmedCollectionBeforeTransfer").asBoolean()).isTrue();
        assertThat(history.at("/items/0/approvedAt")).isEqualTo(rebound.path("approvedAt"));
        assertThat(history.at("/items/0/actualTransferAt")).isEqualTo(rebound.path("actualTransferAt"));
        assertThat(history.at("/items/0/verifiedAt")).isEqualTo(rebound.path("verifiedAt"));
        assertThat(history.at("/items/1/action").asText()).isEqualTo("submit-evidence");
        assertThat(history.at("/items/1/actualTransferAt")).isEqualTo(rebound.path("actualTransferAt"));
        assertThat(history.at("/items/1/verifiedAt").isNull() || history.at("/items/1/verifiedAt").isMissingNode()).isTrue();
        assertThat(jdbc.queryForObject("SELECT actual_transfer_at FROM independent_refund_settlements WHERE case_id=?",String.class,settled.path("id").asText())).isEqualTo(rebound.path("actualTransferAt").asText());
        assertThat(refundEvents(p)).isEqualTo(1);
    }

    @Test
    void chronologyRejectsBeforeApprovalAndMissingTrustedMilestoneAndComparesOffsetsByInstant() throws Exception {
        Payment p=paid(false,true);
        JsonNode executing=act(act(create(p,20),"approve",checker),"begin",executor);
        var early=evidence(executing,"early-"+UUID.randomUUID(),"VND","20.00");
        Instant approved=Instant.parse(executing.path("approvedAt").asText());
        early.put("actualTransferAt",java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(approved.minusSeconds(1).atOffset(java.time.ZoneOffset.ofHours(7))));
        JsonNode pending=expect(200,send("POST",path(executing,"submit-evidence"),executor,early)).path("data");
        assertThat(pending.path("chronologyStatus").asText()).isEqualTo("CONTRADICTORY");
        expect(409,send("POST",path(pending,"verify"),verifier,verifyCommand(pending)));
        assertThat(detail(pending).path("state").asText()).isEqualTo("VERIFY_PENDING");
        assertThat(detail(pending).path("actualTransferAt")).isEqualTo(pending.path("actualTransferAt"));
        assertThat(held(p)).isEqualByComparingTo("20");
        assertThat(refundEvents(p)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM independent_refund_settlements WHERE case_id=?",Integer.class,pending.path("id").asText())).isZero();
        assertThatThrownBy(()->jdbc.update("UPDATE independent_refund_cases SET approved_at_utc=NULL WHERE id=?",pending.path("id").asText())).isInstanceOf(org.springframework.dao.DataAccessException.class);

        // Equality at the approval instant is allowed; different source offset is retained.
        Payment same=paid(false,true);
        JsonNode second=act(act(create(same,20),"approve",checker),"begin",executor);
        var exact=evidence(second,"same-instant-"+UUID.randomUUID(),"VND","20.00");
        exact.put("actualTransferAt",java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.parse(second.path("approvedAt").asText()).atOffset(java.time.ZoneOffset.ofHours(-5))));
        JsonNode proof=expect(200,send("POST",path(second,"submit-evidence"),executor,exact)).path("data");
        assertThat(OffsetDateTime.parse(proof.path("actualTransferAt").asText()).toInstant()).isEqualTo(Instant.parse(proof.path("approvedAt").asText()));
        var confirmed=verifyCommand(proof);
        expect(200,send("POST",path(proof,"verify"),verifier,confirmed));
        expect(200,send("POST",path(proof,"verify"),verifier,confirmed));
        assertThat(refundEvents(same)).isEqualTo(1);

        // Fixture models an old writer's APPROVED row without timezone provenance.
        // Its canonical reservation exists; migrated old rows are nullable, never backfilled.
        Payment old=paid(false,true);
        JsonNode requested=create(old,20);
        jdbc.update("UPDATE independent_refund_cases SET state='APPROVED',revision=revision+1,checker_id=? WHERE id=?",checker.id().toString(),requested.path("id").asText());
        JsonNode oldExecuting=act(detail(requested),"begin",executor);
        JsonNode oldPending=submit(oldExecuting,"missing-approved-time-"+UUID.randomUUID(),"VND","20.00");
        assertThat(oldPending.path("chronologyStatus").asText()).isEqualTo("MISSING_TRUSTED_MILESTONE");
        expect(409,send("POST",path(oldPending,"verify"),verifier,verifyCommand(oldPending)));
        assertThat(detail(oldPending).path("state").asText()).isEqualTo("VERIFY_PENDING");
        assertThat(held(old)).isEqualByComparingTo("20");
        assertThat(refundEvents(old)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM independent_refund_settlements WHERE case_id=?",Integer.class,oldPending.path("id").asText())).isZero();
    }

    @Test
    void concurrentRequestsOnOneMillionPaymentRespectSharedCap() throws Exception {
        Payment p=paid(false,true,new BigDecimal("1000000.00"));
        var responses=underOrderBarrier(p,request("POST",BASE,maker,createBody(p,600000)),
                request("POST",BASE,checker,createBody(p,500000)));
        assertThat(responses.stream().map(HttpResponse::statusCode).toList()).containsExactlyInAnyOrder(201,422);
        assertThat(reservations.findByPaymentIdOrderByCreatedAtDesc(p.getId())).hasSize(1);
        assertThat(held(p)).isBetween(new BigDecimal("500000"),new BigDecimal("600000"));
        assertThat(refundEvents(p)).isZero();
        assertThat(paymentStatus(p)).isEqualTo("PAID");
        assertThat(orderState(p)).isEqualTo("DELIVERED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM independent_refund_history h JOIN independent_refund_cases c ON c.id=h.case_id WHERE c.payment_id=?",Integer.class,p.getId().toString())).isEqualTo(1);
    }

    @Test
    void sharedCapAndUnknownHoldsLegacyFenceAndReturnAllocationGuard() throws Exception {
        Payment p=paid(false,true);
        JsonNode c=create(p,60);
        expect(422,send("POST",BASE,maker,createBody(p,50)));
        expect(409,send("POST",LEGACY+"/"+p.getId()+"/refund",root,Map.of("amount",1,"reason","Blocked legacy")));
        assertThatThrownBy(()->jdbc.update("INSERT INTO payment_refunds(id,payment_id,refund_code,amount,status,created_at,updated_at) VALUES(?,?,?,?, 'PENDING', NOW(),NOW())",
                UUID.randomUUID().toString(),p.getId().toString(),"OLD-"+UUID.randomUUID(),BigDecimal.ONE))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(()->refundService.getReservedReturnAllocations(p.getOrder().getId()))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.RETURN_REFUND_REVIEW_REQUIRED);
        JsonNode unknown=act(act(act(c,"approve",checker),"begin",executor),"mark-unknown",executor);
        expect(422,send("POST",BASE,maker,createBody(p,50)));
        assertThatThrownBy(()->jdbc.update("UPDATE payment_refunds SET status='COMPLETED' WHERE id=?",unknown.path("refundId").asText()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM payment_refunds WHERE id=?",String.class,unknown.path("refundId").asText())).isEqualTo("PROCESSING");
        assertThatThrownBy(()->jdbc.update("UPDATE independent_refund_control SET enabled=FALSE WHERE id=1"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        Map<String,Object> release=command(unknown);
        release.put("evidenceRef","fixture-no-debit-proof");
        release.put("confirmedNoDebit",true);
        expect(403,send("POST",path(unknown,"release"),executor,release));
        expect(200,send("POST",path(unknown,"release"),verifier,release));
        JsonNode available=expect(200,send("GET",BASE+"/payments/"+p.getId()+"/eligibility",maker,null)).path("data");
        assertThat(new BigDecimal(available.path("remainingAmount").asText())).isEqualByComparingTo(TOTAL);
        assertThat(paymentStatus(p)).isEqualTo("PAID");
        assertThat(refundEvents(p)).isZero();
        assertThat(refundService.getReservedReturnAllocations(p.getOrder().getId())).isEmpty();
    }

    @Test
    void concurrentCrossPaymentActualSettlementIdentityOnlyOneCanonicalRefund() throws Exception {
        Payment first=paid(false,true),second=paid(false,true);
        String same="actual-single-"+UUID.randomUUID();
        JsonNode a=prepare(first,30,same),b=prepare(second,30,same);
        finClock(FIN_BOUNDARY);
        var aa=http.sendAsync(request("POST",path(a,"verify"),verifier,verifyCommand(a)),HttpResponse.BodyHandlers.ofString());
        var bb=http.sendAsync(request("POST",path(b,"verify"),verifier,verifyCommand(b)),HttpResponse.BodyHandlers.ofString());
        assertThat(List.of(aa.get(25,TimeUnit.SECONDS).statusCode(),bb.get(25,TimeUnit.SECONDS).statusCode()))
                .containsExactlyInAnyOrder(200,409);
        assertThat(refundEvents(first)+refundEvents(second)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM independent_refund_settlements WHERE reference_key=?",Integer.class,same.toLowerCase(java.util.Locale.ROOT))).isEqualTo(1);
        assertThat(List.of(detail(a).path("state").asText(),detail(b).path("state").asText()))
                .containsExactlyInAnyOrder("SETTLED","VERIFY_PENDING");
        for (JsonNode result : List.of(a,b)) {
            finAssertRefund(result.path("refundCode").asText(),detail(result).path("state").asText().equals("SETTLED") ? FIN_BOUNDARY : null);
        }
    }

    @Test
    void historicalLegacyAndReturnEvidenceConflictsBothDirections() throws Exception {
        Payment p=paid(false,true);
        JsonNode a=prepare(p,20,"legacy-fixture-transfer");
        expect(409,send("POST",path(a,"verify"),verifier,verifyCommand(a)));
        assertThat(refundEvents(p)).isZero();
        Payment other=paid(false,true);
        UUID returnId=createSyntheticReturn(other);
        var ret=refundService.initiateReturnRefund(other.getOrder().getId(),returnId,List.of(),new BigDecimal("10.00"));
        String before="return-known-"+UUID.randomUUID();
        refundService.submitCodReturnRefundEvidence(other.getOrder().getId(),returnId,before,"return-maker");
        JsonNode b=prepare(p,20,before);
        expect(409,send("POST",path(b,"verify"),verifier,verifyCommand(b)));
        refundService.confirmCodReturnRefund(other.getOrder().getId(),returnId,"return-checker");
        assertThat(refundEvents(other)).isEqualTo(1);
        assertThat(ret.id()).isNotNull();
        Payment settledPayment=paid(false,true);
        String after="case-known-"+UUID.randomUUID();
        JsonNode c=prepare(settledPayment,20,after);
        act(c,"verify",verifier);
        Payment returnPayment=paid(false,true);
        UUID later=createSyntheticReturn(returnPayment);
        refundService.initiateReturnRefund(returnPayment.getOrder().getId(),later,List.of(),new BigDecimal("10.00"));
        assertThatThrownBy(()->refundService.submitCodReturnRefundEvidence(returnPayment.getOrder().getId(),later,after,"return-maker"))
                .isInstanceOf(RuntimeException.class);
        String distinct="different-return-"+UUID.randomUUID();
        refundService.submitCodReturnRefundEvidence(returnPayment.getOrder().getId(),later,distinct,"return-maker");
        refundService.confirmCodReturnRefund(returnPayment.getOrder().getId(),later,"return-checker");
        assertThat(refundEvents(settledPayment)).isEqualTo(1);
        assertThat(refundEvents(returnPayment)).isEqualTo(1);
    }

    @Test
    void currencyMismatchAndExactOriginalRateAndUnpaidCod() throws Exception {
        Payment usd=paid(true,true);
        JsonNode executing=act(act(create(usd,40),"approve",checker),"begin",executor);
        var grouped=evidence(executing,"batch-only","USD","4.00");grouped.put("evidenceKind","GROUPED_PAYOUT");
        expect(400,send("POST",path(executing,"submit-evidence"),executor,grouped));
        expect(400,send("POST",path(executing,"submit-evidence"),executor,evidence(executing,"bad-currency","VND","40.00")));
        expect(409,send("POST",path(executing,"submit-evidence"),executor,evidence(executing,"bad-rate","USD","3.99")));
        JsonNode pending=submit(executing,"exact-rate-"+UUID.randomUUID(),"USD","4.00");
        expect(400,send("POST",path(pending,"verify"),verifier,command(pending)));
        act(pending,"verify",verifier);
        assertThat(paymentStatus(usd)).isEqualTo("PARTIALLY_REFUNDED");
        Payment mismatched=paid(true,true);
        jdbc.update("UPDATE payments SET provider_currency=NULL,provider_amount=NULL,provider_exchange_rate=NULL WHERE id=?",mismatched.getId().toString());
        expect(409,send("POST",BASE,maker,createBody(mismatched,20)));
        assertThat(reservations.findByPaymentIdOrderByCreatedAtDesc(mismatched.getId())).isEmpty();
        Payment ambiguous=paid(false,true);
        PaymentTransaction duplicate=new PaymentTransaction();
        duplicate.setPayment(ambiguous);duplicate.setTransactionCode("DUP-"+UUID.randomUUID());
        duplicate.setAmount(TOTAL);duplicate.setMethod(PaymentMethod.COD);
        duplicate.setStatus(TransactionStatus.SUCCESS);duplicate.setReferenceType("COD_COLLECTION");
        duplicate.setReferenceId(jdbc.queryForObject("SELECT order_code FROM orders WHERE id=?",String.class,ambiguous.getOrder().getId().toString()));
        transactions.saveAndFlush(duplicate);
        expect(409,send("POST",BASE,maker,createBody(ambiguous,20)));
        assertThat(reservations.findByPaymentIdOrderByCreatedAtDesc(ambiguous.getId())).isEmpty();
        Payment unpaid=paid(false,false);
        expect(409,send("POST",BASE,maker,createBody(unpaid,20)));
        assertThat(reservations.findByPaymentIdOrderByCreatedAtDesc(unpaid.getId())).isEmpty();
    }

    @Test
    void lostResponseReplayStaleConflictRollbackAndEmergencyFlagOff() throws Exception {
        Payment p=paid(false,true);
        var input=createBody(p,25);
        // Discard the original committed HTTP response body, then recover only with exact original intent/key.
        assertThat(http.send(request("POST",BASE,maker,input),HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(201);
        JsonNode c=expect(201,send("POST",BASE,maker,input)).path("data");
        assertThat(detail(c).path("id")).isEqualTo(c.path("id"));
        assertThat(reservations.findByPaymentIdOrderByCreatedAtDesc(p.getId())).hasSize(1);
        var changed=new HashMap<>(input);changed.put("amount",30);
        expect(409,send("POST",BASE,maker,changed));
        JsonNode approved=act(c,"approve",checker);
        expect(409,send("POST",path(c,"approve"),checker,command(c)));
        JsonNode pending=submit(act(approved,"begin",executor),"audit-"+UUID.randomUUID(),"VND","25.00");
        Map<String,Object> verify=verifyCommand(pending);
        String finRefundCode=pending.path("refundCode").asText();
        finClock(FIN_BOUNDARY.minusNanos(2_000));
        finAssertRefund(finRefundCode,null);
        jdbc.execute("CREATE TRIGGER f08_fixture_audit_fail BEFORE INSERT ON independent_refund_history FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='F08 synthetic audit rollback'");
        try {
            assertThat(send("POST",path(pending,"verify"),verifier,verify).statusCode()).isGreaterThanOrEqualTo(400);
            assertThat(detail(pending).path("state").asText()).isEqualTo("VERIFY_PENDING");
            assertThat(refundEvents(p)).isZero();
            finAssertRefund(finRefundCode,null);
        } finally { jdbc.execute("DROP TRIGGER IF EXISTS f08_fixture_audit_fail"); }
        ReflectionTestUtils.setField(caseService,"appEnabled",false);
        try {
            expect(409,send("POST",path(pending,"verify"),verifier,verify));
            expect(409,send("POST",LEGACY+"/refunds/"+pending.path("refundCode").asText()+"/complete",root,null));
            assertThat(detail(pending).path("state").asText()).isEqualTo("VERIFY_PENDING");
        } finally { ReflectionTestUtils.setField(caseService,"appEnabled",true); }
        finClock(FIN_BOUNDARY);
        assertThat(http.send(request("POST",path(pending,"verify"),verifier,verify),HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
        finClock(FIN_BOUNDARY.plusSeconds(1));
        JsonNode settled=expect(200,send("POST",path(pending,"verify"),verifier,verify)).path("data");
        finAssertRefund(finRefundCode,FIN_BOUNDARY);
        assertThat(detail(settled).path("state").asText()).isEqualTo("SETTLED");
        assertThat(refundEvents(p)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM independent_refund_settlements WHERE case_id=?",Integer.class,settled.path("id").asText())).isEqualTo(1);
    }

    @Test
    void concurrentReturnEvidenceAndIndependentVerificationSerializeAcrossPayments() throws Exception {
        Payment p=paid(false,true), other=paid(false,true);
        String same="race-single-"+UUID.randomUUID();
        JsonNode candidate=prepare(p,20,same);
        UUID returnId=createSyntheticReturn(other);
        refundService.initiateReturnRefund(other.getOrder().getId(),returnId,List.of(),new BigDecimal("10.00"));
        var start=new java.util.concurrent.CountDownLatch(1);
        var attempt=java.util.concurrent.CompletableFuture.supplyAsync(()->{
            try {
                assertThat(start.await(15,TimeUnit.SECONDS)).isTrue();
                refundService.submitCodReturnRefundEvidence(other.getOrder().getId(),returnId,same,"return-maker");
                return 200;
            } catch(AppException ex) {
                assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.CONFLICT);return 409;
            } catch(InterruptedException ex) {Thread.currentThread().interrupt();throw new IllegalStateException(ex);}
        });
        var caseAttempt=http.sendAsync(request("POST",path(candidate,"verify"),verifier,verifyCommand(candidate)),HttpResponse.BodyHandlers.ofString());
        start.countDown();
        int left=caseAttempt.get(25,TimeUnit.SECONDS).statusCode(),right=attempt.get(25,TimeUnit.SECONDS);
        assertThat(List.of(left,right)).containsExactlyInAnyOrder(200,409);
        if(right==200) refundService.confirmCodReturnRefund(other.getOrder().getId(),returnId,"return-checker");
        assertThat(refundEvents(p)+refundEvents(other)).isEqualTo(1);
    }

    @Test
    void actualCheckoutPartialAndFullSettlementPreserveInvoiceMembershipInventoryAndVatSnapshot() throws Exception {
        finClock(FIN_BOUNDARY.minusNanos(1_000));
        Checkout fixture=actualCheckout();
        Payment p=fixture.payment();Order order=fixture.order();Customer customer=fixture.customer();Inventory inventory=fixture.inventory();
        assertThat(p.getCollectionRecordedAtUtc()).isEqualTo(FIN_BOUNDARY.minusNanos(1_000));
        assertThat(order.getCreationRecordedAtUtc()).isEqualTo(FIN_BOUNDARY.minusNanos(1_000));
        String orderId=order.getId().toString(), inventoryId=inventory.getId().toString();
        var stock=jdbc.queryForList("SELECT id,on_hand,reserved FROM inventories WHERE id=?",inventoryId);
        var holds=jdbc.queryForList("SELECT id,status,quantity FROM inventory_reservations WHERE reference_id=? ORDER BY id",order.getOrderCode());
        var movement=snapshotRows("SELECT * FROM stock_movements WHERE reference_id=? ORDER BY id",order.getOrderCode());
        var lineSnapshot=jdbc.queryForList("SELECT id,line_total,voucher_discount_amount,net_line_amount FROM order_items WHERE order_id=? ORDER BY id",orderId);
        var vatSnapshot=jdbc.queryForList("SELECT phase,tax_date,SHA2(snapshot,256) AS evidence_hash FROM order_tax_snapshots WHERE order_id=? ORDER BY phase",orderId);
        assertThat(vatSnapshot).isNotEmpty();
        assertThat(vatSnapshot).allSatisfy(row->assertThat(row.get("phase")).isEqualTo("ESTIMATE"));
        assertThat(customers.findById(customer.getId()).orElseThrow().getQualifyingPoints()).isEqualTo(20);
        assertThat(jdbc.queryForObject("SELECT status FROM invoices WHERE order_id=?",String.class,orderId)).isEqualTo("PAID");
        JsonNode partial=prepare(p,10000,"partial-actual-"+UUID.randomUUID());
        finClock(FIN_BOUNDARY);
        act(partial,"verify",verifier);
        finAssertRefund(partial.path("refundCode").asText(),FIN_BOUNDARY);
        assertThat(jdbc.queryForObject("SELECT status FROM invoices WHERE order_id=?",String.class,orderId)).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(customers.findById(customer.getId()).orElseThrow().getQualifyingPoints()).isEqualTo(20);
        assertThat(orders.findById(order.getId()).orElseThrow().getMembershipSnapshot().isNeedsReconciliation()).isTrue();
        assertThatThrownBy(()->refundService.getReservedReturnAllocations(order.getId()))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.RETURN_REFUND_REVIEW_REQUIRED);
        JsonNode full=prepare(p,p.getAmount().subtract(new BigDecimal("10000")).intValueExact(),"full-actual-"+UUID.randomUUID());
        var settle=verifyCommand(full);
        finClock(FIN_BOUNDARY.plusNanos(1_000));
        expect(200,send("POST",path(full,"verify"),verifier,settle));
        finClock(FIN_BOUNDARY.plusSeconds(1));
        expect(200,send("POST",path(full,"verify"),verifier,settle));
        finAssertRefund(full.path("refundCode").asText(),FIN_BOUNDARY.plusNanos(1_000));
        assertThat(payments.findById(p.getId()).orElseThrow().getCollectionRecordedAtUtc()).isEqualTo(FIN_BOUNDARY.minusNanos(1_000));
        assertThat(paymentStatus(p)).isEqualTo("REFUNDED");assertThat(orderState(p)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT status FROM invoices WHERE order_id=?",String.class,orderId)).isEqualTo("REFUNDED");
        assertThat(customers.findById(customer.getId()).orElseThrow().getQualifyingPoints()).isZero();
        assertThat(orders.findById(order.getId()).orElseThrow().getMembershipSnapshot().isNeedsReconciliation()).isFalse();
        assertThat(refundEvents(p)).isEqualTo(2);
        // FIN-01 technical coverage proof: only canonical financial rows enter the prospective bucket.
        Payment legacyUnknown=paid(false,true);
        long lower=new UtcEpochMicrosConverter().convertToDatabaseColumn(FIN_BOUNDARY.minusSeconds(86_400));
        long upper=new UtcEpochMicrosConverter().convertToDatabaseColumn(FIN_BOUNDARY.plusSeconds(86_400));
        String knownPaymentId=p.getId().toString(),unknownPaymentId=legacyUnknown.getId().toString();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE id IN (?,?)",Integer.class,knownPaymentId,unknownPaymentId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE id IN (?,?) AND collection_recorded_at_utc_us IS NULL",Integer.class,knownPaymentId,unknownPaymentId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE id IN (?,?) AND collection_recorded_at_utc_us>=? AND collection_recorded_at_utc_us<?",Integer.class,knownPaymentId,unknownPaymentId,lower,upper)).isEqualTo(1);
        BigDecimal collected=jdbc.queryForObject("SELECT SUM(amount) FROM payments WHERE id IN (?,?) AND collection_recorded_at_utc_us>=? AND collection_recorded_at_utc_us<?",BigDecimal.class,knownPaymentId,unknownPaymentId,lower,upper);
        assertThat(collected).isEqualByComparingTo(p.getAmount());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE id IN (?,?) AND creation_recorded_at_utc_us>=? AND creation_recorded_at_utc_us<?",Integer.class,orderId,legacyUnknown.getOrder().getId().toString(),lower,upper)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT id) FROM payment_refunds WHERE payment_id=? AND status='COMPLETED' AND completion_recorded_at_utc_us>=? AND completion_recorded_at_utc_us<?",Integer.class,knownPaymentId,lower,upper)).isEqualTo(2);
        BigDecimal canonicalRefunded=jdbc.queryForObject("SELECT SUM(amount) FROM payment_refunds WHERE payment_id=? AND status='COMPLETED' AND completion_recorded_at_utc_us>=? AND completion_recorded_at_utc_us<?",BigDecimal.class,knownPaymentId,lower,upper);
        assertThat(canonicalRefunded).isEqualByComparingTo(p.getAmount());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM independent_refund_settlements s JOIN payment_refunds r ON r.id=s.refund_id WHERE r.payment_id=?",Integer.class,knownPaymentId)).isEqualTo(2);
        BigDecimal registryAmount=jdbc.queryForObject("SELECT SUM(s.amount) FROM independent_refund_settlements s JOIN payment_refunds r ON r.id=s.refund_id WHERE r.payment_id=?",BigDecimal.class,knownPaymentId);
        assertThat(registryAmount).isEqualByComparingTo(canonicalRefunded);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM independent_refund_history h JOIN independent_refund_cases c ON c.id=h.case_id WHERE c.payment_id=?",Integer.class,knownPaymentId)).isGreaterThan(2);
        assertThat(collected.subtract(canonicalRefunded)).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(canonicalRefunded.add(registryAmount)).isEqualByComparingTo(p.getAmount().multiply(BigDecimal.valueOf(2)));
        System.out.printf("FIN01_COVERAGE known_payment_rows=1 unknown_payment_rows=1 canonical_completed_refunds=2 registry_rows=2 collected=%s refunded=%s net=%s registry_not_a_second_event=true mariadb=%s%n",collected,canonicalRefunded,collected.subtract(canonicalRefunded),jdbc.queryForObject("SELECT VERSION()",String.class));
        assertThat(jdbc.queryForList("SELECT source_type FROM customer_membership_ledger WHERE order_id=?",orderId))
                .extracting(row->row.get("source_type")).contains("ORDER_COMPLETED","RECONCILIATION_REQUIRED","REFUND_SETTLED");
        assertThat(jdbc.queryForList("SELECT id,on_hand,reserved FROM inventories WHERE id=?",inventoryId)).isEqualTo(stock);
        assertThat(jdbc.queryForList("SELECT id,status,quantity FROM inventory_reservations WHERE reference_id=? ORDER BY id",order.getOrderCode())).isEqualTo(holds);
        assertThat(snapshotRows("SELECT * FROM stock_movements WHERE reference_id=? ORDER BY id",order.getOrderCode())).isEqualTo(movement);
        assertThat(jdbc.queryForList("SELECT id,line_total,voucher_discount_amount,net_line_amount FROM order_items WHERE order_id=? ORDER BY id",orderId)).isEqualTo(lineSnapshot);
        assertThat(jdbc.queryForList("SELECT phase,tax_date,SHA2(snapshot,256) AS evidence_hash FROM order_tax_snapshots WHERE order_id=? ORDER BY phase",orderId)).isEqualTo(vatSnapshot);
    }

    @Test
    void realReturnPrepareBlocksUnallocatedHoldAndCompletedEvenWithCapAndAllowsPositiveControl() throws Exception {
        Checkout first=actualCheckout();
        Payment p=first.payment();
        UUID ret=inspectedReturn(first);
        String endpoint=returnPath(first,ret);
        var before=commercialBefore(first);
        JsonNode hold=create(p,10000);
        assertThat(held(p)).isEqualByComparingTo("10000");
        JsonNode denied=expect(409,send("POST",endpoint,root,null));
        assertThat(denied.path("code").asText()).isEqualTo("RETURN_REFUND_REVIEW_REQUIRED");
        assertThat(reservations.findByPaymentIdOrderByCreatedAtDesc(p.getId())).hasSize(1);
        assertThat(commercialBefore(first)).isEqualTo(before);
        assertThat(refundEvents(p)).isZero();
        act(hold,"cancel",maker);
        assertThat(held(p)).isEqualByComparingTo(BigDecimal.ZERO);
        JsonNode positive=expect(200,send("POST",endpoint,root,null)).path("data");
        assertThat(positive.path("refundCode").asText()).isNotBlank();
        assertThat(held(p)).isEqualByComparingTo("100000");
        expect(200,send("POST",endpoint,root,null));
        assertThat(reservations.findByPaymentIdOrderByCreatedAtDesc(p.getId())).hasSize(2);
        assertThat(commercialBefore(first)).isEqualTo(before);

        Checkout second=actualCheckout();
        Payment q=second.payment();
        UUID later=inspectedReturn(second);
        var source=immutableCommercial(second);
        act(prepare(q,10000,"return-block-completed-"+UUID.randomUUID()),"verify",verifier);
        assertThat(held(q)).isEqualByComparingTo("10000");
        assertThat(q.getAmount().subtract(held(q))).isGreaterThan(new BigDecimal("100000"));
        var afterSettlement=commercialBefore(second);
        JsonNode blocked=expect(409,send("POST",returnPath(second,later),root,null));
        assertThat(blocked.path("code").asText()).isEqualTo("RETURN_REFUND_REVIEW_REQUIRED");
        assertThat(reservations.findByPaymentIdOrderByCreatedAtDesc(q.getId())).hasSize(1);
        assertThat(commercialBefore(second)).isEqualTo(afterSettlement);
        assertThat(immutableCommercial(second)).isEqualTo(source);
        assertThat(paymentStatus(q)).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(refundEvents(q)).isEqualTo(1);
    }

    @Test
    void returnAndF08WaitOnSameOrderThenOneReservationWins() throws Exception {
        Checkout fixture=actualCheckout();
        Payment p=fixture.payment();
        UUID ret=inspectedReturn(fixture);
        var before=commercialBefore(fixture);
        var responses=underOrderBarrier(p,request("POST",BASE,maker,createBody(p,p.getAmount().subtract(new BigDecimal("50000")).intValueExact())),
                request("POST",returnPath(fixture,ret),root,null));
        int createStatus=responses.get(0).statusCode(),returnStatus=responses.get(1).statusCode();
        if (createStatus==201) {
            assertThat(returnStatus).isEqualTo(409);
            assertThat(json.readTree(responses.get(1).body()).path("code").asText()).isEqualTo("RETURN_REFUND_REVIEW_REQUIRED");
        } else {
            assertThat(createStatus).isEqualTo(422);
            assertThat(returnStatus).isEqualTo(200);
        }
        assertThat(reservations.findByPaymentIdOrderByCreatedAtDesc(p.getId())).hasSize(1);
        assertThat(held(p)).isPositive().isLessThanOrEqualTo(p.getAmount());
        assertThat(refundEvents(p)).isZero();
        assertThat(commercialBefore(fixture)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM independent_refund_history h JOIN independent_refund_cases c ON c.id=h.case_id WHERE c.payment_id=?",Integer.class,p.getId().toString())).isEqualTo(createStatus==201?1:0);
    }

    private List<HttpResponse<String>> underOrderBarrier(Payment p,HttpRequest first,HttpRequest second) throws Exception {
        // Separate SQL transaction holds the authoritative Order row; both HTTP sessions
        // start without access to it. Release only after both are outstanding.
        var requests=new java.util.ArrayList<java.util.concurrent.CompletableFuture<HttpResponse<String>>>();
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            jdbc.queryForObject("SELECT id FROM orders WHERE id=? FOR UPDATE",String.class,p.getOrder().getId().toString());
            requests.add(http.sendAsync(first,HttpResponse.BodyHandlers.ofString()));
            requests.add(http.sendAsync(second,HttpResponse.BodyHandlers.ofString()));
            try {Thread.sleep(750);} catch(InterruptedException ex) {Thread.currentThread().interrupt();throw new IllegalStateException(ex);}
            assertThat(requests).allSatisfy(future->assertThat(future.isDone()).isFalse());
        });
        return List.of(requests.get(0).get(25,TimeUnit.SECONDS),requests.get(1).get(25,TimeUnit.SECONDS));
    }

    private BigDecimal held(Payment p) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(amount),0) FROM payment_refunds WHERE payment_id=? AND status IN ('PENDING','PROCESSING','COMPLETED')",
                BigDecimal.class,p.getId().toString());
    }

    private String returnPath(Checkout fixture,UUID ret) {return "/api/v1/admin/orders/"+fixture.order().getId()+"/returns/"+ret+"/refund";}

    private UUID inspectedReturn(Checkout fixture) {
        String orderId=fixture.order().getId().toString();
        UUID itemId=UUID.fromString(jdbc.queryForObject("SELECT id FROM order_items WHERE order_id=?",String.class,orderId));
        OrderReturn r=new OrderReturn();r.setOrderId(fixture.order().getId());r.setSubmittedByCustomerId(fixture.customer().getId());
        r.setRequestedAt(LocalDateTime.now());r.setRequestKey(UUID.randomUUID().toString());
        r.setReason(ReturnReason.CHANGED_MIND);r.setCustomerNote("Synthetic inspected item");
        r.setStatus(ReturnStatus.INSPECTED);r.setOriginalCondition(true);r.setUnopened(true);
        r.setLines(List.of(new ReturnLine(itemId,1)));
        r=returns.saveAndFlush(r);
        ReturnHandling inspection=new ReturnHandling();
        inspection.setReturnId(r.getId());inspection.setRequestKey(UUID.randomUUID().toString());
        inspection.setNextStatus(ReturnStatus.INSPECTED);inspection.setActor("synthetic-inspector");
        inspection.setNote("Synthetic fixture inspection");inspection.setItems(List.of(new ReturnHandlingLine(itemId,1,1,0)));
        returnHandling.saveAndFlush(inspection);
        return r.getId();
    }

    private Map<String,Object> immutableCommercial(Checkout fixture) {
        String id=fixture.order().getId().toString(),code=fixture.order().getOrderCode();
        Map<String,Object> result=new HashMap<>();
        result.put("order",jdbc.queryForList("SELECT status,total_amount FROM orders WHERE id=?",id));
        result.put("lines",jdbc.queryForList("SELECT id,line_total,voucher_discount_amount,net_line_amount FROM order_items WHERE order_id=? ORDER BY id",id));
        result.put("inventory",jdbc.queryForList("SELECT id,on_hand,reserved FROM inventories WHERE id=?",fixture.inventory().getId().toString()));
        result.put("inventoryHolds",jdbc.queryForList("SELECT id,status,quantity FROM inventory_reservations WHERE reference_id=? ORDER BY id",code));
        result.put("stockMovements",snapshotRows("SELECT * FROM stock_movements WHERE reference_id=? ORDER BY id",code));
        result.put("vat",jdbc.queryForList("SELECT phase,tax_date,SHA2(snapshot,256) AS evidence_hash FROM order_tax_snapshots WHERE order_id=? ORDER BY phase",id));
        return result;
    }

    private Map<String,Object> commercialBefore(Checkout fixture) {
        Map<String,Object> result=immutableCommercial(fixture);
        String id=fixture.order().getId().toString();
        result.put("payment",jdbc.queryForList("SELECT id,status,amount FROM payments WHERE order_id=?",id));
        result.put("invoice",jdbc.queryForList("SELECT id,status FROM invoices WHERE order_id=?",id));
        result.put("membershipLedger",snapshotRows("SELECT * FROM customer_membership_ledger WHERE order_id=? ORDER BY id",id));
        result.put("qualifyingPoints",customers.findById(fixture.customer().getId()).orElseThrow().getQualifyingPoints());
        return result;
    }

    private record Checkout(Payment payment, Order order, Customer customer, Inventory inventory) {}
    private Checkout actualCheckout() {
        if (jdbc.queryForObject("SELECT rate_revision FROM tax_categories WHERE code='STANDARD_REDUCIBLE'",Integer.class)==0) {
            jdbc.update("INSERT INTO tax_rate_schedules(category_code,revision,created_by) VALUES ('STANDARD_REDUCIBLE',1,'00000000-0000-0000-0000-000000000001')");
            jdbc.update("INSERT INTO tax_rates(category_code,revision,effective_from,fraction,active) VALUES ('STANDARD_REDUCIBLE',1,'2020-01-01',0.08,TRUE)");
            jdbc.update("UPDATE tax_categories SET rate_revision=1 WHERE code='STANDARD_REDUCIBLE'");
        }
        String suffix=UUID.randomUUID().toString();
        User user=new User();user.setEmail("f08-checkout-"+suffix+"@example.test");user.setPasswordHash("not-used");
        user.setFirstName("Synthetic");user.setLastName("Checkout");
        user.setRoles(java.util.Set.of(roles.findByName(RoleName.CUSTOMER).orElseThrow()));
        Customer customer=customers.saveAndFlush(new Customer(users.saveAndFlush(user)));
        Address address=new Address();address.setCustomer(customer);address.setReceiverName("Synthetic Checkout");
        address.setPhoneNumber("0900000000");address.setStreetAddress("1 Test Street");
        address.setWard("Ward 1");address.setDistrict("District 1");address.setCity("Ho Chi Minh City");
        address=addresses.saveAndFlush(address);
        Product product=new Product();product.setName("F08 "+suffix);product.setSlug("f08-"+suffix);
        product.setStatus(ProductStatus.PUBLISHED);product=products.saveAndFlush(product);
        ProductVariant variant=new ProductVariant();variant.setProduct(product);variant.setSku("F08-"+suffix);
        variant.setVariantName("Default");variant.setBasePrice(new BigDecimal("100000.00"));variant=variants.saveAndFlush(variant);
        Warehouse warehouse=new Warehouse();warehouse.setName("F08 warehouse "+suffix);
        warehouse.setCode("F08-"+suffix.substring(0,8));warehouse=warehouses.saveAndFlush(warehouse);
        Inventory inventory=new Inventory();inventory.setVariant(variant);inventory.setWarehouse(warehouse);
        inventory.setOnHand(10);inventory.setReserved(0);inventory=inventories.saveAndFlush(inventory);
        AddCartItemRequest add=new AddCartItemRequest();add.setVariantId(variant.getId());add.setQuantity(2);
        cartService.addItem(customer,add);
        CreateOrderRequest request=new CreateOrderRequest();request.setShippingAddressId(address.getId());
        request.setPaymentMethod(PaymentMethod.COD);
        var created=orderService.createOrder(customer,request,UUID.randomUUID().toString());
        Order order=orders.findById(created.getId()).orElseThrow();
        order.setStatus(OrderStatus.DELIVERED);orders.saveAndFlush(order);
        paymentService.completeCodPayment(order.getId());orderService.completeOrder(order.getId());
        invoiceService.generateInvoice(order.getId());
        Payment p=payments.findByOrderId(order.getId()).orElseThrow();
        return new Checkout(p,order,customer,inventory);
    }

    private List<Map<String,Object>> snapshotRows(String sql,String argument) {
        return jdbc.queryForList(sql,argument).stream().map(row -> {
            Map<String,Object> copy=new HashMap<>(row);
            copy.replaceAll((key,value)->value instanceof byte[] bytes ? java.util.HexFormat.of().formatHex(bytes) : value);
            return copy;
        }).toList();
    }

    private Payment paid(boolean usd,boolean paid) {return paid(usd,paid,TOTAL);}

    private Payment paid(boolean usd,boolean paid,BigDecimal total) {
        String suffix=UUID.randomUUID().toString();
        User user=new User();
        user.setEmail("refund-fixture-"+suffix+"@example.test");
        user.setPasswordHash("not-used");
        Customer customer=customers.saveAndFlush(new Customer(users.saveAndFlush(user)));
        Order order=new Order();
        order.setCustomer(customer);order.setOrderCode("F08-"+suffix);
        order.setReceiverName("Synthetic receiver");order.setReceiverPhone("0900000000");
        order.setShippingStreet("Test Street");order.setShippingWard("Test Ward");
        order.setShippingDistrict("Test District");order.setShippingCity("Test City");
        order.setSubTotal(total);order.setTotalAmount(total);order.setStatus(OrderStatus.DELIVERED);
        PaymentMethod method=usd?PaymentMethod.ONLINE:PaymentMethod.COD;
        order.setPaymentMethod(method);order.setPaymentStatus(paid?PaymentStatus.PAID:PaymentStatus.PENDING);
        if(paid) order.setPaidAt(LocalDateTime.now());
        order=orders.saveAndFlush(order);
        Payment payment=new Payment();
        payment.setOrder(order);payment.setPaymentCode("F08-"+suffix);payment.setMethod(method);
        payment.setAmount(total);payment.setStatus(paid?PaymentRecordStatus.PAID:PaymentRecordStatus.PENDING);
        if(paid) payment.setPaidAt(LocalDateTime.now());
        if(usd) {
            payment.setProviderCurrency("USD");payment.setProviderAmount(new BigDecimal("10.00"));
            payment.setProviderExchangeRate(new BigDecimal("10.000000"));
        }
        payment=payments.saveAndFlush(payment);
        if(paid) {
            PaymentTransaction txn=new PaymentTransaction();
            txn.setPayment(payment);txn.setTransactionCode("TX-"+suffix);txn.setAmount(total);txn.setMethod(method);
            txn.setReferenceId(order.getOrderCode());txn.setReferenceType(usd?"CAPTURE":"COD_COLLECTION");
            txn.setStatus(TransactionStatus.SUCCESS);
            if(usd) {
                txn.setProviderCurrency("USD");txn.setProviderAmount(new BigDecimal("10.00"));
                txn.setProviderExchangeRate(new BigDecimal("10.000000"));
            }
            transactions.saveAndFlush(txn);
        }
        return payment;
    }

    private UUID createSyntheticReturn(Payment payment) {
        OrderReturn r=new OrderReturn();
        r.setOrderId(payment.getOrder().getId());
        r.setSubmittedByCustomerId(UUID.fromString(jdbc.queryForObject("SELECT customer_id FROM orders WHERE id=?",String.class,r.getOrderId().toString())));
        r.setRequestedAt(LocalDateTime.now());r.setRequestKey(UUID.randomUUID().toString());
        r.setReason(ReturnReason.values()[0]);r.setCustomerNote("Synthetic return evidence");
        r.setStatus(ReturnStatus.INSPECTED);
        return returns.saveAndFlush(r).getId();
    }

    private JsonNode prepare(Payment p,int amount,String reference) throws Exception {
        return submit(act(act(create(p,amount),"approve",checker),"begin",executor),reference,"VND",String.valueOf(amount));
    }
    private JsonNode create(Payment p,int amount)throws Exception {
        return expect(201,send("POST",BASE,maker,createBody(p,amount))).path("data");
    }
    private Map<String,Object> createBody(Payment p,int amount) {
        return Map.of("paymentId",p.getId().toString(),"amount",amount,"reasonCategory",
                p.getMethod()==PaymentMethod.COD?"COD_PAID":"PREPAID_ERROR",
                "reason","Synthetic approved reason","idempotencyKey",UUID.randomUUID().toString());
    }
    private JsonNode submit(JsonNode c,String ref,String currency,String amount)throws Exception {
        return expect(200,send("POST",path(c,"submit-evidence"),executor,evidence(c,ref,currency,amount))).path("data");
    }
    private Map<String,Object> evidence(JsonNode c,String ref,String currency,String amount) {
        Map<String,Object> command=command(c);
        command.put("settlementAccount","fixture-account"); command.put("settlementReference",ref);
        command.put("settlementCurrency",currency);command.put("settlementAmount",amount);
        command.put("evidenceRef","receipt-fixture-"+UUID.randomUUID());
        command.put("evidenceKind","SINGLE_TRANSFER");
        command.put("evidenceSource","BANK_TRANSFER_RECEIPT");
        command.put("actualTransferAt", java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.now().atOffset(java.time.ZoneOffset.ofHours(7))));return command;
    }
    private JsonNode act(JsonNode c,String action,Actor actor)throws Exception {
        return expect(200,send("POST",path(c,action),actor,"verify".equals(action)?verifyCommand(c):command(c))).path("data");
    }
    private JsonNode detail(JsonNode c)throws Exception {
        return expect(200,send("GET",BASE+"/"+c.path("id").asText(),maker,null)).path("data");
    }
    private String path(JsonNode c,String action){return BASE+"/"+c.path("id").asText()+"/"+action;}
    private Map<String,Object> command(JsonNode c) {
        return new HashMap<>(Map.of("writeVersion",c.path("writeVersion").asText(),
                "idempotencyKey",UUID.randomUUID().toString(),"reason","Synthetic reviewed evidence"));
    }
    private Map<String,Object> verifyCommand(JsonNode c) {
        Map<String,Object> result=command(c);
        result.put("confirmedSingleTransfer",true);
        result.put("confirmedCollectionBeforeTransfer",true);
        return result;
    }
    private String paymentStatus(Payment p) {return jdbc.queryForObject("SELECT status FROM payments WHERE id=?",String.class,p.getId().toString());}
    private String orderState(Payment p) {return jdbc.queryForObject("SELECT status FROM orders WHERE id=?",String.class,p.getOrder().getId().toString());}
    private int refundEvents(Payment p) {return jdbc.queryForObject("SELECT COUNT(*) FROM payment_transactions WHERE payment_id=? AND status='REFUNDED'",Integer.class,p.getId().toString());}

    private Actor actor(String role)throws Exception {
        UUID id=UUID.randomUUID();String email=id+"@refund.example.test";
        jdbc.update("INSERT INTO users(id,email,password_hash,first_name,last_name,created_at,updated_at) VALUES (?,?,?,'Refund','Fixture',NOW(),NOW())",
                id.toString(),email,encoder.encode(PASSWORD));
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name=?",id.toString(),role);
        String token=expect(200,send("POST","/api/v1/auth/login",null,Map.of("email",email,"password",PASSWORD)))
                .at("/data/tokens/accessToken").asText();
        assertThat(token).isNotBlank();return new Actor(id,token);
    }
    private void grant(Actor by,Actor target,String code,String mode,int status)throws Exception {
        String path=USERS+target.id()+"/permissions";
        String version=expect(200,send("GET",path,root,null)).at("/data/version").asText();
        expect(status,send("PUT",path+"/"+PREFIX+code+"/override",by,Map.of("scope",Map.of("type","GLOBAL","key",""),
                "mode",mode,"version",version,"reason","F08 isolated fixtures")));
    }
    private HttpResponse<String> send(String method,String path,Actor actor,Map<String,Object> body)throws Exception {
        return http.send(request(method,path,actor,body),HttpResponse.BodyHandlers.ofString());
    }
    private HttpRequest request(String method,String path,Actor actor,Map<String,Object> body)throws Exception {
        var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(25))
                .header("Content-Type","application/json");
        if(actor!=null)b.header("Authorization","Bearer "+actor.token());
        return b.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
    }
    private JsonNode expect(int status,HttpResponse<String> response)throws Exception {
        assertThat(response.statusCode()).as("HTTP %s body %s",response.uri(),response.body()).isEqualTo(status);
        return json.readTree(response.body());
    }
    private record Actor(UUID id,String token){}
}
