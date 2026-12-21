package com.tixrush.tixrush_backend.identity.infrastructure;

import java.sql.SQLException;
import java.util.Locale;
import java.util.regex.Pattern;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Recognises which {@code users} constraint a database integrity failure violated, so the application layer can turn
 * exactly the expected ones into business outcomes and leave every other failure to the generic error handling.
 *
 * <p>Observed structure (MySQL 8.4, Hibernate 7.4, Spring Data JPA; T015): a duplicate email on insert/flush surfaces as
 * Spring's {@link DataIntegrityViolationException} caused by Hibernate's {@link ConstraintViolationException} with
 * {@code kind = UNIQUE} and {@code constraintName = "users.uk_users_email"} (table-qualified), caused by MySQL error
 * 1062 {@code Duplicate entry '...' for key 'users.uk_users_email'}. A duplicate on another key (e.g. the primary key)
 * is also error 1062, so the error code alone is <em>not</em> enough: the constraint name is checked.
 */
public final class UserConstraintViolations {

    /** Unique key on {@code users.email} ({@code V2__create_users.sql}). */
    public static final String EMAIL_UNIQUE_CONSTRAINT = "uk_users_email";

    private static final int MYSQL_DUPLICATE_ENTRY = 1062;

    /** Fallback for paths without Hibernate (plain JDBC): MySQL's message names the key, optionally table-qualified. */
    private static final Pattern MYSQL_DUPLICATE_EMAIL_KEY =
            Pattern.compile("for key '(?:[^'.]+\\.)?" + EMAIL_UNIQUE_CONSTRAINT + "'", Pattern.CASE_INSENSITIVE);

    private UserConstraintViolations() {
    }

    /** Whether {@code exception} was caused by a violation of {@value #EMAIL_UNIQUE_CONSTRAINT}, and nothing else. */
    public static boolean isDuplicateEmail(DataIntegrityViolationException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation && violation.getConstraintName() != null) {
                return violation.getKind() == ConstraintViolationException.ConstraintKind.UNIQUE
                        && EMAIL_UNIQUE_CONSTRAINT.equals(unqualified(violation.getConstraintName()));
            }
            if (cause instanceof SQLException sql && sql.getErrorCode() == MYSQL_DUPLICATE_ENTRY) {
                return sql.getMessage() != null && MYSQL_DUPLICATE_EMAIL_KEY.matcher(sql.getMessage()).find();
            }
        }
        return false;
    }

    /** {@code "users.uk_users_email"} → {@code "uk_users_email"} (lower-case; MySQL constraint names are not case-sensitive). */
    private static String unqualified(String constraintName) {
        int dot = constraintName.lastIndexOf('.');
        return constraintName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
