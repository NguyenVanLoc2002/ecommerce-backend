package com.locnguyen.ecommerce.integration;

import com.locnguyen.ecommerce.domains.shippingpolicy.model.FreeShippingModels;

import com.locnguyen.ecommerce.domains.inventory.repository.InventoryRepository;
import com.locnguyen.ecommerce.domains.productvariant.repository.ProductVariantRepository;
import com.locnguyen.ecommerce.domains.shippingpolicy.service.FreeShippingPolicyService;
import com.locnguyen.ecommerce.domains.user.entity.User;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.repository.RoleRepository;
import com.locnguyen.ecommerce.domains.user.repository.UserRepository;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;

@EnabledIfSystemProperty(named = "issue34.httpLab", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
    "server.address=127.0.0.1", "server.port=8080", "app.cors.allowed-origins=http://localhost:4177",
    "app.checkout.confirmation-required=true"})
class Issue34HttpAcceptanceLabTest extends MockPaymentCommerceLifecycleIntegrationTest {
    @Container
    static final GenericContainer<?> ISOLATED_REDIS = new GenericContainer<>("redis:7.2-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void configureRedis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", ISOLATED_REDIS::getHost);
        registry.add("spring.data.redis.port", () -> ISOLATED_REDIS.getMappedPort(6379));
    }

    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private InventoryRepository inventory;
    @Autowired private ProductVariantRepository variants;
    @Autowired private FreeShippingPolicyService shipping;
    @Autowired private org.springframework.jdbc.core.simple.JdbcClient jdbc;
    @Autowired private com.locnguyen.ecommerce.domains.cart.service.CartService carts;

    @Test
    void exposesIsolatedAcceptanceFixtures() throws Exception {
        String password = UUID.randomUUID() + "Aa1";
        seedCustomer("full", password, 10);
        seedCustomer("low", password, 1);
        seedCustomer("out", password, 0);
        seedCustomer("empty", password, null);
        var below = seedCustomer("below", password, 10);
        var zero = seedCustomer("zero", password, 10);
        var nonTaxable = seedCustomer("nontaxable", password, 10);
        var unset = seedCustomer("unset", password, 10);
        var mixed = seedCustomer("mixed", password, 10);
        var other = createFixture();
        var line = new com.locnguyen.ecommerce.domains.cart.dto.AddCartItemRequest();
        line.setVariantId(other.variantId());
        line.setQuantity(1);
        carts.addItem(mixed.customer(), line);
        updatePrice(below, "50000", "60000");
        configureTaxRate("ZERO_RATE", BigDecimal.ZERO);
        configureTaxRate("NON_TAXABLE", BigDecimal.ZERO);
        assignCategory(zero, "ZERO_RATE");
        assignCategory(nonTaxable, "NON_TAXABLE");
        assignCategory(unset, "STANDARD_NON_REDUCIBLE");
        assignCategory(other, "ZERO_RATE");
        var voucher = checkoutVoucher(new BigDecimal("60000"));
        var admin = new User();
        admin.setFirstName("Test");
        admin.setLastName("Admin");
        admin.setEmail(java.util.Objects.requireNonNull(System.getenv("ISSUE34_LAB_ADMIN_EMAIL")));
        provision(admin, RoleName.ADMIN, java.util.Objects.requireNonNull(System.getenv("ISSUE34_LAB_ADMIN_PASSWORD")));
        configureStorefrontVat();
        var config = shipping.get();
        shipping.update(new FreeShippingModels.Change(true, new BigDecimal("150000"), config.revision()));

        Path ready = Path.of("target", "issue34-http-ready");
        Path done = Path.of("target", "issue34-http-done");
        Files.deleteIfExists(done);
        Files.writeString(ready, password + System.lineSeparator() + voucher.getCode());
        try {
            long deadline = System.nanoTime() + java.time.Duration.ofMinutes(8).toNanos();
            while (!Files.exists(done) && System.nanoTime() < deadline) {
                Thread.sleep(500);
            }
            if (!Files.exists(done)) throw new IllegalStateException("Browser acceptance did not signal completion");
        } finally {
            Files.deleteIfExists(ready);
            Files.deleteIfExists(done);
        }
    }

    private CommerceFixture seedCustomer(String state, String password, Integer onHand) {
        CommerceFixture fixture = createFixture();
        var user = fixture.customer().getUser();
        user.setEmail("issue34-" + state + "@example.test");
        provision(user, RoleName.CUSTOMER, password);
        if (onHand == null) return fixture;
        var variant = variants.findById(fixture.variantId()).orElseThrow();
        variant.setBasePrice(new BigDecimal("120000"));
        variant.setSalePrice(new BigDecimal("100000"));
        variant.setVariantName("Xám đá / M");
        variants.saveAndFlush(variant);
        addProductToCart(fixture);
        var stock = inventory.findById(fixture.inventoryId()).orElseThrow();
        stock.setOnHand(onHand);
        inventory.saveAndFlush(stock);
        return fixture;
    }

    private void updatePrice(CommerceFixture fixture, String sale, String base) {
        var variant = variants.findById(fixture.variantId()).orElseThrow();
        variant.setSalePrice(new BigDecimal(sale));
        variant.setBasePrice(new BigDecimal(base));
        variants.saveAndFlush(variant);
    }

    private void configureTaxRate(String category, BigDecimal rate) {
        jdbc.sql("""
                INSERT INTO tax_rate_schedules(category_code,revision,created_by)
                VALUES (:category,1,'00000000-0000-0000-0000-000000000001')
                """).param("category", category).update();
        jdbc.sql("""
                INSERT INTO tax_rates(category_code,revision,effective_from,fraction,active)
                VALUES (:category,1,'2020-01-01',:rate,TRUE)
                """).params(java.util.Map.of("category", category, "rate", rate)).update();
        jdbc.sql("UPDATE tax_categories SET rate_revision=1 WHERE code=:category").param("category", category).update();
    }

    private void assignCategory(CommerceFixture fixture, String category) {
        jdbc.sql("""
                INSERT INTO product_tax_categories(product_id,category_code)
                SELECT product_id,:category FROM product_variants WHERE id=:variant
                """).params(java.util.Map.of("category", category, "variant", fixture.variantId().toString())).update();
    }

    private void provision(User user, RoleName role, String password) {
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setEmailVerifiedAt(LocalDateTime.now());
        user.setRoles(Set.of(roles.findByName(role).orElseThrow()));
        users.saveAndFlush(user);
    }
}
