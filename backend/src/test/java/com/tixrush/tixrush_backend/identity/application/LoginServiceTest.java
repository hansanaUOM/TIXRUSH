package com.tixrush.tixrush_backend.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import com.tixrush.tixrush_backend.identity.application.AccessTokenIssuer.IssuedAccessToken;
import com.tixrush.tixrush_backend.identity.domain.EmailAddress;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.identity.domain.UserStatus;
import com.tixrush.tixrush_backend.identity.infrastructure.UserRepository;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

/** Credential and status decisions of {@link LoginService} (no Spring, no database; low BCrypt cost for speed). */
class LoginServiceTest {

    private static final String PASSWORD = "test-only-Passw0rd";
    private static final IssuedAccessToken TOKEN = new IssuedAccessToken("header.payload.signature",
            Instant.parse("2026-12-20T11:00:00Z"));

    private final UserRepository repository = mock(UserRepository.class);
    private final AccessTokenIssuer issuer = mock(AccessTokenIssuer.class);
    private final PasswordEncoder encoder = spy(
            new DelegatingPasswordEncoder("bcrypt", Map.of("bcrypt", new BCryptPasswordEncoder(4))));
    private LoginService service;

    @BeforeEach
    void setUp() {
        service = new LoginService(repository, encoder, issuer);
        clearInvocations(encoder); // ignore the dummy-hash encoding done by the constructor
        when(issuer.issueFor(any(User.class))).thenReturn(TOKEN);
    }

    private User storedUser(UserStatus status) {
        User user = new User(EmailAddress.of("alice@example.com"), encoder.encode(PASSWORD), "Alice", Role.CUSTOMER,
                Instant.parse("2026-01-01T00:00:00Z"));
        ReflectionTestUtils.setField(user, "id", 42L);
        ReflectionTestUtils.setField(user, "status", status);
        when(repository.findByEmail(EmailAddress.of("alice@example.com"))).thenReturn(Optional.of(user));
        clearInvocations(encoder);
        return user;
    }

    private static void assertError(Throwable thrown, ErrorCode code, String detail) {
        assertThat(thrown).isInstanceOfSatisfying(BusinessException.class, ex -> {
            assertThat(ex.errorCode()).isEqualTo(code);
            assertThat(ex.getMessage()).isEqualTo(detail);
        });
    }

    @Test
    void activeUserWithCorrectPasswordGetsATokenForThatUser() {
        User user = storedUser(UserStatus.ACTIVE);

        assertThat(service.login("alice@example.com", PASSWORD)).isSameAs(TOKEN);
        verify(issuer).issueFor(user);
    }

    @Test
    void emailIsNormalisedLikeRegistration() {
        storedUser(UserStatus.ACTIVE);

        assertThat(service.login("  ALICE@Example.COM ", PASSWORD)).isSameAs(TOKEN);
    }

    @Test
    void unknownEmailAndWrongPasswordFailIdentically() {
        storedUser(UserStatus.ACTIVE);
        when(repository.findByEmail(EmailAddress.of("nobody@example.com"))).thenReturn(Optional.empty());

        Throwable unknown = catchThrowable(
                () -> service.login("nobody@example.com", PASSWORD));
        Throwable wrong = catchThrowable(
                () -> service.login("alice@example.com", "test-only-wrong"));

        assertError(unknown, ErrorCode.INVALID_CREDENTIALS, LoginService.INVALID_CREDENTIALS_DETAIL);
        assertError(wrong, ErrorCode.INVALID_CREDENTIALS, LoginService.INVALID_CREDENTIALS_DETAIL);
        assertThat(unknown.getClass()).isEqualTo(wrong.getClass());
        verify(issuer, never()).issueFor(any());
    }

    @Test
    void unknownEmailStillPerformsOneBcryptComparison() {
        when(repository.findByEmail(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.login("nobody@example.com", PASSWORD)).isInstanceOf(BusinessException.class);
        verify(encoder, times(1)).matches(anyString(), anyString());
    }

    @Test
    void suspendedUserWithCorrectPasswordIsRejectedWithoutAToken() {
        storedUser(UserStatus.SUSPENDED);

        assertError(catchThrowable(() -> service.login("alice@example.com", PASSWORD)),
                ErrorCode.ACCOUNT_SUSPENDED, LoginService.ACCOUNT_SUSPENDED_DETAIL);
        verify(issuer, never()).issueFor(any());
    }

    @Test
    void suspendedUserWithWrongPasswordGetsTheNormal401() {
        storedUser(UserStatus.SUSPENDED);

        assertError(catchThrowable(
                () -> service.login("alice@example.com", "test-only-wrong")),
                ErrorCode.INVALID_CREDENTIALS, LoginService.INVALID_CREDENTIALS_DETAIL);
    }

    @Test
    void passwordOverBcryptsLimitIsAWrongPasswordNotAServerError() {
        storedUser(UserStatus.ACTIVE);

        assertError(catchThrowable(
                () -> service.login("alice@example.com", "é".repeat(37))), // 74 UTF-8 bytes
                ErrorCode.INVALID_CREDENTIALS, LoginService.INVALID_CREDENTIALS_DETAIL);
        verify(encoder, times(1)).matches(anyString(), anyString()); // the dummy comparison, for equal timing
    }

    @Test
    void malformedOrOverlongEmailIsInvalidCredentials() {
        for (String email : new String[] {"   ", "x".repeat(300) + "@example.com"}) {
            assertError(catchThrowable(() -> service.login(email, PASSWORD)),
                    ErrorCode.INVALID_CREDENTIALS, LoginService.INVALID_CREDENTIALS_DETAIL);
        }
        verify(repository, never()).findByEmail(any());
    }
}
