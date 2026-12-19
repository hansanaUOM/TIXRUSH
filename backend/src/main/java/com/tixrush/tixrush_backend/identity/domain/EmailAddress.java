package com.tixrush.tixrush_backend.identity.domain;

import java.util.Locale;

/**
 * A user's email address in its normalised form: surrounding whitespace stripped and lower-cased with
 * {@link Locale#ROOT}, so the result never depends on the server's default locale (for example the Turkish dotless i).
 *
 * <p>Create one from user input with {@link #of(String)}, which normalises. The canonical constructor only accepts
 * values that are already normalised, so every {@code EmailAddress} instance is normalised. The {@link User} entity
 * stores this type and the repository looks users up by it, which means a lookup can never use a differently
 * normalised value than the one stored.
 *
 * <p>This is not a full email-format validation: syntax rules for registration belong to the registration request
 * validation (T015). Only null, blank and over-long values are rejected here, because they can never be stored.
 *
 * @param value the normalised address
 */
public record EmailAddress(String value) {

    /** Maximum length of the stored value (column {@code users.email}, RFC 5321 maximum usable address length). */
    public static final int MAX_LENGTH = 254;

    /**
     * @throws IllegalArgumentException if {@code value} is null, blank, longer than {@link #MAX_LENGTH} characters, or
     *                                  not normalised (use {@link #of(String)} for raw input)
     */
    public EmailAddress {
        if (value == null) {
            throw new IllegalArgumentException("Email address must not be null");
        }
        if (value.isBlank()) {
            throw new IllegalArgumentException("Email address must not be blank");
        }
        if (!value.equals(normalise(value))) {
            throw new IllegalArgumentException("Email address is not normalised; use EmailAddress.of(...)");
        }
        if (value.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Email address must not be longer than " + MAX_LENGTH + " characters");
        }
    }

    /**
     * Normalises a raw address (strip surrounding whitespace, lower-case with {@link Locale#ROOT}).
     *
     * @throws IllegalArgumentException if {@code rawEmail} is null or blank, or longer than {@link #MAX_LENGTH}
     *                                  characters after normalisation
     */
    public static EmailAddress of(String rawEmail) {
        if (rawEmail == null) {
            throw new IllegalArgumentException("Email address must not be null");
        }
        return new EmailAddress(normalise(rawEmail));
    }

    private static String normalise(String rawEmail) {
        return rawEmail.strip().toLowerCase(Locale.ROOT);
    }

    @Override
    public String toString() {
        return value;
    }
}
