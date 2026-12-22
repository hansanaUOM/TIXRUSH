package com.tixrush.tixrush_backend.identity.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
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
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * T017 end to end in the full application against MySQL ({@code tixrush_test_db}): register → log in → call
 * {@code /api/v1/users/me} and the role namespaces with the issued token. Roles have no API yet (T018), so they are set
 * with SQL in the test database only, before logging in (the token carries the role at login time).
 *
 * <p>The role rules are checked on paths <em>without</em> an endpoint inside those namespaces (independent of which
 * organiser/admin endpoints exist): a forbidden role gets 403 before routing, an allowed role passes the rule and gets
 * the normal 404.
 */
@MySqlIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class CurrentUserApiIT {

    private static final String PASSWORD = "test-only-Passw0rd!";
    private static final String ME = "/api/v1/users/me";
    // An admin path without an endpoint (GET /api/v1/admin/users exists since T019, so it is not used here).
    private static final String ADMIN_PATH = "/api/v1/admin/no-endpoint-here";
    // An organiser path without an endpoint (GET /api/v1/organiser/events exists since T022, so it is not used here).
    private static final String ORGANISER_PATH = "/api/v1/organiser/no-endpoint-here";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    private long customerId;
    private long organiserId;
    private long adminId;

    @BeforeEach
    void createAccounts() throws Exception {
        databaseCleaner.clean();
        customerId = register("customer@example.com", "Cora Customer");
        organiserId = register("organiser@example.com", "Otto Organiser");
        adminId = register("admin@example.com", "Ada Admin");
        jdbcTemplate.update("UPDATE users SET role = 'ORGANISER' WHERE id = ?", organiserId);
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", adminId);
    }

    private long register(String email, String displayName) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
                                + "\",\"displayName\":\"" + displayName + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private String login(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }

    private int statusOf(String path, String token) throws Exception {
        return mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andReturn()
                .getResponse().getStatus();
    }

    private void assertOwnProfile(String email, long expectedId, String displayName, String role) throws Exception {
        String token = login(email);
        MvcResult result = mockMvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$.id").value(expectedId))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.displayName").value(displayName))
                .andExpect(jsonPath("$.role").value(role))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(jwtDecoder.decode(token).getSubject()).isEqualTo(String.valueOf(expectedId));
        // created_at is stored in UTC (D-11); format it in SQL so no JDBC time-zone conversion is involved.
        String stored = jdbcTemplate.queryForObject(
                "SELECT DATE_FORMAT(created_at, '%Y-%m-%dT%H:%i:%s.%fZ') FROM users WHERE id = ?", String.class,
                expectedId);
        assertThat(Instant.parse(JsonPath.read(body, "$.createdAt"))).isEqualTo(Instant.parse(stored));
        String hash = jdbcTemplate.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class,
                expectedId);
        assertThat(body).doesNotContain(hash).doesNotContainIgnoringCase("password").doesNotContain(PASSWORD)
                .doesNotContain(token);
    }

    @Test
    void customerGetsTheirOwnProfile() throws Exception {
        assertOwnProfile("customer@example.com", customerId, "Cora Customer", "CUSTOMER");
    }

    @Test
    void organiserGetsTheirOwnProfile() throws Exception {
        assertOwnProfile("organiser@example.com", organiserId, "Otto Organiser", "ORGANISER");
    }

    @Test
    void adminGetsTheirOwnProfile() throws Exception {
        assertOwnProfile("admin@example.com", adminId, "Ada Admin", "ADMIN");
    }

    @Test
    void clientSuppliedIdsCannotSelectAnotherUser() throws Exception {
        String token = login("customer@example.com");
        mockMvc.perform(get(ME).param("id", String.valueOf(adminId)).param("userId", String.valueOf(adminId))
                        .header("X-User-Id", String.valueOf(adminId))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(customerId))
                .andExpect(jsonPath("$.email").value("customer@example.com"));
        assertThat(statusOf("/api/v1/users/" + adminId, token)).isEqualTo(404);
    }

    @Test
    void deletedAccountWithAStillValidTokenGetsNotFound(CapturedOutput output) throws Exception {
        String token = login("customer@example.com");
        jdbcTemplate.update("DELETE FROM users WHERE id = ?", customerId);

        mockMvc.perform(get(ME).header(CorrelationIdFilter.HEADER, "me-gone")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("The user account was not found."))
                .andExpect(jsonPath("$.correlationId").value("me-gone"));
        assertThat(output.getAll()).doesNotContain(token).doesNotContain("Unexpected error");
    }

    @Test
    void unauthenticatedOrTamperedRequestsGet401() throws Exception {
        mockMvc.perform(get(ME).header(CorrelationIdFilter.HEADER, "me-401"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.correlationId").value("me-401"));
        String token = login("admin@example.com");
        String tampered = token.substring(0, token.length() - 2) + (token.endsWith("A") ? "BB" : "AA");
        assertThat(statusOf(ME, tampered)).isEqualTo(401);
        assertThat(statusOf(ADMIN_PATH, tampered)).isEqualTo(401);
    }

    @Test
    void roleBoundariesHoldForRealIssuedTokens() throws Exception {
        Map<String, String> tokens = Map.of(
                "CUSTOMER", login("customer@example.com"),
                "ORGANISER", login("organiser@example.com"),
                "ADMIN", login("admin@example.com"));

        // 403 = refused by the role rule; 404 = allowed through, no endpoint there yet (T018+).
        assertThat(statusOf(ADMIN_PATH, tokens.get("CUSTOMER"))).isEqualTo(403);
        assertThat(statusOf(ORGANISER_PATH, tokens.get("CUSTOMER"))).isEqualTo(403);
        assertThat(statusOf(ADMIN_PATH, tokens.get("ORGANISER"))).isEqualTo(403);
        assertThat(statusOf(ORGANISER_PATH, tokens.get("ORGANISER"))).isEqualTo(404);
        assertThat(statusOf(ADMIN_PATH, tokens.get("ADMIN"))).isEqualTo(404);
        assertThat(statusOf(ORGANISER_PATH, tokens.get("ADMIN"))).isEqualTo(403);
        for (String token : tokens.values()) {
            assertThat(statusOf(ME, token)).isEqualTo(200);
        }
        mockMvc.perform(get(ADMIN_PATH)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(ORGANISER_PATH)).andExpect(status().isUnauthorized());
    }

    @Test
    void forbiddenResponseIsTheStandardProblem() throws Exception {
        mockMvc.perform(get(ADMIN_PATH).header(CorrelationIdFilter.HEADER, "role-it-403")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + login("customer@example.com")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.correlationId").value("role-it-403"));
    }

    @Test
    void roleInTheTokenIsTheDatabaseRoleAtLoginTime() throws Exception {
        String before = login("customer@example.com");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", customerId);

        // The old token keeps its CUSTOMER role until it expires; a fresh login picks up the new role.
        assertThat(statusOf(ADMIN_PATH, before)).isEqualTo(403);
        assertThat(statusOf(ADMIN_PATH, login("customer@example.com"))).isEqualTo(404);
    }
}
