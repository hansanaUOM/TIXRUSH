package com.tixrush.tixrush_backend.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * CORS behaviour of the real security filter chain (MVC slice, no database). The origin list is set explicitly
 * (padded with spaces, as a user might write {@code CORS_ALLOWED_ORIGINS}) so a developer's own environment cannot
 * change the result; the default value itself is covered by {@code CorsPropertiesTest}.
 */
@WebMvcTest(controllers = CorsConfigurationWebTest.CorsProbeController.class,
        properties = "tixrush.cors.allowed-origins= http://localhost:3000 ,  https://app.example.test ")
@Import({CorsConfigurationWebTest.CorsProbeController.class, SecurityConfiguration.class})
class CorsConfigurationWebTest {

    private static final String PUBLIC = "/api/v1/events";
    private static final String PROTECTED = "/api/v1/test-only/cors";
    private static final String DEFAULT_ORIGIN = "http://localhost:3000";
    private static final String EXTRA_ORIGIN = "https://app.example.test";
    private static final String EVIL_ORIGIN = "https://evil.example.test";

    @Autowired
    private MockMvc mockMvc;

    private static MockHttpServletRequestBuilder preflight(String path, String origin, String method, String headers) {
        MockHttpServletRequestBuilder request = options(path)
                .header(HttpHeaders.ORIGIN, origin)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, method);
        return headers == null ? request : request.header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, headers);
    }

    @ParameterizedTest
    @ValueSource(strings = {DEFAULT_ORIGIN, EXTRA_ORIGIN})
    void preflightFromAllowedOriginSucceedsWithoutAuthentication(String origin) throws Exception {
        MvcResult result = mockMvc.perform(preflight(PROTECTED, origin, "POST",
                        "authorization, content-type, x-correlation-id, idempotency-key, accept"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_MAX_AGE, "3600"))
                .andReturn();

        assertThat(csv(result, HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS))
                .contains("get", "post", "put", "patch", "delete");
        assertThat(csv(result, HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS))
                .contains("authorization", "content-type", "x-correlation-id", "idempotency-key", "accept");
    }

    @Test
    void preflightFromDisallowedOriginIsRejected() throws Exception {
        mockMvc.perform(preflight(PROTECTED, EVIL_ORIGIN, "POST", "authorization"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS));
    }

    @Test
    void preflightWithUnsupportedHeaderOrMethodIsRejected() throws Exception {
        mockMvc.perform(preflight(PROTECTED, DEFAULT_ORIGIN, "POST", "x-not-allowed"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
        mockMvc.perform(preflight(PROTECTED, DEFAULT_ORIGIN, "TRACE", null))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void originsMustMatchExactly() throws Exception {
        // (Not "http://localhost": that is MockMvc's own origin, i.e. a same-origin request, which CORS ignores.)
        for (String near : List.of("http://localhost:3001", "https://localhost:3000", "http://localhost:8080",
                "https://app.example.test.evil.example", "null")) {
            MvcResult result = mockMvc.perform(preflight(PROTECTED, near, "GET", null)).andReturn();
            assertThat(result.getResponse().getStatus()).as("preflight status for origin %s", near).isEqualTo(403);
            assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
                    .as("Access-Control-Allow-Origin for origin %s", near).isNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {DEFAULT_ORIGIN, EXTRA_ORIGIN})
    void actualRequestFromAllowedOriginGetsCorsHeadersAndExposedCorrelationId(String origin) throws Exception {
        MvcResult result = mockMvc.perform(get(PUBLIC).header(HttpHeaders.ORIGIN, origin))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS))
                .andReturn();

        assertThat(csv(result, HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS))
                .contains(CorrelationIdFilter.HEADER.toLowerCase(Locale.ROOT));
    }

    @Test
    void actualRequestFromDisallowedOriginIsNotGrantedAccess() throws Exception {
        mockMvc.perform(get(PUBLIC).header(HttpHeaders.ORIGIN, EVIL_ORIGIN))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void authenticatedCrossOriginRequestStillNeedsAnAllowedOrigin() throws Exception {
        mockMvc.perform(get(PROTECTED).with(user("alice")).header(HttpHeaders.ORIGIN, DEFAULT_ORIGIN))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, DEFAULT_ORIGIN));
        mockMvc.perform(get(PROTECTED).with(user("alice")).header(HttpHeaders.ORIGIN, EVIL_ORIGIN))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void unauthenticatedCrossOriginRequestGets401WithCorsHeadersSoTheBrowserCanReadIt() throws Exception {
        mockMvc.perform(get(PROTECTED).header(HttpHeaders.ORIGIN, DEFAULT_ORIGIN))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, DEFAULT_ORIGIN));
    }

    @Test
    void sameOriginRequestsWithoutOriginHeaderAreUnaffected() throws Exception {
        mockMvc.perform(get(PUBLIC))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    private static List<String> csv(MvcResult result, String header) {
        String value = result.getResponse().getHeader(header);
        assertThat(value).as(header).isNotNull();
        // Header names are case-insensitive; compare everything in lower case.
        return Arrays.stream(value.split(",")).map(s -> s.strip().toLowerCase(Locale.ROOT)).toList();
    }

    @RestController
    static class CorsProbeController {

        @GetMapping(PUBLIC)
        String publicEndpoint() {
            return "public";
        }

        @GetMapping(PROTECTED)
        String protectedEndpoint() {
            return "protected";
        }
    }
}
