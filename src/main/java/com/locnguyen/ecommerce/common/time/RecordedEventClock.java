package com.locnguyen.ecommerce.common.time;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Component;

/** Clock for new, canonical recorded events only. Legacy wall-clock fields keep their existing semantics. */
@Component
public class RecordedEventClock {
    private final Clock clock = Clock.systemUTC();

    public Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
