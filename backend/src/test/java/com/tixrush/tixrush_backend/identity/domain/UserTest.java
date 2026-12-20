package com.tixrush.tixrush_backend.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class UserTest {

    private static final String HASH = "{bcrypt}$2a$10$0123456789012345678901uabcdefghijklmnopqrstuvwxyzABCDE";
    private static final Instant NOW = Instant.parse("2026-12-19T10:15:30.123456Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static User newUser() {
        return new User(EmailAddress.of("Alice@Example.com"), HASH, "Alice", Role.CUSTOMER, Instant.now(CLOCK));
    }

    @Test
    void newUserIsActiveWithEqualCreatedAndUpdatedTimestamps() {
        User user = newUser();

        assertThat(user.getId()).isNull();
        assertThat(user.getEmail().value()).isEqualTo("alice@example.com");
        assertThat(user.getPasswordHash()).isEqualTo(HASH);
        assertThat(user.getDisplayName()).isEqualTo("Alice");
        assertThat(user.getRole()).isEqualTo(Role.CUSTOMER);
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(user.getCreatedAt()).isEqualTo(NOW);
        assertThat(user.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void timestampsAreTruncatedToTheMicrosecondPrecisionOfTheColumns() {
        User user = new User(EmailAddress.of("a@x.org"), HASH, "A", Role.ADMIN,
                Instant.parse("2026-12-19T10:15:30.123456789Z"));

        assertThat(user.getCreatedAt()).isEqualTo(Instant.parse("2026-12-19T10:15:30.123456Z"));
        assertThat(user.getUpdatedAt()).isEqualTo(user.getCreatedAt());
    }

    @Test
    void rejectsMissingEmailRoleOrTime() {
        assertThatIllegalArgumentException().isThrownBy(() -> new User(null, HASH, "A", Role.CUSTOMER, NOW))
                .withMessageContaining("email");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new User(EmailAddress.of("a@x.org"), HASH, "A", null, NOW))
                .withMessageContaining("role");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new User(EmailAddress.of("a@x.org"), HASH, "A", Role.CUSTOMER, null))
                .withMessageContaining("now");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    void rejectsBlankPasswordHash(String hash) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new User(EmailAddress.of("a@x.org"), hash, "A", Role.CUSTOMER, NOW))
                .withMessageContaining("passwordHash");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    void rejectsBlankDisplayName(String name) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new User(EmailAddress.of("a@x.org"), HASH, name, Role.CUSTOMER, NOW))
                .withMessageContaining("displayName");
    }

    @Test
    void enforcesColumnLengths() {
        EmailAddress email = EmailAddress.of("a@x.org");
        String maxName = "n".repeat(User.DISPLAY_NAME_MAX_LENGTH);
        String maxHash = "h".repeat(User.PASSWORD_HASH_MAX_LENGTH);

        assertThat(new User(email, maxHash, maxName, Role.CUSTOMER, NOW).getDisplayName()).hasSize(100);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new User(email, HASH, maxName + "n", Role.CUSTOMER, NOW))
                .withMessageContaining("displayName");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new User(email, maxHash + "h", "A", Role.CUSTOMER, NOW))
                .withMessageContaining("passwordHash");
    }

    @Test
    void changeEmailStoresTheNormalisedAddressAndUpdatesOnlyUpdatedAt() {
        User user = newUser();
        Instant later = NOW.plusSeconds(60);

        user.changeEmail(EmailAddress.of("  NEW.Alice@Example.com "), later);

        assertThat(user.getEmail().value()).isEqualTo("new.alice@example.com");
        assertThat(user.getCreatedAt()).isEqualTo(NOW);
        assertThat(user.getUpdatedAt()).isEqualTo(later);
    }

    @Test
    void changeEmailRejectsNullAndTimeBeforeCreation() {
        User user = newUser();

        assertThatIllegalArgumentException().isThrownBy(() -> user.changeEmail(null, NOW));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> user.changeEmail(EmailAddress.of("b@x.org"), NOW.minusNanos(1000)))
                .withMessageContaining("before createdAt");
        assertThat(user.getEmail().value()).isEqualTo("alice@example.com");
        assertThat(user.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void changeRoleChangesOnlyRoleAndUpdatedAt() {
        User user = newUser();
        Instant later = NOW.plusSeconds(60);

        assertThat(user.changeRole(Role.ORGANISER, later)).isTrue();

        assertThat(user.getRole()).isEqualTo(Role.ORGANISER);
        assertThat(user.getUpdatedAt()).isEqualTo(later);
        assertThat(user.getCreatedAt()).isEqualTo(NOW);
        assertThat(user.getEmail().value()).isEqualTo("alice@example.com");
        assertThat(user.getPasswordHash()).isEqualTo(HASH);
        assertThat(user.getDisplayName()).isEqualTo("Alice");
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
    }

    @Test
    void changeRoleToTheCurrentRoleChangesNothing() {
        User user = newUser();

        assertThat(user.changeRole(Role.CUSTOMER, NOW.plusSeconds(60))).isFalse();

        assertThat(user.getRole()).isEqualTo(Role.CUSTOMER);
        assertThat(user.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void changeRoleRejectsNullAndTimeBeforeCreationWithoutChangingTheUser() {
        User user = newUser();

        assertThatIllegalArgumentException().isThrownBy(() -> user.changeRole(null, NOW));
        assertThatIllegalArgumentException().isThrownBy(() -> user.changeRole(Role.ORGANISER, null));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> user.changeRole(Role.ORGANISER, NOW.minusNanos(1000)))
                .withMessageContaining("before createdAt");
        assertThat(user.getRole()).isEqualTo(Role.CUSTOMER);
        assertThat(user.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void suspendAndReactivateChangeOnlyStatusAndUpdatedAt() {
        User user = newUser();
        user.changeRole(Role.ORGANISER, NOW.plusSeconds(1));
        Instant suspendedAt = NOW.plusSeconds(60);
        Instant reactivatedAt = NOW.plusSeconds(120);

        assertThat(user.suspend(suspendedAt)).isTrue();
        assertThat(user.getStatus()).isEqualTo(UserStatus.SUSPENDED);
        assertThat(user.getUpdatedAt()).isEqualTo(suspendedAt);

        assertThat(user.reactivate(reactivatedAt)).isTrue();
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(user.getUpdatedAt()).isEqualTo(reactivatedAt);

        assertThat(user.getRole()).isEqualTo(Role.ORGANISER);
        assertThat(user.getEmail().value()).isEqualTo("alice@example.com");
        assertThat(user.getPasswordHash()).isEqualTo(HASH);
        assertThat(user.getDisplayName()).isEqualTo("Alice");
        assertThat(user.getCreatedAt()).isEqualTo(NOW);
    }

    @Test
    void repeatedStatusTransitionsChangeNothing() {
        User user = newUser();

        assertThat(user.reactivate(NOW.plusSeconds(10))).isFalse();
        assertThat(user.getUpdatedAt()).isEqualTo(NOW);

        user.suspend(NOW.plusSeconds(20));
        assertThat(user.suspend(NOW.plusSeconds(30))).isFalse();
        assertThat(user.getStatus()).isEqualTo(UserStatus.SUSPENDED);
        assertThat(user.getUpdatedAt()).isEqualTo(NOW.plusSeconds(20));
    }

    @Test
    void statusTransitionsRejectMissingOrEarlyTimesWithoutChangingTheUser() {
        User user = newUser();

        assertThatIllegalArgumentException().isThrownBy(() -> user.suspend(null));
        assertThatIllegalArgumentException().isThrownBy(() -> user.suspend(NOW.minusNanos(1000)))
                .withMessageContaining("before createdAt");
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        user.suspend(NOW.plusSeconds(1));
        assertThatIllegalArgumentException().isThrownBy(() -> user.reactivate(NOW.minusNanos(1000)));
        assertThat(user.getStatus()).isEqualTo(UserStatus.SUSPENDED);
    }

    @Test
    void toStringNeverContainsThePasswordHashOrEmail() {
        assertThat(newUser().toString()).doesNotContain(HASH).doesNotContain("alice@example.com");
    }
}
