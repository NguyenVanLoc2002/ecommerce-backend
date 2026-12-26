package com.locnguyen.ecommerce.integration;

import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.customer.repository.CustomerRepository;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.order.enums.OrderStatus;
import com.locnguyen.ecommerce.domains.order.enums.PaymentMethod;
import com.locnguyen.ecommerce.domains.order.repository.OrderRepository;
import com.locnguyen.ecommerce.domains.payment.entity.Payment;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentRepository;
import com.locnguyen.ecommerce.domains.payment.repository.PaymentRefundRepository;
import com.locnguyen.ecommerce.domains.payment.service.PaymentRefundService;
import com.locnguyen.ecommerce.domains.payment.dto.RefundRequest;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties={"server.address=127.0.0.1","app.payment.independent-refunds.enabled=false",
                "app.carrier.mock.enabled=true","app.membership.effective-at=2020-01-01T00:00:00",
                "app.tax.order-estimates-enabled=true","app.tax.storefront-vat-inclusive=true",
                "app.tax.shipping-category=STANDARD_REDUCIBLE"})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named="FIN01_MIXED_ROLE",matches="old|new")
class CanonicalUtcMixedWriterIntegrationTest {
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",()->System.getenv("FIN01_MIXED_JDBC"));
        registry.add("spring.datasource.username",()->System.getenv("FIN01_MIXED_DB_USER"));
        registry.add("spring.datasource.password",()->System.getenv("FIN01_MIXED_DB_PASSWORD"));
        registry.add("spring.data.redis.host",()->"127.0.0.1");
        registry.add("spring.data.redis.port",()->6379);
        registry.add("app.jwt.secret",()->"isolated-fin01-mixed-fixture-secret".repeat(2));
        registry.add("app.carrier.config-encryption-key",()->java.util.Base64.getEncoder().encodeToString(new byte[32]));
    }
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired CustomerRepository customers;
    @Autowired OrderRepository orders;
    @Autowired PaymentRepository payments;
    @Autowired PaymentRefundRepository reservations;
    @Autowired PaymentRefundService refundService;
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

    private Path state(String name) { return Path.of(System.getenv("FIN01_MIXED_STATE"),name); }
    private void write(String name, Properties values) throws Exception {
        Path tmp = state(name+".tmp");
        try(var out=Files.newOutputStream(tmp)){values.store(out,"synthetic fixture identifiers only");}
        Files.move(tmp,state(name),StandardCopyOption.ATOMIC_MOVE);
    }
    private Properties await(String name) throws Exception {
        Instant deadline=Instant.now().plus(Duration.ofMinutes(8));
        while(!Files.exists(state(name)) && Instant.now().isBefore(deadline)) Thread.sleep(250);
        assertThat(state(name)).exists();
        var p=new Properties();
        try(var in=Files.newInputStream(state(name))){p.load(in);}
        return p;
    }
    private void flagOff() {
        assertThat(jdbc.queryForObject("SELECT enabled FROM independent_refund_control WHERE id=1",Boolean.class)).isFalse();
    }
    private void version(String expected) {
        assertThat(jdbc.queryForObject("SELECT version FROM flyway_schema_history WHERE success=TRUE ORDER BY installed_rank DESC LIMIT 1", String.class)).isEqualTo(expected);
    }
    private void id(Properties props,String key,UUID id) {props.setProperty(key,id.toString());}
    private UUID id(Properties props,String key) {return UUID.fromString(props.getProperty(key));}
    private String text(Properties props,String key) { return props.getProperty(key); }
    private String refund(Payment payment,String reference) {
        var request=refundService.initiateRefund(payment.getId(),new RefundRequest(BigDecimal.ONE,"Synthetic mixed writer",null));
        refundService.completeRefund(request.refundCode(),reference);
        return request.refundCode();
    }
    private Map<String,Object> pair(String table,String prefix,String key,String value) {
        return jdbc.queryForMap("SELECT "+prefix+"_recorded_at_utc_us AS us,"+prefix+"_recorded_source AS source FROM "+table+" WHERE "+key+"=?",value);
    }
    private void unknown(String table,String prefix,String key,String value) {
        var row=pair(table,prefix,key,value);
        assertThat(row.get("us")).isNull();
        assertThat(row.get("source")).isNull();
    }
    private void known(Properties p,String prop,String table,String prefix,String key,String value,String source) {
        var row=pair(table,prefix,key,value);
        assertThat(row.get("us")).isNotNull();
        assertThat(row.get("source")).isEqualTo(source);
        p.setProperty(prop,row.get("us").toString());
    }
    private void unchanged(Properties p,String prop,String table,String prefix,String key,String value,String source) {
        var row=pair(table,prefix,key,value);
        assertThat(row.get("us").toString()).isEqualTo(text(p,prop));
        assertThat(row.get("source")).isEqualTo(source);
    }

    @Test
    void actualV85AndV86WritersOverlapOnSameDatabase() throws Exception {
        flagOff();
        if ("old".equals(System.getenv("FIN01_MIXED_ROLE"))) runOld();
        else runNew();
        flagOff();
    }

    private void runOld() throws Exception {
        version("85");
        var paid=actualCheckout(true);
        var refunded=actualCheckout(true);
        var pending=actualCheckout(false);
        String oldReference="fin01-old-"+UUID.randomUUID();
        String oldRefund=refund(refunded.payment(),oldReference);
        var legacy=new Properties();
        id(legacy,"paidOrder",paid.order().getId());id(legacy,"paidPayment",paid.payment().getId());
        id(legacy,"pendingOrder",pending.order().getId());id(legacy,"pendingPayment",pending.payment().getId());
        id(legacy,"refundedPayment",refunded.payment().getId());
        legacy.setProperty("refund",oldRefund);legacy.setProperty("reference",oldReference);
        legacy.setProperty("paidWall",jdbc.queryForObject("SELECT CAST(paid_at AS CHAR) FROM payments WHERE id=?",String.class,paid.payment().getId().toString()));
        legacy.setProperty("refundWall",jdbc.queryForObject("SELECT CAST(refunded_at AS CHAR) FROM payment_refunds WHERE refund_code=?",String.class,oldRefund));
        write("old-ready",legacy);
        // This exact old Spring context stays running while new app starts and migrates V86.
        var fresh=await("new-ready");
        version("86");
        // Real old application writer updates new Payment/Order during partial refund.
        Payment newPayment=payments.findById(id(fresh,"payment")).orElseThrow();
        String oldAfterRefund=refund(newPayment,"fin01-legacy-after-"+UUID.randomUUID());
        // Actual old ORM update on the exact new completed refund row; the new columns
        // do not exist in the V85 compiled entity. Only synthetic fixture note changes.
        var completed=reservations.findByPaymentIdOrderByCreatedAtDesc(newPayment.getId()).stream()
                .filter(r->r.getRefundCode().equals(text(fresh,"refund"))).findFirst().orElseThrow();
        completed.setNote("Old ORM synthetic unrelated update");
        reservations.saveAndFlush(completed);
        var oldAfter=actualCheckout(true);
        String oldAfterOwnRefund=refund(oldAfter.payment(),"fin01-old-after-"+UUID.randomUUID());
        var out=new Properties();
        out.setProperty("oldAfterRefund",oldAfterRefund);
        id(out,"oldAfterOrder",oldAfter.order().getId());id(out,"oldAfterPayment",oldAfter.payment().getId());
        out.setProperty("oldAfterOwnRefund",oldAfterOwnRefund);
        unchanged(fresh,"orderUs","orders","creation","id",text(fresh,"order"),"ORDER_CHECKOUT_V1");
        unchanged(fresh,"paymentUs","payments","collection","id",text(fresh,"payment"),"PAYMENT_COD_V1");
        unchanged(fresh,"refundUs","payment_refunds","completion","refund_code",text(fresh,"refund"),"REFUND_FINALIZE_V1");
        unknown("payment_refunds","completion","refund_code",oldAfterRefund);
        write("old-finished",out);
        await("new-verified");
        System.out.println("FIN01_MIXED old-active-through-V86 old-ORM-update preserved new pairs, old events remain unknown");
    }

    private void runNew() throws Exception {
        version("86");
        var legacy=await("old-ready");
        unknown("orders","creation","id",text(legacy,"paidOrder"));
        unknown("payments","collection","id",text(legacy,"paidPayment"));
        unknown("payment_refunds","completion","refund_code",text(legacy,"refund"));
        paymentService.completeCodPayment(id(legacy,"paidOrder"));
        refundService.completeRefund(text(legacy,"refund"),text(legacy,"reference"));
        unknown("payments","collection","id",text(legacy,"paidPayment"));
        unknown("payment_refunds","completion","refund_code",text(legacy,"refund"));
        assertThat(jdbc.queryForObject("SELECT CAST(paid_at AS CHAR) FROM payments WHERE id=?",String.class,text(legacy,"paidPayment"))).isEqualTo(text(legacy,"paidWall"));
        assertThat(jdbc.queryForObject("SELECT CAST(refunded_at AS CHAR) FROM payment_refunds WHERE refund_code=?",String.class,text(legacy,"refund"))).isEqualTo(text(legacy,"refundWall"));
        // Old pending record transitioned by the new writer: unknown creation, legitimate prospective collection.
        paymentService.completeCodPayment(id(legacy,"pendingOrder"));
        unknown("orders","creation","id",text(legacy,"pendingOrder"));
        assertThat(pair("payments","collection","id",text(legacy,"pendingPayment")).get("source")).isEqualTo("PAYMENT_COD_V1");
        var fixture=actualCheckout(true);
        String ref="fin01-new-"+UUID.randomUUID();
        String settled=refund(fixture.payment(),ref);
        var fresh=new Properties();
        id(fresh,"order",fixture.order().getId());id(fresh,"payment",fixture.payment().getId());
        fresh.setProperty("refund",settled);
        known(fresh,"orderUs","orders","creation","id",text(fresh,"order"),"ORDER_CHECKOUT_V1");
        known(fresh,"paymentUs","payments","collection","id",text(fresh,"payment"),"PAYMENT_COD_V1");
        known(fresh,"refundUs","payment_refunds","completion","refund_code",settled,"REFUND_FINALIZE_V1");
        write("new-ready",fresh);
        var oldAfter=await("old-finished");
        unchanged(fresh,"orderUs","orders","creation","id",text(fresh,"order"),"ORDER_CHECKOUT_V1");
        unchanged(fresh,"paymentUs","payments","collection","id",text(fresh,"payment"),"PAYMENT_COD_V1");
        unchanged(fresh,"refundUs","payment_refunds","completion","refund_code",settled,"REFUND_FINALIZE_V1");
        unknown("orders","creation","id",text(oldAfter,"oldAfterOrder"));
        unknown("payments","collection","id",text(oldAfter,"oldAfterPayment"));
        unknown("payment_refunds","completion","refund_code",text(oldAfter,"oldAfterOwnRefund"));
        unknown("payment_refunds","completion","refund_code",text(oldAfter,"oldAfterRefund"));
        // Immutable/null-pair/terminal legacy backfill rejected by DB, without affecting old writers.
        reject("UPDATE orders SET creation_recorded_at_utc_us=NULL,creation_recorded_source=NULL WHERE id=?",text(fresh,"order"));
        reject("UPDATE payments SET collection_recorded_at_utc_us=collection_recorded_at_utc_us+1 WHERE id=?",text(fresh,"payment"));
        reject("UPDATE payment_refunds SET completion_recorded_at_utc_us=NULL,completion_recorded_source=NULL WHERE refund_code=?",settled);
        reject("UPDATE payments SET collection_recorded_at_utc_us=123,collection_recorded_source='PAYMENT_COD_V1' WHERE id=?",text(legacy,"paidPayment"));
        reject("UPDATE payment_refunds SET completion_recorded_at_utc_us=123,completion_recorded_source='REFUND_FINALIZE_V1' WHERE refund_code=?",text(legacy,"refund"));
        reject("UPDATE orders SET creation_recorded_at_utc_us=123 WHERE id=?",text(legacy,"paidOrder"));
        // Coverage: canonical identities and sums, known + unknown, no registry money counted twice.
        var coverage=jdbc.queryForMap("SELECT COUNT(*) AS total_count,COUNT(collection_recorded_at_utc_us) AS known_count,SUM(amount) AS total_amount,SUM(CASE WHEN collection_recorded_at_utc_us IS NOT NULL THEN amount END) AS known_amount FROM payments WHERE id IN (?,?)",text(legacy,"paidPayment"),text(fresh,"payment"));
        assertThat(((Number)coverage.get("total_count")).intValue()).isEqualTo(2);
        assertThat(((Number)coverage.get("known_count")).intValue()).isEqualTo(1);
        assertThat((BigDecimal)coverage.get("total_amount")).isEqualByComparingTo(fixture.payment().getAmount().multiply(BigDecimal.valueOf(2)));
        assertThat((BigDecimal)coverage.get("known_amount")).isEqualByComparingTo(fixture.payment().getAmount());
        var refundCoverage=jdbc.queryForMap("SELECT COUNT(*) AS total_count,COUNT(completion_recorded_at_utc_us) AS known_count,SUM(amount) AS total_amount,SUM(CASE WHEN completion_recorded_at_utc_us IS NOT NULL THEN amount END) AS known_amount FROM payment_refunds WHERE payment_id=? AND status='COMPLETED'",text(fresh,"payment"));
        assertThat(((Number)refundCoverage.get("total_count")).intValue()).isEqualTo(2);
        assertThat(((Number)refundCoverage.get("known_count")).intValue()).isEqualTo(1);
        assertThat((BigDecimal)refundCoverage.get("total_amount")).isEqualByComparingTo("2");
        assertThat((BigDecimal)refundCoverage.get("known_amount")).isEqualByComparingTo("1");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM independent_refund_settlements",Integer.class)).isZero();
        write("new-verified",new Properties());
        System.out.println("FIN01_MIXED new-writer V85->V86 migration, terminal legacy replay unknown, DB guard, coverage known=1/2 payments and refunds");
    }
    private void reject(String sql,String id){assertThatThrownBy(()->jdbc.update(sql,id)).isInstanceOf(org.springframework.dao.DataAccessException.class);}

    private record Checkout(Payment payment, Order order, Customer customer, Inventory inventory) {}
    private Checkout actualCheckout(boolean collect) {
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
        if (collect) {
            paymentService.completeCodPayment(order.getId());
            orderService.completeOrder(order.getId());
            invoiceService.generateInvoice(order.getId());
        }
        Payment p=payments.findByOrderId(order.getId()).orElseThrow();
        return new Checkout(p,order,customer,inventory);
    }

}
