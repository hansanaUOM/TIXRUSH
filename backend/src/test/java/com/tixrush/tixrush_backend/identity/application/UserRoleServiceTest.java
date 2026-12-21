package com.tixrush.tixrush_backend.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import com.tixrush.tixrush_backend.identity.domain.EmailAddress;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.identity.domain.UserStatus;
import com.tixrush.tixrush_backend.identity.infrastructure.UserRepository;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** Unit tests of the role policy; end to end in {@code AdminUserRoleApiIT}. */
class UserRoleServiceTest {

    private static final long ADMIN_ID = 1L;
    private static final long TARGET_ID = 7L;
    private static final Instant CREATED = Instant.parse("2026-12-20T09:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private final UserRepository userRepository = mock(UserRepository.class);
    private final UserRoleService service = new UserRoleService(userRepository, Clock.fixed(NOW, ZoneOffset.UTC));

    private User stored(long id, Role role) {
        User user = new User(EmailAddress.of("user" + id + "@example.com"), "{bcrypt}test-only-hash", "User " + id,
                role, CREATED);
        ReflectionTestUtils.setField(user, "id", id);
        given(userRepository.findByIdForUpdate(id)).willReturn(Optional.of(user));
        return user;
    }

    private static void assertDenied(Runnable call, ErrorCode code, String detail) {
        assertThatThrownBy(call::run).isInstanceOf(BusinessException.class).hasMessage(detail)
                .satisfies(ex -> assertThat(((BusinessException) ex).errorCode()).isEqualTo(code));
    }

    @Test
    void promotesACustomerToOrganiser() {
        User target = stored(TARGET_ID, Role.CUSTOMER);

        RegisteredUser result = service.changeRole(ADMIN_ID, TARGET_ID, Role.ORGANISER);

        assertThat(result).isEqualTo(new RegisteredUser(TARGET_ID, "user7@example.com", "User 7", Role.ORGANISER,
                UserStatus.ACTIVE, CREATED));
        assertThat(target.getRole()).isEqualTo(Role.ORGANISER);
        assertThat(target.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void demotesAnOrganiserToCustomer() {
        User target = stored(TARGET_ID, Role.ORGANISER);

        assertThat(service.changeRole(ADMIN_ID, TARGET_ID, Role.CUSTOMER).role()).isEqualTo(Role.CUSTOMER);
        assertThat(target.getRole()).isEqualTo(Role.CUSTOMER);
    }

    @Test
    void assigningTheCurrentRoleIsANoOpSuccess() {
        User target = stored(TARGET_ID, Role.ORGANISER);

        assertThat(service.changeRole(ADMIN_ID, TARGET_ID, Role.ORGANISER).role()).isEqualTo(Role.ORGANISER);
        assertThat(target.getUpdatedAt()).isEqualTo(CREATED);
    }

    @Test
    void suspendedAccountsCanBeChangedAndKeepTheirStatus() {
        User target = stored(TARGET_ID, Role.CUSTOMER);
        ReflectionTestUtils.setField(target, "status", UserStatus.SUSPENDED);

        assertThat(service.changeRole(ADMIN_ID, TARGET_ID, Role.ORGANISER).status()).isEqualTo(UserStatus.SUSPENDED);
    }

    @Test
    void adminRoleCannotBeAssigned() {
        User target = stored(TARGET_ID, Role.CUSTOMER);

        assertDenied(() -> service.changeRole(ADMIN_ID, TARGET_ID, Role.ADMIN), ErrorCode.ACCESS_DENIED,
                UserRoleService.ROLE_NOT_ASSIGNABLE_DETAIL);
        assertThat(target.getRole()).isEqualTo(Role.CUSTOMER);
    }

    @Test
    void administratorCannotChangeTheirOwnRole() {
        stored(ADMIN_ID, Role.ADMIN);

        for (Role role : new Role[] {Role.CUSTOMER, Role.ORGANISER}) {
            assertDenied(() -> service.changeRole(ADMIN_ID, ADMIN_ID, role), ErrorCode.ACCESS_DENIED,
                    UserRoleService.SELF_CHANGE_DETAIL);
        }
        verify(userRepository, never()).findByIdForUpdate(anyLong());
    }

    @Test
    void anotherAdministratorsRoleCannotBeChanged() {
        User otherAdmin = stored(2L, Role.ADMIN);

        assertDenied(() -> service.changeRole(ADMIN_ID, 2L, Role.CUSTOMER), ErrorCode.ACCESS_DENIED,
                UserRoleService.ADMIN_TARGET_DETAIL);
        assertThat(otherAdmin.getRole()).isEqualTo(Role.ADMIN);
    }

    @Test
    void unknownTargetIsNotFound() {
        given(userRepository.findByIdForUpdate(99L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.changeRole(ADMIN_ID, 99L, Role.ORGANISER))
                .isInstanceOf(NotFoundException.class)
                .hasMessage(UserProfileService.USER_NOT_FOUND_DETAIL);
    }

    @Test
    void onlyCustomerAndOrganiserAreAssignable() {
        assertThat(UserRoleService.ASSIGNABLE_ROLES).containsExactlyInAnyOrder(Role.CUSTOMER, Role.ORGANISER);
    }
}
