package com.locnguyen.ecommerce.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.time.RecordedEventClock;
import com.locnguyen.ecommerce.domains.address.entity.Address;
import com.locnguyen.ecommerce.domains.address.repository.AddressRepository;
import com.locnguyen.ecommerce.domains.cart.dto.AddCartItemRequest;
import com.locnguyen.ecommerce.domains.cart.service.CartService;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.customer.repository.CustomerRepository;
import com.locnguyen.ecommerce.domains.inventory.entity.Inventory;
import com.locnguyen.ecommerce.domains.inventory.entity.Warehouse;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryRepository;
import com.locnguyen.ecommerce.domains.inventory.repository.WarehouseRepository;
import com.locnguyen.ecommerce.domains.order.dto.CreateOrderRequest;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.order.enums.OrderStatus;
import com.locnguyen.ecommerce.domains.order.enums.PaymentMethod;
import com.locnguyen.ecommerce.domains.order.repository.OrderRepository;
import com.locnguyen.ecommerce.domains.order.service.OrderService;
import com.locnguyen.ecommerce.domains.payment.dto.RefundRequest;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentRepository;
import com.locnguyen.ecommerce.domains.payment.service.PaymentRefundService;
import com.locnguyen.ecommerce.domains.payment.service.PaymentService;
import com.locnguyen.ecommerce.domains.product.entity.Product;
import com.locnguyen.ecommerce.domains.product.enums.ProductStatus;
import com.locnguyen.ecommerce.domains.product.repository.ProductRepository;
import com.locnguyen.ecommerce.domains.productvariant.entity.ProductVariant;
import com.locnguyen.ecommerce.domains.productvariant.repository.ProductVariantRepository;
import com.locnguyen.ecommerce.domains.user.entity.User;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.repository.RoleRepository;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties={"server.address=127.0.0.1","app.carrier.mock.enabled=true","app.payment.independent-refunds.enabled=false"})
@ActiveProfiles("test")
@Testcontainers
@org.junit.jupiter.api.TestMethodOrder(org.junit.jupiter.api.MethodOrderer.OrderAnnotation.class)
class FinanceReportIntegrationTest {
    @Container static final MariaDBContainer<?> DB=new MariaDBContainer<>("mariadb:11.4");
    @Container static final GenericContainer<?> REDIS=new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);
    @DynamicPropertySource static void props(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url",DB::getJdbcUrl); p.add("spring.datasource.username",DB::getUsername);
        p.add("spring.datasource.password",DB::getPassword); p.add("spring.data.redis.host",REDIS::getHost);
        p.add("spring.data.redis.port",()->REDIS.getMappedPort(6379));
        p.add("app.jwt.secret",()->"isolated-finance-test-only-secret".repeat(2));
        p.add("app.carrier.config-encryption-key",()->java.util.Base64.getEncoder().encodeToString(new byte[32]));
    }
    @LocalServerPort int port;
    @SpyBean JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired com.locnguyen.ecommerce.domains.payment.service.impl.FinanceReportCache cache;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    @Autowired CustomerRepository customers;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired AddressRepository addresses;
    @Autowired ProductRepository products;
    @Autowired ProductVariantRepository variants;
    @Autowired WarehouseRepository warehouses;
    @Autowired InventoryRepository inventories;
    @Autowired CartService cartService;
    @Autowired OrderService orderService;
    @Autowired OrderRepository orders;
    @Autowired PaymentRepository payments;
    @Autowired PaymentService paymentService;
    @Autowired PaymentRefundService refundService;
    @SpyBean RecordedEventClock clock;
    private static final String BASE="/api/v1/admin/finance";
    private static final String PASS="FinanceFixture123!";
    private final HttpClient http=HttpClient.newHttpClient();
    private int lastResponseBytes;
    private record Actor(String id,String token) {}
    private static final Instant D1=Instant.parse("2025-03-03T16:59:59.999999Z");
    private static final Instant D2=Instant.parse("2025-03-03T17:00:00Z");

    @Test @org.junit.jupiter.api.Order(1) void actualWritersCohortSignedNetSnapshotAuthAndLegacyUnknown() throws Exception {
        Actor root=actor("SUPER_ADMIN"), admin=actor("ADMIN"), second=actor("ADMIN"), staff=actor("STAFF");
        // New permission explicitly denied to every role, including SUPER_ADMIN.
        expect(403,"GET",report("2025-03-03","2025-03-03"),root,null);
        expect(403,"GET",report("2025-03-03","2025-03-03"),admin,null);
        grant(root,admin,"ALLOW",200); grant(root,second,"ALLOW",200);
        grant(root,staff,"ALLOW",403);
        grant(admin,second,"ALLOW",403);
        String rp="/api/v1/admin/roles/STAFF/permissions";
        String version=expect(200,"GET",rp,root,null).path("version").asText();
        expect(403,"PUT",rp+"/finance.read",root,Map.of("granted",true,"version",version,"reason","Synthetic no role grant"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM staff_role_permissions WHERE permission_code='finance.read'",Integer.class)).isZero();

        doReturn(D1).when(clock).now();
        Order online=checkout("500000",PaymentMethod.ONLINE);
        Order cod=checkout("300000",PaymentMethod.COD);
        Order cancelled=checkout("200000",PaymentMethod.COD);
        orderService.cancelOrder(cancelled.getId());
        Order paid=checkout("400000",PaymentMethod.COD);
        deliverAndCollect(paid);
        // Pending outside-Return reservation is not a completed refund, nor an undated refund event.
        refundService.initiateRefund(payments.findByOrderId(paid.getId()).orElseThrow().getId(),
                new RefundRequest(BigDecimal.ONE,"Synthetic pending hold",null));
        Order refunded=checkout("100000",PaymentMethod.COD);
        deliverAndCollect(refunded);
        var payment=payments.findByOrderId(refunded.getId()).orElseThrow();
        // Actual refund writer: separate recorded day, replay cannot create another event.
        var refund=refundService.initiateRefund(payment.getId(),new RefundRequest(new BigDecimal("100000"),"Synthetic FIN full refund",null));
        doReturn(D2).when(clock).now();
        String transfer="FIN-"+UUID.randomUUID();
        refundService.completeRefund(refund.refundCode(),transfer);
        refundService.completeRefund(refund.refundCode(),transfer);
        clearReports();
        JsonNode a=expect(200,"GET",report("2025-03-03","2025-03-03"),admin,null);
        amount(a,"ORDER_GROSS","1500000");amount(a,"CANCELLED_VALUE","200000");
        amount(a,"OUTSTANDING","800000");amount(a,"COD_AWAITING_COLLECTION","300000");
        amount(a,"RECORDED_COLLECTED","500000");amount(a,"RECORDED_REFUNDED","0");amount(a,"NET_RECORDED","500000");
        assertThat(a.at("/metrics/COD_RECONCILIATION/coverage").asText()).isEqualTo("NOT_AVAILABLE");
        String at=a.path("reportToken").asText();
        expect(403,"GET",detail(at,"NET_RECORDED"),second,null);
        expect(403,"GET",detail(at,"NET_RECORDED"),staff,null);
        var before=jdbc.queryForList("SELECT id,creation_recorded_at_utc_us FROM orders WHERE id=?",cod.getId().toString());
        // Actual unpaid cancellation changes FIN-06 without changing any financial event or creation timestamp.
        orderService.cancelOrder(cod.getId());
        assertThat(jdbc.queryForList("SELECT id,creation_recorded_at_utc_us FROM orders WHERE id=?",cod.getId().toString())).isEqualTo(before);
        JsonNode b=expect(200,"GET",report("2025-03-03","2025-03-03"),admin,null);
        amount(b,"ORDER_GROSS","1500000");amount(b,"CANCELLED_VALUE","500000");
        amount(b,"OUTSTANDING","500000");amount(b,"COD_AWAITING_COLLECTION","0");amount(b,"NET_RECORDED","500000");
        JsonNode original=expect(200,"GET",detail(at,"OUTSTANDING"),admin,null);
        assertThat(original.at("/metric/value").asText()).isEqualTo("800000.00");
        assertThat(original.path("rows").findValuesAsText("orderCode")).contains(online.getOrderCode(),cod.getOrderCode());
        expect(422,"GET",report("2025-03-03","2025-03-03"),admin,null); // two live reports
        JsonNode day2=expect(200,"GET",report("2025-03-04","2025-03-04"),second,null);
        amount(day2,"RECORDED_COLLECTED","0");amount(day2,"RECORDED_REFUNDED","100000");amount(day2,"NET_RECORDED","-100000");
        JsonNode row=expect(200,"GET",detail(day2.path("reportToken").asText(),"NET_RECORDED"),second,null).at("/rows/0");
        assertThat(row.path("signedAmount").asText()).isEqualTo("-100000.00");
        assertThat(row.path("recordedAt").asText()).isEqualTo(D2.toString());
        JsonNode both=expect(200,"GET",report("2025-03-03","2025-03-04"),second,null);
        amount(both,"NET_RECORDED","400000");
        assertThat(both.at("/series/0/metrics/NET_RECORDED/value").asText()).isEqualTo("500000.00");
        assertThat(both.at("/series/1/metrics/NET_RECORDED/value").asText()).isEqualTo("-100000.00");
        // Stable page membership and canonical duplicate protection.
        var collected=expect(200,"GET",detail(both.path("reportToken").asText(),"RECORDED_COLLECTED")+"&size=1",second,null);
        assertThat(collected.path("totalRows").asInt()).isEqualTo(2);
        var page2=expect(200,"GET",detail(both.path("reportToken").asText(),"RECORDED_COLLECTED")+"&size=1&page=1",second,null);
        assertThat(page2.at("/rows/0/id").asText()).isNotEqualTo(collected.at("/rows/0/id").asText());
        grant(root,admin,"DENY",200);
        expect(403,"GET",detail(at,"RECORDED_COLLECTED"),admin,null);
        grant(root,admin,"ALLOW",200);
        expect(409,"GET",detail(at,"RECORDED_COLLECTED"),admin,null);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action='STAFF_PERMISSION_OVERRIDE_CHANGED' AND entity_id=? AND details LIKE '%finance.read%'",Integer.class,admin.id())).isGreaterThanOrEqualTo(2);
        Set<String> reportKeys=redis.keys("locen:{finance-report-v1}:slot:*");
        assertThat(reportKeys).isNotEmpty();
        for (String key:reportKeys) {
            assertThat(redis.getExpire(key)).isPositive().isLessThanOrEqualTo(300L);
            redis.expire(key,Duration.ZERO);
        }
        expect(409,"GET",detail(both.path("reportToken").asText(),"NET_RECORDED"),second,null);
        expect(422,"GET",report("2025-01-01","2025-04-01"),second,null);
        doReturn(Instant.parse("2025-03-04T17:00:00.000001Z")).when(clock).now();
        deliverAndCollect(checkout("200000",PaymentMethod.COD));
        deliverAndCollect(checkout("200000",PaymentMethod.COD));
        JsonNode equal=expect(200,"GET",report("2025-03-05","2025-03-05"),second,null);
        amount(equal,"RECORDED_COLLECTED","400000");
        assertThat(equal.at("/metrics/RECORDED_COLLECTED/knownCount").asInt()).isEqualTo(2);
        clearReports();
        // An undated legacy paid event is coverage, not a guessed date or zero; an unpaid hold isn't another event.
        String legacy=UUID.randomUUID().toString(), legacyOrder=UUID.randomUUID().toString();
        jdbc.update("""
            INSERT INTO orders(id,customer_id,order_code,status,receiver_name,receiver_phone,shipping_street,shipping_ward,shipping_district,shipping_city,
            shipping_postal_code,sub_total,discount_amount,shipping_fee,total_amount,payment_method,payment_status,created_at,updated_at)
            SELECT ?,customer_id,?,'DELIVERED','Synthetic','0900000000','Test','Test','Test','Test','00000',500000,0,0,500000,'ONLINE','PAID',NOW(),NOW()
            FROM orders WHERE id=?
            """,legacyOrder,"FINLEGORD-"+UUID.randomUUID(),online.getId().toString());
        jdbc.update("""
            INSERT INTO payments(id,order_id,payment_code,method,status,amount,paid_at,created_at,updated_at)
            VALUES(?,?,?,'ONLINE','PAID',500000,NOW(),NOW(),NOW())
            """,legacy,legacyOrder,"FINLEG-"+UUID.randomUUID());
        JsonNode partial=expect(200,"GET",report("2025-03-03","2025-03-03"),second,null);
        assertThat(partial.at("/metrics/RECORDED_COLLECTED/coverage").asText()).isEqualTo("PARTIAL");
        assertThat(partial.at("/metrics/RECORDED_COLLECTED/value").isNull()).isTrue();
        assertThat(partial.at("/metrics/RECORDED_COLLECTED/knownSubtotal").asText()).isEqualTo("500000.00");
        assertThat(partial.at("/metrics/RECORDED_COLLECTED/missingCount").isNull()).isTrue();
        assertThat(partial.at("/metrics/RECORDED_REFUNDED/coverage").asText()).isEqualTo("AVAILABLE");
    }
    @Test @org.junit.jupiter.api.Order(2) void highCardinalityBoundedReportAndExplain() throws Exception {
        // 100,000 isolated canonical report rows across three tables, distributed across 50+ Vietnam days.
        String customer=jdbc.queryForObject("SELECT id FROM customers LIMIT 1",String.class);
        long start=Instant.parse("2025-04-01T00:00:00Z").getEpochSecond()*1_000_000L;
        jdbc.update("""
            INSERT INTO orders(id,customer_id,order_code,status,receiver_name,receiver_phone,shipping_street,shipping_ward,
                shipping_district,shipping_city,shipping_postal_code,sub_total,discount_amount,shipping_fee,total_amount,
                payment_method,payment_status,created_at,updated_at,creation_recorded_at_utc_us,creation_recorded_source)
            SELECT CONCAT('10000000-0000-4000-8000-',LPAD(seq,12,'0')),?,CONCAT('FINPERF-O-',seq),'CONFIRMED',
                'Fixture','0900000000','Test','Test','Test','Test','00000',100000,0,0,100000,
                'COD','PENDING',NOW(),NOW(),?+FLOOR((seq-1)/1000)*86400000000,'ORDER_CHECKOUT_V1'
            FROM seq_1_to_50000
            """,customer,start);
        jdbc.update("""
            INSERT INTO payments(id,order_id,payment_code,method,status,amount,created_at,updated_at)
            SELECT CONCAT('20000000-0000-4000-8000-',LPAD(seq,12,'0')),
                   CONCAT('10000000-0000-4000-8000-',LPAD(seq,12,'0')),CONCAT('FINPERF-P-',seq),'COD','PENDING',100000,NOW(),NOW()
            FROM seq_1_to_30000
            """);
        jdbc.update("""
            UPDATE payments p JOIN orders o ON o.id=p.order_id
            SET p.status='PAID',p.paid_at=NOW(),p.collection_recorded_at_utc_us=o.creation_recorded_at_utc_us+1,
                p.collection_recorded_source='PAYMENT_COD_V1'
            WHERE p.payment_code LIKE 'FINPERF-P-%'
            """);
        jdbc.update("""
            INSERT INTO payment_transactions(id,payment_id,transaction_code,status,amount,method,reference_type,reference_id,created_at,updated_at)
            SELECT CONCAT('30000000-0000-4000-8000-',LPAD(seq,12,'0')),
                   CONCAT('20000000-0000-4000-8000-',LPAD(seq,12,'0')),CONCAT('FINPERF-T-',seq),'SUCCESS',100000,'COD','COD_COLLECTION',
                   CONCAT('FINPERF-O-',seq),NOW(),NOW() FROM seq_1_to_30000
            """);
        jdbc.update("""
            INSERT INTO payment_refunds(id,payment_id,refund_code,amount,status,created_at,updated_at)
            SELECT CONCAT('40000000-0000-4000-8000-',LPAD(seq,12,'0')),
            CONCAT('20000000-0000-4000-8000-',LPAD(seq,12,'0')),CONCAT('FINPERF-R-',seq),10000,'PENDING',NOW(),NOW()
            FROM seq_1_to_20000
            """);
        jdbc.update("""
            UPDATE payment_refunds r JOIN payments p ON p.id=r.payment_id
            SET r.status='COMPLETED',r.refunded_at=NOW(),r.completion_recorded_at_utc_us=p.collection_recorded_at_utc_us+1,
                r.completion_recorded_source='REFUND_FINALIZE_V1',r.provider_refund_id=CONCAT('PERF-REF-',r.refund_code)
            WHERE r.refund_code LIKE 'FINPERF-R-%'
            """);
        jdbc.update("""
            INSERT INTO payment_transactions(id,payment_id,transaction_code,status,amount,method,reference_type,reference_id,created_at,updated_at)
            SELECT CONCAT('50000000-0000-4000-8000-',LPAD(seq,12,'0')),
            CONCAT('20000000-0000-4000-8000-',LPAD(seq,12,'0')),CONCAT('FINPERF-RT-',seq),'REFUNDED',10000,'COD','REFUND',
            CONCAT('FINPERF-R-',seq),NOW(),NOW() FROM seq_1_to_20000
            """);
        jdbc.update("""
            UPDATE orders o JOIN payments p ON p.order_id=o.id LEFT JOIN payment_refunds r ON r.payment_id=p.id
            SET o.payment_status=IF(r.id IS NULL,'PAID','PARTIALLY_REFUNDED'),p.status=IF(r.id IS NULL,'PAID','PARTIALLY_REFUNDED')
            WHERE o.order_code LIKE 'FINPERF-O-%'
            """);
        for (String[] table : List.of(new String[]{"orders","creation_recorded_at_utc_us"},
                new String[]{"payments","collection_recorded_at_utc_us"},new String[]{"payment_refunds","completion_recorded_at_utc_us"})) {
            // Static table/column identifiers, only isolated fixture schema.
            var plan=jdbc.queryForList("EXPLAIN SELECT id FROM "+table[0]+" WHERE "+table[1]+">=? AND "+table[1]+"<?",start,start+86400000000L);
            assertThat(plan).isNotEmpty();
            System.out.printf("FIN_PERF_EXPLAIN table=%s key=%s rows=%s access=%s%n",table[0],plan.get(0).get("key"),plan.get(0).get("rows"),plan.get(0).get("type"));
            assertThat(String.valueOf(plan.get(0).get("key"))).isNotEqualTo("null");
        }
        // Explain the exact qualification expression, not just the range scan.
        var proofField=com.locnguyen.ecommerce.domains.payment.repository.FinanceReportRepository.class.getDeclaredField("REFUND_PROOF");
        proofField.setAccessible(true);
        String proof=(String)proofField.get(null);
        var refundPlan=jdbc.queryForList("EXPLAIN SELECT r.id,("+proof+") AS valid FROM payment_refunds r "
                +"JOIN payments p ON p.id=r.payment_id JOIN orders o ON o.id=p.order_id "
                +"WHERE r.completion_recorded_at_utc_us>=? AND r.completion_recorded_at_utc_us<? AND p.method='COD'",
                start,start+86400000000L);
        var proofRows=refundPlan.stream().filter(row->"t".equals(row.get("table"))).toList();
        assertThat(proofRows).isNotEmpty();
        for(var plan:proofRows){
            assertThat(plan.get("key")).isNotNull();
            System.out.printf("FIN_R1_PROOF_EXPLAIN type=%s key=%s rows=%s%n",plan.get("type"),plan.get("key"),plan.get("rows"));
        }
        Actor root=actor("SUPER_ADMIN"), reportActor=actor("ADMIN");grant(root,reportActor,"ALLOW",200);
        List<Long> times=new java.util.ArrayList<>();
        for(int attempt=0;attempt<5;attempt++){
            clearReports();
            long begin=System.nanoTime();
            long beforeQueries=projectionQueries();
            JsonNode report=expect(200,"GET",report("2025-04-01","2025-04-01")+"&method=COD",reportActor,null);
            times.add((System.nanoTime()-begin)/1000000);
            long summaryQueryCount=projectionQueries()-beforeQueries;
            int summaryBytes=lastResponseBytes;
            assertThat(summaryQueryCount).isEqualTo(8);
            Set<String> activeKeys=redis.keys("locen:{finance-report-v1}:slot:*");
            assertThat(activeKeys).hasSize(1);
            Object cached=redis.opsForHash().get(activeKeys.iterator().next(),"payload");
            assertThat(cached).isInstanceOf(String.class);
            int snapshotBytes=((String)cached).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            assertThat(snapshotBytes).isPositive().isLessThanOrEqualTo(32*1024*1024);
            long beforePage=projectionQueries();
            // V86 corpus has exactly 1000 known collection/refund/order rows on this day.
            assertThat(new BigDecimal(report.at("/metrics/RECORDED_COLLECTED/knownSubtotal").asText())).isEqualByComparingTo("100000000");
            assertThat(new BigDecimal(report.at("/metrics/RECORDED_REFUNDED/knownSubtotal").asText())).isEqualByComparingTo("10000000");
            JsonNode last=expect(200,"GET",detail(report.path("reportToken").asText(),"NET_RECORDED")+"&size=100&page=19",reportActor,null);
            assertThat(last.path("totalRows").asInt()).isEqualTo(2000);assertThat(last.path("rows").size()).isEqualTo(100);
            long pageQueryCount=projectionQueries()-beforePage;
            assertThat(pageQueryCount).isZero();
            System.out.printf("FIN_PERF_PAYLOAD iteration=%d summaryHTTPBytes=%d pageHTTPBytes=%d snapshotJSONBytes=%d projectionSQLSummary=%d projectionSQLPage=%d%n",
                    attempt+1,summaryBytes,lastResponseBytes,snapshotBytes,summaryQueryCount,pageQueryCount);
        }
        times.sort(Long::compare);
        System.out.printf("FIN_PERF cardinality=100000 narrowRows=3000 runs=5 p50ms=%d p95ms=%d%n",times.get(2),times.get(4));
        clearReports();
        var lease=cache.reserve(reportActor.id());
        org.assertj.core.api.Assertions.assertThatThrownBy(()->cache.reserve(reportActor.id()))
                .isInstanceOf(com.locnguyen.ecommerce.common.exception.AppException.class);
        cache.release(lease);
        // Wide read either returns the complete 100k projection, or rejects explicitly on the byte/time budget.
        long wideStart=System.nanoTime();
        var wideRequest=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+report("2025-04-01","2025-05-20")+"&method=COD"))
                .timeout(Duration.ofSeconds(25)).header("Authorization","Bearer "+reportActor.token()).GET().build();
        var wide=http.send(wideRequest,HttpResponse.BodyHandlers.ofString());
        assertThat(wide.statusCode()).isIn(200,422);
        long wideMs=(System.nanoTime()-wideStart)/1000000;
        if(wide.statusCode()==200){
            JsonNode full=json.readTree(wide.body()).path("data");
            assertThat(new BigDecimal(full.at("/metrics/ORDER_GROSS/knownSubtotal").asText())).isEqualByComparingTo("5000000000");
            assertThat(new BigDecimal(full.at("/metrics/RECORDED_COLLECTED/knownSubtotal").asText())).isEqualByComparingTo("3000000000");
            assertThat(new BigDecimal(full.at("/metrics/RECORDED_REFUNDED/knownSubtotal").asText())).isEqualByComparingTo("200000000");
            long pageStart=System.nanoTime();
            JsonNode page=expect(200,"GET",detail(full.path("reportToken").asText(),"NET_RECORDED")+"&size=100&page=499",reportActor,null);
            assertThat(page.path("totalRows").asInt()).isEqualTo(50000);
            System.out.printf("FIN_PERF wide=200 summaryMs=%d pageMs=%d summaryBytes=%d pageBytes=%d%n",wideMs,
                    (System.nanoTime()-pageStart)/1000000,wide.body().getBytes(java.nio.charset.StandardCharsets.UTF_8).length,json.writeValueAsBytes(page).length);
        }else System.out.printf("FIN_PERF wide=422 explicitResourceLimit summaryMs=%d%n",wideMs);
        clearReports();
        // One more canonical row pushes a broad report over the explicit max, without truncated totals.
        jdbc.update("""
            INSERT INTO orders(id,customer_id,order_code,status,receiver_name,receiver_phone,shipping_street,shipping_ward,shipping_district,
                shipping_city,shipping_postal_code,sub_total,discount_amount,shipping_fee,total_amount,payment_method,payment_status,
                created_at,updated_at,creation_recorded_at_utc_us,creation_recorded_source)
            VALUES(?,?,'FINPERF-OVER','CANCELLED','Fixture','0900000000','Test','Test','Test','Test','00000',
                100000,0,0,100000,'COD','PENDING',NOW(),NOW(),?,'ORDER_CHECKOUT_V1')
            """,UUID.randomUUID().toString(),customer,start);
        expect(422,"GET",report("2025-04-01","2025-05-20")+"&method=COD",reportActor,null);
        clearReports();
    }
    private long projectionQueries() {
        return org.mockito.Mockito.mockingDetails(jdbc).getInvocations().stream()
                .filter(inv->inv.getMethod().getName().equals("query") && inv.getLocation().toString().contains("FinanceReportRepository."))
                .count();
    }
    @Test @org.junit.jupiter.api.Order(3) void contradictoryRefundAmountFailsClosed() throws Exception {
        verifyContradictoryRefund("2025-06-28","99999","COD");
    }
    @Test @org.junit.jupiter.api.Order(4) void contradictoryRefundMethodFailsClosed() throws Exception {
        verifyContradictoryRefund("2025-06-29","100000","ONLINE");
    }
    private void verifyContradictoryRefund(String date,String contradictoryAmount,String contradictoryMethod) throws Exception {
        Actor root=actor("SUPER_ADMIN"), admin=actor("ADMIN"); grant(root,admin,"ALLOW",200);
        Instant day=Instant.parse(date+"T00:00:00Z");
        doReturn(day.minusSeconds(86400)).when(clock).now();
        Order source=checkout("200000",PaymentMethod.COD); deliverAndCollect(source);
        var payment=payments.findByOrderId(source.getId()).orElseThrow();
        var refund=refundService.initiateRefund(payment.getId(),new RefundRequest(new BigDecimal("100000"),"R1 actual legacy writer",null));
        refundService.initiateRefund(payment.getId(),new RefundRequest(new BigDecimal("10000"),"R1 pending hold",null));
        doReturn(day).when(clock).now();
        String transfer="R1-"+UUID.randomUUID();
        refundService.completeRefund(refund.refundCode(),transfer);
        refundService.completeRefund(refund.refundCode(),transfer);
        String code=refund.refundCode();
        String id=jdbc.queryForObject("SELECT id FROM payment_refunds WHERE refund_code=?",String.class,code);
        String uri=report(date,date)+"&method=COD";
        clearReports();
        JsonNode original=expect(200,"GET",uri,admin,null);
        amount(original,"RECORDED_REFUNDED","100000");
        amount(original,"NET_RECORDED","-100000");
        assertThat(original.at("/metrics/RECORDED_REFUNDED/knownCount").asInt()).isEqualTo(1);
        // Only the additional corroborating/conflicting rows are deliberately synthetic.
        // The canonical PaymentRefund and initial REFUNDED transaction are written by the real service.
        insertRefundProof(payment.getId(),code,"100000","COD");
        clearReports();
        JsonNode corroborated=expect(200,"GET",uri,admin,null);
        amount(corroborated,"RECORDED_REFUNDED","100000");
        assertThat(corroborated.at("/metrics/RECORDED_REFUNDED/knownCount").asInt()).isEqualTo(1);
        insertRefundProof(payment.getId(),code,contradictoryAmount,contradictoryMethod);
        JsonNode old=expect(200,"GET",detail(corroborated.path("reportToken").asText(),"RECORDED_REFUNDED"),admin,null);
        assertThat(old.at("/metric/value").asText()).isEqualTo("100000.00");
        clearReports();
        JsonNode conflict=expect(200,"GET",uri,admin,null);
        System.out.printf("FIN_R1_CONFLICT type=%s expected=NOT_AVAILABLE actual=%s%n",
                contradictoryMethod.equals("COD")?"amount":"method",conflict.at("/metrics/RECORDED_REFUNDED/coverage").asText());
        for (String metric:List.of("RECORDED_REFUNDED","NET_RECORDED")) {
            JsonNode value=conflict.at("/metrics/"+metric);
            assertThat(value.path("coverage").asText()).as("contradictory refund "+metric).isEqualTo("NOT_AVAILABLE");
            assertThat(value.path("value").isNull()).isTrue();
            assertThat(value.path("knownSubtotal").isNull()).isTrue();
            assertThat(value.path("missingCount").asInt()).isEqualTo(1);
            assertThat(conflict.at("/series/0/metrics/"+metric)).isEqualTo(value);
            assertThat(conflict.at("/byMethod/0/metrics/"+metric)).isEqualTo(value);
            JsonNode detail=expect(200,"GET",detail(conflict.path("reportToken").asText(),metric),admin,null);
            assertThat(detail.path("metric")).isEqualTo(value);
            assertThat(detail.path("totalRows").asInt()).isEqualTo(1);
            assertThat(detail.at("/rows/0/id").asText()).isEqualTo(id);
            assertThat(detail.at("/rows/0/refundCode").asText()).isEqualTo(code);
            assertThat(detail.at("/rows/0/signedAmount").isNull()).isTrue();
            assertThat(detail.at("/rows/0/metricContribution").isNull()).isTrue();
            assertThat(detail.at("/rows/0/coverage").asText()).isEqualTo("NOT_AVAILABLE");
        }
        doReturn(day.minusSeconds(86400)).when(clock).now();
        Order valid=checkout("50000",PaymentMethod.COD); deliverAndCollect(valid);
        var validPayment=payments.findByOrderId(valid.getId()).orElseThrow();
        var validRefund=refundService.initiateRefund(validPayment.getId(),new RefundRequest(new BigDecimal("50000"),"R1 valid separate refund",null));
        doReturn(day).when(clock).now();
        refundService.completeRefund(validRefund.refundCode(),"R1-"+UUID.randomUUID());
        clearReports();
        JsonNode mixed=expect(200,"GET",uri,admin,null);
        for(String metric:List.of("RECORDED_REFUNDED","NET_RECORDED")){
            JsonNode value=mixed.at("/metrics/"+metric);
            assertThat(value.path("coverage").asText()).isEqualTo("PARTIAL");
            assertThat(value.path("value").isNull()).isTrue();
            assertThat(value.path("knownSubtotal").asText()).isEqualTo(metric.equals("NET_RECORDED")?"-50000.00":"50000.00");
            assertThat(value.path("knownCount").asInt()).isEqualTo(1);
            assertThat(value.path("missingCount").asInt()).isEqualTo(1);
            assertThat(mixed.at("/series/0/metrics/"+metric)).isEqualTo(value);
            assertThat(mixed.at("/byMethod/0/metrics/"+metric)).isEqualTo(value);
            JsonNode detail=expect(200,"GET",detail(mixed.path("reportToken").asText(),metric),admin,null);
            assertThat(detail.path("metric")).isEqualTo(value);
            assertThat(detail.path("totalRows").asInt()).isEqualTo(2);
            assertThat(detail.path("rows").findValuesAsText("refundCode")).containsExactlyInAnyOrder(code,validRefund.refundCode());
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment_transactions WHERE payment_id=? AND status='REFUNDED' AND reference_type='REFUND' AND reference_id=?",Integer.class,payment.getId().toString(),code)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT amount FROM payment_refunds WHERE id=?",BigDecimal.class,id)).isEqualByComparingTo("100000");
        System.out.println("FIN_R1_MIXED coverage=PARTIAL refundKnownSubtotal=50000 netKnownSubtotal=-50000 canonicalRows=2");
        clearReports();
    }
    private void insertRefundProof(UUID payment,String refund,String amount,String method) {
        jdbc.update("""
            INSERT INTO payment_transactions(id,payment_id,transaction_code,status,amount,method,reference_type,reference_id,created_at,updated_at)
            VALUES(?,?,?,'REFUNDED',?,?,'REFUND',?,NOW(),NOW())
            """,UUID.randomUUID().toString(),payment.toString(),"R1-"+UUID.randomUUID(),new BigDecimal(amount),method,refund);
    }
    private Order checkout(String amount,PaymentMethod method) {
        String s=UUID.randomUUID().toString();
        User user=new User();user.setEmail("fin-"+s+"@example.test");user.setPasswordHash("unused");
        user.setFirstName("Synthetic");user.setLastName("Finance");user.setRoles(Set.of(roles.findByName(RoleName.CUSTOMER).orElseThrow()));
        Customer c=customers.saveAndFlush(new Customer(users.saveAndFlush(user)));
        Address a=new Address();a.setCustomer(c);a.setReceiverName("Synthetic");a.setPhoneNumber("0900000000");
        a.setStreetAddress("Test Street");a.setWard("Ward 1");a.setDistrict("District 1");a.setCity("Ho Chi Minh City");a=addresses.saveAndFlush(a);
        Product p=new Product();p.setName("FIN "+s);p.setSlug("fin-"+s);p.setStatus(ProductStatus.PUBLISHED);p=products.saveAndFlush(p);
        ProductVariant v=new ProductVariant();v.setProduct(p);v.setSku("FIN-"+s);v.setVariantName("Default");v.setBasePrice(new BigDecimal(amount));v=variants.saveAndFlush(v);
        Warehouse w=new Warehouse();w.setName("FIN warehouse "+s);w.setCode("FIN-"+s.substring(0,8));w=warehouses.saveAndFlush(w);
        Inventory i=new Inventory();i.setWarehouse(w);i.setVariant(v);i.setOnHand(10);i.setReserved(0);inventories.saveAndFlush(i);
        AddCartItemRequest add=new AddCartItemRequest();add.setVariantId(v.getId());add.setQuantity(1);cartService.addItem(c,add);
        CreateOrderRequest req=new CreateOrderRequest();req.setShippingAddressId(a.getId());req.setPaymentMethod(method);
        return orders.findById(orderService.createOrder(c,req,UUID.randomUUID().toString()).getId()).orElseThrow();
    }
    private void deliverAndCollect(Order order) {
        order.setStatus(OrderStatus.DELIVERED);orders.saveAndFlush(order);
        paymentService.completeCodPayment(order.getId());orderService.completeOrder(order.getId());
    }
    private static String report(String from,String to){return BASE+"/summary?fromDate="+from+"&toDate="+to;}
    private static String detail(String token,String metric){return BASE+"/transactions?reportToken="+token+"&metricKey="+metric;}
    private static void amount(JsonNode body,String key,String expected){
        assertThat(body.at("/metrics/"+key+"/coverage").asText()).isEqualTo("AVAILABLE");
        assertThat(new BigDecimal(body.at("/metrics/"+key+"/value").asText())).isEqualByComparingTo(expected);
    }
    private Actor actor(String role)throws Exception {
        String id=UUID.randomUUID().toString(),email=id+"@finance.example.test";
        jdbc.update("INSERT INTO users(id,email,password_hash,first_name,last_name,created_at,updated_at) VALUES(?,?,?,'Finance','Fixture',NOW(),NOW())",id,email,encoder.encode(PASS));
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name=?",id,role);
        String token=expect(200,"POST","/api/v1/auth/login",null,Map.of("email",email,"password",PASS)).at("/tokens/accessToken").asText();
        assertThat(token).isNotBlank();return new Actor(id,token);
    }
    private void grant(Actor by,Actor target,String mode,int status)throws Exception {
        String path="/api/v1/admin/users/"+target.id()+"/permissions";
        // Read current version directly in this fixture for negative actors without unrelated admin read authority.
        String version=jdbc.queryForObject("SELECT CONCAT((SELECT revision FROM staff_permission_policy WHERE id=1),':',COALESCE((SELECT revision FROM staff_permission_revisions WHERE user_id=?),0))",String.class,target.id());
        expect(status,"PUT",path+"/finance.read/override",by,Map.of("scope",Map.of("type","GLOBAL","key",""),
                "mode",mode,"version",version,"reason","Synthetic FIN test"));
    }
    private JsonNode expect(int status,String method,String path,Actor actor,Map<String,Object> payload)throws Exception {
        var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(25)).header("Content-Type","application/json");
        if(actor!=null)b.header("Authorization","Bearer "+actor.token());
        var response=http.send(b.method(method,payload==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build(),HttpResponse.BodyHandlers.ofString());
        lastResponseBytes=response.body().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        // Do not print request URLs or bodies containing opaque tokens or fixture credentials.
        assertThat(response.statusCode()).as("finance HTTP %s",method).isEqualTo(status);
        return json.readTree(response.body()).path("data");
    }
    private void clearReports(){Set<String> keys=redis.keys("locen:{finance-report-v1}:slot:*");if(keys!=null&&!keys.isEmpty())redis.delete(keys);}
}
