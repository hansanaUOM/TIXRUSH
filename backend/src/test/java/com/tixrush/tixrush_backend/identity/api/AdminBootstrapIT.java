package com.tixrush.tixrush_backend.identity.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.tixrush.tixrush_backend.TixrushBackendApplication;
import com.tixrush.tixrush_backend.identity.application.AdminBootstrapService;
import com.tixrush.tixrush_backend.identity.application.AdminBootstrapService.Outcome;
import com.tixrush.tixrush_backend.identity.application.UserRegistrationService;
import com.tixrush.tixrush_backend.identity.domain.EmailAddress;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

import org.assertj.core.api.AbstractThrowableAssert;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Admin bootstrap (T018) against MySQL ({@code tixrush_test_db}).
 *
 * <p>Startup behaviour is tested by starting the <em>whole application</em> separately for each scenario
 * ({@link SpringApplicationBuilder}, {@code test} profile, random port), with the bootstrap settings passed as
 * command-line arguments. Each start is a fresh context, so Spring's test-context cache cannot leak settings between
 * scenarios, and nothing depends on the developer's {@code backend/.env} (the {@code test} profile blanks the
 * settings; command-line arguments take precedence). This test's own context (bootstrap off) provides the
 * {@link JdbcTemplate} to inspect the database, and the service for the concurrency check.
 */
@MySqlIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class AdminBootstrapIT {

    private static final String PASSWORD = "test-only-Bootstrap-Passw0rd";
    private static final String EMAIL_PROPERTY = "--tixrush.identity.admin-bootstrap.email=";
    private static final String PASSWORD_PROPERTY = "--tixrush.identity.admin-bootstrap.password=";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private AdminBootstrapService bootstrapService;

    @Autowired
    private UserRegistrationService registrationService;

    @BeforeEach
    void cleanDatabase() {
        databaseCleaner.clean();
    }

    /** Starts and stops the full application with these extra command-line arguments. */
    private static void startAndStop(String... args) {
        List<String> all = new ArrayList<>(List.of("--server.port=0", "--spring.main.banner-mode=off"));
        all.addAll(List.of(args));
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(TixrushBackendApplication.class)
                .profiles("test").run(all.toArray(String[]::new))) {
            assertThat(context.isActive()).isTrue();
        }
    }

    /** The exception that stopped startup (Boot may or may not wrap a runner's exception). */
    private static AbstractThrowableAssert<?, ? extends Throwable> assertStartupFails(String... args) {
        Throwable thrown = catchThrowable(() -> startAndStop(args));
        assertThat(thrown).as("startup should fail").isNotNull();
        return assertThat(NestedExceptionUtils.getMostSpecificCause(thrown));
    }

    private long count(String where) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users" + where, Long.class);
    }

    private List<Map<String, Object>> admins() {
        return jdbcTemplate.queryForList("SELECT id, email, password_hash, display_name, role, status, created_at, "
                + "updated_at FROM users WHERE role = 'ADMIN'");
    }

    @Test
    void withoutSettingsTheApplicationStartsAndCreatesNothing() {
        startAndStop();
        assertThat(count("")).isZero();
    }

    @Test
    void testProfileIgnoresBootstrapVariablesFromTheEnvironmentOrDotEnv() {
        // Simulates ADMIN_BOOTSTRAP_* coming from backend/.env or the OS: the test profile must not act on them.
        startAndStop("--ADMIN_BOOTSTRAP_EMAIL=dotenv.admin@example.com", "--ADMIN_BOOTSTRAP_PASSWORD=" + PASSWORD);
        assertThat(count("")).isZero();
    }

    @Test
    void createsExactlyOneActiveAdminOnceAndNeverChangesIt(CapturedOutput output) {
        startAndStop(EMAIL_PROPERTY + "  Root.Admin@Example.COM ", PASSWORD_PROPERTY + PASSWORD);

        List<Map<String, Object>> admins = admins();
        assertThat(admins).hasSize(1);
        Map<String, Object> admin = admins.get(0);
        assertThat(admin.get("email")).isEqualTo("root.admin@example.com");
        assertThat(admin.get("status")).isEqualTo("ACTIVE");
        assertThat(admin.get("display_name")).isEqualTo("Administrator");
        String hash = (String) admin.get("password_hash");
        assertThat(hash).startsWith("{bcrypt}$2").hasSize(68).doesNotContain(PASSWORD);
        assertThat(passwordEncoder.matches(PASSWORD, hash)).isTrue();
        assertThat(count("")).isEqualTo(1);
        assertThat(output.getAll()).contains("Admin bootstrap: created administrator account id=" + admin.get("id")
                + ", email=root.admin@example.com").doesNotContain(PASSWORD).doesNotContain(hash);

        // Restart with the same settings, then with different ones, then without: nothing changes.
        startAndStop(EMAIL_PROPERTY + "root.admin@example.com", PASSWORD_PROPERTY + PASSWORD);
        startAndStop(EMAIL_PROPERTY + "other.admin@example.com", PASSWORD_PROPERTY + "test-only-Other-Passw0rd");
        startAndStop();

        assertThat(admins()).containsExactly(admin);
        assertThat(count("")).isEqualTo(1);
        assertThat(output.getAll()).contains("an administrator account already exists; nothing changed")
                .doesNotContain("test-only-Other-Passw0rd");
    }

    @Test
    void existingAdminWithTheConfiguredEmailKeepsItsPassword() {
        registrationService.registerCustomer("admin@example.com", "test-only-Original-Passw0rd", "Original Admin");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN'");
        Map<String, Object> before = admins().get(0);

        startAndStop(EMAIL_PROPERTY + "admin@example.com", PASSWORD_PROPERTY + PASSWORD);

        assertThat(admins()).containsExactly(before);
        assertThat(passwordEncoder.matches("test-only-Original-Passw0rd", (String) before.get("password_hash")))
                .isTrue();
    }

    @Test
    void emailOfAnExistingCustomerStopsStartupWithoutPromotingIt(CapturedOutput output) {
        registrationService.registerCustomer("taken@example.com", "test-only-Customer-Passw0rd", "Cora");
        Map<String, Object> before = jdbcTemplate.queryForMap("SELECT * FROM users");

        assertStartupFails(EMAIL_PROPERTY + "Taken@Example.com", PASSWORD_PROPERTY + PASSWORD)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Admin bootstrap failed: the email configured in ADMIN_BOOTSTRAP_EMAIL already belongs to "
                        + "an existing non-admin account. Bootstrap never promotes or changes existing accounts. "
                        + "Configure an email that is not registered yet, or remove ADMIN_BOOTSTRAP_EMAIL and "
                        + "ADMIN_BOOTSTRAP_PASSWORD.");

        assertThat(jdbcTemplate.queryForMap("SELECT * FROM users")).isEqualTo(before);
        assertThat(count(" WHERE role = 'ADMIN'")).isZero();
        assertThat(output.getAll()).doesNotContain(PASSWORD).doesNotContain((String) before.get("password_hash"));
    }

    @Test
    void onlyOneVariableStopsStartup(CapturedOutput output) {
        assertStartupFails(PASSWORD_PROPERTY + PASSWORD).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("partially configured")
                .hasMessageContaining("Missing or blank: ADMIN_BOOTSTRAP_EMAIL");
        assertStartupFails(EMAIL_PROPERTY + "admin@example.com")
                .hasMessageContaining("Missing or blank: ADMIN_BOOTSTRAP_PASSWORD");

        assertThat(count("")).isZero();
        assertThat(output.getAll()).doesNotContain(PASSWORD);
    }

    @Test
    void invalidValuesStopStartupWithoutShowingThem(CapturedOutput output) {
        assertStartupFails(EMAIL_PROPERTY + "not-an-email", PASSWORD_PROPERTY + PASSWORD)
                .hasMessageContaining("ADMIN_BOOTSTRAP_EMAIL is invalid");
        String tooLong = "é".repeat(37) + "-test-only";
        assertStartupFails(EMAIL_PROPERTY + "admin@example.com", PASSWORD_PROPERTY + tooLong)
                .hasMessageContaining("ADMIN_BOOTSTRAP_PASSWORD is invalid");

        assertThat(count("")).isZero();
        assertThat(output.getAll()).doesNotContain(PASSWORD).doesNotContain(tooLong).doesNotContain("not-an-email");
    }

    @Test
    void concurrentBootstrapsWithTheSameEmailCreateOneAdmin() throws Exception {
        int threads = 6;
        EmailAddress email = EmailAddress.of("race.admin@example.com");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Outcome>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Callable<Outcome> attempt = () -> {
                    start.await();
                    return bootstrapService.bootstrapAdmin(email, PASSWORD);
                };
                results.add(pool.submit(attempt));
            }
            start.countDown();
            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> result : results) {
                outcomes.add(result.get(60, TimeUnit.SECONDS));
            }
            assertThat(outcomes).containsOnlyOnce(Outcome.CREATED);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("")).isEqualTo(1);
        assertThat(count(" WHERE role = 'ADMIN'")).isEqualTo(1);
    }
}
