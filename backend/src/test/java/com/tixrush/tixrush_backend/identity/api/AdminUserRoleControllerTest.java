package com.tixrush.tixrush_backend.identity.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Arrays;

import com.tixrush.tixrush_backend.identity.application.RegisteredUser;
import com.tixrush.tixrush_backend.identity.application.UserRoleService;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.UserStatus;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;
import com.tixrush.tixrush_backend.shared.security.SecurityConfiguration;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * MVC slice test (no database) of {@link AdminUserRoleController} behind the real security chain, with real signed
 * tokens. The policy is mocked here ({@code UserRoleServiceTest}) and runs for real in {@code AdminUserRoleApiIT}.
 */
@WebMvcTest(controllers = AdminUserRoleController.class)
@Import(SecurityConfiguration.class)
class AdminUserRoleControllerTest {

    private static final long ADMIN_ID = 1L;
    private static final String URL = "/api/v1/admin/users/7/role";
    private static final Instant CREATED = Instant.parse("2026-12-20T09:00:00.5Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtEncoder jwtEncoder;

    @MockitoBean
    private UserRoleService userRoleService;

    private String token(long userId, Role role) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(String.valueOf(userId)).claim("role", role.name())
                .issuedAt(now).expiresAt(now.plusSeconds(600)).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private ResultActions patchRole(String url, String json, Role callerRole) throws Exception {
        return mockMvc.perform(patch(url).contentType(MediaType.APPLICATION_JSON).content(json)
                .header(CorrelationIdFilter.HEADER, "role-test")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(ADMIN_ID, callerRole)));
    }

    @Test
    void adminChangesARoleAndGetsTheSafeProfile() throws Exception {
        given(userRoleService.changeRole(ADMIN_ID, 7L, Role.ORGANISER)).willReturn(new RegisteredUser(7L,
                "alice@example.com", "Alice", Role.ORGANISER, UserStatus.ACTIVE, CREATED));

        patchRole(URL, "{\"role\":\"ORGANISER\"}", Role.ADMIN)
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$.id").value(7))
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.displayName").value("Alice"))
                .andExpect(jsonPath("$.role").value("ORGANISER"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-20T09:00:00.500Z"));
    }

    @Test
    void demotionToCustomerIsPassedOn() throws Exception {
        given(userRoleService.changeRole(ADMIN_ID, 7L, Role.CUSTOMER)).willReturn(new RegisteredUser(7L,
                "alice@example.com", "Alice", Role.CUSTOMER, UserStatus.ACTIVE, CREATED));

        patchRole(URL, "{\"role\":\"CUSTOMER\"}", Role.ADMIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("CUSTOMER"));
    }

    @Test
    void actingAdminComesFromTheTokenAndOtherFieldsAreIgnored() throws Exception {
        given(userRoleService.changeRole(ADMIN_ID, 7L, Role.ORGANISER)).willReturn(new RegisteredUser(7L,
                "alice@example.com", "Alice", Role.ORGANISER, UserStatus.ACTIVE, CREATED));

        patchRole(URL + "?actorId=7&adminId=7", "{\"role\":\"ORGANISER\",\"email\":\"evil@example.com\","
                + "\"password\":\"test-only-new\",\"status\":\"SUSPENDED\",\"id\":99,\"actorId\":7}", Role.ADMIN)
                .andExpect(status().isOk());

        verify(userRoleService).changeRole(ADMIN_ID, 7L, Role.ORGANISER);
        verifyNoMoreInteractions(userRoleService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"role\":\"ADMIN\"}", "{\"role\":\"organiser\"}", "{\"role\":\"SUPERUSER\"}",
            "{\"role\":\"ROLE_ORGANISER\"}", "{\"role\":\" ORGANISER\"}", "{\"role\":\"\"}", "{\"role\":null}", "{}",
            "{\"role\":\"CUSTOMER|ORGANISER\"}", "{\"role\":42}"})
    void invalidOrUnassignableRolesAre400ValidationFailed(String json) throws Exception {
        patchRole(URL, json, Role.ADMIN)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("role"))
                .andExpect(jsonPath("$.correlationId").value("role-test"));
        verifyNoInteractions(userRoleService);
    }

    @Test
    void malformedJsonAndNonNumericIdsAre400InvalidRequest() throws Exception {
        patchRole(URL, "{\"role\":", Role.ADMIN).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        patchRole(URL, "{\"role\":[\"ORGANISER\"]}", Role.ADMIN).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        patchRole("/api/v1/admin/users/abc/role", "{\"role\":\"ORGANISER\"}", Role.ADMIN)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(userRoleService);
    }

    @Test
    void policyDenialsAndUnknownTargetsBecomeProblems() throws Exception {
        given(userRoleService.changeRole(ADMIN_ID, 7L, Role.CUSTOMER)).willThrow(
                new BusinessException(ErrorCode.ACCESS_DENIED, "Administrators cannot change their own role."));
        given(userRoleService.changeRole(ADMIN_ID, 99L, Role.ORGANISER)).willThrow(
                new NotFoundException("The user account was not found."));

        patchRole(URL, "{\"role\":\"CUSTOMER\"}", Role.ADMIN)
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.detail").value("Administrators cannot change their own role."))
                .andExpect(jsonPath("$.correlationId").value("role-test"));
        patchRole("/api/v1/admin/users/99/role", "{\"role\":\"ORGANISER\"}", Role.ADMIN)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.correlationId").value("role-test"));
    }

    @Test
    void nonAdminRolesAre403AndNeverReachTheService() throws Exception {
        for (Role role : new Role[] {Role.CUSTOMER, Role.ORGANISER}) {
            patchRole(URL, "{\"role\":\"ORGANISER\"}", role)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                    .andExpect(jsonPath("$.correlationId").value("role-test"));
        }
        verifyNoInteractions(userRoleService);
    }

    @Test
    void unauthenticatedRequestsAre401() throws Exception {
        mockMvc.perform(patch(URL).contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ORGANISER\"}")
                        .header(CorrelationIdFilter.HEADER, "role-401"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.correlationId").value("role-401"));
        mockMvc.perform(patch(URL).contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ORGANISER\"}")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(userRoleService);
    }

    @Test
    void validationPatternMatchesTheServicesAssignableRoles() {
        assertThat(Arrays.stream(Role.values()).filter(role -> role.name().matches(
                ChangeRoleRequest.ASSIGNABLE_ROLE_PATTERN))).containsExactlyInAnyOrderElementsOf(
                UserRoleService.ASSIGNABLE_ROLES);
    }
}
