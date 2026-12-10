package com.portfolio.assetops.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.portfolio.assetops.config.AssetOpsProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** Asia/Kuching is UTC+8 with no DST, so local midnight is 16:00 UTC on the previous day. */
class BusinessCalendarTest {

    private static BusinessCalendar at(String utcInstant) {
        Clock clock = Clock.fixed(Instant.parse(utcInstant), ZoneOffset.UTC);
        return new BusinessCalendar(clock, new AssetOpsProperties(ZoneId.of("Asia/Kuching"),
                new AssetOpsProperties.Demo(null),
                AssetOpsProperties.Maintenance.defaults()));
    }

    @Test
    void oneSecondBeforeLocalMidnightIsStillTheSameBusinessDay() {
        assertThat(at("2026-12-10T15:59:59Z").today()).isEqualTo(LocalDate.of(2026, 12, 10));
    }

    @Test
    void localMidnightStartsTheNextBusinessDayWhileUtcIsStillOnThePreviousDate() {
        assertThat(at("2026-12-10T16:00:00Z").today()).isEqualTo(LocalDate.of(2026, 12, 11));
    }
}
