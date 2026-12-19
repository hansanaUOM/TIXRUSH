package com.tixrush.tixrush_backend.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Verifies {@link DatabaseCleaner} against real MySQL. No business tables exist yet, so the test creates two
 * throwaway tables linked by a foreign key, and drops them afterwards.
 */
@MySqlIntegrationTest
class DatabaseCleanerIT {

    private static final String PARENT = "zz_cleaner_probe_parent";
    private static final String CHILD = "zz_cleaner_probe_child";

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void createProbeTables() {
        dropProbeTables();
        jdbcTemplate.execute("CREATE TABLE " + PARENT + " (id BIGINT PRIMARY KEY) ENGINE=InnoDB");
        jdbcTemplate.execute("CREATE TABLE " + CHILD + " (id BIGINT PRIMARY KEY, parent_id BIGINT NOT NULL,"
                + " CONSTRAINT fk_zz_cleaner_probe FOREIGN KEY (parent_id) REFERENCES " + PARENT + " (id))"
                + " ENGINE=InnoDB");
        jdbcTemplate.update("INSERT INTO " + PARENT + " (id) VALUES (1), (2)");
        jdbcTemplate.update("INSERT INTO " + CHILD + " (id, parent_id) VALUES (10, 1), (11, 2)");
    }

    @AfterEach
    void dropProbeTables() {
        jdbcTemplate.execute("DROP TABLE IF EXISTS " + CHILD + ", " + PARENT);
    }

    @Test
    void emptiesTablesLinkedByForeignKeysButKeepsFlywayHistory() {
        Integer historyRowsBefore = count(DatabaseCleaner.FLYWAY_HISTORY_TABLE);

        assertThat(databaseCleaner.clean()).contains(PARENT, CHILD)
                .doesNotContain(DatabaseCleaner.FLYWAY_HISTORY_TABLE);

        assertThat(count(PARENT)).isZero();
        assertThat(count(CHILD)).isZero();
        assertThat(count(DatabaseCleaner.FLYWAY_HISTORY_TABLE)).isEqualTo(historyRowsBefore).isPositive();
    }

    @Test
    void restoresForeignKeyChecksAfterCleaning() {
        databaseCleaner.clean();

        // Run several times so that pooled connections are likely reused; each must have checks enabled.
        for (int i = 0; i < 5; i++) {
            assertThat(jdbcTemplate.queryForObject("SELECT @@SESSION.foreign_key_checks", Integer.class))
                    .isEqualTo(1);
        }
    }

    private Integer count(String table) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }
}
