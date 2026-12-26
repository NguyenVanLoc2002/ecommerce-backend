package com.locnguyen.ecommerce.integration;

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
import java.time.Instant;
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
        properties={"server.address=127.0.0.1","app.payment.independent-refunds.enabled=false",
                "app.carrier.mock.enabled=true","app.membership.effective-at=2020-01-01T00:00:00",
                "app.tax.order-estimates-enabled=true","app.tax.storefront-vat-inclusive=true",
                "app.tax.shipping-category=STANDARD_REDUCIBLE"})
@ActiveProfiles("test")
@Testcontainers
class FinanceTimezoneProofTest {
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
        registry.add("spring.datasource.url",()->DB.getJdbcUrl()+ (DB.getJdbcUrl().contains("?")?"&":"?")+"serverTimezone=UTC");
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


    @Test
    void actualWritersAndBoundaryRoundtrip() throws Exception {
        var zone=java.time.ZoneId.systemDefault();
        var ict=java.time.ZoneId.of("Asia/Ho_Chi_Minh");
        assertThat(zone.getId()).isEqualTo(System.getenv("FIN_PROBE_ZONE"));
        root=actor("SUPER_ADMIN");
        assertThat(jdbc.queryForObject("SELECT enabled FROM independent_refund_control WHERE id=1",Boolean.class)).isFalse();
        Map<String,Object> evidence=new java.util.LinkedHashMap<>();
        evidence.put("jvmZone",zone.getId());
        evidence.put("userTimezone",System.getProperty("user.timezone"));
        evidence.put("databaseTimezone",jdbc.queryForMap("SELECT @@global.time_zone AS global_zone, @@session.time_zone AS session_zone, @@system_time_zone AS system_zone, VERSION() AS version"));
        evidence.put("driver",jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Map<String,Object>>) c->Map.of("name",c.getMetaData().getDriverName(),"version",c.getMetaData().getDriverVersion(),"serverTimezoneUtcConfigured",c.getMetaData().getURL().contains("serverTimezone=UTC"))));
        evidence.put("columns",jdbc.queryForList("SELECT TABLE_NAME,COLUMN_NAME,DATA_TYPE,DATETIME_PRECISION FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('payments','payment_refunds','orders','payment_transactions') AND COLUMN_NAME IN ('paid_at','refunded_at','created_at','updated_at') ORDER BY TABLE_NAME,COLUMN_NAME"));
        Instant before=Instant.now();
        Checkout fixture=actualCheckout();
        Payment p=fixture.payment();
        String paymentId=p.getId().toString(),orderId=fixture.order().getId().toString();
        var pending=expect(200,send("POST",LEGACY+"/"+paymentId+"/refund",root,Map.of("amount",10000,"reason","Synthetic FIN timezone proof"))).path("data");
        var done=expect(200,send("POST",LEGACY+"/refunds/"+pending.path("refundCode").asText()+"/complete?providerRefundId=fin-probe-"+UUID.randomUUID(),root,null)).path("data");
        Instant after=Instant.now();
        String refundCode=pending.path("refundCode").asText();
        var refund=reservations.findByPaymentIdOrderByCreatedAtDesc(p.getId()).stream().filter(r->r.getRefundCode().equals(refundCode)).findFirst().orElseThrow();
        var raw=jdbc.queryForMap("SELECT DATE_FORMAT(p.paid_at,'%Y-%m-%dT%H:%i:%s.%f') AS payment_paid, DATE_FORMAT(p.created_at,'%Y-%m-%dT%H:%i:%s.%f') AS payment_created, DATE_FORMAT(o.paid_at,'%Y-%m-%dT%H:%i:%s.%f') AS order_paid, DATE_FORMAT(o.created_at,'%Y-%m-%dT%H:%i:%s.%f') AS order_created, DATE_FORMAT(r.refunded_at,'%Y-%m-%dT%H:%i:%s.%f') AS refund_recorded, DATE_FORMAT(r.created_at,'%Y-%m-%dT%H:%i:%s.%f') AS refund_created FROM payments p JOIN orders o ON p.order_id=o.id JOIN payment_refunds r ON r.payment_id=p.id WHERE r.refund_code=?",refundCode);
        evidence.put("realWriterWindow",Map.of("before",before.toString(),"after",after.toString()));
        evidence.put("realRaw",raw);
        evidence.put("realJdbcLocalDateTime",Map.of("paymentPaid",jdbc.queryForObject("SELECT paid_at FROM payments WHERE id=?",(rs,n)->rs.getObject(1,LocalDateTime.class),paymentId).toString(),"refundRecorded",jdbc.queryForObject("SELECT refunded_at FROM payment_refunds WHERE refund_code=?",(rs,n)->rs.getObject(1,LocalDateTime.class),refundCode).toString()));
        evidence.put("realOrm",Map.of("paymentPaid",payments.findById(p.getId()).orElseThrow().getPaidAt().toString(),"orderPaid",orders.findById(fixture.order().getId()).orElseThrow().getPaidAt().toString(),"refundRecorded",refund.getRefundedAt().toString(),"orderCreated",orders.findById(fixture.order().getId()).orElseThrow().getCreatedAt().toString()));
        JsonNode payApi=expect(200,send("GET",LEGACY+"/"+paymentId,root,null)).path("data");
        JsonNode orderApi=expect(200,send("GET","/api/v1/admin/orders/"+orderId,root,null)).path("data");
        evidence.put("realApi",Map.of("paymentPaid",payApi.path("paidAt").asText("MISSING"),"paymentCreated",payApi.path("createdAt").asText("MISSING"),"orderPaid",orderApi.path("paidAt").asText("MISSING"),"orderCreated",orderApi.path("createdAt").asText("MISSING"),"refundRecorded",done.path("refundedAt").asText("MISSING")));
        List<Map<String,Object>> observations=new java.util.ArrayList<>();
        Instant midnight=java.time.LocalDate.of(2026,12,26).atStartOfDay(ict).toInstant();
        for (Instant target:List.of(midnight.minusNanos(1000),midnight,midnight.plusNanos(1000))) {
            // Controlled boundary data only. Does not claim application writer operated at this instant.
            LocalDateTime local=LocalDateTime.ofInstant(target,zone);
            Payment pm=payments.findById(p.getId()).orElseThrow();pm.setPaidAt(local);payments.saveAndFlush(pm);
            Order o=orders.findById(fixture.order().getId()).orElseThrow();o.setPaidAt(local);orders.saveAndFlush(o);
            var row=reservations.findByPaymentIdOrderByCreatedAtDesc(p.getId()).stream().filter(r->r.getRefundCode().equals(refundCode)).findFirst().orElseThrow();
            row.setRefundedAt(local);reservations.saveAndFlush(row);
            var sample=jdbc.queryForMap("SELECT DATE_FORMAT(p.paid_at,'%Y-%m-%dT%H:%i:%s.%f') AS payment_paid, DATE_FORMAT(o.paid_at,'%Y-%m-%dT%H:%i:%s.%f') AS order_paid, DATE_FORMAT(r.refunded_at,'%Y-%m-%dT%H:%i:%s.%f') AS refund_recorded FROM payments p JOIN orders o ON p.order_id=o.id JOIN payment_refunds r ON r.payment_id=p.id WHERE r.refund_code=?",refundCode);
            Map<String,Object> record=new java.util.LinkedHashMap<>();record.put("targetInstant",target.toString());record.put("localInput",local.toString());record.put("raw",sample);
            record.put("expectedInVietnamDay",!target.isBefore(midnight));record.put("jdbcDateTime",jdbc.queryForObject("SELECT paid_at FROM payments WHERE id=?",(rs,n)->rs.getObject(1,LocalDateTime.class),paymentId).toString());
            LocalDateTime lower=LocalDateTime.ofInstant(midnight,zone), upper=LocalDateTime.ofInstant(midnight.plusSeconds(86400),zone);
            record.put("localHalfOpenMembership",jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE id=? AND paid_at>=? AND paid_at<?",Integer.class,paymentId,lower,upper));
            record.put("ormReadback",payments.findById(p.getId()).orElseThrow().getPaidAt().toString());
            record.put("apiReadback",expect(200,send("GET",LEGACY+"/"+paymentId,root,null)).at("/data/paidAt").asText("MISSING"));
            record.put("refundOrmReadback",reservations.findByPaymentIdOrderByCreatedAtDesc(p.getId()).stream().filter(r->r.getRefundCode().equals(refundCode)).findFirst().orElseThrow().getRefundedAt().toString());
            observations.add(record);
        }
        evidence.put("boundaryRoundtrip",observations);
        evidence.put("sameInstantOffset",Map.of("utc",midnight.toString(),"ict",midnight.atOffset(java.time.ZoneOffset.ofHours(7)).toString(),"minusFive",midnight.atOffset(java.time.ZoneOffset.ofHours(-5)).toString(),"equal",midnight.equals(midnight.atOffset(java.time.ZoneOffset.ofHours(7)).toInstant())&&midnight.equals(midnight.atOffset(java.time.ZoneOffset.ofHours(-5)).toInstant())));
        evidence.put("historicalOffsetAttribution","UNPROVEN: legacy LocalDateTime carries no offset/source runtime identity; no backfill.");
        System.out.println("FIN01_SAFE_PROOF="+json.writeValueAsString(evidence));
        assertThat(evidence.get("realRaw")).isNotNull();
        assertThat(observations).hasSize(3);
        assertThat(jdbc.queryForObject("SELECT enabled FROM independent_refund_control WHERE id=1",Boolean.class)).isFalse();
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

    private Actor actor(String role)throws Exception {
        UUID id=UUID.randomUUID();String email=id+"@refund.example.test";
        jdbc.update("INSERT INTO users(id,email,password_hash,first_name,last_name,created_at,updated_at) VALUES (?,?,?,'Refund','Fixture',NOW(),NOW())",
                id.toString(),email,encoder.encode(PASSWORD));
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name=?",id.toString(),role);
        String token=expect(200,send("POST","/api/v1/auth/login",null,Map.of("email",email,"password",PASSWORD)))
                .at("/data/tokens/accessToken").asText();
        assertThat(token).isNotBlank();return new Actor(id,token);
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
