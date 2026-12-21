package com.tixrush.tixrush_backend.shared.security;

import java.util.Map;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * The application's single {@link PasswordEncoder}: a {@link DelegatingPasswordEncoder} whose output is
 * {@code {bcrypt}} followed by a standard BCrypt hash, e.g. {@code {bcrypt}$2a$10$...}.
 *
 * <p><b>Length:</b> a BCrypt hash is always 60 characters, so every encoded value is exactly
 * {@value #MAX_ENCODED_LENGTH} characters ({@code {bcrypt}} = 8 + 60), well within {@code users.password_hash}
 * VARCHAR(255) ({@code User.PASSWORD_HASH_MAX_LENGTH}, checked by a test).
 *
 * <p><b>Why not {@code PasswordEncoderFactories.createDelegatingPasswordEncoder()}:</b> that factory also registers
 * legacy ids for <em>matching</em> ({@code {noop}} plain text, {@code {MD5}}, {@code {SHA-1}}, ...), so a stored value
 * like {@code {noop}secret} would be accepted as a valid hash. TixRush has no legacy hashes, so only {@code bcrypt} is
 * registered; any other id fails matching. Moving to a stronger algorithm later means adding its id here and making
 * it the encoding id; existing {@code {bcrypt}} hashes keep working.
 *
 * <p><b>BCrypt input limit:</b> passwords longer than 72 <em>bytes</em> (UTF-8) are rejected by the encoder with an
 * {@link IllegalArgumentException}. Registration (T015) must validate length in bytes as well as characters.
 * Work factor: Spring's default (10).
 */
@Configuration(proxyBeanMethods = false)
public class PasswordEncoderConfiguration {

    static final String ENCODING_ID = "bcrypt";

    /** {@code "{bcrypt}"} (8 characters) plus the fixed 60-character BCrypt hash. */
    public static final int MAX_ENCODED_LENGTH = 68;

    /**
     * Largest raw password the encoder accepts, in <b>UTF-8 bytes</b> (BCrypt's input limit), not characters: e.g. 37
     * characters of {@code é} (2 bytes each) are 74 bytes and are rejected. Input validation must check this byte
     * length before encoding (registration: {@code identity.api.PasswordLength}).
     */
    public static final int MAX_PASSWORD_BYTES = 72;

    @Bean
    PasswordEncoder passwordEncoder() {
        return new DelegatingPasswordEncoder(ENCODING_ID, Map.of(ENCODING_ID, new BCryptPasswordEncoder()));
    }
}
