package com.tixrush.tixrush_backend.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.tixrush.tixrush_backend.shared.security.PasswordEncoderConfiguration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * The application's password encoder output fits {@code users.password_hash} VARCHAR(255)
 * ({@link User#PASSWORD_HASH_MAX_LENGTH}) and is accepted by the {@link User} entity.
 */
class PasswordHashColumnFitTest {

    @Test
    void encodedPasswordFitsTheUserColumnAndEntity() {
        new ApplicationContextRunner().withUserConfiguration(PasswordEncoderConfiguration.class).run(context -> {
            String hash = context.getBean(PasswordEncoder.class).encode("test-only-Passw0rd!");

            assertThat(hash).startsWith("{bcrypt}");
            assertThat(hash.length()).isLessThanOrEqualTo(PasswordEncoderConfiguration.MAX_ENCODED_LENGTH)
                    .isLessThanOrEqualTo(User.PASSWORD_HASH_MAX_LENGTH);

            User user = new User(EmailAddress.of("hash@example.test"), hash, "Hash", Role.CUSTOMER,
                    Instant.parse("2026-12-19T00:00:00Z"));
            assertThat(user.getPasswordHash()).isEqualTo(hash);
        });
    }

    @Test
    void documentedMaximumIsWithinTheColumn() {
        assertThat(PasswordEncoderConfiguration.MAX_ENCODED_LENGTH).isLessThanOrEqualTo(User.PASSWORD_HASH_MAX_LENGTH);
    }
}
