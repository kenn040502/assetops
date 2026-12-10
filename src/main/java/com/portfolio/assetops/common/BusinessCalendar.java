package com.portfolio.assetops.common;

import com.portfolio.assetops.config.AssetOpsProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.springframework.stereotype.Component;

/**
 * Translates between stored UTC instants and the configured business timezone
 * (Asia/Kuching by default). Business-date rules such as "overdue" must use
 * {@link #today()} rather than {@code LocalDate.now()}, which would depend on the
 * JVM default zone.
 */
@Component
public class BusinessCalendar {

    private final Clock clock;
    private final ZoneId zone;

    public BusinessCalendar(Clock clock, AssetOpsProperties properties) {
        this.clock = clock;
        this.zone = properties.businessTimezone();
    }

    public ZoneId zone() {
        return zone;
    }

    public Instant now() {
        return clock.instant();
    }

    /** The current calendar date in the business timezone. */
    public LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), zone);
    }

    /** Converts a stored UTC instant to business-local date-time for display. */
    public ZonedDateTime toBusinessTime(Instant instant) {
        return instant == null ? null : instant.atZone(zone);
    }
}
