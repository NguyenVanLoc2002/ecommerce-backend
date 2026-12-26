package com.locnguyen.ecommerce.common.time;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.time.Instant;

/** Integer UTC epoch microseconds: no JDBC/session/JVM time-zone conversion. */
@Converter
public class UtcEpochMicrosConverter implements AttributeConverter<Instant, Long> {
    @Override
    public Long convertToDatabaseColumn(Instant value) {
        if (value == null) return null;
        return Math.addExact(Math.multiplyExact(value.getEpochSecond(), 1_000_000L), value.getNano() / 1_000);
    }

    @Override
    public Instant convertToEntityAttribute(Long value) {
        if (value == null) return null;
        return Instant.ofEpochSecond(Math.floorDiv(value, 1_000_000L), Math.floorMod(value, 1_000_000L) * 1_000);
    }
}
