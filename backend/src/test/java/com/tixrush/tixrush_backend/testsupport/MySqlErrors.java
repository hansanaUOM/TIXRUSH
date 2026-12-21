package com.tixrush.tixrush_backend.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.springframework.dao.DataAccessException;

/**
 * Assertions that a statement was rejected by MySQL itself, identified by MySQL error code and constraint name in the
 * exception chain, independently of how Spring or Hibernate translated the exception (added in T021; the identity
 * tests of T013 keep their own copy).
 *
 * <p>Why the code and not the exception type: Spring's JDBC translation maps a duplicate key (1062) and a foreign-key
 * failure (1452/1451) to {@code DataIntegrityViolationException}, but a CHECK violation (3819, SQLState {@code HY000})
 * is not classified as a data-integrity error; {@code JdbcTemplate} throws {@code UncategorizedSQLException}.
 */
public final class MySqlErrors {

    /** Duplicate entry for a unique key. */
    public static final int ER_DUP_ENTRY = 1062;

    /** Cannot delete or update a parent row: a foreign key constraint fails. */
    public static final int ER_ROW_IS_REFERENCED_2 = 1451;

    /** Cannot add or update a child row: a foreign key constraint fails. */
    public static final int ER_NO_REFERENCED_ROW_2 = 1452;

    /** CHECK constraint violated. */
    public static final int ER_CHECK_CONSTRAINT_VIOLATED = 3819;

    private MySqlErrors() {
    }

    /** Asserts that the statement fails with a violation of the named CHECK constraint. */
    public static void assertRejectedByCheck(ThrowingCallable statement, String constraintName) {
        assertRejected(statement, ER_CHECK_CONSTRAINT_VIOLATED, constraintName);
    }

    /** Asserts that the statement fails with a {@link DataAccessException} caused by the given MySQL error. */
    public static void assertRejected(ThrowingCallable statement, int errorCode, String constraintName) {
        assertThatThrownBy(statement)
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> assertMySqlError(ex, errorCode, constraintName));
    }

    /** Asserts that the deepest SQLException in the chain has the error code and names the constraint. */
    public static void assertMySqlError(Throwable thrown, int expectedErrorCode, String constraintName) {
        SQLException sqlException = null;
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql) {
                sqlException = sql;
            }
        }
        if (sqlException == null) {
            throw new AssertionError("Expected a SQLException in the cause chain of " + thrown, thrown);
        }
        assertThat(sqlException.getErrorCode()).as("MySQL error code").isEqualTo(expectedErrorCode);
        assertThat(sqlException.getMessage()).contains(constraintName);
    }
}
