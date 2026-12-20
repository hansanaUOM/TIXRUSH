package com.tixrush.tixrush_backend.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.time.Instant;
import java.util.Optional;

import com.tixrush.tixrush_backend.identity.domain.EmailAddress;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.identity.domain.UserStatus;
import com.tixrush.tixrush_backend.identity.infrastructure.UserRepository;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class UserProfileServiceTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final UserProfileService service = new UserProfileService(userRepository);

    @Test
    void returnsTheSafeFactsOfTheAccount() {
        Instant created = Instant.parse("2026-12-20T10:15:30.123456Z");
        User user = new User(EmailAddress.of("alice@example.com"), "{bcrypt}test-only-hash", "Alice", Role.ORGANISER,
                created);
        ReflectionTestUtils.setField(user, "id", 7L);
        given(userRepository.findById(7L)).willReturn(Optional.of(user));

        RegisteredUser profile = service.getProfile(7L);

        assertThat(profile).isEqualTo(new RegisteredUser(7L, "alice@example.com", "Alice", Role.ORGANISER,
                UserStatus.ACTIVE, created));
        assertThat(profile.toString()).doesNotContain("test-only-hash");
    }

    @Test
    void missingAccountIsNotFound() {
        given(userRepository.findById(7L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.getProfile(7L))
                .isInstanceOf(NotFoundException.class)
                .hasMessage(UserProfileService.USER_NOT_FOUND_DETAIL)
                .satisfies(ex -> assertThat(((NotFoundException) ex).errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }
}
