package com.tixrush.tixrush_backend.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import javax.crypto.spec.SecretKeySpec;

import com.jayway.jsonpath.JsonPath;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Bearer-token authentication in the real security chain (MVC slice, no database). Tokens are minted with the
 * application's own {@link JwtEncoder} bean (random test key), or with a foreign random key for the bad-signature case.
 * A test-only controller provides a protected endpoint; no production endpoint is needed.
 */
@WebMvcTest(controllers = BearerTokenAuthenticationWebTest.TokenProbeController.class)
@Import({BearerTokenAuthenticationWebTest.TokenProbeController.class, SecurityConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class BearerTokenAuthenticationWebTest {

    private static final String PROTECTED = "/api/v1/test-only/whoami";
    private static final String HEADER = CorrelationIdFilter.HEADER;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtEncoder jwtEncoder;

    private String token(JwtEncoder encoder, String subject, Instant issuedAt, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(subject).claim("role", "CUSTOMER")
                .issuedAt(issuedAt).expiresAt(expiresAt).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private String validToken(String subject) {
        Instant now = Instant.now();
        return token(jwtEncoder, subject, now, now.plusSeconds(600));
    }

    private MvcResult call(String authorization, String correlationId) throws Exception {
        var request = get(PROTECTED).header(HEADER, correlationId);
        if (authorization != null) {
            request.header(HttpHeaders.AUTHORIZATION, authorization);
        }
        return mockMvc.perform(request).andReturn();
    }

    @Test
    void validTokenAuthenticatesAsItsSubject() throws Exception {
        mockMvc.perform(get(PROTECTED).header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("42")))
                .andExpect(status().isOk())
                .andExpect(content().string("user:42"));
    }

    @Test
    void everyKindOfBadTokenGetsTheSame401Problem(CapturedOutput output) throws Exception {
        Instant now = Instant.now();
        String expired = token(jwtEncoder, "42", now.minusSeconds(7200), now.minusSeconds(3600));
        byte[] otherKey = new byte[32];
        new SecureRandom().nextBytes(otherKey);
        String foreign = token(NimbusJwtEncoder.withSecretKey(new SecretKeySpec(otherKey, "HmacSHA256"))
                .algorithm(MacAlgorithm.HS256).build(), "42", now, now.plusSeconds(600));
        String[] parts = validToken("42").split("\\.");
        String unsigned = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8)) + "." + parts[1] + ".";
        String tampered = parts[0] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"sub\":\"1\",\"role\":\"ADMIN\",\"exp\":9999999999}".getBytes(StandardCharsets.UTF_8)) + "." + parts[2];

        Map<String, String> cases = new java.util.LinkedHashMap<>();
        cases.put("missing", null);
        cases.put("malformed", "Bearer not-a-jwt");
        cases.put("empty", "Bearer ");
        cases.put("expired", "Bearer " + expired);
        cases.put("wrong signature", "Bearer " + foreign);
        cases.put("alg none", "Bearer " + unsigned);
        cases.put("tampered", "Bearer " + tampered);
        cases.put("other scheme", "Basic dGVzdDp0ZXN0");

        Set<String> distinctBodies = new LinkedHashSet<>();
        for (Map.Entry<String, String> entry : cases.entrySet()) {
            String id = "bad-" + entry.getKey().replace(' ', '-');
            MvcResult result = call(entry.getValue(), id);
            String body = result.getResponse().getContentAsString();
            assertThat(result.getResponse().getStatus()).as(entry.getKey()).isEqualTo(401);
            assertThat(result.getResponse().getContentType()).as(entry.getKey())
                    .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            assertThat(result.getResponse().getHeader(HEADER)).isEqualTo(id);
            assertThat(result.getResponse().getHeaders(HttpHeaders.WWW_AUTHENTICATE)).as(entry.getKey())
                    .containsExactly("Bearer");
            assertThat((String) JsonPath.read(body, "$.code")).isEqualTo("UNAUTHENTICATED");
            assertThat((String) JsonPath.read(body, "$.correlationId")).isEqualTo(id);
            distinctBodies.add(body.replace(id, "<id>"));
            if (entry.getValue() != null && entry.getValue().length() > 20) {
                String presented = entry.getValue().substring(7);
                assertThat(body).doesNotContain(presented);
                assertThat(output.getAll()).as(entry.getKey()).doesNotContain(presented);
            }
        }
        // No detail distinguishes "expired" from "bad signature" etc.
        assertThat(distinctBodies).hasSize(1);
    }

    @Test
    void tokenInQueryParameterOrFormBodyIsIgnored() throws Exception {
        String token = validToken("42");
        mockMvc.perform(get(PROTECTED).param("access_token", token)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(PROTECTED).contentType(MediaType.APPLICATION_FORM_URLENCODED).param("access_token", token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokensAreIgnoredOnAuthPaths() throws Exception {
        mockMvc.perform(get("/api/v1/auth/test-only/whoami").header(HttpHeaders.AUTHORIZATION, "Bearer garbage"))
                .andExpect(status().isOk()).andExpect(content().string("anonymous"));
        mockMvc.perform(get("/api/v1/auth/test-only/whoami")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("42")))
                .andExpect(status().isOk()).andExpect(content().string("anonymous"));
    }

    @Test
    void publicCataloguePathStillWorksWithoutAToken() throws Exception {
        mockMvc.perform(get("/api/v1/events")).andExpect(status().isOk());
    }

    @Test
    void tokenGrantsTheBearerFactorAndItsRoleOnly() throws Exception {
        // T016 granted FACTOR_BEARER only; T017 adds the role claim's ROLE_* authority (token role: CUSTOMER).
        // FACTOR_BEARER is Spring Security 7's authentication-factor marker (multi-factor support), not a role or scope.
        mockMvc.perform(get("/api/v1/test-only/authorities").header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("42")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[?(@ == 'FACTOR_BEARER')]").exists())
                .andExpect(jsonPath("$[?(@ == 'ROLE_CUSTOMER')]").exists());
    }

    @RestController
    static class TokenProbeController {

        @GetMapping(PROTECTED)
        String whoami(Principal principal) {
            return "user:" + principal.getName();
        }

        @PostMapping(PROTECTED)
        String whoamiPost(Principal principal) {
            return "user:" + principal.getName();
        }

        @GetMapping("/api/v1/test-only/authorities")
        java.util.List<String> authorities(org.springframework.security.core.Authentication authentication) {
            return authentication.getAuthorities().stream()
                    .map(org.springframework.security.core.GrantedAuthority::getAuthority).toList();
        }

        @GetMapping("/api/v1/auth/test-only/whoami")
        String authPath(Principal principal) {
            return principal == null ? "anonymous" : "user:" + principal.getName();
        }

        @GetMapping("/api/v1/events")
        String events() {
            return "events";
        }
    }
}
