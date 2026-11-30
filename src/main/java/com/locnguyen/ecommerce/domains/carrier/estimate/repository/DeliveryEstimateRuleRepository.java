package com.locnguyen.ecommerce.domains.carrier.estimate.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.domains.carrier.estimate.dto.DeliveryEstimateModels.*;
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
public class DeliveryEstimateRuleRepository {
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public List<Rule> findPage(UUID carrierId, int limit, long offset) {
        return jdbc.sql("""
                SELECT * FROM delivery_estimate_rules WHERE carrier_id=:carrier
                ORDER BY warehouse_id, service_code, province_code, ward_code, priority, effective_from DESC, id
                LIMIT :limit OFFSET :offset
                """).param("carrier", carrierId.toString()).param("limit", limit)
                .param("offset", offset).query(this::readRow).list();
    }

    public void insert(UUID id, Route route, Terms terms) {
        var insert = jdbc.sql("""
                INSERT INTO delivery_estimate_rules
                (id, carrier_id, service_code, warehouse_id, province_code, ward_code,
                  calendar_id, min_business_days, max_business_days, priority, effective_from,
                  effective_until, active, guaranteed, coverage_reference)
                VALUES (:id,:carrier,:service,:warehouse,:province,:ward,:calendar,:minimum,:maximum,
                  :priority,:start,:end,:active,:guaranteed,:coverage)
                """).param("id", id.toString());
        bindTerms(bindRoute(insert, route), terms).update();
    }

    public int update(UUID id, long revision, Terms terms) {
        var update = jdbc.sql("""
                UPDATE delivery_estimate_rules
                SET revision=revision+1, calendar_id=:calendar, min_business_days=:minimum, max_business_days=:maximum,
                    priority=:priority, effective_from=:start, effective_until=:end, active=:active,
                    guaranteed=:guaranteed, coverage_reference=:coverage
                WHERE id=:id AND revision=:revision
                """).param("id", id.toString()).param("revision", revision);
        return bindTerms(update, terms).update();
    }

    public List<Change> findHistory(UUID id, int limit, long offset) {
        return jdbc.sql("""
                SELECT revision, changed_by, changed_at, snapshot FROM delivery_estimate_rule_revisions
                WHERE rule_id=:id ORDER BY revision DESC LIMIT :limit OFFSET :offset
                """).param("id", id.toString()).param("limit", limit).param("offset", offset)
                .query((row, index) -> new Change(row.getLong("revision"), uuid(row, "changed_by"),
                        row.getObject("changed_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), decode(row.getString("snapshot")))).list();
    }

    public List<CalendarOption> findActiveTransportCalendars() {
        return jdbc.sql("SELECT id, name FROM shipping_calendars WHERE active=TRUE AND purpose='CARRIER_TRANSPORT' ORDER BY name, id")
                .query((row, index) -> new CalendarOption(uuid(row, "id"), row.getString("name"))).list();
    }

    public Optional<Estimate> findMatchingRule(Route destination, LocalDate date) {
        return bindRoute(jdbc.sql("""
                SELECT rule.id, rule.revision, rule.calendar_id, cal.revision AS calendar_revision,
                       rule.min_business_days, rule.max_business_days, rule.guaranteed
                FROM delivery_estimate_rules rule
                JOIN shipping_calendars cal ON cal.id=rule.calendar_id AND cal.active=TRUE AND cal.purpose='CARRIER_TRANSPORT'
                JOIN carriers carrier ON carrier.id=rule.carrier_id AND carrier.status='ACTIVE'
                JOIN warehouses warehouse ON warehouse.id=rule.warehouse_id AND warehouse.status='ACTIVE' AND warehouse.is_deleted=FALSE
                JOIN store_carrier_configs config ON config.carrier_id=rule.carrier_id AND config.enabled=TRUE
                       AND BINARY config.default_service_code=BINARY rule.service_code
                       AND (config.default_pickup_warehouse_id IS NULL OR config.default_pickup_warehouse_id=rule.warehouse_id)
                WHERE rule.carrier_id=:carrier AND rule.warehouse_id=:warehouse AND rule.service_code=:service
                  AND rule.province_code=:province AND rule.active=TRUE
                  AND (rule.ward_code=:ward OR rule.ward_code IS NULL)
                  AND rule.effective_from<=:date AND (rule.effective_until IS NULL OR rule.effective_until>:date)
                ORDER BY (rule.ward_code IS NULL), rule.priority, rule.id LIMIT 1
                """), destination).param("date", date)
                .query((row, index) -> new Estimate(uuid(row, "id"), row.getLong("revision"), uuid(row, "calendar_id"),
                        row.getLong("calendar_revision"), row.getInt("min_business_days"), row.getInt("max_business_days"),
                        row.getBoolean("guaranteed"), "POLICY", "CARRIER_HANDOVER")).optional();
    }

    public Optional<String> lockCarrier(UUID id) {
        return jdbc.sql("SELECT id FROM carriers WHERE id=:id FOR UPDATE")
                .param("id", id.toString()).query(String.class).optional();
    }

    public Optional<String> findActiveWarehouse(UUID warehouseId) {
        return jdbc.sql("SELECT id FROM warehouses WHERE id=:id AND status='ACTIVE' AND is_deleted=FALSE")
                    .param("id", warehouseId.toString()).query(String.class).optional();
    }

    public Optional<String> findTransportCalendar(UUID calendarId, boolean draft) {
        return jdbc.sql("""
                SELECT id FROM shipping_calendars WHERE id=:id AND purpose='CARRIER_TRANSPORT'
                  AND (:draft=TRUE OR active=TRUE)
                """).param("id", calendarId.toString()).param("draft", draft)
                .query(String.class).optional();
    }

    public Optional<String> findEnabledCarrierConfig(Route route) {
        return jdbc.sql("""
                SELECT config.id FROM store_carrier_configs config
                JOIN carriers carrier ON carrier.id=config.carrier_id AND carrier.status='ACTIVE'
                WHERE config.carrier_id=:carrier AND config.enabled=TRUE AND BINARY config.default_service_code=BINARY :service
                  AND (config.default_pickup_warehouse_id IS NULL OR config.default_pickup_warehouse_id=:warehouse)
                """).param("carrier", route.carrierId().toString()).param("service", route.serviceCode())
                .param("warehouse", route.warehouseId().toString()).query(String.class).optional();
    }

    public Optional<String> findOverlappingRuleForUpdate(UUID id, Route route, Terms terms) {
        return bindRoute(jdbc.sql("""
                SELECT id FROM delivery_estimate_rules
                WHERE id<>:id AND active=TRUE AND carrier_id=:carrier AND warehouse_id=:warehouse AND service_code=:service
                  AND province_code=:province AND ward_code <=> :ward AND priority=:priority
                  AND (effective_until IS NULL OR effective_until>:start) AND (:end IS NULL OR effective_from<:end)
                LIMIT 1 FOR UPDATE
                """), route).param("id", id.toString()).param("priority", terms.priority())
                .param("start", terms.effectiveFrom()).param("end", terms.effectiveUntil()).query(String.class).optional();
    }

    public void insertRevision(Rule rule, UUID actor) {
        try {
            jdbc.sql("""
                    INSERT INTO delivery_estimate_rule_revisions (rule_id,revision,changed_by,changed_at,snapshot)
                    VALUES (:id,:revision,:actor,UTC_TIMESTAMP(6),:snapshot)
                    """).param("id", rule.id().toString()).param("revision", rule.revision())
                    .param("actor", actor.toString()).param("snapshot", json.writeValueAsString(rule)).update();
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not serialize delivery estimate rule", ex);
        }
    }

    public Optional<Rule> find(UUID id) {
        return jdbc.sql("SELECT * FROM delivery_estimate_rules WHERE id=:id").param("id", id.toString())
                .query(this::readRow).optional();
    }

    private Rule readRow(ResultSet row, int index) throws SQLException {
        Route route = new Route(uuid(row, "carrier_id"), row.getString("service_code"), uuid(row, "warehouse_id"),
                row.getString("province_code"), row.getString("ward_code"));
        Terms terms = new Terms(uuid(row, "calendar_id"), row.getInt("min_business_days"), row.getInt("max_business_days"),
                row.getInt("priority"), row.getObject("effective_from", LocalDate.class), row.getObject("effective_until", LocalDate.class),
                row.getBoolean("active"), row.getBoolean("guaranteed"), row.getString("coverage_reference"));
        return new Rule(uuid(row, "id"), row.getLong("revision"), route, terms);
    }

    private Rule decode(String snapshot) {
        try {
            return json.readValue(snapshot, Rule.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not deserialize delivery estimate rule", ex);
        }
    }

    private static UUID uuid(ResultSet row, String column) throws SQLException {
        return UUID.fromString(row.getString(column));
    }

    private static JdbcClient.StatementSpec bindRoute(JdbcClient.StatementSpec statement, Route route) {
        return statement.param("carrier", route.carrierId().toString()).param("service", route.serviceCode())
                .param("warehouse", route.warehouseId().toString()).param("province", route.provinceCode())
                .param("ward", route.wardCode());
    }

    private static JdbcClient.StatementSpec bindTerms(JdbcClient.StatementSpec statement, Terms terms) {
        return statement.param("calendar", terms.calendarId().toString())
                .param("minimum", terms.minBusinessDays()).param("maximum", terms.maxBusinessDays())
                .param("priority", terms.priority()).param("start", terms.effectiveFrom()).param("end", terms.effectiveUntil())
                .param("active", terms.active()).param("guaranteed", terms.guaranteed())
                .param("coverage", terms.coverageReference() == null ? null : terms.coverageReference().strip());
    }
}
