package com.locnguyen.ecommerce.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.locnguyen.ecommerce.common.security.JwtTokenProvider;
import com.locnguyen.ecommerce.domains.address.entity.Address;
import com.locnguyen.ecommerce.domains.address.repository.AddressRepository;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.customer.repository.CustomerRepository;
import com.locnguyen.ecommerce.domains.user.entity.User;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.repository.RoleRepository;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class LoyaltyOperationsIntegrationTest {
    private static final String CUSTOMER="/api/v1/loyalty";
    private static final String ADMIN="/api/v1/admin/loyalty";
    private static final String OPS=ADMIN+"/operations";
    private static final String ACCOUNTS="/api/v1/admin/users/";
    private static final String ASSIGN="loyalty.assignment.manage",PREP="loyalty.preparation.write",REPORT="loyalty.report.read";
    private static final String JWT_SECRET=UUID.randomUUID().toString()+UUID.randomUUID();
    private static final UUID SUPPORT=UUID.randomUUID(), WAREHOUSE=UUID.randomUUID();
    private static final String LEGACY_PROGRAM=key(),LEGACY_REWARD=key(),LEGACY_REDEMPTION=key(),LEGACY_USER=key(),LEGACY_CUSTOMER=key();
    private static final Instant BOUNDARY=Instant.parse("2025-03-03T17:00:00Z");

    @Container static final MariaDBContainer<?> DB=new MariaDBContainer<>("mariadb:11.4");
    @Container static final GenericContainer<?> REDIS=new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);
    @DynamicPropertySource static void configure(DynamicPropertyRegistry registry) {
        seedLegacyV87();
        registry.add("spring.datasource.url",DB::getJdbcUrl);
        registry.add("spring.datasource.username",DB::getUsername);
        registry.add("spring.datasource.password",DB::getPassword);
        registry.add("spring.data.redis.host",REDIS::getHost);
        registry.add("spring.data.redis.port",()->REDIS.getMappedPort(6379));
        registry.add("app.jwt.secret",()->JWT_SECRET);
        registry.add("app.email.smtp.enabled",()->false);
        registry.add("app.payment.momo.enabled",()->false);
        registry.add("app.payment.paypal.enabled",()->false);
        registry.add("app.inventory.count-preview-delay-ms",()->600000);
        registry.add("app.loyalty.staff.support",SUPPORT::toString);
        registry.add("app.loyalty.staff.warehouse",WAREHOUSE::toString);
    }

    @Autowired TestRestTemplate http;
    @Autowired JwtTokenProvider tokens;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired CustomerRepository customers;
    @Autowired AddressRepository addresses;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;

    @BeforeEach void setup() {
        var factory=new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(50));http.getRestTemplate().setRequestFactory(factory);
        grouped(SUPPORT);grouped(WAREHOUSE);
    }

    @Test void explicitPerAccountPermissionsNoRoleOrSelfGrantAndCurrentRevocation() {
        Actor root=actor(RoleName.SUPER_ADMIN),manager=actor(RoleName.ADMIN),plain=actor(RoleName.STAFF);
        Actor support=grouped(SUPPORT),warehouse=grouped(WAREHOUSE);
        Account account=customer(500,600,0,"79");
        Gift gift=gift(manager.token(),4,4);
        String id=accepted(account,gift);
        String path=op(id);
        JsonNode init=data(call(HttpMethod.GET,path,manager.token(),null,null),HttpStatus.OK);
        assertThat(init.path("revision").asLong()).isZero();
        assertThat(init.path("assignmentKnown").asBoolean()).isTrue();
        assertThat(init.path("assigneeId").isNull()).isTrue();
        assertThat(init.path("preparation").asText()).isEqualTo("NOT_STARTED");
        assertThat(data(call(HttpMethod.GET,OPS+"/capabilities",root.token(),null,null),HttpStatus.OK).path("assignmentManage").asBoolean()).isFalse();
        expect(call(HttpMethod.PUT,path+"/assignment",manager.token(),key(),assignment(0,support.id(),"unauthorized")),HttpStatus.FORBIDDEN,"FORBIDDEN");
        grant(root,plain,ASSIGN,"ALLOW",HttpStatus.FORBIDDEN);
        grant(root,support,REPORT,"ALLOW",HttpStatus.FORBIDDEN);
        grant(root,manager,ASSIGN,"ALLOW",HttpStatus.OK);
        grant(root,manager,PREP,"ALLOW",HttpStatus.OK);
        grant(root,support,PREP,"ALLOW",HttpStatus.OK);
        grant(manager,warehouse,PREP,"ALLOW",HttpStatus.FORBIDDEN);
        grant(root,root,REPORT,"ALLOW",HttpStatus.FORBIDDEN);
        String rolePath="/api/v1/admin/roles/STAFF/permissions";
        String version=data(call(HttpMethod.GET,rolePath,root.token(),null,null),HttpStatus.OK).path("version").asText();
        expect(call(HttpMethod.PUT,rolePath+"/"+PREP,root.token(),null, Map.of("granted",true,"version",version,"reason","no broadcast")),
                HttpStatus.FORBIDDEN,"FORBIDDEN");
        assertThat(count("SELECT COUNT(*) FROM staff_role_permissions WHERE permission_code LIKE 'loyalty.%'")).isZero();
        expect(call(HttpMethod.GET,path,plain.token(),null,null),HttpStatus.FORBIDDEN,"FORBIDDEN");
        expect(call(HttpMethod.PUT,path+"/assignment",manager.token(),key(),assignment(0,manager.id(),"self")),HttpStatus.UNPROCESSABLE_ENTITY,"VALIDATION_ERROR");
        expect(call(HttpMethod.PUT,path+"/assignment",manager.token(),key(),assignment(0,plain.id(),"ineligible")),HttpStatus.UNPROCESSABLE_ENTITY,"VALIDATION_ERROR");
        expect(call(HttpMethod.PUT,path+"/assignment",manager.token(),key(),Map.of("revision",0,"reason","missing explicit nullable field")),HttpStatus.BAD_REQUEST,"BAD_REQUEST");
        JsonNode assigned=data(call(HttpMethod.PUT,path+"/assignment",manager.token(),key(),assignment(0,support.id(),"assign QC")),HttpStatus.OK);
        assertThat(assigned.path("assigneeId").asText()).isEqualTo(support.id());
        assertThat(assigned.path("assigneeEligible").asBoolean()).isTrue();
        expect(call(HttpMethod.PUT,path+"/preparation",warehouse.token(),key(),prep(1,"PREPARING","unassigned")),HttpStatus.FORBIDDEN,"FORBIDDEN");
        String replay=key();Map<String,Object> prepare=prep(1,"PREPARING","support prepared");
        JsonNode receipt=data(call(HttpMethod.PUT,path+"/preparation",support.token(),replay,prepare),HttpStatus.OK);
        assertThat(data(call(HttpMethod.PUT,path+"/preparation",support.token(),replay,prepare),HttpStatus.OK)).isEqualTo(receipt);
        grant(root,support,PREP,"INHERIT",HttpStatus.OK);
        expect(call(HttpMethod.PUT,path+"/preparation",support.token(),replay,prepare),HttpStatus.FORBIDDEN,"FORBIDDEN");
        jdbc.update("UPDATE users SET status='INACTIVE' WHERE id=?",support.id());
        try {
            JsonNode inactive=data(call(HttpMethod.GET,path,manager.token(),null,null),HttpStatus.OK);
            assertThat(inactive.path("assigneeId").asText()).isEqualTo(support.id());
            assertThat(inactive.path("assigneeEligible").asBoolean()).isFalse();
            JsonNode reassigned=data(call(HttpMethod.PUT,path+"/assignment",manager.token(),key(),assignment(2,warehouse.id(),"reassign inactive")),HttpStatus.OK);
            assertThat(reassigned.path("assigneeId").asText()).isEqualTo(warehouse.id());
            assertThat(reassigned.path("preparation").asText()).isEqualTo("PREPARING");
        } finally {jdbc.update("UPDATE users SET status='ACTIVE' WHERE id=?",support.id());}
        // Assignment did not grant warehouse ledger or support handover privileges.
        expect(call(HttpMethod.GET,"/api/v1/admin/customers/"+account.customer()+"/membership/ledger",warehouse.token(),null,null),
                HttpStatus.FORBIDDEN,"FORBIDDEN");
        expect(action(support.token(),id,"BEGIN_HANDOVER",null,false),HttpStatus.FORBIDDEN,"FORBIDDEN");
        assertThat(count("SELECT loyalty_points FROM customers WHERE id=?",account.customer())).isEqualTo(420);
    }

    @Test void metadataCasConcurrentMutationsIdempotencyAndLifecycleFreeze() throws Exception {
        Actor root=actor(RoleName.SUPER_ADMIN),manager=actor(RoleName.ADMIN),support=grouped(SUPPORT),warehouse=grouped(WAREHOUSE);
        grant(root,manager,ASSIGN,"ALLOW",HttpStatus.OK);grant(root,manager,PREP,"ALLOW",HttpStatus.OK);
        Account account=customer(500,600,0,"79");
        Gift gift=gift(manager.token(),4,4);String id=accepted(account,gift),path=op(id);
        var race=race(()->call(HttpMethod.PUT,path+"/assignment",manager.token(),key(),assignment(0,support.id(),"first")),
                ()->call(HttpMethod.PUT,path+"/assignment",manager.token(),key(),assignment(0,warehouse.id(),"second")));
        assertThat(race.stream().map(ResponseEntity::getStatusCode)).containsExactlyInAnyOrder(HttpStatus.OK,HttpStatus.CONFLICT);
        assertThat(count("SELECT COUNT(*) FROM loyalty_operations_history WHERE redemption_id=? AND action='ASSIGN'",id)).isEqualTo(1);
        String retryKey=key();var prep=prep(1,"PREPARING","parallel workflow");
        var lifecycle=race(()->call(HttpMethod.PUT,path+"/preparation",manager.token(),retryKey,prep),
                ()->action(manager.token(),id,"FULFILL",Instant.now().minusMillis(1),false));
        assertThat(lifecycle.get(1).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(lifecycle.get(0).getStatusCode()).isIn(HttpStatus.OK,HttpStatus.CONFLICT);
        if(lifecycle.get(0).getStatusCode()==HttpStatus.OK)
            assertThat(data(call(HttpMethod.PUT,path+"/preparation",manager.token(),retryKey,prep),HttpStatus.OK))
                    .isEqualTo(lifecycle.get(0).getBody().path("data"));
        JsonNode closed=data(call(HttpMethod.GET,path,manager.token(),null,null),HttpStatus.OK);
        assertThat(closed.path("allowedActions")).isEmpty();
        long revision=closed.path("revision").asLong();
        expect(call(HttpMethod.PUT,path+"/assignment",manager.token(),key(),assignment(revision,null,"frozen")),HttpStatus.CONFLICT,"LOYALTY_INVALID_TRANSITION");
        expect(call(HttpMethod.PUT,path+"/preparation",manager.token(),key(),prep(revision,"READY","frozen")),HttpStatus.CONFLICT,"LOYALTY_INVALID_TRANSITION");
        assertThat(count("SELECT COUNT(*) FROM customer_membership_ledger WHERE redemption_id=?",id)).isEqualTo(1);
        assertThat(count("SELECT loyalty_points FROM customers WHERE id=?",account.customer())).isEqualTo(420);
        assertThat(count("SELECT qualifying_points FROM customers WHERE id=?",account.customer())).isEqualTo(600);
    }

    @Test void replacementCreatesFreshCycleAndPreservesPriorAssignmentEventAndLedger() {
        Actor root=actor(RoleName.SUPER_ADMIN),manager=actor(RoleName.ADMIN),support=grouped(SUPPORT);
        grant(root,manager,ASSIGN,"ALLOW",HttpStatus.OK);grant(root,manager,PREP,"ALLOW",HttpStatus.OK);
        grant(root,support,PREP,"ALLOW",HttpStatus.OK);
        Account account=customer(500,600,0,"79");Gift gift=gift(manager.token(),4,4);
        String id=accepted(account,gift),path=op(id);
        JsonNode initial=data(call(HttpMethod.GET,path,manager.token(),null,null),HttpStatus.OK);
        String cycle=initial.path("cycleId").asText();
        data(call(HttpMethod.PUT,path+"/assignment",manager.token(),key(),assignment(0,support.id(),"first cycle")),HttpStatus.OK);
        data(call(HttpMethod.PUT,path+"/preparation",support.token(),key(),prep(1,"PREPARING","preparing")),HttpStatus.OK);
        data(call(HttpMethod.PUT,path+"/preparation",support.token(),key(),prep(2,"READY","ready")),HttpStatus.OK);
        expect(call(HttpMethod.PUT,path+"/preparation",support.token(),key(),prep(3,"PREPARING","staff reopen")),HttpStatus.FORBIDDEN,"FORBIDDEN");
        data(call(HttpMethod.PUT,path+"/preparation",manager.token(),key(),prep(3,"PREPARING","verified correction")),HttpStatus.OK);
        // READY is expressly not a handover precondition.
        data(action(manager.token(),id,"FULFILL",Instant.now().minusMillis(1),false),HttpStatus.OK);
        claim(account,id);
        data(action(manager.token(),id,"REPLACE",null,false),HttpStatus.OK);
        JsonNode replacement=data(call(HttpMethod.GET,path,manager.token(),null,null),HttpStatus.OK);
        assertThat(replacement.path("cycleId").asText()).isNotEqualTo(cycle);
        assertThat(replacement.path("preparation").asText()).isEqualTo("NOT_STARTED");
        assertThat(replacement.path("assigneeId").isNull()).isTrue();
        assertThat(replacement.path("assignmentKnown").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT operations_assignee_id FROM loyalty_redemption_events WHERE redemption_id=? AND action='FULFILL'",
                String.class,id)).isEqualTo(support.id());
        assertThat(jdbc.queryForObject("SELECT operations_cycle_id FROM loyalty_redemption_events WHERE redemption_id=? AND action='REPLACE'",
                String.class,id)).isEqualTo(cycle);
        assertThat(count("SELECT COUNT(*) FROM loyalty_operations_history WHERE redemption_id=? AND action='REPLACE_CYCLE' AND before_cycle_id=?",
                id,cycle)).isEqualTo(1);
        data(action(manager.token(),id,"FULFILL_REPLACEMENT",Instant.now().minusMillis(1),false),HttpStatus.OK);
        assertThat(jdbc.queryForObject("SELECT operations_cycle_id FROM loyalty_redemption_events WHERE redemption_id=? AND action='FULFILL_REPLACEMENT'",
                String.class,id)).isEqualTo(replacement.path("cycleId").asText());
        assertThat(count("SELECT COUNT(*) FROM customer_membership_ledger WHERE redemption_id=?",id)).isEqualTo(1);
        assertThat(count("SELECT loyalty_points FROM customers WHERE id=?",account.customer())).isEqualTo(420);
        assertThat(count("SELECT available_stock FROM loyalty_rewards WHERE id=?",gift.id())).isEqualTo(2);
    }

    @Test void legacyUnknownRemainsUnknownAndAuditFailureRollsBackMetadataAndCommand() {
        Actor root=actor(RoleName.SUPER_ADMIN),manager=actor(RoleName.ADMIN),support=grouped(SUPPORT);
        grant(root,manager,ASSIGN,"ALLOW",HttpStatus.OK);grant(root,manager,PREP,"ALLOW",HttpStatus.OK);
        assertThat(count("SELECT COUNT(*) FROM loyalty_redemption_operations WHERE redemption_id=?",LEGACY_REDEMPTION)).isZero();
        String path=op(LEGACY_REDEMPTION);
        JsonNode legacy=data(call(HttpMethod.GET,path,manager.token(),null,null),HttpStatus.OK);
        assertThat(legacy.path("assignmentKnown").asBoolean()).isFalse();
        assertThat(legacy.path("preparation").isNull()).isTrue();
        expect(call(HttpMethod.PUT,path+"/preparation",manager.token(),key(),prep(0,"PREPARING","legacy unknown")),HttpStatus.CONFLICT,"LOYALTY_INVALID_TRANSITION");
        // A failure after metadata CAS cannot commit a partial command/history record.
        jdbc.execute("""
                CREATE TRIGGER test_f12_audit_failure BEFORE INSERT ON loyalty_operations_history FOR EACH ROW
                BEGIN
                  IF NEW.reason='inject-f12-failure' THEN
                    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='synthetic audit failure';
                  END IF;
                END
                """);
        String idempotency=key();
        Map<String,Object> input=assignment(0,support.id(),"inject-f12-failure");
        try {
            assertThat(call(HttpMethod.PUT,path+"/assignment",manager.token(),idempotency,input).getStatusCode().is5xxServerError()).isTrue();
            assertThat(count("SELECT COUNT(*) FROM loyalty_redemption_operations WHERE redemption_id=?",LEGACY_REDEMPTION)).isZero();
            assertThat(count("SELECT COUNT(*) FROM loyalty_operations_history WHERE redemption_id=?",LEGACY_REDEMPTION)).isZero();
            assertThat(count("SELECT COUNT(*) FROM loyalty_commands WHERE actor_id=? AND command_key=?",manager.id(),idempotency.getBytes(java.nio.charset.StandardCharsets.UTF_8))).isZero();
        } finally {jdbc.execute("DROP TRIGGER test_f12_audit_failure");}
        JsonNode assigned=data(call(HttpMethod.PUT,path+"/assignment",manager.token(),idempotency,input),HttpStatus.OK);
        assertThat(assigned.path("preparation").isNull()).isTrue();
        assertThat(assigned.path("assignmentKnown").asBoolean()).isTrue();
        assertThat(count("SELECT COUNT(*) FROM loyalty_redemption_events WHERE redemption_id=? AND operations_assignment_known IS NULL",LEGACY_REDEMPTION)).isEqualTo(1);
    }

    @Test void reportSnapshotSignedLedgerDistinctStreamsOwnershipLimitsRevocationAndUtcHistory() throws Exception {
        Actor root=actor(RoleName.SUPER_ADMIN),manager=actor(RoleName.ADMIN),other=actor(RoleName.ADMIN);
        Actor staff=grouped(SUPPORT);
        grant(root,manager,REPORT,"ALLOW",HttpStatus.OK);grant(root,manager,ASSIGN,"ALLOW",HttpStatus.OK);
        grant(root,other,REPORT,"ALLOW",HttpStatus.OK);
        Account account=customer(500,600,0,"79");Gift gift=gift(manager.token(),4,4);
        String canceled=accepted(account,gift),open=accepted(account,gift);
        String path=op(open);
        data(call(HttpMethod.PUT,path+"/assignment",manager.token(),key(),assignment(0,staff.id(),"report assignment")),HttpStatus.OK);
        data(call(HttpMethod.POST,CUSTOMER+"/redemptions/"+canceled+"/cancel",account.token(),key(),Map.of("reason","cancel")),HttpStatus.OK);
        JsonNode hist=data(call(HttpMethod.GET,path+"/history",manager.token(),null,null),HttpStatus.OK).path("items").get(0);
        Instant event=Instant.parse(hist.path("occurredAt").asText());
        LocalDateTime database=jdbc.queryForObject("SELECT occurred_at FROM loyalty_operations_history WHERE redemption_id=? AND revision=1",
                (rs,n)->rs.getObject(1,LocalDateTime.class),open);
        assertThat(database.toInstant(ZoneOffset.UTC)).isEqualTo(event);
        assertThat(event.getNano()%1000).isZero();
        var today=LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).toString();
        Map<String,String> filter=Map.of("fromDate",today,"toDate",today,"programId",gift.program());
        expect(call(HttpMethod.POST,OPS+"/report-snapshots",staff.token(),null,filter),HttpStatus.FORBIDDEN,"FORBIDDEN");
        JsonNode snap=data(call(HttpMethod.POST,OPS+"/report-snapshots",manager.token(),null,filter),HttpStatus.OK);
        String token=snap.path("token").asText();
        JsonNode summary=snap.path("summary");
        assertThat(summary.path("acceptedCount").asLong()).isEqualTo(2);
        assertThat(summary.path("recordedWorkloadCount").asLong()).isEqualTo(3);
        assertThat(summary.path("backlogCount").asLong()).isEqualTo(1);
        assertThat(summary.path("debitPoints").asLong()).isEqualTo(-160);
        assertThat(summary.path("reversalPoints").asLong()).isEqualTo(80);
        assertThat(summary.path("netPoints").asLong()).isEqualTo(-80);
        assertThat(summary.path("workloadAssignmentKnownCount").asLong()).isEqualTo(3);
        String rows=OPS+"/report-snapshots/"+token+"/rows?section=WORKLOAD";
        JsonNode page=data(call(HttpMethod.GET,rows+"&size=1&page=0",manager.token(),null,null),HttpStatus.OK);
        assertThat(page.path("totalItems").asLong()).isEqualTo(3);
        assertThat(page.path("items").size()).isEqualTo(1);
        assertThat(page.path("items").toString()).doesNotContain("receiver","phoneNumber","address","documentRef","reason");
        expect(call(HttpMethod.GET,rows,other.token(),null,null),HttpStatus.FORBIDDEN,"FORBIDDEN");
        expect(call(HttpMethod.GET,rows+"&size=101",manager.token(),null,null),HttpStatus.BAD_REQUEST,"BAD_REQUEST");
        JsonNode backlog=data(call(HttpMethod.GET,OPS+"/report-snapshots/"+token+"/rows?section=BACKLOG",manager.token(),null,null),HttpStatus.OK).path("items").get(0);
        assertThat(backlog.path("redemptionId").asText()).isEqualTo(open);
        assertThat(backlog.path("assigneeId").asText()).isEqualTo(staff.id());
        // The already materialized snapshot cannot drift when a real business event commits.
        data(action(manager.token(),open,"BEGIN_HANDOVER",null,false),HttpStatus.OK);
        assertThat(data(call(HttpMethod.GET,rows,manager.token(),null,null),HttpStatus.OK).path("totalItems").asLong()).isEqualTo(3);
        JsonNode second=data(call(HttpMethod.POST,OPS+"/report-snapshots",manager.token(),null,filter),HttpStatus.OK);
        assertThat(second.path("summary").path("recordedWorkloadCount").asLong()).isEqualTo(4);
        expect(call(HttpMethod.POST,OPS+"/report-snapshots",manager.token(),null,filter),HttpStatus.UNPROCESSABLE_ENTITY,"VALIDATION_ERROR");
        String redisKey=findSlot(token);
        Long ttl=redis.getExpire(redisKey,TimeUnit.SECONDS);
        assertThat(ttl).isBetween(250L,300L);
        redis.expire(redisKey,Duration.ofMillis(1));
        try {Thread.sleep(10);}catch(InterruptedException e){Thread.currentThread().interrupt();}
        expect(call(HttpMethod.GET,rows,manager.token(),null,null),HttpStatus.CONFLICT,"CONCURRENT_MODIFICATION");
        grant(root,manager,REPORT,"INHERIT",HttpStatus.OK);
        expect(call(HttpMethod.GET,OPS+"/report-snapshots/"+second.path("token").asText()+"/rows?section=LEDGER",
                manager.token(),null,null),HttpStatus.FORBIDDEN,"FORBIDDEN");
        redis.delete(findSlot(second.path("token").asText()));
        grant(root,manager,REPORT,"ALLOW",HttpStatus.OK);
        var simultaneous=race(()->call(HttpMethod.POST,OPS+"/report-snapshots",manager.token(),null,filter),
                ()->call(HttpMethod.POST,OPS+"/report-snapshots",manager.token(),null,filter));
        assertThat(simultaneous.stream().map(ResponseEntity::getStatusCode)).containsExactly(HttpStatus.OK,HttpStatus.OK);
        expect(call(HttpMethod.POST,OPS+"/report-snapshots",manager.token(),null,filter),HttpStatus.UNPROCESSABLE_ENTITY,"VALIDATION_ERROR");
        for(var response:simultaneous) redis.delete(findSlot(response.getBody().path("data").path("token").asText()));
    }

    @Test void independentVietnamDayBoundariesAndLegacyWorkloadUnknown() {
        Actor root=actor(RoleName.SUPER_ADMIN),manager=actor(RoleName.ADMIN);
        grant(root,manager,REPORT,"ALLOW",HttpStatus.OK);
        Account account=customer(500,600,0,"79");Gift gift=gift(manager.token(),4,4);
        String older=accepted(account,gift),newer=accepted(account,gift);
        // Actual writers above gave canonical timestamps. Controlled synthetic boundary fixtures below separate
        // the three independent period sources without changing event attribution or real-data history.
        jdbc.update("UPDATE loyalty_redemptions SET accepted_at=? WHERE id=?",utc(BOUNDARY.minus(1,ChronoUnit.MICROS)),older);
        jdbc.update("UPDATE loyalty_redemptions SET accepted_at=? WHERE id=?",utc(BOUNDARY),newer);
        jdbc.update("UPDATE loyalty_redemption_events SET occurred_at=? WHERE redemption_id=?",utc(BOUNDARY.plus(1,ChronoUnit.MICROS)),older);
        jdbc.update("UPDATE loyalty_redemption_events SET occurred_at=? WHERE redemption_id=?",utc(BOUNDARY.minus(1,ChronoUnit.MICROS)),newer);
        jdbc.update("UPDATE customer_membership_ledger SET occurred_at=? WHERE redemption_id=?",utc(BOUNDARY),older);
        jdbc.update("UPDATE customer_membership_ledger SET occurred_at=? WHERE redemption_id=?",utc(BOUNDARY.minus(1,ChronoUnit.MICROS)),newer);
        Map<String,String> f=Map.of("fromDate","2025-03-04","toDate","2025-03-04","programId",gift.program());
        JsonNode snap=data(call(HttpMethod.POST,OPS+"/report-snapshots",manager.token(),null,f),HttpStatus.OK);
        var summary=snap.path("summary");
        assertThat(summary.path("acceptedCount").asLong()).isEqualTo(1);
        assertThat(summary.path("recordedWorkloadCount").asLong()).isEqualTo(1);
        assertThat(summary.path("debitPoints").asLong()).isEqualTo(-80);
        String token=snap.path("token").asText();
        assertThat(reportFirst(manager,token,"ACCEPTED").path("redemptionId").asText()).isEqualTo(newer);
        assertThat(reportFirst(manager,token,"WORKLOAD").path("redemptionId").asText()).isEqualTo(older);
        assertThat(reportFirst(manager,token,"WORKLOAD").path("occurredAt").asText()).isEqualTo(BOUNDARY.plus(1,ChronoUnit.MICROS).toString());
        assertThat(reportFirst(manager,token,"LEDGER").path("redemptionId").asText()).isEqualTo(older);
        JsonNode legacy=data(call(HttpMethod.POST,OPS+"/report-snapshots",manager.token(),null,
                Map.of("fromDate","2025-03-04","toDate","2025-03-04","programId",LEGACY_PROGRAM)),HttpStatus.OK);
        assertThat(legacy.path("summary").path("workloadAssignmentUnknownCount").asLong()).isEqualTo(1);
        assertThat(reportFirst(manager,legacy.path("token").asText(),"WORKLOAD").path("assignmentKnown").asBoolean()).isFalse();
        redis.delete(findSlot(token));redis.delete(findSlot(legacy.path("token").asText()));
        expect(call(HttpMethod.POST,OPS+"/report-snapshots",manager.token(),null,Map.of("fromDate","2025-01-01","toDate","2025-04-01")),
                HttpStatus.UNPROCESSABLE_ENTITY,"VALIDATION_ERROR");
    }

    @Test void reportRejectsUnsafeJsonPointsWithoutChangingCanonicalLedger() {
        Actor root=actor(RoleName.SUPER_ADMIN),manager=actor(RoleName.ADMIN);
        grant(root,manager,REPORT,"ALLOW",HttpStatus.OK);
        long points=9_007_199_254_740_992L;
        Account account=customer(points+1,600,0,"79");
        Gift gift=gift(manager.token(),2,2,points);
        String id=accepted(account,gift);
        assertThat(count("SELECT available_delta FROM customer_membership_ledger WHERE redemption_id=?",id)).isEqualTo(-points);
        assertThat(count("SELECT loyalty_points FROM customers WHERE id=?",account.customer())).isEqualTo(1);
        expect(call(HttpMethod.POST,OPS+"/report-snapshots",manager.token(),null,Map.of("programId",gift.program())),
                HttpStatus.UNPROCESSABLE_ENTITY,"VALIDATION_ERROR");
        assertThat(count("SELECT available_delta FROM customer_membership_ledger WHERE redemption_id=?",id)).isEqualTo(-points);
        assertThat(count("SELECT COUNT(*) FROM customer_membership_ledger WHERE redemption_id=?",id)).isEqualTo(1);
    }

    @Test void indexedBoundedSnapshotAndHighCardinalityNeverTruncatesAsComplete() {
        Actor root=actor(RoleName.SUPER_ADMIN),manager=actor(RoleName.ADMIN);
        grant(root,manager,REPORT,"ALLOW",HttpStatus.OK);
        Account account=customer(500,600,0,"79");Gift gift=gift(manager.token(),4,4);
        // Synthetic load rows only; this is not a writer/ledger test.
        loadRows(account,gift,2000);
        Map<String,String> filter=Map.of("programId",gift.program());
        long queriesBefore=selectCount(),start=System.nanoTime();
        JsonNode snapshot=data(call(HttpMethod.POST,OPS+"/report-snapshots",manager.token(),null,filter),HttpStatus.OK);
        long queryDelta=selectCount()-queriesBefore;
        assertThat(queryDelta).isLessThan(80);
        assertThat(snapshot.path("summary").path("acceptedCount").asLong()).isEqualTo(2000);
        assertThat(snapshot.path("summary").path("backlogCount").asLong()).isEqualTo(2000);
        String token=snapshot.path("token").asText();
        JsonNode last=data(call(HttpMethod.GET,OPS+"/report-snapshots/"+token+"/rows?section=ACCEPTED&page=19&size=100",manager.token(),null,null),HttpStatus.OK);
        assertThat(last.path("totalItems").asLong()).isEqualTo(2000);
        assertThat(last.path("items").size()).isEqualTo(100);
        var acceptedExplain=jdbc.queryForList("EXPLAIN SELECT id FROM loyalty_redemptions WHERE accepted_at >= ? AND accepted_at < ? ORDER BY accepted_at DESC,id DESC LIMIT 101",utc(BOUNDARY),utc(BOUNDARY.plusSeconds(1)));
        var eventExplain=jdbc.queryForList("EXPLAIN SELECT id FROM loyalty_redemption_events WHERE occurred_at >= ? AND occurred_at < ? ORDER BY occurred_at DESC,id DESC LIMIT 101",utc(BOUNDARY),utc(BOUNDARY.plusSeconds(1)));
        var ledgerExplain=jdbc.queryForList("EXPLAIN SELECT id FROM customer_membership_ledger WHERE source_type IN ('REDEMPTION_DEBIT','REDEMPTION_REVERSAL') AND occurred_at >= ? AND occurred_at < ? ORDER BY occurred_at DESC,id DESC LIMIT 101",utc(BOUNDARY),utc(BOUNDARY.plusSeconds(1)));
        assertThat(acceptedExplain.toString()).contains("idx_loyalty_redemption_admin");
        assertThat(eventExplain.toString()).contains("idx_loyalty_event_recorded");
        assertThat(ledgerExplain.toString()).contains("idx_loyalty_ledger_period");
        System.out.printf("F12 synthetic 2000 accepted+backlog; snapshot/selects=%d wallMillis=%d EXPLAIN accepted=%s events=%s ledger=%s%n",
                queryDelta,(System.nanoTime()-start)/1_000_000,acceptedExplain,eventExplain,ledgerExplain);
        redis.delete(findSlot(token));
        loadRows(account,gift,3001);
        expect(call(HttpMethod.POST,OPS+"/report-snapshots",manager.token(),null,filter),HttpStatus.UNPROCESSABLE_ENTITY,"VALIDATION_ERROR");
        // Failure releases reservation; no partial success token.
        JsonNode other=data(call(HttpMethod.POST,OPS+"/report-snapshots",manager.token(),null,Map.of("programId",key())),HttpStatus.OK);
        assertThat(other.path("summary").path("acceptedCount").asLong()).isZero();
        redis.delete(findSlot(other.path("token").asText()));
    }

    private JsonNode reportFirst(Actor actor,String token,String section) {
        return data(call(HttpMethod.GET,OPS+"/report-snapshots/"+token+"/rows?section="+section,actor.token(),null,null),HttpStatus.OK).path("items").get(0);
    }

    private String findSlot(String token) {
        for(int i=0;i<8;i++) {
            String key="locen:{loyalty-operations-report-v1}:slot:"+i;
            if(token.equals(redis.opsForHash().get(key,"token"))) return key;
        }
        throw new AssertionError("snapshot slot not found");
    }

    private void loadRows(Account account,Gift gift,int n) {
        jdbc.update("""
                INSERT INTO loyalty_redemptions(id,customer_id,reward_id,program_id,reward_name,reward_version,program_version,
                    points,status,accepted_at,target_at,delivery_address)
                SELECT UUID(),?,?,?,'synthetic load',0,0,80,'ACCEPTED',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),JSON_OBJECT()
                FROM seq_1_to_"""+n,account.customer(),gift.id(),gift.program());
    }

    private long selectCount() {
        return jdbc.queryForObject("SHOW GLOBAL STATUS LIKE 'Com_select'",(rs,i)->rs.getLong("Value"));
    }

    private static LocalDateTime utc(Instant time) {return LocalDateTime.ofInstant(time,ZoneOffset.UTC);}
    private static String op(String id) {return ADMIN+"/redemptions/"+id+"/operations";}
    private static Map<String,Object> assignment(long revision,String assignee,String reason) {
        Map<String,Object> value=new HashMap<>();value.put("revision",revision);value.put("assigneeId",assignee);value.put("reason",reason);return value;
    }
    private static Map<String,Object> prep(long revision,String state,String reason) {
        return Map.of("revision",revision,"preparation",state,"reason",reason);
    }

    private Actor grouped(UUID id) {
        String email=id+"@f12-actor.example.test";
        jdbc.update("""
                INSERT INTO users(id,email,password_hash,status,created_at,updated_at)
                VALUES (?,?,'synthetic','ACTIVE',UTC_TIMESTAMP(),UTC_TIMESTAMP())
                ON DUPLICATE KEY UPDATE status='ACTIVE'
                """,id.toString(),email);
        jdbc.update("INSERT IGNORE INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='STAFF'",id.toString());
        return new Actor(id.toString(),tokens.generateAccessToken(email,List.of("STAFF")));
    }

    private Actor actor(RoleName role) {
        User user=user(role);return new Actor(user.getId().toString(),token(user,role));
    }

    private void grant(Actor by,Actor target,String permission,String mode,HttpStatus expected) {
        // Get current policy/version through same existing actor endpoint; ADMIN may not inspect another manager.
        String path=ACCOUNTS+target.id()+"/permissions";
        ResponseEntity<JsonNode> current=call(HttpMethod.GET,path,by.token(),null,null);
        String version=current.getStatusCode()==HttpStatus.OK?current.getBody().path("data").path("version").asText():"0:0";
        ResponseEntity<JsonNode> result=call(HttpMethod.PUT,path+"/"+permission+"/override",by.token(),null,
                Map.of("scope",Map.of("type","GLOBAL","key",""),"mode",mode,"version",version,"reason","F12 synthetic grant"));
        assertThat(result.getStatusCode()).withFailMessage("%s",result).isEqualTo(expected);
    }

    private static void seedLegacyV87() {
        Flyway.configure().dataSource(DB.getJdbcUrl(),DB.getUsername(),DB.getPassword()).target("87").load().migrate();
        try(var connection=DriverManager.getConnection(DB.getJdbcUrl(),DB.getUsername(),DB.getPassword())) {
            var j=new JdbcTemplate(new SingleConnectionDataSource(connection,true));
            j.update("INSERT INTO users(id,email,password_hash,status,created_at,updated_at) VALUES (?,'f12-legacy@example.test','synthetic','ACTIVE',UTC_TIMESTAMP(),UTC_TIMESTAMP())",LEGACY_USER);
            j.update("INSERT INTO customers(id,user_id,loyalty_points,qualifying_points,created_at,updated_at) VALUES (?,?,420,600,UTC_TIMESTAMP(),UTC_TIMESTAMP())",LEGACY_CUSTOMER,LEGACY_USER);
            j.update("INSERT INTO loyalty_programs(id,name,starts_at,ends_at,province_codes,published) VALUES (?,'legacy','2025-03-01','2025-04-01','[\"79\"]',TRUE)",LEGACY_PROGRAM);
            j.update("INSERT INTO loyalty_rewards(id,program_id,name,points,available_stock,customer_limit,published) VALUES (?,?,'legacy',80,2,3,TRUE)",LEGACY_REWARD,LEGACY_PROGRAM);
            j.update("""
                    INSERT INTO loyalty_redemptions(id,customer_id,reward_id,program_id,reward_name,reward_version,program_version,points,status,accepted_at,target_at,delivery_address)
                    VALUES (?,?,?,?,'legacy',0,0,80,'ACCEPTED',?,?,'{}')
                    """,LEGACY_REDEMPTION,LEGACY_CUSTOMER,LEGACY_REWARD,LEGACY_PROGRAM,utc(BOUNDARY),utc(BOUNDARY.plusSeconds(86400)));
            j.update("INSERT INTO loyalty_redemption_events(redemption_id,action,actor_id,occurred_at,available_before,available_after) VALUES (?,'ACCEPTED',?,?,500,420)",LEGACY_REDEMPTION,LEGACY_USER,utc(BOUNDARY));
        } catch(Exception e) {throw new IllegalStateException("V87 Loyalty fixture migration failed",e);}
    }

    private String accepted(Account account,Gift gift) {
        return data(redeem(account,gift,key()),HttpStatus.CREATED).path("redemptionId").asText();
    }
    private Gift gift(String admin, long stock, long limit) {
        return gift(admin,stock,limit,80L);
    }

    private Gift gift(String admin, long stock, long limit,long points) {
        String program = data(call(HttpMethod.POST, ADMIN + "/programs", admin, key(), Map.of(
                "name", "Pilot program", "provinceCodes", List.of("79"),
                "startsAt", Instant.now().minus(1, ChronoUnit.DAYS).toString(),
                "endsAt", Instant.now().plus(1, ChronoUnit.DAYS).toString())), HttpStatus.CREATED).path("id").asText();
        data(call(HttpMethod.PUT, ADMIN + "/programs/" + program + "/publication", admin, key(),
                Map.of("version", 0, "published", true)), HttpStatus.OK);
        String reward = data(call(HttpMethod.POST, ADMIN + "/rewards", admin, key(), Map.of(
                "name", "Test gift", "programId", program, "points", points, "availableStock", stock,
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

    private record Actor(String id,String token) {}
    private record Account(String customer, String address, String token) {}
    private record Gift(String id, long version, String program) {}
}
