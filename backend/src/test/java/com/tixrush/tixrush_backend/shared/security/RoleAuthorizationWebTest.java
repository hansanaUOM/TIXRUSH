package com.tixrush.tixrush_backend.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.jayway.jsonpath.JsonPath;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * Role-based URL authorisation (T017) in the real security chain (MVC slice, no database). Tokens are real HS256 JWTs
 * signed with the application's {@link JwtEncoder} (random test key), so the whole path is exercised: signature check
 * → role mapping → URL rules → 401/403 ProblemDetails. A nested test-only controller answers under the organiser and
 * admin namespaces; no production endpoint is added for these tests.
 */
@WebMvcTest(controllers = RoleAuthorizationWebTest.RoleProbeController.class)
@Import({RoleAuthorizationWebTest.RoleProbeController.class, SecurityConfiguration.class})
class RoleAuthorizationWebTest {

    private static final String ADMIN_PROBE = "/api/v1/admin/test-only/probe";
    private static final String ORGANISER_PROBE = "/api/v1/organiser/test-only/probe";
    private static final String AUTHENTICATED_PROBE = "/api/v1/test-only/probe";
    private static final String HEADER = CorrelationIdFilter.HEADER;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtEncoder jwtEncoder;

    /** A valid token for user 42; {@code role} is omitted when null. */
    private String token(Object role) {
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().subject("42").issuedAt(now).expiresAt(now.plusSeconds(600));
        if (role != null) {
            claims.claim("role", role);
        }
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims.build()))
                .getTokenValue();
    }

    private MvcResult call(MockHttpServletRequestBuilder request, Object role) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token(role))).andReturn();
    }

    private int statusOf(String path, Object role) throws Exception {
        return call(get(path), role).getResponse().getStatus();
    }

    // --- role matrix ---------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "{0} on admin={1}, organiser={2}, authenticated={3}")
    @CsvSource({
            "CUSTOMER,  403, 403, 200",
            "ORGANISER, 403, 200, 200",
            "ADMIN,     200, 403, 200"})
    void roleMatrix(String role, int admin, int organiser, int authenticated) throws Exception {
        assertThat(statusOf(ADMIN_PROBE, role)).as("admin path").isEqualTo(admin);
        assertThat(statusOf(ORGANISER_PROBE, role)).as("organiser path").isEqualTo(organiser);
        assertThat(statusOf(AUTHENTICATED_PROBE, role)).as("authenticated-only path").isEqualTo(authenticated);
    }

    @Test
    void allowedRequestsReachTheHandlerAsTheTokenSubject() throws Exception {
        assertThat(call(get(ADMIN_PROBE), "ADMIN").getResponse().getContentAsString()).isEqualTo("probe:GET:42");
        assertThat(call(get(ORGANISER_PROBE), "ORGANISER").getResponse().getContentAsString())
                .isEqualTo("probe:GET:42");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "admin", "ROLE_ADMIN", "SUPERUSER", "ADMIN,ORGANISER"})
    void unsupportedRoleClaimsCanReachNoRoleProtectedPath(String role) throws Exception {
        assertThat(statusOf(ADMIN_PROBE, role)).as(role).isEqualTo(403);
        assertThat(statusOf(ORGANISER_PROBE, role)).as(role).isEqualTo(403);
        // Still a validly signed token for user 42: authentication-only endpoints accept it.
        assertThat(statusOf(AUTHENTICATED_PROBE, role)).as(role).isEqualTo(200);
    }

    @Test
    void missingOrNonStringRoleClaimsCanReachNoRoleProtectedPath() throws Exception {
        for (Object role : new Object[] {null, java.util.List.of("ADMIN"), 1}) {
            assertThat(statusOf(ADMIN_PROBE, role)).as(String.valueOf(role)).isEqualTo(403);
            assertThat(statusOf(ORGANISER_PROBE, role)).as(String.valueOf(role)).isEqualTo(403);
        }
    }

    @Test
    void everyHttpMethodIsCoveredByTheRoleRules() throws Exception {
        for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
                post(ADMIN_PROBE), put(ADMIN_PROBE), patch(ADMIN_PROBE), delete(ADMIN_PROBE)}) {
            assertThat(call(request, "CUSTOMER").getResponse().getStatus()).isEqualTo(403);
        }
        for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
                post(ORGANISER_PROBE), put(ORGANISER_PROBE), patch(ORGANISER_PROBE), delete(ORGANISER_PROBE)}) {
            assertThat(call(request, "ADMIN").getResponse().getStatus()).isEqualTo(403);
        }
        assertThat(call(delete(ADMIN_PROBE), "ADMIN").getResponse().getContentAsString()).isEqualTo("probe:DELETE:42");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/admin", "/api/v1/admin/", "/api/v1/admin/users/7/role",
            "/api/v1/organiser", "/api/v1/organiser/events/1/stats"})
    void wholeNamespacesAreProtectedIncludingTheirRootAndUnmappedPaths(String path) throws Exception {
        // Unmapped paths: a customer is refused before routing (403), not told "404 not found".
        assertThat(statusOf(path, "CUSTOMER")).as(path).isEqualTo(403);
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @Test
    void authorisedCallerOnAnUnmappedPathInItsNamespaceGetsTheNormal404() throws Exception {
        assertThat(statusOf("/api/v1/admin/users/7/role", "ADMIN")).isEqualTo(404);
        assertThat(statusOf("/api/v1/organiser/events/1/stats", "ORGANISER")).isEqualTo(404);
    }

    @Test
    void similarlyNamedPathsAreNotPartOfTheRoleNamespaces() throws Exception {
        // Only authentication is needed outside the namespaces; 404 (not 403) proves no role rule matched.
        assertThat(statusOf("/api/v1/administrators", "CUSTOMER")).isEqualTo(404);
        assertThat(statusOf("/api/v1/organisers", "CUSTOMER")).isEqualTo(404);
    }

    @Test
    void clientCannotChooseItsRoleThroughTheRequest() throws Exception {
        MockHttpServletRequestBuilder request = get(ADMIN_PROBE).param("role", "ADMIN")
                .header("X-Role", "ADMIN").header("Role", "ROLE_ADMIN");
        assertThat(call(request, "CUSTOMER").getResponse().getStatus()).isEqualTo(403);

        MockHttpServletRequestBuilder body = post(ADMIN_PROBE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\":\"ADMIN\",\"authorities\":[\"ROLE_ADMIN\"]}");
        assertThat(call(body, "CUSTOMER").getResponse().getStatus()).isEqualTo(403);
    }

    // --- 401 / 403 response format -----------------------------------------------------------------------------

    @Test
    void noTokenOnRoleProtectedPathsIs401NotA403() throws Exception {
        for (String path : new String[] {ADMIN_PROBE, ORGANISER_PROBE, AUTHENTICATED_PROBE}) {
            mockMvc.perform(get(path).header(HEADER, "role-401"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                    .andExpect(jsonPath("$.correlationId").value("role-401"));
        }
    }

    @Test
    void invalidTokenOnRoleProtectedPathIs401() throws Exception {
        String tampered = token("ADMIN");
        tampered = tampered.substring(0, tampered.length() - 2) + (tampered.endsWith("A") ? "BB" : "AA");
        mockMvc.perform(get(ADMIN_PROBE).header(HttpHeaders.AUTHORIZATION, "Bearer " + tampered))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void insufficientRoleGetsTheStandard403ProblemWithCorrelationId() throws Exception {
        MvcResult result = mockMvc.perform(get(ADMIN_PROBE).header(HEADER, "role-403")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token("CUSTOMER")))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HEADER, "role-403"))
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.detail").value(ProblemDetailSecurityHandler.ACCESS_DENIED_DETAIL))
                .andExpect(jsonPath("$.correlationId").value("role-403"))
                .andReturn();

        Map<String, Object> body = JsonPath.read(result.getResponse().getContentAsString(), "$");
        assertThat(new TreeSet<>(body.keySet())).isEqualTo(Set.of("code", "correlationId", "detail", "status", "title"));
        assertThat(result.getResponse().getContentAsString()).doesNotContain("ROLE_").doesNotContain("Exception");
        assertThat(result.getRequest().getSession(false)).isNull();
    }

    /** Test-only endpoints inside the role namespaces and on an authentication-only path. */
    @RestController
    static class RoleProbeController {

        @RequestMapping(path = {ADMIN_PROBE, ORGANISER_PROBE, AUTHENTICATED_PROBE},
                method = {RequestMethod.GET, RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH,
                        RequestMethod.DELETE})
        String probe(jakarta.servlet.http.HttpServletRequest request) {
            return "probe:" + request.getMethod() + ":" + CurrentUser.id();
        }
    }
}
