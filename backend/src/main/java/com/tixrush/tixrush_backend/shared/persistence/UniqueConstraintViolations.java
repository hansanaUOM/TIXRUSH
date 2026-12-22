package com.tixrush.tixrush_backend.shared.persistence;

import java.sql.SQLException;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Recognises whether a database integrity failure was a violation of one <b>named</b> unique key, so a module can turn
 * exactly that expected conflict (e.g. a duplicate ticket-category name) into a business outcome and leave every other
 * integrity failure (another unique key, the primary key, a foreign key, NOT NULL, ...) to the generic error handling.
 * Added in T023; the same detection as {@code identity.infrastructure.UserConstraintViolations} (T015), with the
 * constraint name as a parameter so later catalogue tasks (e.g. sale products, T024) can reuse it.
 *
 * <p>Observed structure (MySQL 8.4, Hibernate 7, Spring Data JPA): a duplicate on insert/update flush surfaces as
 * Spring's {@link DataIntegrityViolationException} caused by Hibernate's {@link ConstraintViolationException} with
 * {@code kind = UNIQUE} and a table-qualified constraint name (e.g. {@code ticket_categories.uk_...}), caused by MySQL
 * error 1062 {@code Duplicate entry '...' for key '<table>.<constraint>'}. Every unique key reports error 1062, so the
 * error code alone is not enough: the constraint name is compared. Plain JDBC paths (no Hibernate) fall back to the
 * MySQL error code and message.
 */
public final class UniqueConstraintViolations {

    private static final int MYSQL_DUPLICATE_ENTRY = 1062;

    private UniqueConstraintViolations() {
    }

    /** Whether {@code exception} was caused by a violation of the unique key {@code constraintName}, and nothing else. */
    public static boolean isViolationOf(DataIntegrityViolationException exception, String constraintName) {
        Objects.requireNonNull(constraintName, "constraintName");
        String expected = constraintName.toLowerCase(Locale.ROOT);
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation && violation.getConstraintName() != null) {
                return violation.getKind() == ConstraintViolationException.ConstraintKind.UNIQUE
                        && expected.equals(unqualified(violation.getConstraintName()));
            }
            if (cause instanceof SQLException sql && sql.getErrorCode() == MYSQL_DUPLICATE_ENTRY) {
                Pattern key = Pattern.compile("for key '(?:[^'.]+\\.)?" + Pattern.quote(constraintName) + "'",
                        Pattern.CASE_INSENSITIVE);
                return sql.getMessage() != null && key.matcher(sql.getMessage()).find();
            }
        }
        return false;
    }

    /** {@code "table.uk_name"} → {@code "uk_name"}, lower-case (MySQL constraint names are not case-sensitive). */
    private static String unqualified(String constraintName) {
        int dot = constraintName.lastIndexOf('.');
        return constraintName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
