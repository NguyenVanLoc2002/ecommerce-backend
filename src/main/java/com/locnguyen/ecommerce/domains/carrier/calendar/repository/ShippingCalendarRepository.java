package com.locnguyen.ecommerce.domains.carrier.calendar.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.domains.carrier.calendar.model.ShippingCalendar;
import com.locnguyen.ecommerce.domains.carrier.calendar.model.ShippingCalendarModels.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ShippingCalendarRepository {
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public List<Summary> findPage(int limit, long offset) {
        return jdbc.sql("""
                SELECT id, revision, name, purpose, active FROM shipping_calendars
                ORDER BY name, id LIMIT :limit OFFSET :offset
                """).param("offset", offset).param("limit", limit)
                .query((row, index) -> new Summary(UUID.fromString(row.getString("id")), row.getLong("revision"),
                        row.getString("name"), Purpose.valueOf(row.getString("purpose")), row.getBoolean("active")))
                .list();
    }

    public void insert(UUID id, Input input, ShippingCalendar validated) {
        var insert = jdbc.sql("""
                INSERT INTO shipping_calendars
                    (id, name, purpose, workday_mask, opens_at, closes_at, cutoff_at, holidays, active)
                VALUES (:id,:name,:purpose,:days,:opens,:closes,:cutoff,:holidays,:active)
                """).param("id", id.toString()).param("purpose", input.purpose().name());
        bind(insert, input, validated).update();
    }

    public int update(UUID id, long revision, Input calendar, ShippingCalendar validated) {
        var edit = jdbc.sql("""
                UPDATE shipping_calendars SET revision = revision + 1, name = :name,
                    workday_mask = :days, opens_at = :opens, closes_at = :closes,
                    cutoff_at = :cutoff, holidays = :holidays, active = :active
                WHERE id = :id AND revision = :revision AND purpose = :purpose
                """).param("id", id.toString()).param("revision", revision)
                .param("purpose", calendar.purpose().name());
        return bind(edit, calendar, validated).update();
    }

    public List<Change> findHistory(UUID id, int limit, long offset) {
        return jdbc.sql("""
                SELECT revision, changed_by, changed_at, snapshot FROM shipping_calendar_revisions
                WHERE calendar_id = :id ORDER BY revision DESC LIMIT :limit OFFSET :offset
                """).param("id", id.toString()).param("limit", limit).param("offset", offset)
                .query((row, index) -> new Change(row.getLong("revision"), UUID.fromString(row.getString("changed_by")),
                        row.getObject("changed_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                        decode(row.getString("snapshot"), new TypeReference<Input>() {})))
                .list();
    }

    public void insertRevision(Calendar calendar, UUID actor) {
        jdbc.sql("""
                INSERT INTO shipping_calendar_revisions (calendar_id, revision, changed_by, changed_at, snapshot)
                VALUES (:id,:revision,:actor,UTC_TIMESTAMP(6),:snapshot)
                """).param("id", calendar.id().toString()).param("revision", calendar.revision())
                .param("actor", actor.toString()).param("snapshot", encode(calendar.calendar())).update();
    }

    public Optional<Calendar> find(UUID id) {
        return jdbc.sql("SELECT * FROM shipping_calendars WHERE id = :id").param("id", id.toString())
                .query(this::readRow).optional();
    }

    private JdbcClient.StatementSpec bind(JdbcClient.StatementSpec request, Input input, ShippingCalendar calendar) {
        int days = 0;
        for (DayOfWeek day : calendar.workdays()) {
            days |= 1 << (day.getValue() - 1);
        }
        return request.param("name", input.name().strip()).param("days", days)
                .param("opens", calendar.opensAt()).param("closes", calendar.closesAt())
                .param("cutoff", calendar.cutoffAt()).param("holidays", encode(input.holidays()))
                .param("active", input.active());
    }

    private Calendar readRow(ResultSet row, int index) throws SQLException {
        var days = EnumSet.noneOf(DayOfWeek.class);
        int mask = row.getInt("workday_mask");
        for (DayOfWeek day : DayOfWeek.values()) {
            if ((mask & (1 << (day.getValue() - 1))) != 0) {
                days.add(day);
            }
        }
        Input input = new Input(row.getString("name"), Purpose.valueOf(row.getString("purpose")), days,
                row.getObject("opens_at", LocalTime.class), row.getObject("closes_at", LocalTime.class),
                row.getObject("cutoff_at", LocalTime.class), decode(row.getString("holidays"), new TypeReference<List<Holiday>>() {}),
                row.getBoolean("active"));
        return new Calendar(UUID.fromString(row.getString("id")), row.getLong("revision"), input,
                ShippingCalendar.ZONE.getId());
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not serialize shipping calendar", ex);
        }
    }

    private <T> T decode(String value, TypeReference<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not read shipping calendar", ex);
        }
    }
}
