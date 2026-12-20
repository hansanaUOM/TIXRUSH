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
import java.util.List;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

/** Unit tests of the user-management policy; end to end in {@code AdminUserManagementApiIT}. */
class UserManagementServiceTest {

    private static final long ADMIN_ID = 1L;
    private static final long TARGET_ID = 7L;
    private static final Instant CREATED = Instant.parse("2026-12-20T09:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private final UserRepository userRepository = mock(UserRepository.class);
    private final UserManagementService service =
            new UserManagementService(userRepository, Clock.fixed(NOW, ZoneOffset.UTC));

    private User stored(long id, Role role) {
        User user = new User(EmailAddress.of("user" + id + "@example.com"), "{bcrypt}test-only-hash", "User " + id,
                role, CREATED);
        ReflectionTestUtils.setField(user, "id", id);
        given(userRepository.findByIdForUpdate(id)).willReturn(Optional.of(user));
        return user;
    }

    private static void assertDenied(Runnable call, String detail) {
        assertThatThrownBy(call::run).isInstanceOf(BusinessException.class).hasMessage(detail)
                .satisfies(ex -> assertThat(((BusinessException) ex).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
    }

    // --- list ---------------------------------------------------------------------------------------------------

    @Test
    void listPassesFiltersAndPagingToTheDatabaseQuery() {
        User user = stored(TARGET_ID, Role.ORGANISER);
        given(userRepository.search("ORGANISER", "%ali%", PageRequest.of(2, 5)))
                .willReturn(new PageImpl<>(List.of(user), PageRequest.of(2, 5), 11));

        Page<RegisteredUser> page = service.listUsers("  ali ", Role.ORGANISER, 2, 5);

        assertThat(page.getContent()).containsExactly(RegisteredUser.from(user));
        assertThat(page.getTotalElements()).isEqualTo(11);
        assertThat(page.getNumber()).isEqualTo(2);
    }

    @Test
    void listWithoutFiltersPassesNulls() {
        given(userRepository.search(null, null, PageRequest.of(0, 20))).willReturn(Page.empty(PageRequest.of(0, 20)));

        assertThat(service.listUsers("   ", null, 0, 20).getContent()).isEmpty();
        verify(userRepository).search(null, null, PageRequest.of(0, 20));
    }

    @ParameterizedTest
    @CsvSource(value = {
            "alice, %alice%",
            "'  Alice Smith  ', %Alice Smith%",
            "50%, %50!%%",
            "a_b, %a!_b%",
            "x!y, %x!!y%",
            "'!%_', %!!!%!_%"})
    void searchTextIsASubstringWithWildcardsMatchedLiterally(String query, String expected) {
        assertThat(UserManagementService.likePattern(query)).isEqualTo(expected);
    }

    @Test
    void blankSearchTextMeansNoSearch() {
        assertThat(UserManagementService.likePattern(null)).isNull();
        assertThat(UserManagementService.likePattern("")).isNull();
        assertThat(UserManagementService.likePattern(" \t ")).isNull();
    }

    // --- suspend ------------------------------------------------------------------------------------------------

    @Test
    void suspendsACustomerOrOrganiserKeepingTheRole() {
        for (Role role : new Role[] {Role.CUSTOMER, Role.ORGANISER}) {
            User target = stored(TARGET_ID, role);

            RegisteredUser result = service.suspend(ADMIN_ID, TARGET_ID);

            assertThat(result.status()).isEqualTo(UserStatus.SUSPENDED);
            assertThat(result.role()).isEqualTo(role);
            assertThat(target.getStatus()).isEqualTo(UserStatus.SUSPENDED);
            assertThat(target.getUpdatedAt()).isEqualTo(NOW);
        }
    }

    @Test
    void suspendingASuspendedAccountIsANoOpSuccess() {
        User target = stored(TARGET_ID, Role.CUSTOMER);
        target.suspend(CREATED.plusSeconds(5));

        assertThat(service.suspend(ADMIN_ID, TARGET_ID).status()).isEqualTo(UserStatus.SUSPENDED);
        assertThat(target.getUpdatedAt()).isEqualTo(CREATED.plusSeconds(5));
    }

    @Test
    void administratorCannotSuspendOrReactivateThemselves() {
        assertDenied(() -> service.suspend(ADMIN_ID, ADMIN_ID), UserManagementService.SELF_STATUS_CHANGE_DETAIL);
        assertDenied(() -> service.reactivate(ADMIN_ID, ADMIN_ID), UserManagementService.SELF_STATUS_CHANGE_DETAIL);
        verify(userRepository, never()).findByIdForUpdate(anyLong());
    }

    @Test
    void anotherAdministratorCannotBeSuspended() {
        User otherAdmin = stored(2L, Role.ADMIN);

        assertDenied(() -> service.suspend(ADMIN_ID, 2L), UserManagementService.ADMIN_SUSPENSION_DETAIL);
        assertThat(otherAdmin.getStatus()).isEqualTo(UserStatus.ACTIVE);
    }

    @Test
    void unknownTargetIsNotFound() {
        given(userRepository.findByIdForUpdate(99L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.suspend(ADMIN_ID, 99L)).isInstanceOf(NotFoundException.class)
                .hasMessage(UserProfileService.USER_NOT_FOUND_DETAIL);
        assertThatThrownBy(() -> service.reactivate(ADMIN_ID, 99L)).isInstanceOf(NotFoundException.class);
    }

    // --- reactivate ---------------------------------------------------------------------------------------------

    @Test
    void reactivatesASuspendedAccountKeepingTheRole() {
        User target = stored(TARGET_ID, Role.ORGANISER);
        target.suspend(CREATED.plusSeconds(5));

        RegisteredUser result = service.reactivate(ADMIN_ID, TARGET_ID);

        assertThat(result.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(result.role()).isEqualTo(Role.ORGANISER);
        assertThat(target.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void reactivatingAnActiveAccountIsANoOpSuccess() {
        User target = stored(TARGET_ID, Role.CUSTOMER);

        assertThat(service.reactivate(ADMIN_ID, TARGET_ID).status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(target.getUpdatedAt()).isEqualTo(CREATED);
    }

    @Test
    void anotherAdministratorSuspendedOutsideTheApiCanBeReactivated() {
        User otherAdmin = stored(2L, Role.ADMIN);
        otherAdmin.suspend(CREATED.plusSeconds(5));

        assertThat(service.reactivate(ADMIN_ID, 2L).status()).isEqualTo(UserStatus.ACTIVE);
    }
}
