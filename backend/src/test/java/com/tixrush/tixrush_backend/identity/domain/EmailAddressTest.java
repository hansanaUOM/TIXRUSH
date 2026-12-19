package com.tixrush.tixrush_backend.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class EmailAddressTest {

    static Stream<Arguments> rawAndNormalised() {
        return Stream.of(
                Arguments.of("alice@example.com", "alice@example.com"),
                Arguments.of("Alice@Example.COM", "alice@example.com"),
                Arguments.of("ALICE@EXAMPLE.COM", "alice@example.com"),
                Arguments.of("  alice@example.com  ", "alice@example.com"),
                Arguments.of("\t Alice@Example.com \r\n", "alice@example.com"),
                Arguments.of(" BOB@x.org ", "bob@x.org"),
                Arguments.of("José@Example.com", "josé@example.com"));
    }

    @ParameterizedTest(name = "[{index}] \"{0}\" -> {1}")
    @MethodSource("rawAndNormalised")
    void ofStripsSurroundingWhitespaceAndLowerCases(String raw, String expected) {
        assertThat(EmailAddress.of(raw).value()).isEqualTo(expected);
    }

    @Test
    void alreadyNormalisedAddressIsUnchanged() {
        EmailAddress email = EmailAddress.of("carol@example.com");

        assertThat(email.value()).isEqualTo("carol@example.com");
        assertThat(email).isEqualTo(new EmailAddress("carol@example.com"));
        assertThat(email).hasToString("carol@example.com");
    }

    @Test
    void differentlyWrittenInputsOfTheSameAddressAreEqual() {
        assertThat(EmailAddress.of(" Dave@Example.com")).isEqualTo(EmailAddress.of("dave@EXAMPLE.com "));
    }

    @Test
    void normalisationDoesNotDependOnTheDefaultLocale() {
        Locale original = Locale.getDefault();
        try {
            // Under a Turkish default locale, String.toLowerCase() maps 'I' to dotless 'ı'.
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertThat(EmailAddress.of("INFO@EXAMPLE.COM").value()).isEqualTo("info@example.com");
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    void ofRejectsNull() {
        assertThatIllegalArgumentException().isThrownBy(() -> EmailAddress.of(null))
                .withMessageContaining("must not be null");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "   ", "\t", "\n", " \t\r\n ", " "})
    void ofRejectsBlank(String blank) {
        assertThatIllegalArgumentException().isThrownBy(() -> EmailAddress.of(blank))
                .withMessageContaining("must not be blank");
    }

    @Test
    void acceptsMaximumLengthAndRejectsLonger() {
        String local = "a".repeat(64);
        String domain254 = "b".repeat(EmailAddress.MAX_LENGTH - local.length() - 1);
        String max = local + "@" + domain254;

        assertThat(EmailAddress.of("  " + max.toUpperCase(Locale.ROOT) + "  ").value()).isEqualTo(max);
        assertThatIllegalArgumentException().isThrownBy(() -> EmailAddress.of(max + "c"))
                .withMessageContaining("longer than 254");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Alice@example.com", " alice@example.com", "alice@example.com\t"})
    void constructorRejectsValuesThatAreNotNormalised(String raw) {
        assertThatIllegalArgumentException().isThrownBy(() -> new EmailAddress(raw))
                .withMessageContaining("not normalised");
    }

    @Test
    void constructorRejectsNullAndBlank() {
        assertThatIllegalArgumentException().isThrownBy(() -> new EmailAddress(null));
        assertThatIllegalArgumentException().isThrownBy(() -> new EmailAddress(""));
        assertThatIllegalArgumentException().isThrownBy(() -> new EmailAddress(" "));
    }
}
