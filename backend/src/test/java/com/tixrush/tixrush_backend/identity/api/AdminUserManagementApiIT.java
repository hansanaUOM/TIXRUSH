package com.tixrush.tixrush_backend.identity.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import com.tixrush.tixrush_backend.identity.application.UserManagementService;
import com.tixrush.tixrush_backend.identity.application.UserRoleService;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * T019 end to end against MySQL ({@code tixrush_test_db}): listing (database pagination, search, role filter),
 * suspension and reactivation with real issued tokens, and their effect on login. Accounts that log in are registered
 * through the API; extra accounts for paging/search are inserted with SQL in the test database only.
 */
@MySqlIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class AdminUserManagementApiIT {

    private static final String PASSWORD = "test-only-Passw0rd!";
    private static final String USERS = "/api/v1/admin/users";
    private static final String DUMMY_HASH = "{bcrypt}$2a$10$test.only.not.a.real.hash.0000000000000000000000000000";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private UserManagementService userManagementService;

    @Autowired
    private UserRoleService userRoleService;

    private long adminId;
    private long aliceId;
    private long bobId;
    private String adminToken;

    @BeforeEach
    void createAccounts() throws Exception {
        databaseCleaner.clean();
        adminId = register("admin@example.com", "Ada Admin");
        aliceId = register("alice@example.com", "Alice Smith");
        bobId = register("bob@example.com", "Bob Jones");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", adminId);
        jdbcTemplate.update("UPDATE users SET role = 'ORGANISER' WHERE id = ?", bobId);
        adminToken = token("admin@example.com");
    }

    private long register(String email, String displayName) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
                                + "\",\"displayName\":\"" + displayName + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private MvcResult login(String email) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}")).andReturn();
    }

    private String token(String email) throws Exception {
        MvcResult result = login(email);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }

    /** Inserts an account directly (no login needed), with the same normalised-email rules as the application. */
    private long insert(String email, String displayName, String role) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbcTemplate.update("INSERT INTO users (email, password_hash, display_name, role, status, created_at, "
                + "updated_at) VALUES (?, ?, ?, ?, 'ACTIVE', ?, ?)", email, DUMMY_HASH, displayName, role, now, now);
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, String token) throws Exception {
        return mockMvc.perform(request.header(CorrelationIdFilter.HEADER, "admin-it")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private List<String> emails(MockHttpServletRequestBuilder request) throws Exception {
        String body = perform(request, adminToken).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        return JsonPath.read(body, "$.content[*].email");
    }

    private Map<String, Object> row(long id) {
        return jdbcTemplate.queryForMap("SELECT email, password_hash, display_name, role, status, created_at, "
                + "updated_at FROM users WHERE id = ?", id);
    }

    // --- list ---------------------------------------------------------------------------------------------------

    @Test
    void adminListsAllUsersOrderedByIdWithSafeFieldsOnly() throws Exception {
        MvcResult result = perform(get(USERS), adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.content[0].id").value(adminId))
                .andExpect(jsonPath("$.content[0].role").value("ADMIN"))
                .andExpect(jsonPath("$.content[1].id").value(aliceId))
                .andExpect(jsonPath("$.content[2].id").value(bobId))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        List<Map<String, Object>> content = JsonPath.read(body, "$.content");
        for (Map<String, Object> user : content) {
            assertThat(user).containsOnlyKeys("id", "email", "displayName", "role", "status", "createdAt");
        }
        for (Map<String, Object> stored : jdbcTemplate.queryForList("SELECT password_hash FROM users")) {
            assertThat(body).doesNotContain((String) stored.get("password_hash"));
        }
        assertThat(body).doesNotContainIgnoringCase("password").doesNotContain("bcrypt");
    }

    @Test
    void paginationIsDoneByTheDatabase() throws Exception {
        for (int i = 1; i <= 22; i++) {
            insert(String.format("bulk%02d@example.com", i), "Bulk " + i, "CUSTOMER");
        }
        // 25 users: pages of 10 → 10, 10, 5.
        perform(get(USERS).param("size", "10"), adminToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(10))
                .andExpect(jsonPath("$.totalElements").value(25))
                .andExpect(jsonPath("$.totalPages").value(3));
        List<String> lastPage = emails(get(USERS).param("size", "10").param("page", "2"));
        assertThat(lastPage).hasSize(5).first().isEqualTo("bulk18@example.com");
        assertThat(lastPage).last().isEqualTo("bulk22@example.com");
        perform(get(USERS).param("size", "10").param("page", "3"), adminToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(25));
        // Pages do not overlap and together contain every user exactly once.
        List<String> all = new java.util.ArrayList<>();
        for (int page = 0; page < 3; page++) {
            all.addAll(emails(get(USERS).param("size", "10").param("page", String.valueOf(page))));
        }
        assertThat(all).hasSize(25).doesNotHaveDuplicates();
    }

    @Test
    void paginationParametersAreValidated() throws Exception {
        perform(get(USERS).param("size", "101"), adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("size"))
                .andExpect(jsonPath("$.correlationId").value("admin-it"));
        perform(get(USERS).param("page", "-1"), adminToken).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("page"));
        perform(get(USERS).param("size", "0"), adminToken).andExpect(status().isBadRequest());
        perform(get(USERS).param("size", "100"), adminToken).andExpect(status().isOk());
    }

    @Test
    void searchMatchesEmailCaseInsensitively() throws Exception {
        assertThat(emails(get(USERS).param("query", "ALICE@"))).containsExactly("alice@example.com");
        assertThat(emails(get(USERS).param("query", "example.com"))).hasSize(3);
        assertThat(emails(get(USERS).param("query", "nobody"))).isEmpty();
    }

    @Test
    void searchMatchesDisplayNameIgnoringCaseAndAccents() throws Exception {
        insert("jp@example.com", "José Pérez", "CUSTOMER");

        assertThat(emails(get(USERS).param("query", "smith"))).containsExactly("alice@example.com");
        assertThat(emails(get(USERS).param("query", "  JONES "))).containsExactly("bob@example.com");
        assertThat(emails(get(USERS).param("query", "jose perez"))).containsExactly("jp@example.com");
    }

    @Test
    void wildcardCharactersInTheQueryAreMatchedLiterally() throws Exception {
        insert("under_score@example.com", "Under Score", "CUSTOMER");
        insert("hundred@example.com", "100% Fan", "CUSTOMER");

        assertThat(emails(get(USERS).param("query", "_"))).containsExactly("under_score@example.com");
        assertThat(emails(get(USERS).param("query", "%"))).containsExactly("hundred@example.com");
        assertThat(emails(get(USERS).param("query", "!"))).isEmpty();
    }

    @Test
    void roleFilterAndItsCombinationWithSearch() throws Exception {
        insert("carol@example.com", "Carol Smith", "ORGANISER");

        assertThat(emails(get(USERS).param("role", "ADMIN"))).containsExactly("admin@example.com");
        assertThat(emails(get(USERS).param("role", "CUSTOMER"))).containsExactly("alice@example.com");
        assertThat(emails(get(USERS).param("role", "ORGANISER")))
                .containsExactly("bob@example.com", "carol@example.com");
        assertThat(emails(get(USERS).param("role", "ORGANISER").param("query", "smith")))
                .containsExactly("carol@example.com");
        assertThat(emails(get(USERS).param("role", "CUSTOMER").param("query", "smith")))
                .containsExactly("alice@example.com");
        assertThat(emails(get(USERS).param("role", "ADMIN").param("query", "smith"))).isEmpty();
        perform(get(USERS).param("role", "admin"), adminToken).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void nonAdminsAndAnonymousCallersCannotList() throws Exception {
        perform(get(USERS), token("alice@example.com")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.correlationId").value("admin-it"));
        perform(get(USERS), token("bob@example.com")).andExpect(status().isForbidden());
        mockMvc.perform(get(USERS).header(CorrelationIdFilter.HEADER, "admin-it-401"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.correlationId").value("admin-it-401"));
    }

    // --- suspend / reactivate -----------------------------------------------------------------------------------

    @Test
    void adminSuspendsAndReactivatesACustomerChangingOnlyTheStatus(CapturedOutput output) throws Exception {
        Map<String, Object> before = row(aliceId);

        perform(post(USERS + "/" + aliceId + "/suspend"), adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$.id").value(aliceId))
                .andExpect(jsonPath("$.status").value("SUSPENDED"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"));
        Map<String, Object> suspended = row(aliceId);
        assertThat(suspended.get("status")).isEqualTo("SUSPENDED");
        for (String column : new String[] {"email", "password_hash", "display_name", "role", "created_at"}) {
            assertThat(suspended.get(column)).as(column).isEqualTo(before.get(column));
        }

        perform(post(USERS + "/" + aliceId + "/reactivate"), adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"));
        Map<String, Object> reactivated = row(aliceId);
        assertThat(reactivated.get("status")).isEqualTo("ACTIVE");
        for (String column : new String[] {"email", "password_hash", "display_name", "role", "created_at"}) {
            assertThat(reactivated.get(column)).as(column).isEqualTo(before.get(column));
        }
        assertThat(output.getAll()).contains("User id=" + aliceId + " suspended by administrator id=" + adminId)
                .contains("User id=" + aliceId + " reactivated by administrator id=" + adminId)
                .doesNotContain(adminToken);
    }

    @Test
    void adminSuspendsAndReactivatesAnOrganiserKeepingTheRole() throws Exception {
        perform(post(USERS + "/" + bobId + "/suspend"), adminToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUSPENDED")).andExpect(jsonPath("$.role").value("ORGANISER"));
        assertThat(row(bobId)).containsEntry("status", "SUSPENDED").containsEntry("role", "ORGANISER");

        perform(post(USERS + "/" + bobId + "/reactivate"), adminToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE")).andExpect(jsonPath("$.role").value("ORGANISER"));
        assertThat(row(bobId)).containsEntry("status", "ACTIVE").containsEntry("role", "ORGANISER");
    }

    @Test
    void repeatedSuspensionAndReactivationAreIdempotent() throws Exception {
        perform(post(USERS + "/" + aliceId + "/reactivate"), adminToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        perform(post(USERS + "/" + aliceId + "/suspend"), adminToken).andExpect(status().isOk());
        Map<String, Object> once = row(aliceId);
        perform(post(USERS + "/" + aliceId + "/suspend"), adminToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUSPENDED"));
        assertThat(row(aliceId)).isEqualTo(once); // not even updated_at changes

        perform(post(USERS + "/" + aliceId + "/reactivate"), adminToken).andExpect(status().isOk());
        Map<String, Object> active = row(aliceId);
        perform(post(USERS + "/" + aliceId + "/reactivate"), adminToken).andExpect(status().isOk());
        assertThat(row(aliceId)).isEqualTo(active);
    }

    @Test
    void adminCannotSuspendOrReactivateThemselvesNorSuspendAnotherAdmin() throws Exception {
        for (String action : new String[] {"suspend", "reactivate"}) {
            perform(post(USERS + "/" + adminId + "/" + action), adminToken)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                    .andExpect(jsonPath("$.detail").value("Administrators cannot change the status of their own account."))
                    .andExpect(jsonPath("$.correlationId").value("admin-it"));
        }
        long otherAdmin = insert("second.admin@example.com", "Second Admin", "ADMIN");
        perform(post(USERS + "/" + otherAdmin + "/suspend"), adminToken)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Administrator accounts cannot be suspended."));
        assertThat(row(adminId)).containsEntry("status", "ACTIVE");
        assertThat(row(otherAdmin)).containsEntry("status", "ACTIVE");
    }

    @Test
    void nonAdminsAndAnonymousCallersCannotSuspendOrReactivate() throws Exception {
        String aliceToken = token("alice@example.com");
        String bobToken = token("bob@example.com");
        for (String action : new String[] {"suspend", "reactivate"}) {
            perform(post(USERS + "/" + aliceId + "/" + action), aliceToken).andExpect(status().isForbidden());
            perform(post(USERS + "/" + aliceId + "/" + action), bobToken).andExpect(status().isForbidden());
            mockMvc.perform(post(USERS + "/" + aliceId + "/" + action)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
        assertThat(row(aliceId)).containsEntry("status", "ACTIVE");
    }

    @Test
    void unknownUsersAre404() throws Exception {
        for (String action : new String[] {"suspend", "reactivate"}) {
            perform(post(USERS + "/999999/" + action), adminToken)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                    .andExpect(jsonPath("$.correlationId").value("admin-it"));
        }
    }

    // --- login regression and token limitation ------------------------------------------------------------------

    @Test
    void suspendedUserCannotLogInUntilReactivated() throws Exception {
        perform(post(USERS + "/" + aliceId + "/suspend"), adminToken).andExpect(status().isOk());

        MvcResult suspended = login("alice@example.com");
        assertThat(suspended.getResponse().getStatus()).isEqualTo(403);
        assertThat((String) JsonPath.read(suspended.getResponse().getContentAsString(), "$.code"))
                .isEqualTo("ACCOUNT_SUSPENDED");
        assertThat(suspended.getResponse().getContentAsString()).doesNotContain("accessToken");

        perform(post(USERS + "/" + aliceId + "/reactivate"), adminToken).andExpect(status().isOk());
        assertThat(login("alice@example.com").getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void tokenIssuedBeforeSuspensionStaysValidUntilItExpires() throws Exception {
        // Documented limitation (no revocation, D-06): suspension blocks new logins, not existing tokens.
        String aliceToken = token("alice@example.com");
        perform(post(USERS + "/" + aliceId + "/suspend"), adminToken).andExpect(status().isOk());

        perform(get("/api/v1/users/me"), aliceToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUSPENDED"));
    }

    // --- concurrency --------------------------------------------------------------------------------------------

    @Test
    void concurrentRoleChangeAndSuspensionOfTheSameUserBothPersist() throws Exception {
        // Both changes write the whole row; the row lock (findByIdForUpdate) serialises them so neither is lost.
        for (int round = 0; round < 10; round++) {
            jdbcTemplate.update("UPDATE users SET role = 'CUSTOMER', status = 'ACTIVE' WHERE id = ?", aliceId);
            CountDownLatch start = new CountDownLatch(1);
            CompletableFuture<?> roleChange = CompletableFuture.runAsync(() -> {
                await(start);
                userRoleService.changeRole(adminId, aliceId, Role.ORGANISER);
            });
            CompletableFuture<?> suspension = CompletableFuture.runAsync(() -> {
                await(start);
                userManagementService.suspend(adminId, aliceId);
            });
            start.countDown();
            CompletableFuture.allOf(roleChange, suspension).get(30, TimeUnit.SECONDS);

            assertThat(row(aliceId)).as("round " + round)
                    .containsEntry("role", "ORGANISER").containsEntry("status", "SUSPENDED");
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
