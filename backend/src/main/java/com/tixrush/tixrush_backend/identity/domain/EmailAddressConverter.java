package com.tixrush.tixrush_backend.identity.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * Stores an {@link EmailAddress} as its normalised string in {@code users.email}. Also applied to query parameters
 * compared with that attribute (e.g. {@code UserRepository#findByEmail}). Reading a stored value that is not
 * normalised fails loudly instead of silently re-normalising it; the database CHECK constraint prevents such values.
 */
@Converter
public class EmailAddressConverter implements AttributeConverter<EmailAddress, String> {

    @Override
    public String convertToDatabaseColumn(EmailAddress email) {
        return email == null ? null : email.value();
    }

    @Override
    public EmailAddress convertToEntityAttribute(String column) {
        return column == null ? null : new EmailAddress(column);
    }
}
