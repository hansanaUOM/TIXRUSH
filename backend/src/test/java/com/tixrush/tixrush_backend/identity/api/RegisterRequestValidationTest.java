package com.tixrush.tixrush_backend.identity.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Bean Validation rules of {@link RegisterRequest} with the real Hibernate Validator (no Spring context), focused on
 * boundaries: password characters vs UTF-8 bytes, email length after normalisation, display name length.
 */
class RegisterRequestValidationTest {

    private static final String EMAIL = "alice@example.com";
    private static final String PASSWORD = "test-only-pw";
    private static final String NAME = "Alice";

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    /** field → message of each violation (at most one per field in these cases). */
    private static Map<String, String> violations(RegisterRequest request) {
        Set<ConstraintViolation<RegisterRequest>> result = validator.validate(request);
        Map<String, String> byField = new TreeMap<>();
        result.forEach(v -> byField.merge(v.getPropertyPath().toString(), v.getMessage(), (a, b) -> a + " | " + b));
        return byField;
    }

    private static int utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }

    @Test
    void validRequestHasNoViolations() {
        assertThat(violations(new RegisterRequest(EMAIL, PASSWORD, NAME))).isEmpty();
    }

    // --- password ----------------------------------------------------------------------------------------------------

    @Test
    void passwordMinimumIsEightCharacters() {
        assertThat(violations(new RegisterRequest(EMAIL, "1234567", NAME)))
                .containsEntry("password", PasswordLength.TOO_SHORT);
        assertThat(violations(new RegisterRequest(EMAIL, "12345678", NAME))).isEmpty();
    }

    @Test
    void passwordMinimumCountsCharactersNotUtf16Units() {
        String sevenEmoji = "😀".repeat(7); // 7 characters, 14 UTF-16 units, 28 bytes
        assertThat(sevenEmoji).hasSize(14);
        assertThat(violations(new RegisterRequest(EMAIL, sevenEmoji, NAME)))
                .containsEntry("password", PasswordLength.TOO_SHORT);
        assertThat(violations(new RegisterRequest(EMAIL, "😀".repeat(8), NAME))).isEmpty();
    }

    @Test
    void asciiPasswordMaximumIs72() {
        assertThat(violations(new RegisterRequest(EMAIL, "p".repeat(72), NAME))).isEmpty();
        assertThat(violations(new RegisterRequest(EMAIL, "p".repeat(73), NAME)))
                .containsEntry("password", PasswordLength.TOO_LONG);
    }

    @Test
    void multiBytePasswordIsLimitedByUtf8BytesNotCharacters() {
        String exactly72Bytes = "é".repeat(36);
        String over72Bytes = "é".repeat(37); // only 37 characters, but 74 bytes
        assertThat(utf8(exactly72Bytes)).isEqualTo(72);
        assertThat(over72Bytes.length()).isLessThan(72);
        assertThat(utf8(over72Bytes)).isEqualTo(74);

        assertThat(violations(new RegisterRequest(EMAIL, exactly72Bytes, NAME))).isEmpty();
        assertThat(violations(new RegisterRequest(EMAIL, over72Bytes, NAME)))
                .containsEntry("password", PasswordLength.TOO_LONG);

        String emoji72Bytes = "😀".repeat(18);
        assertThat(violations(new RegisterRequest(EMAIL, emoji72Bytes, NAME))).isEmpty();
        assertThat(violations(new RegisterRequest(EMAIL, emoji72Bytes + "x", NAME)))
                .containsEntry("password", PasswordLength.TOO_LONG);
    }

    @Test
    void passwordIsNeverTrimmed() {
        RegisterRequest request = new RegisterRequest(EMAIL, "  pass word  ", NAME);
        assertThat(request.password()).isEqualTo("  pass word  ");
        assertThat(violations(request)).isEmpty();
    }

    @Test
    void missingOrBlankPasswordIsRejected() {
        assertThat(violations(new RegisterRequest(EMAIL, null, NAME))).containsOnlyKeys("password");
        assertThat(violations(new RegisterRequest(EMAIL, "", NAME))).containsKey("password");
        assertThat(violations(new RegisterRequest(EMAIL, "          ", NAME))).containsKey("password");
    }

    // --- email -------------------------------------------------------------------------------------------------------

    @Test
    void emailIsStrippedBeforeValidation() {
        RegisterRequest request = new RegisterRequest("  Alice@Example.COM \t", PASSWORD, NAME);
        assertThat(request.email()).isEqualTo("Alice@Example.COM");
        assertThat(violations(request)).isEmpty();
    }

    @Test
    void missingBlankOrMalformedEmailIsRejected() {
        assertThat(violations(new RegisterRequest(null, PASSWORD, NAME))).containsOnlyKeys("email");
        assertThat(violations(new RegisterRequest("   ", PASSWORD, NAME))).containsOnlyKeys("email");
        for (String malformed : new String[] {"not-an-email", "alice@", "@example.com", "a b@example.com",
                "alice@@example.com"}) {
            assertThat(violations(new RegisterRequest(malformed, PASSWORD, NAME))).as(malformed)
                    .containsOnlyKeys("email");
        }
    }

    @Test
    void emailMaximumIs254Characters() {
        String max = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(61);
        assertThat(max).hasSize(254);

        assertThat(violations(new RegisterRequest(max, PASSWORD, NAME))).isEmpty();
        assertThat(violations(new RegisterRequest("  " + max + "  ", PASSWORD, NAME))).isEmpty();
        assertThat(violations(new RegisterRequest(max + "d", PASSWORD, NAME)))
                .containsEntry("email", "must not be longer than 254 characters");
    }

    @Test
    void emailLengthIsCheckedAfterLowerCasing() {
        // 'İ' (1 char) lower-cases to "i̇" (2 chars) with Locale.ROOT, so 254 input characters become 255 stored ones.
        String grows = "İ" + "a".repeat(63) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(61);
        assertThat(grows).hasSize(254);

        assertThat(new StorableEmailAddress.Validator().isValid(grows, null)).isFalse();
        assertThat(new StorableEmailAddress.Validator().isValid(grows.substring(1), null)).isTrue();
    }

    // --- display name ------------------------------------------------------------------------------------------------

    @Test
    void displayNameIsRequiredNonBlankAndAtMost100Characters() {
        assertThat(violations(new RegisterRequest(EMAIL, PASSWORD, null))).containsOnlyKeys("displayName");
        assertThat(violations(new RegisterRequest(EMAIL, PASSWORD, " \t "))).containsOnlyKeys("displayName");
        assertThat(violations(new RegisterRequest(EMAIL, PASSWORD, "n".repeat(100)))).isEmpty();
        assertThat(violations(new RegisterRequest(EMAIL, PASSWORD, "n".repeat(101))))
                .containsOnlyKeys("displayName");
        assertThat(new RegisterRequest(EMAIL, PASSWORD, "  Alice  ").displayName()).isEqualTo("Alice");
    }

    @Test
    void allFieldsMissingGivesOneEntryPerField() {
        assertThat(violations(new RegisterRequest(null, null, null)))
                .containsOnlyKeys("email", "password", "displayName");
    }

    @Test
    void toStringNeverShowsThePasswordOrEmail() {
        assertThat(new RegisterRequest(EMAIL, PASSWORD, NAME).toString()).doesNotContain(PASSWORD).doesNotContain(EMAIL);
    }
}
