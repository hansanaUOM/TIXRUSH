package com.tixrush.tixrush_backend.catalog.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

/**
 * A point in time as accepted by the catalogue API (T022): an ISO-8601 date-time <b>with</b> a zone offset, e.g.
 * {@code 2027-01-10T10:00:00Z} or {@code 2027-01-10T15:30:00.5+05:30}, within the range the {@code DATETIME(6)} columns
 * can store once converted to UTC ({@value #MIN} to {@value #MAX}).
 *
 * <p>Why a string checked here instead of binding {@code Instant} directly: Jackson would also accept a bare number
 * (epoch seconds) and report a zone-less or otherwise malformed value only as a generic {@code INVALID_REQUEST}
 * without the field name; it would also accept years MySQL cannot store (a database error, i.e. a 500). With this
 * constraint every such value is a {@code 400 VALIDATION_FAILED} naming the field. {@code null} is left to
 * {@code @NotNull}. Convert a valid value with {@link Validator#parse(String)}.
 */
@Documented
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = ApiTimestamp.Validator.class)
public @interface ApiTimestamp {

    String MIN = "1970-01-01T00:00:00Z";
    String MAX = "9999-12-31T23:59:59.999999Z";

    String message() default "must be an ISO-8601 date-time with a time zone offset between " + MIN + " and " + MAX
            + ", e.g. 2027-01-10T10:00:00Z";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<ApiTimestamp, String> {

        /**
         * Converts a value that passed validation to an {@link Instant} (UTC).
         *
         * @throws DateTimeParseException if the value is not a valid date-time with an offset
         */
        public static Instant parse(String value) {
            return OffsetDateTime.parse(value, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant();
        }

        private static final Instant MIN_INSTANT = Instant.parse(MIN);
        private static final Instant MAX_INSTANT = Instant.parse(MAX);

        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            if (value == null) {
                return true;
            }
            try {
                Instant instant = parse(value);
                return !instant.isBefore(MIN_INSTANT) && !instant.isAfter(MAX_INSTANT);
            } catch (DateTimeParseException ex) {
                return false;
            }
        }
    }
}
