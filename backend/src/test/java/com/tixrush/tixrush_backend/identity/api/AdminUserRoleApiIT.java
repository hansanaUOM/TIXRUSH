package com.tixrush.tixrush_backend.identity.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.ResultActions;

/**
 * {@code PATCH /api/v1/admin/users/{id}/role} end to end against MySQL ({@code tixrush_test_db}), with tokens from the
 * real login. The administrator is a registered account promoted with SQL in the test database (the bootstrap itself
 * is covered by {@code AdminBootstrapIT}).
 */
@MySqlIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class AdminUserRoleApiIT {

    private static final String PASSWORD = "test-only-Passw0rd!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    private long adminId;
    private long aliceId;
    private long bobId;
    private String adminToken;

    @BeforeEach
    void createAccounts() throws Exception {
        databaseCleaner.clean();
        adminId = register("admin@example.com", "Ada Admin");
        aliceId = register("alice@example.com", "Alice");
        bobId = register("bob@example.com", "Bob");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", adminId);
        adminToken = login("admin@example.com");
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

    private ResultActions changeRole(long targetId, String json, String token) throws Exception {
        return mockMvc.perform(patch("/api/v1/admin/users/" + targetId + "/role")
                .contentType(MediaType.APPLICATION_JSON).content(json)
                .header(CorrelationIdFilter.HEADER, "role-it")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private String storedRole(long id) {
        return jdbcTemplate.queryForObject("SELECT role FROM users WHERE id = ?", String.class, id);
    }

    private Map<String, Object> row(long id) {
        return jdbcTemplate.queryForMap("SELECT email, password_hash, display_name, role, status, created_at, "
                + "updated_at FROM users WHERE id = ?", id);
    }

    @Test
    void adminPromotesACustomerToOrganiserAndOnlyRoleAndUpdatedAtChange(CapturedOutput output) throws Exception {
        Map<String, Object> before = row(aliceId);

        MvcResult result = changeRole(aliceId, "{\"role\":\"ORGANISER\",\"email\":\"evil@example.com\","
                + "\"password\":\"test-only-other\",\"status\":\"SUSPENDED\",\"displayName\":\"Evil\"}", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$.id").value(aliceId))
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.displayName").value("Alice"))
                .andExpect(jsonPath("$.role").value("ORGANISER"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn();

        Map<String, Object> after = row(aliceId);
        assertThat(after.get("role")).isEqualTo("ORGANISER");
        for (String column : new String[] {"email", "password_hash", "display_name", "status", "created_at"}) {
            assertThat(after.get(column)).as(column).isEqualTo(before.get(column));
        }
        assertThat((java.time.LocalDateTime) after.get("updated_at"))
                .isAfterOrEqualTo((java.time.LocalDateTime) before.get("updated_at"));
        String body = result.getResponse().getContentAsString();
        assertThat(body).doesNotContainIgnoringCase("password").doesNotContain((String) before.get("password_hash"));
        assertThat(output.getAll()).contains("Role of user id=" + aliceId + " changed from CUSTOMER to ORGANISER by "
                + "administrator id=" + adminId).doesNotContain(adminToken);
    }

    @Test
    void adminDemotesAnOrganiserToCustomer() throws Exception {
        jdbcTemplate.update("UPDATE users SET role = 'ORGANISER' WHERE id = ?", aliceId);

        changeRole(aliceId, "{\"role\":\"CUSTOMER\"}", adminToken)
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("CUSTOMER"));
        assertThat(storedRole(aliceId)).isEqualTo("CUSTOMER");
    }

    @Test
    void adminCanChangeSeveralOtherUsers() throws Exception {
        changeRole(aliceId, "{\"role\":\"ORGANISER\"}", adminToken).andExpect(status().isOk());
        changeRole(bobId, "{\"role\":\"ORGANISER\"}", adminToken).andExpect(status().isOk());
        changeRole(bobId, "{\"role\":\"CUSTOMER\"}", adminToken).andExpect(status().isOk());

        assertThat(storedRole(aliceId)).isEqualTo("ORGANISER");
        assertThat(storedRole(bobId)).isEqualTo("CUSTOMER");
    }

    @Test
    void adminCannotChangeTheirOwnRole() throws Exception {
        for (String role : new String[] {"CUSTOMER", "ORGANISER"}) {
            changeRole(adminId, "{\"role\":\"" + role + "\"}", adminToken)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                    .andExpect(jsonPath("$.detail").value("Administrators cannot change their own role."))
                    .andExpect(jsonPath("$.correlationId").value("role-it"));
        }
        assertThat(storedRole(adminId)).isEqualTo("ADMIN");
        // Still an administrator: the token keeps working on admin paths.
        changeRole(aliceId, "{\"role\":\"ORGANISER\"}", adminToken).andExpect(status().isOk());
    }

    @Test
    void adminRoleCannotBeAssignedToAnotherAccount() throws Exception {
        changeRole(aliceId, "{\"role\":\"ADMIN\"}", adminToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("role"))
                .andExpect(jsonPath("$.errors[0].message").value("must be CUSTOMER or ORGANISER"));
        assertThat(storedRole(aliceId)).isEqualTo("CUSTOMER");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE role = 'ADMIN'", Long.class))
                .isEqualTo(1);
    }

    @Test
    void anotherAdministratorCannotBeDemoted() throws Exception {
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", bobId);

        changeRole(bobId, "{\"role\":\"CUSTOMER\"}", adminToken)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertThat(storedRole(bobId)).isEqualTo("ADMIN");
    }

    @Test
    void customersAndOrganisersGet403() throws Exception {
        String customerToken = login("alice@example.com");
        jdbcTemplate.update("UPDATE users SET role = 'ORGANISER' WHERE id = ?", bobId);
        String organiserToken = login("bob@example.com");

        changeRole(aliceId, "{\"role\":\"ORGANISER\"}", customerToken)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.correlationId").value("role-it"));
        changeRole(aliceId, "{\"role\":\"ORGANISER\"}", organiserToken)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertThat(storedRole(aliceId)).isEqualTo("CUSTOMER");
    }

    @Test
    void unauthenticatedRequestsGet401() throws Exception {
        mockMvc.perform(patch("/api/v1/admin/users/" + aliceId + "/role").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"ORGANISER\"}").header(CorrelationIdFilter.HEADER, "role-it-401"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.correlationId").value("role-it-401"));
        String tampered = adminToken.substring(0, adminToken.length() - 2) + (adminToken.endsWith("A") ? "BB" : "AA");
        changeRole(aliceId, "{\"role\":\"ORGANISER\"}", tampered).andExpect(status().isUnauthorized());
        assertThat(storedRole(aliceId)).isEqualTo("CUSTOMER");
    }

    @Test
    void invalidRoleValuesGet400() throws Exception {
        for (String json : new String[] {"{\"role\":\"organiser\"}", "{\"role\":\"SUPERUSER\"}", "{}"}) {
            changeRole(aliceId, json, adminToken).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        assertThat(storedRole(aliceId)).isEqualTo("CUSTOMER");
    }

    @Test
    void unknownTargetGets404() throws Exception {
        changeRole(999_999L, "{\"role\":\"ORGANISER\"}", adminToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.correlationId").value("role-it"));
    }

    @Test
    void newRoleTakesEffectAtTheNextLoginOnly() throws Exception {
        String oldToken = login("alice@example.com");
        changeRole(aliceId, "{\"role\":\"ORGANISER\"}", adminToken).andExpect(status().isOk());

        // The old token still says CUSTOMER: refused on organiser paths, and /users/me shows the database role.
        assertThat(jwtDecoder.decode(oldToken).getClaimAsString("role")).isEqualTo("CUSTOMER");
        mockMvc.perform(get("/api/v1/organiser/events").header(HttpHeaders.AUTHORIZATION, "Bearer " + oldToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + oldToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("ORGANISER"));

        String newToken = login("alice@example.com");
        assertThat(jwtDecoder.decode(newToken).getClaimAsString("role")).isEqualTo("ORGANISER");
        // Allowed through the organiser rule: the organiser's (empty) event list from T022.
        mockMvc.perform(get("/api/v1/organiser/events").header(HttpHeaders.AUTHORIZATION, "Bearer " + newToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
    }
}
