package com.portfolio.assetops.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Typed application settings bound from the {@code assetops.*} namespace.
 *
 * @param businessTimezone zone used to decide the current business date (overdue rules, due dates).
 *                         Timestamps are always stored in UTC regardless of this value.
 * @param demo             settings for the optional {@code demo} profile seed data.
 * @param maintenance      preventive work order generation.
 */
@Validated
@ConfigurationProperties(prefix = "assetops")
public record AssetOpsProperties(
        @NotNull @DefaultValue("Asia/Kuching") ZoneId businessTimezone,
        @DefaultValue Demo demo,
        @DefaultValue Maintenance maintenance) {

    /**
     * @param password password applied to every seeded demo account; supplied via the
     *                 {@code DEMO_USER_PASSWORD} environment variable, never committed.
     */
    public record Demo(String password) {
    }

    /**
     * @param horizonDays          generate occurrences due up to this many days after the business date,
     *                             so technicians see preventive work before it is due
     * @param maxOccurrencesPerRun catch-up limit: at most this many occurrences per plan per run; the next
     *                             run continues where this one stopped
     * @param schedulerEnabled     run the daily generation job in this instance
     * @param cron                 when the daily job runs, in the business timezone
     */
    public record Maintenance(
            @DefaultValue("7") @Min(0) @Max(365) int horizonDays,
            @DefaultValue("12") @Min(1) @Max(1000) int maxOccurrencesPerRun,
            @DefaultValue("true") boolean schedulerEnabled,
            @DefaultValue("0 15 0 * * *") String cron) {

        /** The documented defaults, for code that builds properties by hand (unit tests). */
        public static Maintenance defaults() {
            return new Maintenance(7, 12, true, "0 15 0 * * *");
        }
    }
}
