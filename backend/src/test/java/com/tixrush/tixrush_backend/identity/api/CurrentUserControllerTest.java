package com.tixrush.tixrush_backend.identity.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import com.tixrush.tixrush_backend.identity.application.RegisteredUser;
import com.tixrush.tixrush_backend.identity.application.UserProfileService;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.UserStatus;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;
import com.tixrush.tixrush_backend.shared.security.SecurityConfiguration;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * MVC slice test (no database) of {@link CurrentUserController} behind the real security chain, with real signed
 * tokens. The profile lookup is mocked; it is tested in {@code UserProfileServiceTest} and end to end in
 * {@code CurrentUserApiIT}.
 */
@WebMvcTest(controllers = CurrentUserController.class)
@Import(SecurityConfiguration.class)
class CurrentUserControllerTest {

    private static final String URL = "/api/v1/users/me";
    private static final Instant CREATED = Instant.parse("2026-12-20T10:15:30.123456Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtEncoder jwtEncoder;

    @MockitoBean
    private UserProfileService userProfileService;

    private String token(long userId, Role role) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(String.valueOf(userId)).claim("role", role.name())
                .issuedAt(now).expiresAt(now.plusSeconds(600)).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private static RegisteredUser profile(long id, Role role) {
        return new RegisteredUser(id, "user" + id + "@example.com", "User " + id, role, UserStatus.ACTIVE, CREATED);
    }

    @ParameterizedTest
    @EnumSource(Role.class)
    void everyRoleGetsItsOwnProfile(Role role) throws Exception {
        given(userProfileService.getProfile(7L)).willReturn(profile(7L, role));

        mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + token(7L, role)))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$.id").value(7))
                .andExpect(jsonPath("$.email").value("user7@example.com"))
                .andExpect(jsonPath("$.displayName").value("User 7"))
                .andExpect(jsonPath("$.role").value(role.name()))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-20T10:15:30.123456Z"));

        verify(userProfileService).getProfile(7L);
    }

    @Test
    void responseContainsNoSecretOrInternalFields() throws Exception {
        given(userProfileService.getProfile(7L)).willReturn(profile(7L, Role.CUSTOMER));
        String token = token(7L, Role.CUSTOMER);

        MvcResult result = mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk()).andReturn();

        assertThat(result.getResponse().getContentAsString())
                .doesNotContainIgnoringCase("password").doesNotContainIgnoringCase("hash")
                .doesNotContain("updatedAt").doesNotContain(token).doesNotContain("bcrypt");
    }

    @Test
    void userIdsSuppliedByTheClientAreIgnored() throws Exception {
        given(userProfileService.getProfile(7L)).willReturn(profile(7L, Role.CUSTOMER));

        mockMvc.perform(get(URL).param("id", "99").param("userId", "99").param("sub", "99")
                        .header("X-User-Id", "99")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(7L, Role.CUSTOMER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(7));

        verify(userProfileService).getProfile(7L);
        verifyNoMoreInteractions(userProfileService);
    }

    @Test
    void anotherUsersIdInThePathIsNotAnEndpoint() throws Exception {
        mockMvc.perform(get("/api/v1/users/99").header(HttpHeaders.AUTHORIZATION, "Bearer " + token(7L, Role.ADMIN)))
                .andExpect(status().isNotFound());
        verifyNoInteractions(userProfileService);
    }

    @Test
    void missingAccountGetsTheStandard404Problem() throws Exception {
        given(userProfileService.getProfile(7L)).willThrow(new NotFoundException("The user account was not found."));

        mockMvc.perform(get(URL).header(CorrelationIdFilter.HEADER, "me-404")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(7L, Role.CUSTOMER)))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("The user account was not found."))
                .andExpect(jsonPath("$.correlationId").value("me-404"));
    }

    @Test
    void unauthenticatedRequestGets401Problem() throws Exception {
        mockMvc.perform(get(URL).header(CorrelationIdFilter.HEADER, "me-401"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.correlationId").value("me-401"));
        mockMvc.perform(get(URL).header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(userProfileService);
    }
}
