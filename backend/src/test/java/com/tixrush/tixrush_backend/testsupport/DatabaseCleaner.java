package com.tixrush.tixrush_backend.testsupport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Empties every table in the test database except Flyway's history, so each integration test starts from a known
 * state while the migrated schema stays in place.
 *
 * <p>Available in every {@link MySqlIntegrationTest}; call {@link #clean()} from a {@code @BeforeEach} method. Tables
 * are discovered from {@code information_schema}, so tables added by later migrations are included automatically.
 * Foreign-key checks are switched off only for this connection and always switched back on. As a second safety net
 * (after {@link TestDatabaseGuard}), it refuses to run unless the current database name ends with {@code _test_db}.
 */
public class DatabaseCleaner {

    static final String FLYWAY_HISTORY_TABLE = "flyway_schema_history";

    private static final String TABLES_TO_CLEAN = """
            SELECT table_name FROM information_schema.tables
            WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE' AND table_name <> ?
            ORDER BY table_name""";

    private final JdbcTemplate jdbcTemplate;

    public DatabaseCleaner(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Truncates all base tables except {@code flyway_schema_history}; returns the names of the truncated tables. */
    public List<String> clean() {
        return jdbcTemplate.execute((ConnectionCallback<List<String>>) this::truncateAll);
    }

    private List<String> truncateAll(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            TestDatabaseGuard.requireTestDatabaseName(currentDatabase(statement));
            List<String> tables = tablesToClean(connection);
            if (tables.isEmpty()) {
                return tables;
            }
            statement.execute("SET FOREIGN_KEY_CHECKS = 0");
            try {
                for (String table : tables) {
                    statement.execute("TRUNCATE TABLE `" + table.replace("`", "``") + "`");
                }
            } finally {
                statement.execute("SET FOREIGN_KEY_CHECKS = 1");
            }
            return tables;
        }
    }

    private static String currentDatabase(Statement statement) throws SQLException {
        try (ResultSet resultSet = statement.executeQuery("SELECT DATABASE()")) {
            return resultSet.next() ? resultSet.getString(1) : null;
        }
    }

    private static List<String> tablesToClean(Connection connection) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(TABLES_TO_CLEAN)) {
            query.setString(1, FLYWAY_HISTORY_TABLE);
            try (ResultSet resultSet = query.executeQuery()) {
                List<String> tables = new ArrayList<>();
                while (resultSet.next()) {
                    tables.add(resultSet.getString(1));
                }
                return tables;
            }
        }
    }
}
