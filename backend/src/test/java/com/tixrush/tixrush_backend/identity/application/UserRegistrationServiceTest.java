package com.tixrush.tixrush_backend.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.SQLIntegrityConstraintViolationException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.identity.domain.UserStatus;
import com.tixrush.tixrush_backend.identity.infrastructure.UserRepository;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

/** Unit test (no Spring, no database): role, hashing, clock, and the mapping of integrity failures. */
class UserRegistrationServiceTest {

    private static final String RAW_PASSWORD = "test-only-Passw0rd";
    private static final Instant NOW = Instant.parse("2026-12-20T09:30:15.123456789Z");

    private final UserRepository repository = mock(UserRepository.class);
    private final PasswordEncoder encoder =
            new DelegatingPasswordEncoder("bcrypt", java.util.Map.of("bcrypt", new BCryptPasswordEncoder(4)));
    private final UserRegistrationService service =
            new UserRegistrationService(repository, encoder, Clock.fixed(NOW, ZoneOffset.UTC));

    private void givenSaveAssignsId(long id) {
        when(repository.saveAndFlush(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            ReflectionTestUtils.setField(user, "id", id);
            return user;
        });
    }

    private static DataIntegrityViolationException integrityFailure(String constraintName,
            ConstraintViolationException.ConstraintKind kind, int mysqlCode, String mysqlMessage) {
        var sql = new SQLIntegrityConstraintViolationException(mysqlMessage, "23000", mysqlCode);
        var hibernate = new ConstraintViolationException("could not execute statement", sql, kind, constraintName);
        return new DataIntegrityViolationException("could not execute statement", hibernate);
    }

    @Test
    void createsAnActiveCustomerWithNormalisedEmailEncodedPasswordAndClockTime() {
        givenSaveAssignsId(7L);

        RegisteredUser result = service.registerCustomer("  Alice@Example.COM ", RAW_PASSWORD, "Alice");

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(repository).saveAndFlush(saved.capture());
        User user = saved.getValue();
        assertThat(user.getEmail().value()).isEqualTo("alice@example.com");
        assertThat(user.getRole()).isEqualTo(Role.CUSTOMER);
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(user.getCreatedAt()).isEqualTo(Instant.parse("2026-12-20T09:30:15.123456Z"));
        assertThat(user.getPasswordHash()).startsWith("{bcrypt}").isNotEqualTo(RAW_PASSWORD)
                .doesNotContain(RAW_PASSWORD);
        assertThat(encoder.matches(RAW_PASSWORD, user.getPasswordHash())).isTrue();

        assertThat(result).isEqualTo(new RegisteredUser(7L, "alice@example.com", "Alice", Role.CUSTOMER,
                UserStatus.ACTIVE, Instant.parse("2026-12-20T09:30:15.123456Z")));
    }

    @Test
    void violationOfTheEmailUniqueKeyBecomesEmailAlreadyRegistered() {
        when(repository.saveAndFlush(any(User.class))).thenThrow(integrityFailure("users.uk_users_email",
                ConstraintViolationException.ConstraintKind.UNIQUE, 1062,
                "Duplicate entry 'alice@example.com' for key 'users.uk_users_email'"));

        assertThatThrownBy(() -> service.registerCustomer("alice@example.com", RAW_PASSWORD, "Alice"))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.EMAIL_ALREADY_REGISTERED);
                    assertThat(ex.getMessage()).doesNotContain("alice@example.com").doesNotContain("uk_users_email");
                });
    }

    @Test
    void otherIntegrityFailuresAreNotReportedAsDuplicateEmail() {
        DataIntegrityViolationException otherUnique = integrityFailure("users.PRIMARY",
                ConstraintViolationException.ConstraintKind.UNIQUE, 1062, "Duplicate entry '1' for key 'users.PRIMARY'");
        when(repository.saveAndFlush(any(User.class))).thenThrow(otherUnique);

        assertThatThrownBy(() -> service.registerCustomer("alice@example.com", RAW_PASSWORD, "Alice"))
                .isSameAs(otherUnique);
    }
}
