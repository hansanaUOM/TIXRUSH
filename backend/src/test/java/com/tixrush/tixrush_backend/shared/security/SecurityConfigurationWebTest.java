package com.tixrush.tixrush_backend.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;

import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * MVC slice test (no database) of the real {@link SecurityConfiguration} filter chain together with the real
 * {@link CorrelationIdFilter} and {@code GlobalExceptionHandler}. A test-only controller (nested here, so it exists in
 * no other context) answers on the reserved public paths and on protected probe paths; no production catalogue or
 * auth controller is involved. Authenticated requests use Spring Security Test's {@code user(...)} principal; no JWT.
 */
@WebMvcTest(controllers = SecurityConfigurationWebTest.SecurityProbeController.class)
@Import({SecurityConfigurationWebTest.SecurityProbeController.class, SecurityConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class SecurityConfigurationWebTest {

    private static final String PROTECTED = "/api/v1/test-only/protected";
    private static final String HEADER = CorrelationIdFilter.HEADER;

    @Autowired
    private MockMvc mockMvc;

    // --- 401 for unauthenticated requests ----------------------------------------------------------------------

    @Test
    void unauthenticatedRequestToProtectedPathGets401ProblemWithCorrelationId() throws Exception {
        MvcResult result = mockMvc.perform(get(PROTECTED).header(HEADER, "sec-401"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HEADER, "sec-401"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.detail").value(ProblemDetailSecurityHandler.UNAUTHENTICATED_DETAIL))
                .andExpect(jsonPath("$.correlationId").value("sec-401"))
                .andReturn();

        assertNoSecurityInternals(result);
    }

    @Test
    void securityProblemsHaveExactlyTheFieldsOfAnyOtherProblemResponse() throws Exception {
        // Reference: a 404 produced by GlobalExceptionHandler during normal MVC handling.
        Set<String> reference = jsonKeys(mockMvc.perform(get("/api/v1/does-not-exist").with(user("alice")))
                .andExpect(status().isNotFound()).andReturn());

        Set<String> unauthorized = jsonKeys(mockMvc.perform(get(PROTECTED))
                .andExpect(status().isUnauthorized()).andReturn());
        Set<String> forbidden = jsonKeys(mockMvc.perform(get("/api/v1/test-only/forbidden").with(user("alice")))
                .andExpect(status().isForbidden()).andReturn());

        assertThat(reference).containsExactly("code", "correlationId", "detail", "status", "title");
        assertThat(unauthorized).isEqualTo(reference);
        assertThat(forbidden).isEqualTo(reference);
    }

    private static Set<String> jsonKeys(MvcResult result) throws Exception {
        Map<String, Object> body = JsonPath.read(result.getResponse().getContentAsString(), "$");
        return new TreeSet<>(body.keySet());
    }

    @Test
    void generatedCorrelationIdIsTheSameInHeaderAndBody() throws Exception {
        MvcResult result = mockMvc.perform(get(PROTECTED)).andExpect(status().isUnauthorized()).andReturn();

        String headerId = result.getResponse().getHeader(HEADER);
        assertThat(UUID.fromString(headerId)).isNotNull();
        assertThat(result.getResponse().getContentAsString()).contains("\"correlationId\":\"" + headerId + "\"");
    }

    @Test
    void invalidSuppliedCorrelationIdIsReplacedConsistentlyIn401() throws Exception {
        MvcResult result = mockMvc.perform(get(PROTECTED).header(HEADER, "bad id!"))
                .andExpect(status().isUnauthorized()).andReturn();

        String headerId = result.getResponse().getHeader(HEADER);
        assertThat(headerId).isNotEqualTo("bad id!");
        assertThat(result.getResponse().getContentAsString()).contains("\"correlationId\":\"" + headerId + "\"")
                .doesNotContain("bad id!");
    }

    @Test
    void credentialsThatNoMechanismAcceptsAreRejectedWithoutEchoingThem(CapturedOutput output) throws Exception {
        String basic = "Basic dGVzdC11c2VyOnRlc3Qtb25seS1zZWNyZXQ="; // test-user:test-only-secret
        String bearer = "Bearer test-only-not-a-real-token";

        MvcResult basicResult = mockMvc.perform(get(PROTECTED).header(HttpHeaders.AUTHORIZATION, basic))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED")).andReturn();
        MvcResult bearerResult = mockMvc.perform(get(PROTECTED).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED")).andReturn();

        for (MvcResult result : new MvcResult[] {basicResult, bearerResult}) {
            assertThat(result.getResponse().getContentAsString())
                    .doesNotContain("dGVzdC11c2Vy").doesNotContain("test-only-not-a-real-token");
        }
        assertThat(output.getAll()).doesNotContain("dGVzdC11c2Vy").doesNotContain("test-only-not-a-real-token")
                .doesNotContain("test-only-secret");
    }

    @Test
    void unauthenticatedRequestToUnknownPathGets401NotA404() throws Exception {
        mockMvc.perform(get("/api/v1/does-not-exist"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void noSessionCookieIsCreated() throws Exception {
        MvcResult result = mockMvc.perform(get(PROTECTED).with(user("alice"))).andExpect(status().isOk()).andReturn();

        assertThat(result.getRequest().getSession(false)).isNull();
        assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE)).isNull();
    }

    @Test
    void formLoginAndHttpBasicEndpointsDoNotExist() throws Exception {
        // Spring's default /login page would be served (200) if form login were enabled.
        mockMvc.perform(get("/login")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/login").param("username", "user").param("password", "test-only"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/logout")).andExpect(status().isUnauthorized());
    }

    // --- authenticated access ------------------------------------------------------------------------------------

    @Test
    void authenticatedRequestReachesProtectedEndpoint() throws Exception {
        mockMvc.perform(get(PROTECTED).with(user("alice")).header(HEADER, "sec-ok"))
                .andExpect(status().isOk())
                .andExpect(header().string(HEADER, "sec-ok"))
                .andExpect(content().string("protected:alice"));
    }

    @Test
    void authenticatedRequestToUnknownPathGetsTheNormal404Problem() throws Exception {
        mockMvc.perform(get("/api/v1/does-not-exist").with(user("alice")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    // --- 403 for authenticated but forbidden requests ------------------------------------------------------------

    @Test
    void forbiddenRequestGets403ProblemWithCorrelationId() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/test-only/forbidden").with(user("alice"))
                        .header(HEADER, "sec-403"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HEADER, "sec-403"))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.detail").value(ProblemDetailSecurityHandler.ACCESS_DENIED_DETAIL))
                .andExpect(jsonPath("$.correlationId").value("sec-403"))
                .andReturn();

        assertNoSecurityInternals(result);
    }

    @Test
    void accessDeniedForAnonymousCallerIsA401NotA403() throws Exception {
        // Public path, so the request reaches the controller unauthenticated; Spring Security must then ask for
        // authentication instead of answering "forbidden".
        mockMvc.perform(get("/api/v1/auth/test-only/forbidden"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void authenticationExceptionRaisedDuringHandlingIsA401Problem() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/test-only/bad-credentials").with(user("alice")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andReturn();

        assertNoSecurityInternals(result);
    }

    // --- public paths --------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/events", "/api/v1/events/42", "/api/v1/events/42/categories",
            "/api/v1/flash-sales", "/api/v1/flash-sales/7"})
    void publicCatalogueGetPathsArePermittedWithoutAuthentication(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isOk()).andExpect(content().string("public:GET"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/events", "/api/v1/events/42", "/api/v1/flash-sales", "/api/v1/flash-sales/7"})
    void nonGetMethodsOnCataloguePathsRequireAuthentication(String path) throws Exception {
        for (ResultActions actions : new ResultActions[] {
                mockMvc.perform(post(path)), mockMvc.perform(put(path)),
                mockMvc.perform(patch(path)), mockMvc.perform(delete(path))}) {
            actions.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
    }

    @Test
    void nonGetMethodOnCataloguePathIsReachableWhenAuthenticated() throws Exception {
        // Proves the 401 above comes from the access rule, not from a missing handler.
        mockMvc.perform(post("/api/v1/events").with(user("alice")))
                .andExpect(status().isOk()).andExpect(content().string("public:POST"));
    }

    @Test
    void similarlyNamedPathsAreNotPublic() throws Exception {
        mockMvc.perform(get("/api/v1/events-admin")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v2/events")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/authx/login")).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/anything/else"})
    void reservedAuthPathsArePermittedForAnyMethod(String path) throws Exception {
        mockMvc.perform(post(path)).andExpect(status().isOk()).andExpect(content().string("auth:POST"));
        mockMvc.perform(get(path)).andExpect(status().isOk()).andExpect(content().string("auth:GET"));
    }

    // --- context -------------------------------------------------------------------------------------------------

    @Test
    void contextHasOneChainAndNoDefaultUser(@Autowired ApplicationContext context, CapturedOutput output) {
        assertThat(context.getBeansOfType(SecurityFilterChain.class)).containsOnlyKeys("apiSecurityFilterChain");
        assertThat(context.getBeanNamesForType(UserDetailsService.class)).isEmpty();
        assertThat(output.getAll()).doesNotContain("Using generated security password");
    }

    private static void assertNoSecurityInternals(MvcResult result) throws Exception {
        assertThat(result.getResponse().getContentAsString())
                .doesNotContain("test-only-internal")
                .doesNotContain("Exception")
                .doesNotContain("org.springframework")
                .doesNotContain("trace");
    }

    /** Test-only endpoints on the reserved public paths and on protected probe paths. */
    @RestController
    static class SecurityProbeController {

        @GetMapping(PROTECTED)
        String protectedEndpoint(java.security.Principal principal) {
            return "protected:" + principal.getName();
        }

        /** Simulates a future authorisation decision (e.g. method security in T017) denying an authenticated user. */
        @GetMapping({"/api/v1/test-only/forbidden", "/api/v1/auth/test-only/forbidden"})
        String forbidden() {
            throw new AccessDeniedException("test-only-internal rule detail");
        }

        @GetMapping("/api/v1/test-only/bad-credentials")
        String badCredentials() {
            throw new BadCredentialsException("test-only-internal credential detail");
        }

        @RequestMapping(path = {"/api/v1/events", "/api/v1/events/{id}", "/api/v1/events/{id}/categories",
                "/api/v1/flash-sales", "/api/v1/flash-sales/{id}"},
                method = {RequestMethod.GET, RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH,
                        RequestMethod.DELETE})
        String catalogue(jakarta.servlet.http.HttpServletRequest request) {
            return "public:" + request.getMethod();
        }

        @RequestMapping(path = "/api/v1/auth/{*rest}", method = {RequestMethod.GET, RequestMethod.POST})
        String auth(@PathVariable String rest, jakarta.servlet.http.HttpServletRequest request) {
            return "auth:" + request.getMethod();
        }
    }
}
