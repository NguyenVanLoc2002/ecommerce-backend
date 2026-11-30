package com.locnguyen.ecommerce.domains.order.tax.repository;

import com.locnguyen.ecommerce.domains.order.tax.calculator.InclusiveVatCalculator.Treatment;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class OrderTaxRepository {
    private final JdbcClient jdbc;

    public record EffectiveRate(String code, Treatment treatment, int revision, BigDecimal fraction, LocalDate from) {}

    public record CheckoutRateRow(String productId, String categoryCode, EffectiveRate rate) {}

    public List<CheckoutRateRow> findCheckoutRates(List<String> products, String defaultCategory,
            String shippingCategory, boolean includeShipping, LocalDate date) {
        return jdbc.sql("""
                WITH requested_categories AS (
                    SELECT product_id, category_code FROM product_tax_categories WHERE product_id IN (:products)
                    UNION ALL SELECT NULL, :defaultCategory
                    UNION ALL SELECT NULL, :shippingCategory WHERE :includeShipping
                )
                SELECT requested.product_id, requested.category_code, c.treatment, c.rate_revision,
                       r.fraction, r.effective_from
                FROM requested_categories requested
                LEFT JOIN tax_categories c ON c.code=requested.category_code AND c.active=TRUE
                LEFT JOIN tax_rates r ON r.category_code=c.code AND r.revision=c.rate_revision AND r.active=TRUE
                    AND r.effective_from<=:date AND (r.effective_until IS NULL OR r.effective_until>:date)
                """).param("products", products.isEmpty() ? List.of("") : products)
                .param("defaultCategory", defaultCategory)
                .param("shippingCategory", shippingCategory)
                .param("includeShipping", includeShipping)
                .param("date", date)
                .query((row, index) -> {
                    String code = row.getString("category_code");
                    LocalDate from = row.getObject("effective_from", LocalDate.class);
                    EffectiveRate rate = from == null ? null : new EffectiveRate(code,
                            Treatment.valueOf(row.getString("treatment")), row.getInt("rate_revision"),
                            row.getBigDecimal("fraction"), from);
                    return new CheckoutRateRow(row.getString("product_id"), code, rate);
                }).list();
    }

    public Optional<String> lockOrder(UUID orderId) {
        return jdbc.sql("SELECT id FROM orders WHERE id=:id FOR UPDATE")
                .param("id", orderId.toString()).query(String.class).optional();
    }

    public Optional<String> findSnapshot(UUID orderId, String phase, boolean lock) {
        return jdbc.sql("SELECT snapshot FROM order_tax_snapshots WHERE order_id=:id AND phase=:phase"
                        + (lock ? " FOR UPDATE" : ""))
                .param("id", orderId.toString()).param("phase", phase).query(String.class).optional();
    }

    public void insertSnapshot(UUID orderId, String phase, LocalDate date, String snapshot) {
        jdbc.sql("""
                INSERT INTO order_tax_snapshots (order_id,phase,tax_date,snapshot)
                VALUES (:id,:phase,:date,:snapshot)
                """).param("id", orderId.toString()).param("phase", phase).param("date", date)
                .param("snapshot", snapshot).update();
    }

    public Map<String, String> findAssignments(List<String> products) {
        Map<String, String> mapped = new HashMap<>();
        jdbc.sql("SELECT product_id, category_code FROM product_tax_categories WHERE product_id IN (:products)")
                .param("products", products)
                .query((row, index) -> Map.entry(row.getString("product_id"), row.getString("category_code")))
                .list().forEach(entry -> mapped.put(entry.getKey(), entry.getValue()));
        return mapped;
    }

    public List<EffectiveRate> findEffectiveRates(List<String> codes, LocalDate date) {
        return jdbc.sql("""
                SELECT c.code,c.treatment,c.rate_revision,r.fraction,r.effective_from
                FROM tax_categories c JOIN tax_rates r ON r.category_code=c.code AND r.revision=c.rate_revision
                WHERE c.code IN (:codes) AND c.active=TRUE AND r.active=TRUE
                  AND r.effective_from<=:date AND (r.effective_until IS NULL OR r.effective_until>:date)
                """).param("codes", codes).param("date", date)
                .query((row, index) -> new EffectiveRate(row.getString("code"),
                        Treatment.valueOf(row.getString("treatment")), row.getInt("rate_revision"),
                        row.getBigDecimal("fraction"), row.getObject("effective_from", LocalDate.class))).list();
    }
}
