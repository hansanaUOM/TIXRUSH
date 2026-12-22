package com.tixrush.tixrush_backend.catalog.api;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.tixrush.tixrush_backend.catalog.application.FlashSaleDetails;
import com.tixrush.tixrush_backend.catalog.application.FlashSaleLifecycleService;
import com.tixrush.tixrush_backend.catalog.domain.FlashSaleStatus;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;
import com.tixrush.tixrush_backend.shared.security.SecurityConfiguration;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

/**
 * T028 MVC slice test (no database) of {@link OrganiserFlashSaleLifecycleController} behind the real security chain with
 * real signed tokens: mapping, response body, error mapping and role rules. Service mocked; end to end in
 * {@code FlashSaleLifecycleApiIT}.
 */
@WebMvcTest(controllers = OrganiserFlashSaleLifecycleController.class)
@Import(SecurityConfiguration.class)
class OrganiserFlashSaleLifecycleControllerTest {

    private static final long ORGANISER_ID = 7L;
    private static final String FLASH_SALE = "/api/v1/organiser/flash-sales/42";
    private static final Instant CREATED = Instant.parse("2026-12-21T09:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtEncoder jwtEncoder;

    @MockitoBean
    private FlashSaleLifecycleService lifecycleService;

    private String token(String role) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(String.valueOf(ORGANISER_ID)).claim("role", role)
                .issuedAt(now).expiresAt(now.plusSeconds(600)).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String role) {
        return request.header(CorrelationIdFilter.HEADER, "flash-sale-lifecycle")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(role));
    }

    private static FlashSaleDetails details(FlashSaleStatus status) {
        return new FlashSaleDetails(42L, "Merch Drop", null, Instant.parse("2027-01-10T10:00:00Z"),
                Instant.parse("2027-01-10T12:00:00Z"), status, CREATED, Instant.parse("2026-12-21T10:00:00Z"));
    }

    @Test
    void publishReturns200WithThePublishedFlashSaleForTheCaller() throws Exception {
        given(lifecycleService.publish(ORGANISER_ID, 42L)).willReturn(details(FlashSaleStatus.PUBLISHED));

        mockMvc.perform(as(post(FLASH_SALE + "/publish"), "ORGANISER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(8))
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.updatedAt").value("2026-12-21T10:00:00Z"))
                .andExpect(jsonPath("$.organiserId").doesNotExist());
    }

    @Test
    void cancelReturns200WithTheCancelledFlashSale() throws Exception {
        given(lifecycleService.cancel(ORGANISER_ID, 42L)).willReturn(details(FlashSaleStatus.CANCELLED));

        mockMvc.perform(as(post(FLASH_SALE + "/cancel"), "ORGANISER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void anyBodyIsIgnored() throws Exception {
        given(lifecycleService.publish(ORGANISER_ID, 42L)).willReturn(details(FlashSaleStatus.PUBLISHED));

        mockMvc.perform(as(post(FLASH_SALE + "/publish"), "ORGANISER").contentType("application/json")
                        .content("{\"organiserId\":99,\"status\":\"CANCELLED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
    }

    @Test
    void serviceOutcomesAreMappedToProblemDetails() throws Exception {
        given(lifecycleService.publish(ORGANISER_ID, 1L)).willThrow(new NotFoundException("Flash sale not found."));
        given(lifecycleService.publish(ORGANISER_ID, 2L)).willThrow(
                new ConflictException(ErrorCode.INVALID_STATE_TRANSITION, "Only draft flash sales can be published."));
        given(lifecycleService.publish(ORGANISER_ID, 3L)).willThrow(new BusinessException(
                ErrorCode.INVALID_SALE_CONFIGURATION, "Add at least one product before publishing the flash sale."));
        given(lifecycleService.cancel(ORGANISER_ID, 4L)).willThrow(
                new ConflictException(ErrorCode.INVALID_STATE_TRANSITION, "This flash sale is already cancelled."));

        mockMvc.perform(as(post("/api/v1/organiser/flash-sales/1/publish"), "ORGANISER"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Flash sale not found."));
        mockMvc.perform(as(post("/api/v1/organiser/flash-sales/2/publish"), "ORGANISER"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        mockMvc.perform(as(post("/api/v1/organiser/flash-sales/3/publish"), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SALE_CONFIGURATION"))
                .andExpect(jsonPath("$.detail").value("Add at least one product before publishing the flash sale."));
        mockMvc.perform(as(post("/api/v1/organiser/flash-sales/4/cancel"), "ORGANISER"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("This flash sale is already cancelled."));
    }

    @Test
    void unexpectedFailuresAreAGeneric500() throws Exception {
        given(lifecycleService.cancel(ORGANISER_ID, 42L)).willThrow(new IllegalStateException("pool 9 missing"));

        mockMvc.perform(as(post(FLASH_SALE + "/cancel"), "ORGANISER"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value("An unexpected error occurred. Please try again later."));
    }

    @Test
    void aNonNumericIdIsAnInvalidRequestAndGetIsNotAllowed() throws Exception {
        mockMvc.perform(as(post("/api/v1/organiser/flash-sales/abc/publish"), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(as(get(FLASH_SALE + "/publish"), "ORGANISER"))
                .andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(lifecycleService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CUSTOMER", "ADMIN"})
    void nonOrganisersGet403(String role) throws Exception {
        for (String action : new String[] {"/publish", "/cancel"}) {
            mockMvc.perform(as(post(FLASH_SALE + action), role))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        verifyNoInteractions(lifecycleService);
    }

    @Test
    void requestsWithoutAValidTokenGet401() throws Exception {
        for (String action : new String[] {"/publish", "/cancel"}) {
            mockMvc.perform(post(FLASH_SALE + action))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            mockMvc.perform(post(FLASH_SALE + action).header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
        verifyNoInteractions(lifecycleService);
    }
}
