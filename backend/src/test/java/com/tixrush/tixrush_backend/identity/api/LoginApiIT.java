package com.tixrush.tixrush_backend.identity.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;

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
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Register → log in → use the token, end to end in the full application against MySQL ({@code tixrush_test_db}).
 * Role and status changes that have no API yet are made with SQL in the test database only.
 */
@MySqlIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class LoginApiIT {

    private static final String PASSWORD = "test-only-Passw0rd!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private Environment environment;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    private long aliceId;

    @BeforeEach
    void registerAlice() throws Exception {
        databaseCleaner.clean();
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"" + PASSWORD
                                + "\",\"displayName\":\"Alice\"}"))
                .andExpect(status().isCreated()).andReturn();
        aliceId = ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private MvcResult loginJson(String json, String correlationId) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(json)
                .header(CorrelationIdFilter.HEADER, correlationId)).andReturn();
    }

    private MvcResult login(String email, String password) throws Exception {
        return loginJson("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}", "login-it");
    }

    private static String accessToken(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }

    @Test
    void activeUserLogsInAndTheTokenIdentifiesThatUserWithItsStoredRole(CapturedOutput output) throws Exception {
        MvcResult result = login("alice@example.com", PASSWORD);

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat((String) JsonPath.read(result.getResponse().getContentAsString(), "$.tokenType")).isEqualTo("Bearer");
        String token = accessToken(result);
        Jwt jwt = jwtDecoder.decode(token);
        assertThat(jwt.getSubject()).isEqualTo(String.valueOf(aliceId));
        assertThat(jwt.getClaimAsString("role")).isEqualTo("CUSTOMER");
        assertThat(jwt.getClaims()).containsOnlyKeys("sub", "role", "iat", "exp");
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(60));
        assertThat(Instant.parse(JsonPath.read(result.getResponse().getContentAsString(), "$.expiresAt")))
                .isEqualTo(jwt.getExpiresAt());

        String secret = environment.getRequiredProperty("tixrush.jwt.secret");
        assertThat(output.getAll()).doesNotContain(token).doesNotContain(token.split("\\.")[2])
                .doesNotContain(PASSWORD).doesNotContain(secret);
        assertThat(output.getAll()).contains("Login succeeded, user id=" + aliceId);
    }

    @Test
    void theTokenAuthenticatesProtectedRequests() throws Exception {
        String token = accessToken(login("alice@example.com", PASSWORD));

        // /actuator/info requires authentication (T014): 401 without a token, 200 with one.
        mockMvc.perform(get("/actuator/info")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/info").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
        // An unknown protected path: 401 without a token, the normal 404 once authenticated. (/api/v1/users/me was
        // used here before it existed; it is covered by CurrentUserApiIT since T017.)
        mockMvc.perform(get("/api/v1/does-not-exist").header(CorrelationIdFilter.HEADER, "no-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.correlationId").value("no-token"));
        mockMvc.perform(get("/api/v1/does-not-exist").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound());
        // One changed character in the signature → 401.
        String tampered = token.substring(0, token.length() - 2) + (token.endsWith("A") ? "BB" : "AA");
        mockMvc.perform(get("/actuator/info").header(HttpHeaders.AUTHORIZATION, "Bearer " + tampered))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void emailIsNormalisedLikeRegistration() throws Exception {
        assertThat(login("  ALICE@Example.COM ", PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void roleComesFromTheDatabaseNotTheRequest() throws Exception {
        jdbcTemplate.update("UPDATE users SET role = 'ORGANISER' WHERE id = ?", aliceId);

        MvcResult result = loginJson("{\"email\":\"alice@example.com\",\"password\":\"" + PASSWORD
                + "\",\"role\":\"ADMIN\"}", "role-it");

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(jwtDecoder.decode(accessToken(result)).getClaimAsString("role")).isEqualTo("ORGANISER");
    }

    @Test
    void unknownEmailAndWrongPasswordAreIndistinguishable() throws Exception {
        MvcResult unknown = loginJson("{\"email\":\"nobody@example.com\",\"password\":\"" + PASSWORD + "\"}", "same-id");
        MvcResult wrong = loginJson("{\"email\":\"alice@example.com\",\"password\":\"test-only-wrong\"}", "same-id");

        for (MvcResult result : new MvcResult[] {unknown, wrong}) {
            assertThat(result.getResponse().getStatus()).isEqualTo(401);
            assertThat(result.getResponse().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            assertThat((String) JsonPath.read(result.getResponse().getContentAsString(), "$.code"))
                    .isEqualTo("INVALID_CREDENTIALS");
        }
        assertThat(unknown.getResponse().getContentAsString()).isEqualTo(wrong.getResponse().getContentAsString());
        assertThat(unknown.getResponse().getHeaderNames()).containsExactlyInAnyOrderElementsOf(
                wrong.getResponse().getHeaderNames());
        assertThat(unknown.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE))
                .isEqualTo(wrong.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
    }

    @Test
    void suspendedAccountGetsNoToken() throws Exception {
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", aliceId);

        MvcResult correct = login("alice@example.com", PASSWORD);
        assertThat(correct.getResponse().getStatus()).isEqualTo(403);
        assertThat((String) JsonPath.read(correct.getResponse().getContentAsString(), "$.code"))
                .isEqualTo("ACCOUNT_SUSPENDED");
        assertThat(correct.getResponse().getContentAsString()).doesNotContain("accessToken").doesNotContain("eyJ");

        MvcResult wrong = login("alice@example.com", "test-only-wrong");
        assertThat(wrong.getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void reactivatedAccountCanLogInAgain() throws Exception {
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", aliceId);
        assertThat(login("alice@example.com", PASSWORD).getResponse().getStatus()).isEqualTo(403);
        jdbcTemplate.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", aliceId);
        assertThat(login("alice@example.com", PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void loginCreatesNoUsers() throws Exception {
        login("newcomer@example.com", PASSWORD);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Long.class)).isEqualTo(1);
    }
}
