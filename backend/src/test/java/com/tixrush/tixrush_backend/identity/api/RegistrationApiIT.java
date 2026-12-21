package com.tixrush.tixrush_backend.identity.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/**
 * {@code POST /api/v1/auth/register} end to end in the full application (security chain, validation, service,
 * Hibernate, real MySQL {@code tixrush_test_db}). Not {@code @Transactional}: every registration commits its own
 * transaction, so duplicate detection is done by the real {@code uk_users_email} constraint, also under concurrency.
 */
@MySqlIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class RegistrationApiIT {

    private static final String URL = "/api/v1/auth/register";
    private static final String PASSWORD = "test-only-Passw0rd!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @BeforeEach
    void cleanDatabase() {
        databaseCleaner.clean();
    }

    private ResultActions register(String email, String password, String displayName) throws Exception {
        return registerJson("{\"email\":\"" + email + "\",\"password\":\"" + password + "\",\"displayName\":\""
                + displayName + "\"}");
    }

    private ResultActions registerJson(String json) throws Exception {
        return mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private long countUsers() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Long.class);
    }

    // --- successful registration -----------------------------------------------------------------------------------

    @Test
    void validRegistrationCreatesAnActiveCustomerWithAnEncodedPassword(CapturedOutput output) throws Exception {
        MvcResult result = register("  Alice@Example.COM ", PASSWORD, "Alice")
                .andExpect(status().isCreated())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.displayName").value("Alice"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn();
        String responseBody = result.getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(responseBody, "$.id")).longValue();
        String createdAt = JsonPath.read(responseBody, "$.createdAt");

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT id, email, password_hash, display_name, role, status,"
                        + " DATE_FORMAT(created_at, '%Y-%m-%dT%H:%i:%s.%fZ') AS created FROM users");
        assertThat(((Number) row.get("id")).longValue()).isEqualTo(id);
        assertThat(row).containsEntry("email", "alice@example.com")
                .containsEntry("display_name", "Alice")
                .containsEntry("role", "CUSTOMER")
                .containsEntry("status", "ACTIVE");
        // The stored DATETIME(6) is the UTC instant returned in the response.
        assertThat(Instant.parse(createdAt)).isEqualTo(Instant.parse((String) row.get("created")));

        String hash = (String) row.get("password_hash");
        assertThat(hash).startsWith("{bcrypt}$2a$10$").isNotEqualTo(PASSWORD).doesNotContain(PASSWORD);
        assertThat(passwordEncoder.matches(PASSWORD, hash)).isTrue();
        assertThat(passwordEncoder.matches("test-only-wrong", hash)).isFalse();

        assertThat(responseBody).doesNotContain(PASSWORD).doesNotContain(hash).doesNotContain("$2a$")
                .doesNotContainIgnoringCase("password");
        assertThat(output.getAll()).doesNotContain(PASSWORD).doesNotContain(hash);
    }

    @Test
    void clientSuppliedRoleCannotCreateAnAdministrator() throws Exception {
        registerJson("{\"email\":\"mallory@example.com\",\"password\":\"" + PASSWORD
                + "\",\"displayName\":\"Mallory\",\"role\":\"ADMIN\",\"status\":\"ACTIVE\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("CUSTOMER"));

        assertThat(jdbcTemplate.queryForList("SELECT role FROM users", String.class)).containsExactly("CUSTOMER");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE role <> 'CUSTOMER'", Long.class))
                .isZero();
    }

    @Test
    void multiBytePasswordWithinTheByteLimitIsStoredAndVerifiable() throws Exception {
        String password = "é".repeat(36); // 72 bytes: the largest accepted
        register("bytes@example.com", password, "Bytes").andExpect(status().isCreated());

        String hash = jdbcTemplate.queryForObject("SELECT password_hash FROM users", String.class);
        assertThat(passwordEncoder.matches(password, hash)).isTrue();
    }

    // --- duplicates ------------------------------------------------------------------------------------------------

    @Test
    void registeringTheSameEmailAgainReturns409AndKeepsOneRow() throws Exception {
        register("alice@example.com", PASSWORD, "Alice").andExpect(status().isCreated());
        String originalHash = jdbcTemplate.queryForObject("SELECT password_hash FROM users", String.class);

        MvcResult result = register("alice@example.com", "test-only-Other1!", "Impostor")
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_REGISTERED"))
                .andExpect(jsonPath("$.status").value(409))
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .doesNotContain("uk_users_email").doesNotContain("Duplicate entry").doesNotContain("SQL");
        assertThat(countUsers()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT display_name FROM users", String.class)).isEqualTo("Alice");
        assertThat(jdbcTemplate.queryForObject("SELECT password_hash FROM users", String.class)).isEqualTo(originalHash);
    }

    @Test
    void caseAndWhitespaceVariantsOfTheSameEmailAreDuplicates() throws Exception {
        register("alice@example.com", PASSWORD, "Alice").andExpect(status().isCreated());

        for (String variant : List.of("ALICE@EXAMPLE.COM", "  Alice@Example.com  ", "\\tAlIcE@eXaMpLe.CoM")) {
            register(variant, PASSWORD, "Alice again")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_REGISTERED"));
        }
        assertThat(jdbcTemplate.queryForList("SELECT email FROM users", String.class))
                .containsExactly("alice@example.com");
    }

    @Test
    void concurrentRegistrationsOfTheSameNormalisedEmailCreateExactlyOneUser() throws Exception {
        int threads = 8;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<Integer>> statuses = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                String email = switch (i % 3) {
                    case 0 -> "dave@example.com";
                    case 1 -> "DAVE@Example.COM";
                    default -> "  Dave@example.com ";
                };
                Callable<Integer> attempt = () -> {
                    startGate.await();
                    MvcResult result = register(email, PASSWORD, "Dave").andReturn();
                    if (result.getResponse().getStatus() == 409) {
                        assertThat(result.getResponse().getContentAsString())
                                .contains("\"code\":\"EMAIL_ALREADY_REGISTERED\"");
                    }
                    return result.getResponse().getStatus();
                };
                statuses.add(executor.submit(attempt));
            }
            startGate.countDown();

            List<Integer> results = new ArrayList<>();
            for (Future<Integer> status : statuses) {
                results.add(status.get(60, TimeUnit.SECONDS));
            }
            assertThat(results).filteredOn(s -> s == 201).hasSize(1);
            assertThat(results).filteredOn(s -> s == 409).hasSize(threads - 1);
        } finally {
            executor.shutdownNow();
        }
        assertThat(jdbcTemplate.queryForList("SELECT email FROM users", String.class))
                .containsExactly("dave@example.com");
    }

    // --- invalid input ---------------------------------------------------------------------------------------------

    @Test
    void invalidRequestsAreRejectedAndCreateNoRows() throws Exception {
        String longEmail = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(62);
        List<String> invalidBodies = List.of(
                "{}",
                "{\"email\":\"\",\"password\":\"\",\"displayName\":\"\"}",
                "{\"email\":\"not-an-email\",\"password\":\"" + PASSWORD + "\",\"displayName\":\"X\"}",
                "{\"email\":\"" + longEmail + "\",\"password\":\"" + PASSWORD + "\",\"displayName\":\"X\"}",
                "{\"email\":\"x@example.com\",\"password\":\"short7!\",\"displayName\":\"X\"}",
                "{\"email\":\"x@example.com\",\"password\":\"" + "p".repeat(73) + "\",\"displayName\":\"X\"}",
                "{\"email\":\"x@example.com\",\"password\":\"" + "é".repeat(37) + "\",\"displayName\":\"X\"}",
                "{\"email\":\"x@example.com\",\"password\":\"" + PASSWORD + "\",\"displayName\":\"" + "n".repeat(101)
                        + "\"}");

        for (String body : invalidBodies) {
            registerJson(body).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        registerJson("{\"email\":").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

        assertThat(countUsers()).isZero();
    }
}
