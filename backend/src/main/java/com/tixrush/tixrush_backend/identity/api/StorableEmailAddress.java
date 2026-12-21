package com.tixrush.tixrush_backend.identity.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import com.tixrush.tixrush_backend.identity.domain.EmailAddress;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

/**
 * The value, normalised exactly as it will be stored ({@link EmailAddress#of(String)}: strip, lower-case with
 * {@code Locale.ROOT}), fits {@code users.email} ({@value EmailAddress#MAX_LENGTH} characters). Checked on the
 * normalised value rather than with {@code @Size}, because lower-casing can change the length (e.g. {@code İ} becomes
 * two characters). Format is checked separately ({@code @Email}); {@code null}/blank are left to {@code @NotBlank}.
 */
@Documented
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = StorableEmailAddress.Validator.class)
public @interface StorableEmailAddress {

    String message() default "must not be longer than " + EmailAddress.MAX_LENGTH + " characters";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<StorableEmailAddress, String> {

        @Override
        public boolean isValid(String email, ConstraintValidatorContext context) {
            if (email == null || email.isBlank()) {
                return true;
            }
            try {
                EmailAddress.of(email);
                return true;
            } catch (IllegalArgumentException ex) {
                return false;
            }
        }
    }
}
