package com.tixrush.tixrush_backend.identity.api;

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
import java.util.List;

import com.tixrush.tixrush_backend.identity.application.RegisteredUser;
import com.tixrush.tixrush_backend.identity.application.UserManagementService;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.UserStatus;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;
import com.tixrush.tixrush_backend.shared.security.SecurityConfiguration;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * MVC slice test (no database) of {@link AdminUserController} behind the real security chain, with real signed
 * tokens. The policy is mocked ({@code UserManagementServiceTest}) and runs for real in
 * {@code AdminUserManagementApiIT}.
 */
@WebMvcTest(controllers = AdminUserController.class)
@Import(SecurityConfiguration.class)
class AdminUserControllerTest {

    private static final long ADMIN_ID = 1L;
    private static final String LIST = "/api/v1/admin/users";
    private static final Instant CREATED = Instant.parse("2026-12-20T09:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtEncoder jwtEncoder;

    @MockitoBean
    private UserManagementService userManagementService;

    private String token(Role role) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(String.valueOf(ADMIN_ID)).claim("role", role.name())
                .issuedAt(now).expiresAt(now.plusSeconds(600)).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Role role) {
        return request.header(CorrelationIdFilter.HEADER, "admin-users")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(role));
    }

    private static RegisteredUser user(long id, Role role, UserStatus status) {
        return new RegisteredUser(id, "user" + id + "@example.com", "User " + id, role, status, CREATED);
    }

    // --- list ---------------------------------------------------------------------------------------------------

    @Test
    void listReturnsAPageOfSafeProfiles() throws Exception {
        given(userManagementService.listUsers("ali", Role.ORGANISER, 1, 2)).willReturn(new PageImpl<>(
                List.of(user(3, Role.ORGANISER, UserStatus.ACTIVE), user(4, Role.ORGANISER, UserStatus.SUSPENDED)),
                PageRequest.of(1, 2), 5));

        mockMvc.perform(as(get(LIST).param("page", "1").param("size", "2").param("query", "ali")
                        .param("role", "ORGANISER"), Role.ADMIN))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].length()").value(6))
                .andExpect(jsonPath("$.content[0].id").value(3))
                .andExpect(jsonPath("$.content[0].email").value("user3@example.com"))
                .andExpect(jsonPath("$.content[0].displayName").value("User 3"))
                .andExpect(jsonPath("$.content[0].role").value("ORGANISER"))
                .andExpect(jsonPath("$.content[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.content[0].createdAt").value("2026-12-20T09:00:00Z"))
                .andExpect(jsonPath("$.content[1].status").value("SUSPENDED"))
                .andExpect(jsonPath("$..passwordHash").doesNotExist());
    }

    @Test
    void listDefaultsToTheFirstPageOfTwentyWithoutFilters() throws Exception {
        given(userManagementService.listUsers(null, null, 0, 20)).willReturn(new PageImpl<>(List.of(),
                PageRequest.of(0, 20), 0));

        mockMvc.perform(as(get(LIST), Role.ADMIN)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(0));
        verify(userManagementService).listUsers(null, null, 0, 20);
    }

    @Test
    void emptyRoleParameterMeansAllRoles() throws Exception {
        given(userManagementService.listUsers(null, null, 0, 20)).willReturn(new PageImpl<>(List.of(),
                PageRequest.of(0, 20), 0));

        mockMvc.perform(as(get(LIST).param("role", ""), Role.ADMIN)).andExpect(status().isOk());
        verify(userManagementService).listUsers(null, null, 0, 20);
    }

    @ParameterizedTest
    @CsvSource({"page, -1", "size, 0", "size, 101", "size, -5", "role, admin", "role, SUPERUSER", "role, ROLE_ADMIN"})
    void invalidListParametersAre400ValidationFailed(String name, String value) throws Exception {
        mockMvc.perform(as(get(LIST).param(name, value), Role.ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value(name))
                .andExpect(jsonPath("$.correlationId").value("admin-users"));
        verifyNoInteractions(userManagementService);
    }

    @Test
    void overLongQueryIs400() throws Exception {
        mockMvc.perform(as(get(LIST).param("query", "x".repeat(255)), Role.ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("query"));
        verifyNoInteractions(userManagementService);
    }

    @Test
    void nonNumericPagingIs400InvalidRequest() throws Exception {
        mockMvc.perform(as(get(LIST).param("page", "first"), Role.ADMIN)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(as(get(LIST).param("size", "all"), Role.ADMIN)).andExpect(status().isBadRequest());
        verifyNoInteractions(userManagementService);
    }

    @Test
    void maximumPageSizeIsAccepted() throws Exception {
        given(userManagementService.listUsers(null, null, 0, 100)).willReturn(new PageImpl<>(List.of(),
                PageRequest.of(0, 100), 0));

        mockMvc.perform(as(get(LIST).param("size", "100"), Role.ADMIN)).andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100));
    }

    // --- suspend / reactivate -----------------------------------------------------------------------------------

    @Test
    void suspendAndReactivateUseTheTokensAdminAndReturnTheProfile() throws Exception {
        given(userManagementService.suspend(ADMIN_ID, 7L)).willReturn(user(7, Role.CUSTOMER, UserStatus.SUSPENDED));
        given(userManagementService.reactivate(ADMIN_ID, 7L)).willReturn(user(7, Role.CUSTOMER, UserStatus.ACTIVE));

        mockMvc.perform(as(post(LIST + "/7/suspend").param("adminId", "7"), Role.ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$.status").value("SUSPENDED"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"));
        mockMvc.perform(as(post(LIST + "/7/reactivate"), Role.ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        verify(userManagementService).suspend(ADMIN_ID, 7L);
        verify(userManagementService).reactivate(ADMIN_ID, 7L);
    }

    @Test
    void policyDenialsAndUnknownUsersBecomeProblems() throws Exception {
        given(userManagementService.suspend(ADMIN_ID, ADMIN_ID)).willThrow(new BusinessException(
                ErrorCode.ACCESS_DENIED, "Administrators cannot change the status of their own account."));
        given(userManagementService.reactivate(ADMIN_ID, 99L)).willThrow(
                new NotFoundException("The user account was not found."));

        mockMvc.perform(as(post(LIST + "/" + ADMIN_ID + "/suspend"), Role.ADMIN))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.detail").value("Administrators cannot change the status of their own account."))
                .andExpect(jsonPath("$.correlationId").value("admin-users"));
        mockMvc.perform(as(post(LIST + "/99/reactivate"), Role.ADMIN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void wrongMethodAndNonNumericIdAreRejected() throws Exception {
        mockMvc.perform(as(get(LIST + "/7/suspend"), Role.ADMIN)).andExpect(status().isMethodNotAllowed());
        mockMvc.perform(as(post(LIST + "/abc/suspend"), Role.ADMIN)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(userManagementService);
    }

    // --- authorisation ------------------------------------------------------------------------------------------

    @Test
    void customersAndOrganisersAre403OnEveryEndpoint() throws Exception {
        for (Role role : new Role[] {Role.CUSTOMER, Role.ORGANISER}) {
            for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
                    get(LIST), post(LIST + "/7/suspend"), post(LIST + "/7/reactivate")}) {
                mockMvc.perform(as(request, role))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                        .andExpect(jsonPath("$.correlationId").value("admin-users"));
            }
        }
        verifyNoInteractions(userManagementService);
    }

    @Test
    void unauthenticatedRequestsAre401OnEveryEndpoint() throws Exception {
        for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
                get(LIST), post(LIST + "/7/suspend"), post(LIST + "/7/reactivate")}) {
            mockMvc.perform(request.header(CorrelationIdFilter.HEADER, "admin-401"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                    .andExpect(jsonPath("$.correlationId").value("admin-401"));
        }
        verifyNoInteractions(userManagementService);
    }
}
