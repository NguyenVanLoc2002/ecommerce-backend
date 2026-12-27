package com.locnguyen.ecommerce.common.time;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class UtcEpochMicrosConverterTest {
    private final UtcEpochMicrosConverter converter = new UtcEpochMicrosConverter();

    @Test
    void nullSignedRoundtripAndMicrosecondTruncation() {
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
        assertThat(converter.convertToEntityAttribute(null)).isNull();
        assertThat(converter.convertToDatabaseColumn(Instant.parse("1969-12-31T23:59:59.999999999Z"))).isEqualTo(-1L);
        assertThat(converter.convertToEntityAttribute(-1L)).isEqualTo(Instant.parse("1969-12-31T23:59:59.999999Z"));
        Instant value=Instant.parse("2026-12-25T16:59:59.999999999Z");
        assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(value)))
                .isEqualTo(value.truncatedTo(ChronoUnit.MICROS));
        assertThat(converter.convertToDatabaseColumn(OffsetDateTime.parse("2026-12-25T17:00:00.000001Z").toInstant()))
                .isEqualTo(converter.convertToDatabaseColumn(OffsetDateTime.parse("2026-12-26T00:00:00.000001+07:00").toInstant()))
                .isEqualTo(converter.convertToDatabaseColumn(OffsetDateTime.parse("2026-12-25T12:00:00.000001-05:00").toInstant()));
    }
}
