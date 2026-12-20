package com.tixrush.tixrush_backend.identity.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import com.tixrush.tixrush_backend.identity.application.AccessTokenIssuer.IssuedAccessToken;
import com.tixrush.tixrush_backend.identity.application.LoginService;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.security.SecurityConfiguration;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/**
 * MVC slice test (no database) of {@link LoginController} behind the real security chain: response contract, status
 * codes and ProblemDetail format, presence validation. Credential decisions are unit-tested in {@code LoginServiceTest}
 * and end to end in {@code LoginApiIT}.
 */
@WebMvcTest(controllers = LoginController.class)
@Import(SecurityConfiguration.class)
class LoginControllerTest {

    private static final String URL = "/api/v1/auth/login";
    private static final String PASSWORD = "test-only-Passw0rd";
    private static final String TOKEN = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiI0MiJ9.test-only-signature";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private LoginService loginService;

    private ResultActions login(String json) throws Exception {
        return mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(json)
                .header(CorrelationIdFilter.HEADER, "login-test"));
    }

    private static String body(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    @Test
    void successfulLoginReturnsTheTokenContractAndIsNotCacheable() throws Exception {
        given(loginService.login("alice@example.com", PASSWORD))
                .willReturn(new IssuedAccessToken(TOKEN, Instant.parse("2026-12-20T11:15:30Z")));

        login(body("alice@example.com", PASSWORD))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$.accessToken").value(TOKEN))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresAt").value("2026-12-20T11:15:30Z"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")));
    }

    @Test
    void clientSuppliedRoleIsNotBound() throws Exception {
        given(loginService.login(any(), any())).willReturn(new IssuedAccessToken(TOKEN, Instant.now()));

        login("{\"email\":\"alice@example.com\",\"password\":\"" + PASSWORD + "\",\"role\":\"ADMIN\"}")
                .andExpect(status().isOk());
        // The use case takes only email and password.
        verify(loginService).login("alice@example.com", PASSWORD);
    }

    @Test
    void invalidCredentialsAre401ProblemWithChallengeAndCorrelationId() throws Exception {
        given(loginService.login(any(), any())).willThrow(
                new BusinessException(ErrorCode.INVALID_CREDENTIALS, "Invalid email or password."));

        MvcResult result = login(body("alice@example.com", "test-only-wrong"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(header().string(CorrelationIdFilter.HEADER, "login-test"))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.detail").value("Invalid email or password."))
                .andExpect(jsonPath("$.correlationId").value("login-test"))
                .andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain("test-only-wrong");
        assertThat(result.getResponse().getHeaders(HttpHeaders.WWW_AUTHENTICATE)).hasSize(1);
    }

    @Test
    void suspendedAccountIs403Problem() throws Exception {
        given(loginService.login(any(), any())).willThrow(
                new BusinessException(ErrorCode.ACCOUNT_SUSPENDED, "This account is suspended."));

        login(body("alice@example.com", PASSWORD))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
    }

    @Test
    void missingOrBlankFieldsAre400ValidationFailed() throws Exception {
        login("{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("email")))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("password")));
        login(body("  ", "  "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(loginService);
    }

    @Test
    void anInvalidBearerTokenDoesNotBlockLogin() throws Exception {
        given(loginService.login(any(), any())).willReturn(new IssuedAccessToken(TOKEN, Instant.now()));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body("alice@example.com", PASSWORD))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer expired.or.garbage"))
                .andExpect(status().isOk());
    }

    @Test
    void malformedJsonIsInvalidRequest() throws Exception {
        login("{\"email\":").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(loginService);
    }
}
