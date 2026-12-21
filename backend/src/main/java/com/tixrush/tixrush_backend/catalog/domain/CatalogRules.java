package com.tixrush.tixrush_backend.catalog.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Argument checks shared by the catalog entities. Violations are programming errors that the API layer prevents with
 * its own request validation (same limits), so they are reported as {@link IllegalArgumentException}. Business rules a
 * client can break with well-formed input (e.g. the event schedule) throw a {@code BusinessException} in the entity
 * instead.
 */
final class CatalogRules {

    private CatalogRules() {
    }

    /** Truncates to microseconds, the precision of the {@code DATETIME(6)} columns, so memory equals storage. */
    static Instant toStoredPrecision(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    static <T> T requireNonNull(T value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        return value;
    }

    static String requireText(String value, String name, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        if (value.length() > maxLength) {
            throw new IllegalArgumentException(name + " must not be longer than " + maxLength + " characters");
        }
        return value;
    }

    static int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
