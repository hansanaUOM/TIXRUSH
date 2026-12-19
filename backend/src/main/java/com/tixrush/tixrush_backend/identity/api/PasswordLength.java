package com.tixrush.tixrush_backend.identity.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;

import com.tixrush.tixrush_backend.shared.security.PasswordEncoderConfiguration;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

/**
 * Password length rule for new passwords: at least {@value #MIN_CHARACTERS} characters (Unicode code points, so an
 * emoji counts once) and at most {@value PasswordEncoderConfiguration#MAX_PASSWORD_BYTES} <b>bytes</b> when encoded as
 * UTF-8, the input limit of BCrypt.
 *
 * <p>The byte check is what makes long non-ASCII passwords safe: 40 characters of {@code é} are only 40 characters but
 * 80 bytes, which BCrypt would reject. Passwords are never trimmed or truncated. {@code null} is accepted here; combine
 * with {@code @NotBlank}. The bytes are counted exactly as BCrypt converts the password ({@code String.getBytes(UTF_8)}).
 */
@Documented
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = PasswordLength.Validator.class)
public @interface PasswordLength {

    int MIN_CHARACTERS = 8;

    String TOO_SHORT = "must be at least " + MIN_CHARACTERS + " characters";
    String TOO_LONG = "must not be longer than " + PasswordEncoderConfiguration.MAX_PASSWORD_BYTES
            + " bytes (UTF-8); non-ASCII characters count as 2 to 4 bytes";

    String message() default TOO_LONG;

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<PasswordLength, String> {

        @Override
        public boolean isValid(String password, ConstraintValidatorContext context) {
            if (password == null) {
                return true;
            }
            String violation = null;
            if (password.codePointCount(0, password.length()) < MIN_CHARACTERS) {
                violation = TOO_SHORT;
            } else if (password.getBytes(StandardCharsets.UTF_8).length > PasswordEncoderConfiguration.MAX_PASSWORD_BYTES) {
                violation = TOO_LONG;
            }
            if (violation == null) {
                return true;
            }
            context.disableDefaultConstraintViolation();
            context.buildConstraintViolationWithTemplate(violation).addConstraintViolation();
            return false;
        }
    }
}
