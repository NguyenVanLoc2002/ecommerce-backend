package com.locnguyen.ecommerce.domains.order.tax.repository;

import com.locnguyen.ecommerce.domains.order.tax.calculator.InclusiveVatCalculator.Treatment;
import com.locnguyen.ecommerce.domains.order.tax.dto.TaxInputs.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class TaxConfigurationRepository {
    private final JdbcClient jdbc;

    public List<Category> findCategories() {
        return jdbc.sql("SELECT * FROM tax_categories ORDER BY code").query(TaxConfigurationRepository::category).list();
    }

    public void insertCategory(CategoryInput input, UUID actor) {
        jdbc.sql("""
                    INSERT INTO tax_categories (code, name, treatment, created_by, updated_by)
                    VALUES (:code, :name, :treatment, :actor, :actor)
                    """)
                    .param("code", input.code())
                    .param("name", input.name().strip())
                    .param("treatment", input.treatment().name())
                    .param("actor", actor.toString())
                    .update();
    }

    public void updateCategory(String code, CategoryUpdate input, UUID actor) {
        jdbc.sql("""
                UPDATE tax_categories SET name=:name,active=:active,
                    updated_by=:actor,updated_at=UTC_TIMESTAMP(6) WHERE code=:code
                """)
                .param("code", code)
                .param("name", input.name().strip())
                .param("active", input.active())
                .param("actor", actor.toString())
                .update();
    }

    public void insertSchedule(String code, int revision, UUID actor) {
        jdbc.sql("INSERT INTO tax_rate_schedules (category_code, revision, created_by) VALUES (:code,:rev,:actor)")
                .param("code", code).param("rev", revision).param("actor", actor.toString()).update();
    }

    public void insertRate(String code, int revision, RateInput rate) {
        jdbc.sql("""
                    INSERT INTO tax_rates (category_code,revision,fraction,effective_from,effective_until,active)
                    VALUES (:code,:rev,:fraction,:start,:end,:active)
                    """)
                    .param("code", code).param("rev", revision).param("fraction", rate.fraction())
                    .param("start", rate.effectiveFrom()).param("end", rate.effectiveUntil()).param("active", rate.active())
                    .update();
    }

    public void publishSchedule(String code, int revision, UUID actor) {
        jdbc.sql("""
                UPDATE tax_categories SET rate_revision=:rev,updated_by=:actor,updated_at=UTC_TIMESTAMP(6)
                WHERE code=:code
                """).param("code", code).param("rev", revision).param("actor", actor.toString()).update();
    }

    public Optional<String> findAssignment(UUID productId) {
        return jdbc.sql("SELECT category_code FROM product_tax_categories WHERE product_id=:id")
                .param("id", productId.toString()).query(String.class).optional();
    }

    public Optional<String> lockActiveProduct(UUID productId) {
        return jdbc.sql("SELECT id FROM products WHERE id=:id AND is_deleted=FALSE FOR UPDATE")
                .param("id", productId.toString()).query(String.class).optional();
    }

    public void deleteAssignment(UUID productId) {
        jdbc.sql("DELETE FROM product_tax_categories WHERE product_id=:id").param("id", productId.toString()).update();
    }

    public void upsertAssignment(UUID productId, String categoryCode) {
        jdbc.sql("""
                    INSERT INTO product_tax_categories (product_id,category_code) VALUES (:id,:code)
                    ON DUPLICATE KEY UPDATE category_code=VALUES(category_code)
                    """).param("id", productId.toString()).param("code", categoryCode).update();
    }

    public List<ConfigAudit> findAudit(String subject, long before) {
        return jdbc.sql("""
                SELECT id,event,actor,details,changed_at FROM tax_configuration_audit
                WHERE subject=:subject AND id < :before ORDER BY id DESC LIMIT 20
                """).param("subject", subject).param("before", before)
                .query((row, index) -> new ConfigAudit(row.getLong("id"), row.getString("event"),
                        row.getString("actor"), row.getString("details"),
                        row.getObject("changed_at", LocalDateTime.class).toInstant(ZoneOffset.UTC).toString()))
                .list();
    }

    public Optional<Category> findCategory(String code, boolean lock) {
        return jdbc.sql("SELECT * FROM tax_categories WHERE code=:code" + (lock ? " FOR UPDATE" : ""))
                .param("code", code).query(TaxConfigurationRepository::category).optional();
    }

    public List<RateInput> findScheduleRates(String code, int revision) {
        return jdbc.sql("""
                SELECT fraction,effective_from,effective_until,active
                FROM tax_rates WHERE category_code=:code AND revision=:rev ORDER BY effective_from
                """).param("code", code).param("rev", revision)
                .query((row, index) -> new RateInput(row.getBigDecimal("fraction"), row.getObject("effective_from", LocalDate.class),
                        row.getObject("effective_until", LocalDate.class), row.getBoolean("active")))
                .list();
    }

    public void insertAudit(String event, String subject, UUID actor, String details) {
        jdbc.sql("""
                    INSERT INTO tax_configuration_audit (event,subject,actor,details,changed_at)
                    VALUES (:event,:subject,:actor,:details,UTC_TIMESTAMP(6))
                    """).param("event", event).param("subject", subject).param("actor", actor.toString())
                    .param("details", details).update();
    }

    private static Category category(ResultSet row, int index) throws SQLException {
        return new Category(row.getString("code"), row.getString("name"),
                Treatment.valueOf(row.getString("treatment")), row.getBoolean("active"), row.getInt("rate_revision"));
    }
}
