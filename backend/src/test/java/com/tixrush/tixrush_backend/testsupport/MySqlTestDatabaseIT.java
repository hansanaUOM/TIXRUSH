package com.tixrush.tixrush_backend.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Proves the integration-test setup reaches the MySQL test database and that Flyway has migrated it. */
@MySqlIntegrationTest
class MySqlTestDatabaseIT {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Flyway flyway;

    @Test
    void connectsToTheTestDatabaseNotTheDevelopmentDatabase() {
        String database = jdbcTemplate.queryForObject("SELECT DATABASE()", String.class);

        assertThat(database).endsWith("_test_db").isNotEqualToIgnoringCase("tixrush_db");
    }

    @Test
    void flywayHasAppliedEveryMigration() {
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(flyway.info().current()).isNotNull();

        Boolean baselineSucceeded = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = '1'", Boolean.class);
        assertThat(baselineSucceeded).isTrue();
    }
}
