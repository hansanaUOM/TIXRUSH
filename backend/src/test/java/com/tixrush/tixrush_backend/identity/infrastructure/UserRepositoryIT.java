package com.tixrush.tixrush_backend.identity.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tixrush.tixrush_backend.identity.domain.EmailAddress;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.identity.domain.UserStatus;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T013: the {@code users} table (Flyway V2) and {@link UserRepository} against real MySQL ({@code tixrush_test_db}).
 *
 * <p>Deliberately not {@code @Transactional}: every save is flushed and committed, so constraint checks really run in
 * MySQL. There is no application-level duplicate check anywhere, so a rejected duplicate can only come from the
 * database; the tests additionally assert the MySQL error code and constraint name in the exception chain.
 */
@MySqlIntegrationTest
class UserRepositoryIT {

    /** MySQL error codes: duplicate entry for a unique key; CHECK constraint violated. */
    private static final int ER_DUP_ENTRY = 1062;
    private static final int ER_CHECK_CONSTRAINT_VIOLATED = 3819;

    private static final String HASH = "{bcrypt}$2a$10$0123456789012345678901uabcdefghijklmnopqrstuvwxyzABCDE";
    private static final Instant CREATED = Instant.parse("2026-12-19T10:15:30.123456Z");

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @BeforeEach
    void cleanDatabase() {
        databaseCleaner.clean();
    }

    private static User user(String rawEmail) {
        return new User(EmailAddress.of(rawEmail), HASH, "Alice", Role.CUSTOMER, CREATED);
    }

    // --- save and lookup -------------------------------------------------------------------------------------------

    @Test
    void savesAUserAndFindsItByEmail() {
        User saved = userRepository.saveAndFlush(user("alice@example.com"));

        assertThat(saved.getId()).isNotNull().isPositive();

        User found = userRepository.findByEmail(EmailAddress.of("alice@example.com")).orElseThrow();
        assertThat(found.getId()).isEqualTo(saved.getId());
        assertThat(found.getEmail().value()).isEqualTo("alice@example.com");
        assertThat(found.getPasswordHash()).isEqualTo(HASH);
        assertThat(found.getDisplayName()).isEqualTo("Alice");
        assertThat(found.getRole()).isEqualTo(Role.CUSTOMER);
        assertThat(found.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(found.getCreatedAt()).isEqualTo(CREATED);
        assertThat(found.getUpdatedAt()).isEqualTo(CREATED);
    }

    @Test
    void storesTheNormalisedEmailAndFindsItWithDifferentlyCasedPaddedInput() {
        Long id = userRepository.saveAndFlush(user("  Alice@Example.COM ")).getId();

        String stored = jdbcTemplate.queryForObject("SELECT email FROM users WHERE id = ?", String.class, id);
        assertThat(stored).isEqualTo("alice@example.com");

        assertThat(userRepository.findByEmail(EmailAddress.of("\tALICE@example.com  ")))
                .hasValueSatisfying(found -> assertThat(found.getId()).isEqualTo(id));
        assertThat(userRepository.findByEmail(EmailAddress.of("aLiCe@ExAmPlE.cOm")))
                .hasValueSatisfying(found -> assertThat(found.getId()).isEqualTo(id));
    }

    @Test
    void findByEmailReturnsEmptyForAnUnknownAddress() {
        userRepository.saveAndFlush(user("alice@example.com"));

        assertThat(userRepository.findByEmail(EmailAddress.of("bob@example.com"))).isEmpty();
    }

    @Test
    void storesTimestampsAsUtcWithMicrosecondPrecision() {
        Instant withNanos = Instant.parse("2026-01-02T03:04:05.123456789Z");
        Long id = userRepository.saveAndFlush(
                new User(EmailAddress.of("t@example.com"), HASH, "T", Role.ORGANISER, withNanos)).getId();

        Map<String, Object> raw = jdbcTemplate.queryForMap("""
                SELECT DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f') AS created,
                       DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s.%f') AS updated,
                       role, status
                FROM users WHERE id = ?""", id);

        // The literal column values are the UTC wall-clock time, independent of the MySQL session/JVM time zone.
        assertThat(raw).containsEntry("created", "2026-01-02 03:04:05.123456")
                .containsEntry("updated", "2026-01-02 03:04:05.123456")
                .containsEntry("role", "ORGANISER")
                .containsEntry("status", "ACTIVE");
        assertThat(userRepository.findById(id).orElseThrow().getCreatedAt())
                .isEqualTo(Instant.parse("2026-01-02T03:04:05.123456Z"));
    }

    @Test
    void changedEmailIsPersistedNormalisedWithNewUpdatedAt() {
        User user = userRepository.saveAndFlush(user("alice@example.com"));
        Instant later = CREATED.plusSeconds(3600);

        user.changeEmail(EmailAddress.of(" Alice.New@Example.com"), later);
        userRepository.saveAndFlush(user);

        User reloaded = userRepository.findByEmail(EmailAddress.of("alice.new@example.com")).orElseThrow();
        assertThat(reloaded.getId()).isEqualTo(user.getId());
        assertThat(reloaded.getCreatedAt()).isEqualTo(CREATED);
        assertThat(reloaded.getUpdatedAt()).isEqualTo(later);
        assertThat(userRepository.findByEmail(EmailAddress.of("alice@example.com"))).isEmpty();
    }

    // --- uniqueness enforced by MySQL ------------------------------------------------------------------------------

    @Test
    void secondUserWithSameEmailInDifferentCaseIsRejectedByTheUniqueConstraint() {
        userRepository.saveAndFlush(user("alice@example.com"));

        assertThatThrownBy(() -> userRepository.saveAndFlush(user("  ALICE@Example.Com ")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertMySqlError(ex, ER_DUP_ENTRY, "uk_users_email"));

        assertThat(countUsers()).isEqualTo(1);
    }

    @Test
    void changingEmailToAnotherUsersAddressIsRejectedByTheUniqueConstraint() {
        userRepository.saveAndFlush(user("alice@example.com"));
        User bob = userRepository.saveAndFlush(user("bob@example.com"));

        bob.changeEmail(EmailAddress.of("Alice@EXAMPLE.com"), CREATED.plusSeconds(1));

        assertThatThrownBy(() -> userRepository.saveAndFlush(bob))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertMySqlError(ex, ER_DUP_ENTRY, "uk_users_email"));
    }

    @Test
    void plainSqlDuplicateBypassingJavaIsRejectedByTheDatabase() {
        insertWithSql("carol@example.com", "CUSTOMER", "ACTIVE");

        assertThatThrownBy(() -> insertWithSql("carol@example.com", "ADMIN", "ACTIVE"))
                .isInstanceOf(DuplicateKeyException.class)
                .satisfies(ex -> assertMySqlError(ex, ER_DUP_ENTRY, "uk_users_email"));
        assertThat(countUsers()).isEqualTo(1);
    }

    @Test
    void concurrentInsertsOfTheSameEmailInDifferentCasesLeaveExactlyOneUser() throws Exception {
        int threads = 8;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String variant = (i % 2 == 0 ? "Dave@Example.com" : " DAVE@EXAMPLE.COM ") + " ".repeat(i % 3);
                Callable<Boolean> insert = () -> {
                    startGate.await();
                    try {
                        userRepository.saveAndFlush(user(variant));
                        return true;
                    } catch (DataIntegrityViolationException ex) {
                        assertMySqlError(ex, ER_DUP_ENTRY, "uk_users_email");
                        return false;
                    }
                };
                results.add(executor.submit(insert));
            }
            startGate.countDown();

            int successes = 0;
            for (Future<Boolean> result : results) {
                if (result.get(30, TimeUnit.SECONDS)) {
                    successes++;
                }
            }
            assertThat(successes).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
        assertThat(jdbcTemplate.queryForList("SELECT email FROM users", String.class))
                .containsExactly("dave@example.com");
    }

    // --- schema rules that do not depend on Java -------------------------------------------------------------------

    @Test
    void emailColumnHasAnExplicitCaseInsensitiveAccentSensitiveCollationAndAUniqueIndex() {
        String collation = jdbcTemplate.queryForObject("""
                SELECT collation_name FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'users' AND column_name = 'email'""", String.class);
        assertThat(collation).isEqualTo("utf8mb4_0900_as_ci");

        List<Map<String, Object>> index = jdbcTemplate.queryForList("""
                SELECT non_unique, column_name FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'users' AND index_name = 'uk_users_email'""");
        assertThat(index).singleElement().satisfies(row -> {
            assertThat(((Number) row.get("non_unique")).intValue()).isZero();
            assertThat(row.get("column_name")).isEqualTo("email");
        });

        // What the collation means for the unique index: case is ignored, accents are not.
        assertThat(jdbcTemplate.queryForObject(
                "SELECT 'ALICE@EXAMPLE.COM' = 'alice@example.com' COLLATE utf8mb4_0900_as_ci", Integer.class))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT 'josé@example.com' = 'jose@example.com' COLLATE utf8mb4_0900_as_ci", Integer.class))
                .isZero();
    }

    @Test
    void addressesDifferingOnlyInAccentsAreDistinctUsers() {
        userRepository.saveAndFlush(user("jose@example.com"));
        userRepository.saveAndFlush(user("José@Example.com"));

        assertThat(countUsers()).isEqualTo(2);
        assertThat(userRepository.findByEmail(EmailAddress.of("JOSÉ@example.com")))
                .hasValueSatisfying(u -> assertThat(u.getEmail().value()).isEqualTo("josé@example.com"));
    }

    @Test
    void databaseRejectsAnEmailThatIsNotStoredNormalised() {
        assertRejectedByCheck(() -> insertWithSql("Erin@Example.com", "CUSTOMER", "ACTIVE"), "ck_users_email_normalised");
        assertRejectedByCheck(() -> insertWithSql(" erin@example.com", "CUSTOMER", "ACTIVE"), "ck_users_email_normalised");
        assertRejectedByCheck(() -> insertWithSql("", "CUSTOMER", "ACTIVE"), "ck_users_email_not_blank");
        assertThat(countUsers()).isZero();
    }

    @Test
    void databaseAcceptsOnlyTheExactEnumNamesForRoleAndStatus() {
        assertRejectedByCheck(() -> insertWithSql("f@example.com", "customer", "ACTIVE"), "ck_users_role");
        assertRejectedByCheck(() -> insertWithSql("f@example.com", "SUPERUSER", "ACTIVE"), "ck_users_role");
        assertRejectedByCheck(() -> insertWithSql("f@example.com", "CUSTOMER", "active"), "ck_users_status");

        for (Role role : Role.values()) {
            for (UserStatus status : UserStatus.values()) {
                String email = (role + "." + status + "@example.com").toLowerCase(Locale.ROOT);
                insertWithSql(email, role.name(), status.name());
            }
        }
        assertThat(countUsers()).isEqualTo(Role.values().length * UserStatus.values().length);
    }

    // --- helpers ---------------------------------------------------------------------------------------------------

    private void insertWithSql(String email, String role, String status) {
        jdbcTemplate.update("""
                INSERT INTO users (email, password_hash, display_name, role, status, created_at, updated_at)
                VALUES (?, ?, 'SQL user', ?, ?, '2026-12-19 10:00:00.000000', '2026-12-19 10:00:00.000000')""",
                email, HASH, role, status);
    }

    /**
     * Asserts that MySQL rejected the statement with a CHECK constraint violation (error 3819). Spring's JDBC error
     * translation does not map MySQL 3819 (SQLState HY000) to {@code DataIntegrityViolationException}; JdbcTemplate
     * throws {@code UncategorizedSQLException}, so only the {@link DataAccessException} base type is asserted here.
     */
    private static void assertRejectedByCheck(ThrowingCallable statement, String constraintName) {
        assertThatThrownBy(statement)
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> assertMySqlError(ex, ER_CHECK_CONSTRAINT_VIOLATED, constraintName));
    }

    private long countUsers() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Long.class);
    }

    /** Asserts that MySQL itself raised the error: the SQLException in the chain has the code and names the constraint. */
    private static void assertMySqlError(Throwable thrown, int expectedErrorCode, String constraintName) {
        SQLException sqlException = null;
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql) {
                sqlException = sql;
            }
        }
        if (sqlException == null) {
            throw new AssertionError("Expected a SQLException in the cause chain of " + thrown, thrown);
        }
        assertThat(sqlException.getErrorCode()).isEqualTo(expectedErrorCode);
        assertThat(sqlException.getMessage()).contains(constraintName);
    }
}
