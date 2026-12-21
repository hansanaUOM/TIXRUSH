package com.tixrush.tixrush_backend.identity.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Instant;

import com.tixrush.tixrush_backend.identity.domain.EmailAddress;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@link UserConstraintViolations} against exception chains produced by real MySQL statements: only a violation of
 * {@code uk_users_email} counts as a duplicate email, not other duplicate keys (same MySQL error 1062) or other
 * integrity failures.
 */
@MySqlIntegrationTest
class UserConstraintViolationsIT {

    private static final String INSERT_SQL = "INSERT INTO users (%s email, password_hash, display_name, role, status,"
            + " created_at, updated_at) VALUES (%s ?, '{bcrypt}h', ?, 'CUSTOMER', 'ACTIVE', '2026-12-20', '2026-12-20')";

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    private User existing;

    @BeforeEach
    void setUp() {
        databaseCleaner.clean();
        existing = userRepository.saveAndFlush(new User(EmailAddress.of("alice@example.com"), "{bcrypt}h", "Alice",
                Role.CUSTOMER, Instant.parse("2026-12-20T00:00:00Z")));
    }

    @Test
    void duplicateEmailThroughJpaIsRecognised() {
        var ex = catchThrowableOfType(DataIntegrityViolationException.class, () -> userRepository.saveAndFlush(
                new User(EmailAddress.of("ALICE@example.com"), "{bcrypt}h", "A2", Role.CUSTOMER, Instant.EPOCH)));

        assertThat(UserConstraintViolations.isDuplicateEmail(ex)).isTrue();
    }

    @Test
    void duplicateEmailThroughPlainJdbcIsRecognised() {
        var ex = catchThrowableOfType(DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(INSERT_SQL.formatted("", ""), "alice@example.com", "A2"));

        assertThat(UserConstraintViolations.isDuplicateEmail(ex)).isTrue();
    }

    @Test
    void duplicatePrimaryKeyIsNotADuplicateEmailAlthoughItIsAlsoMysqlError1062() {
        var ex = catchThrowableOfType(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                INSERT_SQL.formatted("id,", "?,"), existing.getId(), "bob@example.com", "Bob"));

        assertThat(ex.getMessage()).contains("PRIMARY");
        assertThat(UserConstraintViolations.isDuplicateEmail(ex)).isFalse();
    }

    @Test
    void notNullViolationIsNotADuplicateEmail() {
        var ex = catchThrowableOfType(DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(INSERT_SQL.formatted("", ""), "carol@example.com", null));

        assertThat(UserConstraintViolations.isDuplicateEmail(ex)).isFalse();
    }
}
