package com.portfolio.assetops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** The schema is created from an empty MySQL instance purely by Flyway migrations. */
class FlywayMigrationIT extends IntegrationTestSupport {

    @Autowired
    Flyway flyway;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void allMigrationsApplySuccessfullyToCleanDatabase() {
        MigrationInfo[] applied = flyway.info().applied();
        assertThat(applied).isNotEmpty();
        assertThat(applied).allSatisfy(m -> assertThat(m.getState()).isEqualTo(MigrationState.SUCCESS));
        assertThat(flyway.info().pending()).isEmpty();
    }

    @Test
    void databaseRejectsDuplicateEmailsAndUnknownRoles() {
        String insert = "INSERT INTO users (email, password_hash, display_name, role, enabled, created_at, updated_at) "
                + "VALUES (?, 'x', 'Dup', ?, TRUE, ?, ?)";
        Instant now = Instant.now();
        jdbc.update(insert, "dup-check@it.assetops.test", "TECHNICIAN", now, now);

        assertThatThrownBy(() -> jdbc.update(insert, "dup-check@it.assetops.test", "TECHNICIAN", now, now))
                .isInstanceOf(DataIntegrityViolationException.class);
        // MySQL reports CHECK violations as error 3819, which Spring leaves uncategorized.
        assertThatThrownBy(() -> jdbc.update(insert, "bad-role@it.assetops.test", "SUPERUSER", now, now))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_users_role");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = 'dup-check@it.assetops.test'",
                Integer.class)).isEqualTo(1);
    }
}
