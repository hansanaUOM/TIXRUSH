package com.tixrush.tixrush_backend.identity.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import com.tixrush.tixrush_backend.identity.application.RegisteredUser;
import com.tixrush.tixrush_backend.identity.application.UserRegistrationService;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.UserStatus;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.security.SecurityConfiguration;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/**
 * MVC slice test (no database) of {@link RegistrationController} behind the real security chain (T014): the HTTP
 * contract, the {@code VALIDATION_FAILED} format, and that invalid input never reaches the service. Persistence and
 * duplicate detection are covered against MySQL in {@code RegistrationApiIT}.
 */
@WebMvcTest(controllers = RegistrationController.class)
@Import(SecurityConfiguration.class)
class RegistrationControllerTest {

    private static final String URL = "/api/v1/auth/register";
    private static final String PASSWORD = "test-only-Passw0rd";
    private static final Instant CREATED = Instant.parse("2026-12-20T09:30:15.123456Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserRegistrationService registrationService;

    private ResultActions register(String json) throws Exception {
        return mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(json)
                .header(CorrelationIdFilter.HEADER, "reg-test"));
    }

    private static String body(String email, String password, String displayName) {
        return "{" + field("email", email) + "," + field("password", password) + ","
                + field("displayName", displayName) + "}";
    }

    private static String field(String name, String value) {
        return "\"" + name + "\":" + (value == null ? "null" : "\"" + value + "\"");
    }

    private void givenRegistrationSucceeds() {
        given(registrationService.registerCustomer(any(), any(), any())).willReturn(
                new RegisteredUser(42L, "alice@example.com", "Alice", Role.CUSTOMER, UserStatus.ACTIVE, CREATED));
    }

    // --- success -----------------------------------------------------------------------------------------------------

    @Test
    void validRegistrationReturns201WithTheSafeUserRepresentation() throws Exception {
        givenRegistrationSucceeds();

        MvcResult result = register(body("  Alice@Example.COM ", PASSWORD, "  Alice "))
                .andExpect(status().isCreated())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(header().string(CorrelationIdFilter.HEADER, "reg-test"))
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.displayName").value("Alice"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-20T09:30:15.123456Z"))
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .doesNotContain(PASSWORD).doesNotContainIgnoringCase("password").doesNotContain("hash");
        // Email and display name are stripped at the API boundary; the password is passed on exactly as sent.
        verify(registrationService).registerCustomer("Alice@Example.COM", PASSWORD, "Alice");
    }

    @Test
    void responseHasExactlyTheDocumentedFields() throws Exception {
        givenRegistrationSucceeds();

        register(body("alice@example.com", PASSWORD, "Alice"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.length()").value(6));
    }

    @Test
    void clientSuppliedRoleIsNotBoundAndCannotReachTheService() throws Exception {
        givenRegistrationSucceeds();

        register("{\"email\":\"alice@example.com\",\"password\":\"" + PASSWORD
                + "\",\"displayName\":\"Alice\",\"role\":\"ADMIN\",\"status\":\"SUSPENDED\",\"id\":1}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("CUSTOMER"));

        // The use case has no role parameter: these three values are all a request can influence.
        verify(registrationService).registerCustomer("alice@example.com", PASSWORD, "Alice");
    }

    // --- errors ------------------------------------------------------------------------------------------------------

    @Test
    void duplicateEmailIsReturnedAs409Problem() throws Exception {
        given(registrationService.registerCustomer(any(), any(), any())).willThrow(new ConflictException(
                ErrorCode.EMAIL_ALREADY_REGISTERED, "An account with this email address already exists."));

        register(body("alice@example.com", PASSWORD, "Alice"))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_REGISTERED"))
                .andExpect(jsonPath("$.detail").value("An account with this email address already exists."))
                .andExpect(jsonPath("$.correlationId").value("reg-test"));
    }

    @Test
    void missingFieldsAreAllReported() throws Exception {
        register("{}")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.correlationId").value("reg-test"))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("email")))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("password")))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("displayName")));
        verifyNoInteractions(registrationService);
    }

    @Test
    void blankFieldsAreRejected() throws Exception {
        register(body("   ", "        ", "  "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("email")))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("password")))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("displayName")));
        verifyNoInteractions(registrationService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-an-email", "alice@", "@example.com", "a b@example.com"})
    void invalidEmailIsRejected(String email) throws Exception {
        expectSingleFieldError(body(email, PASSWORD, "Alice"), "email");
    }

    @Test
    void emailLongerThan254CharactersIsRejected() throws Exception {
        String tooLong = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(62);
        expectSingleFieldError(body(tooLong, PASSWORD, "Alice"), "email")
                .andExpect(jsonPath("$.errors[0].message").value("must not be longer than 254 characters"));
    }

    @Test
    void passwordShorterThan8CharactersIsRejected() throws Exception {
        expectSingleFieldError(body("alice@example.com", "1234567", "Alice"), "password")
                .andExpect(jsonPath("$.errors[0].message").value(PasswordLength.TOO_SHORT));
    }

    @Test
    void passwordOver72AsciiBytesIsRejected() throws Exception {
        expectSingleFieldError(body("alice@example.com", "p".repeat(73), "Alice"), "password")
                .andExpect(jsonPath("$.errors[0].message").value(PasswordLength.TOO_LONG));
    }

    @Test
    void multiBytePasswordWithFewCharactersButOver72BytesIsRejected() throws Exception {
        String password = "é".repeat(37); // 37 characters, 74 UTF-8 bytes
        MvcResult result = expectSingleFieldError(body("alice@example.com", password, "Alice"), "password")
                .andExpect(jsonPath("$.errors[0].message").value(PasswordLength.TOO_LONG))
                .andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain(password);
    }

    @Test
    void displayNameLongerThan100CharactersIsRejected() throws Exception {
        expectSingleFieldError(body("alice@example.com", PASSWORD, "n".repeat(101)), "displayName");
    }

    @Test
    void validationErrorsNeverEchoTheSubmittedPassword() throws Exception {
        String password = "x".repeat(73);
        MvcResult result = register(body("alice@example.com", password, "Alice"))
                .andExpect(status().isBadRequest()).andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain(password);
    }

    @Test
    void malformedJsonIsAnInvalidRequest() throws Exception {
        register("{\"email\":").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(registrationService);
    }

    @Test
    void nonJsonContentTypeIs415() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.TEXT_PLAIN).content("email=alice@example.com"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
        verifyNoInteractions(registrationService);
    }

    @Test
    void getIsNotSupported() throws Exception {
        mockMvc.perform(get(URL)).andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    private ResultActions expectSingleFieldError(String json, String field) throws Exception {
        ResultActions actions = register(json)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value(field));
        verifyNoInteractions(registrationService);
        return actions;
    }
}
