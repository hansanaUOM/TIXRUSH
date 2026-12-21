package com.tixrush.tixrush_backend.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.sql.SQLIntegrityConstraintViolationException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import com.tixrush.tixrush_backend.identity.domain.EmailAddress;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.identity.domain.UserStatus;
import com.tixrush.tixrush_backend.identity.infrastructure.UserRepository;

import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

/** Unit tests of the bootstrap decisions; the real database behaviour is covered by {@code AdminBootstrapIT}. */
@ExtendWith(OutputCaptureExtension.class)
class AdminBootstrapServiceTest {

    private static final String PASSWORD = "test-only-Bootstrap-Passw0rd";
    private static final String HASH = "{bcrypt}$2a$10$test-only-hash-value-not-real-000000000000000000000000";
    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");
    private static final EmailAddress EMAIL = EmailAddress.of("root.admin@example.com");

    private final UserRepository userRepository = mock(UserRepository.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final AdminBootstrapService service =
            new AdminBootstrapService(userRepository, passwordEncoder, Clock.fixed(NOW, ZoneOffset.UTC));

    private static User persisted(Role role, long id) {
        User user = new User(EMAIL, HASH, "Someone", role, NOW);
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private static DataIntegrityViolationException duplicate(String constraint) {
        return new DataIntegrityViolationException("x", new ConstraintViolationException("could not execute statement",
                new SQLIntegrityConstraintViolationException("mysql message", "23000", 1062), ConstraintKind.UNIQUE,
                constraint));
    }

    @Test
    void createsAnActiveAdminWithTheHashedPasswordWhenNoAdminExists(CapturedOutput output) {
        given(userRepository.existsByRole(Role.ADMIN)).willReturn(false);
        given(passwordEncoder.encode(PASSWORD)).willReturn(HASH);
        given(userRepository.saveAndFlush(any(User.class))).willAnswer(invocation -> {
            User user = invocation.getArgument(0);
            ReflectionTestUtils.setField(user, "id", 1L);
            return user;
        });

        assertThat(service.bootstrapAdmin(EMAIL, PASSWORD)).isEqualTo(AdminBootstrapService.Outcome.CREATED);

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(saved.capture());
        User admin = saved.getValue();
        assertThat(admin.getEmail()).isEqualTo(EMAIL);
        assertThat(admin.getRole()).isEqualTo(Role.ADMIN);
        assertThat(admin.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(admin.getPasswordHash()).isEqualTo(HASH).isNotEqualTo(PASSWORD);
        assertThat(admin.getDisplayName()).isEqualTo(AdminBootstrapService.DISPLAY_NAME);
        assertThat(admin.getCreatedAt()).isEqualTo(NOW);
        assertThat(output.getAll()).contains("created administrator account id=1, email=root.admin@example.com")
                .doesNotContain(PASSWORD).doesNotContain(HASH);
    }

    @Test
    void existingAdminMeansNothingIsHashedSavedOrChanged() {
        given(userRepository.existsByRole(Role.ADMIN)).willReturn(true);

        assertThat(service.bootstrapAdmin(EMAIL, PASSWORD))
                .isEqualTo(AdminBootstrapService.Outcome.ADMIN_ALREADY_EXISTS);

        verify(userRepository, never()).saveAndFlush(any());
        verify(userRepository, never()).save(any());
        verifyNoInteractions(passwordEncoder);
    }

    @Test
    void concurrentlyCreatedAdminWithTheSameEmailCountsAsDone() {
        given(userRepository.existsByRole(Role.ADMIN)).willReturn(false);
        given(passwordEncoder.encode(PASSWORD)).willReturn(HASH);
        given(userRepository.saveAndFlush(any(User.class))).willThrow(duplicate("users.uk_users_email"));
        given(userRepository.findByEmail(EMAIL)).willReturn(Optional.of(persisted(Role.ADMIN, 5L)));

        assertThat(service.bootstrapAdmin(EMAIL, PASSWORD))
                .isEqualTo(AdminBootstrapService.Outcome.ADMIN_ALREADY_EXISTS);
    }

    @Test
    void emailOfANonAdminAccountFailsWithoutPromotingOrRevealingValues() {
        User customer = persisted(Role.CUSTOMER, 5L);
        given(userRepository.existsByRole(Role.ADMIN)).willReturn(false);
        given(passwordEncoder.encode(PASSWORD)).willReturn(HASH);
        given(userRepository.saveAndFlush(any(User.class))).willThrow(duplicate("users.uk_users_email"));
        given(userRepository.findByEmail(EMAIL)).willReturn(Optional.of(customer));

        assertThatThrownBy(() -> service.bootstrapAdmin(EMAIL, PASSWORD))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(AdminBootstrapService.EMAIL_TAKEN_MESSAGE)
                .hasNoCause()
                .message().doesNotContain(PASSWORD).doesNotContain(HASH).doesNotContain(EMAIL.value());

        assertThat(customer.getRole()).isEqualTo(Role.CUSTOMER);
        assertThat(customer.getPasswordHash()).isEqualTo(HASH);
        verify(userRepository, never()).save(any());
    }

    @Test
    void otherIntegrityFailuresAreNotMistakenForAnEmailCollision() {
        DataIntegrityViolationException other = duplicate("users.PRIMARY");
        given(userRepository.existsByRole(Role.ADMIN)).willReturn(false);
        given(passwordEncoder.encode(PASSWORD)).willReturn(HASH);
        given(userRepository.saveAndFlush(any(User.class))).willThrow(other);

        assertThatThrownBy(() -> service.bootstrapAdmin(EMAIL, PASSWORD)).isSameAs(other);
        verify(userRepository, never()).findByEmail(any());
    }
}
