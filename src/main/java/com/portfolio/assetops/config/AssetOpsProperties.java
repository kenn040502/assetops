package com.portfolio.assetops.config;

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
 */
@Validated
@ConfigurationProperties(prefix = "assetops")
public record AssetOpsProperties(
        @NotNull @DefaultValue("Asia/Kuching") ZoneId businessTimezone,
        @DefaultValue Demo demo) {

    /**
     * @param password password applied to every seeded demo account; supplied via the
     *                 {@code DEMO_USER_PASSWORD} environment variable, never committed.
     */
    public record Demo(String password) {
    }
}
