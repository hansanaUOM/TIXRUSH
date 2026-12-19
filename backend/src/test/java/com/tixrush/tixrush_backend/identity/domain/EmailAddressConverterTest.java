package com.tixrush.tixrush_backend.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class EmailAddressConverterTest {

    private final EmailAddressConverter converter = new EmailAddressConverter();

    @Test
    void writesTheNormalisedValue() {
        assertThat(converter.convertToDatabaseColumn(EmailAddress.of(" Alice@Example.COM "))).isEqualTo("alice@example.com");
    }

    @Test
    void readsAStoredValue() {
        assertThat(converter.convertToEntityAttribute("alice@example.com")).isEqualTo(EmailAddress.of("alice@example.com"));
    }

    @Test
    void passesNullThrough() {
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
        assertThat(converter.convertToEntityAttribute(null)).isNull();
    }

    @Test
    void failsLoudlyOnAStoredValueThatIsNotNormalised() {
        assertThatIllegalArgumentException().isThrownBy(() -> converter.convertToEntityAttribute("Alice@example.com"));
    }
}
