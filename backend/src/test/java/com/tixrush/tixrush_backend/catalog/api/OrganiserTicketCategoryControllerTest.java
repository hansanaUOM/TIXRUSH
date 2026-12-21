package com.tixrush.tixrush_backend.catalog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;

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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.tixrush.tixrush_backend.catalog.application.OrganiserTicketCategoryService;
import com.tixrush.tixrush_backend.catalog.application.TicketCategoryDetails;
import com.tixrush.tixrush_backend.catalog.application.TicketCategoryDraft;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;
import com.tixrush.tixrush_backend.shared.security.SecurityConfiguration;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

/**
 * MVC slice test (no database) of {@link OrganiserTicketCategoryController} behind the real security chain with real
 * signed tokens: mapping, request validation (exact decimals, integer ranges), ProblemDetails and role rules. The
 * service is mocked; everything runs for real against MySQL in {@code OrganiserTicketCategoryApiIT}.
 */
@WebMvcTest(controllers = OrganiserTicketCategoryController.class)
@Import(SecurityConfiguration.class)
class OrganiserTicketCategoryControllerTest {

    private static final long ORGANISER_ID = 7L;
    private static final String CATEGORIES = "/api/v1/organiser/events/5/ticket-categories";
    private static final String VALID = "{\"name\":\"General\",\"price\":2500.00,\"sellableQuantity\":100,"
            + "\"perUserLimit\":4}";
    private static final TicketCategoryDraft EXPECTED = new TicketCategoryDraft("General", new BigDecimal("2500.00"),
            100, 4);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtEncoder jwtEncoder;

    @MockitoBean
    private OrganiserTicketCategoryService categoryService;

    private String token(String role) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(String.valueOf(ORGANISER_ID)).claim("role", role)
                .issuedAt(now).expiresAt(now.plusSeconds(600)).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String role) {
        return request.header(CorrelationIdFilter.HEADER, "categories")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(role));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String body(String name, String price, String quantity, String limit) {
        return "{\"name\":" + name + ",\"price\":" + price + ",\"sellableQuantity\":" + quantity
                + ",\"perUserLimit\":" + limit + "}";
    }

    // --- happy paths --------------------------------------------------------------------------------------------------

    @Test
    void createReturns201WithExactDecimalPrice() throws Exception {
        given(categoryService.create(ORGANISER_ID, 5L, EXPECTED))
                .willReturn(new TicketCategoryDetails(11L, "General", new BigDecimal("2500.00"), 100, 4));

        String response = mockMvc.perform(as(json(post(CATEGORIES), VALID), "ORGANISER"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$.id").value(11))
                .andExpect(jsonPath("$.name").value("General"))
                .andExpect(jsonPath("$.sellableQuantity").value(100))
                .andExpect(jsonPath("$.perUserLimit").value(4))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).contains("\"price\":2500.00");
    }

    @Test
    void nameIsTrimmedAndPriceIsBoundExactly() throws Exception {
        given(categoryService.create(anyLong(), anyLong(), any()))
                .willReturn(new TicketCategoryDetails(1L, "VIP", new BigDecimal("0.10"), 1, 1));

        mockMvc.perform(as(json(post(CATEGORIES), body("\"  VIP \"", "0.1", "1", "1")), "ORGANISER"))
                .andExpect(status().isCreated());

        // 0.1 is the exact decimal 0.1, not the binary double 0.1000000000000000055...
        verify(categoryService).create(ORGANISER_ID, 5L, new TicketCategoryDraft("VIP", new BigDecimal("0.1"), 1, 1));
    }

    @Test
    void boundaryValuesAreAccepted() throws Exception {
        given(categoryService.create(anyLong(), anyLong(), any()))
                .willReturn(new TicketCategoryDetails(1L, "x", BigDecimal.ZERO, 1, 1));
        String name = "\"" + "n".repeat(100) + "\"";

        mockMvc.perform(as(json(post(CATEGORIES), body(name, "9999999999.99", "2147483647", "2147483647")),
                "ORGANISER")).andExpect(status().isCreated());
        mockMvc.perform(as(json(post(CATEGORIES), body("\"Free\"", "0", "1", "1")), "ORGANISER"))
                .andExpect(status().isCreated());
        mockMvc.perform(as(json(post(CATEGORIES), body("\"Trailing zeros\"", "10.500", "1", "1")), "ORGANISER"))
                .andExpect(status().isCreated());
    }

    @Test
    void updateReturns200AndDeleteReturns204WithoutBody() throws Exception {
        given(categoryService.update(ORGANISER_ID, 5L, 11L, EXPECTED))
                .willReturn(new TicketCategoryDetails(11L, "General", new BigDecimal("2500.00"), 100, 4));

        mockMvc.perform(as(json(put(CATEGORIES + "/11"), VALID), "ORGANISER"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(11));
        String deleted = mockMvc.perform(as(delete(CATEGORIES + "/11"), "ORGANISER"))
                .andExpect(status().isNoContent()).andReturn().getResponse().getContentAsString();

        assertThat(deleted).isEmpty();
        verify(categoryService).delete(ORGANISER_ID, 5L, 11L);
    }

    // --- validation -------------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "negative price             | '\"A\"'  | -0.01         | 1          | 1          | price",
        "three decimals             | '\"A\"'  | 10.005        | 1          | 1          | price",
        "too many integer digits    | '\"A\"'  | 10000000000   | 1          | 1          | price",
        "missing price              | '\"A\"'  | null          | 1          | 1          | price",
        "zero quantity              | '\"A\"'  | 1.00          | 0          | 1          | sellableQuantity",
        "negative quantity          | '\"A\"'  | 1.00          | -5         | 1          | sellableQuantity",
        "quantity beyond INT        | '\"A\"'  | 1.00          | 2147483648 | 1          | sellableQuantity",
        "missing quantity           | '\"A\"'  | 1.00          | null       | 1          | sellableQuantity",
        "zero limit                 | '\"A\"'  | 1.00          | 1          | 0          | perUserLimit",
        "negative limit             | '\"A\"'  | 1.00          | 1          | -1         | perUserLimit",
        "limit beyond INT           | '\"A\"'  | 1.00          | 1          | 9999999999 | perUserLimit",
        "blank name                 | '\"  \"' | 1.00          | 1          | 1          | name",
        "missing name               | null     | 1.00          | 1          | 1          | name",
    })
    void invalidFieldsAreRejectedPerField(String caseName, String name, String price, String quantity, String limit,
            String field) throws Exception {
        mockMvc.perform(as(json(post(CATEGORIES), body(name, price, quantity, limit)), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value(field))
                .andExpect(jsonPath("$.correlationId").value("categories"));
        verifyNoInteractions(categoryService);
    }

    @Test
    void overlongNameIsRejected() throws Exception {
        mockMvc.perform(as(json(post(CATEGORIES), body("\"" + "n".repeat(101) + "\"", "1", "1", "1")), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("name"));
        mockMvc.perform(as(json(put(CATEGORIES + "/11"), "{}"), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(4));
        verifyNoInteractions(categoryService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.5", "1.0", "\"many\"", "[1]"})
    void nonIntegerQuantitiesAreRejectedNotTruncated(String quantity) throws Exception {
        mockMvc.perform(as(json(post(CATEGORIES), body("\"A\"", "1.00", quantity, "1")), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(as(json(post(CATEGORIES), body("\"A\"", "1.00", "1", quantity)), "ORGANISER"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(categoryService);
    }

    @Test
    void trailingZerosBeyondTwoDecimalsAreExactAndNormalised() throws Exception {
        given(categoryService.create(anyLong(), anyLong(), any()))
                .willReturn(new TicketCategoryDetails(1L, "A", new BigDecimal("10.50"), 1, 1));

        mockMvc.perform(as(json(post(CATEGORIES), body("\"A\"", "10.500", "1", "1")), "ORGANISER"))
                .andExpect(status().isCreated());

        verify(categoryService).create(ORGANISER_ID, 5L, new TicketCategoryDraft("A", new BigDecimal("10.50"), 1, 1));
    }

    @Test
    void malformedJsonAndBadIdsAreInvalidRequests() throws Exception {
        mockMvc.perform(as(json(post(CATEGORIES), "{\"name\":"), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(as(json(post("/api/v1/organiser/events/x/ticket-categories"), VALID), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(as(delete(CATEGORIES + "/abc"), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(categoryService);
    }

    // --- business errors from the service ---------------------------------------------------------------------------

    @Test
    void serviceOutcomesMapToTheirStatuses() throws Exception {
        given(categoryService.create(ORGANISER_ID, 5L, EXPECTED)).willThrow(new ConflictException(
                ErrorCode.DUPLICATE_TICKET_CATEGORY_NAME, "This event already has a ticket category with this name."));
        given(categoryService.update(ORGANISER_ID, 5L, 11L, EXPECTED)).willThrow(new ConflictException(
                ErrorCode.INVALID_STATE_TRANSITION, "Only draft events can be edited."));
        willThrow(new NotFoundException("Ticket category not found.")).given(categoryService)
                .delete(ORGANISER_ID, 5L, 12L);

        mockMvc.perform(as(json(post(CATEGORIES), VALID), "ORGANISER"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_TICKET_CATEGORY_NAME"));
        mockMvc.perform(as(json(put(CATEGORIES + "/11"), VALID), "ORGANISER"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        mockMvc.perform(as(delete(CATEGORIES + "/12"), "ORGANISER"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Ticket category not found."));
    }

    // --- roles --------------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"CUSTOMER", "ADMIN"})
    void nonOrganisersGet403(String role) throws Exception {
        mockMvc.perform(as(json(post(CATEGORIES), VALID), role))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mockMvc.perform(as(json(put(CATEGORIES + "/11"), VALID), role)).andExpect(status().isForbidden());
        mockMvc.perform(as(delete(CATEGORIES + "/11"), role)).andExpect(status().isForbidden());
        verifyNoInteractions(categoryService);
    }

    @Test
    void missingOrInvalidTokensGet401() throws Exception {
        mockMvc.perform(json(post(CATEGORIES), VALID))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(json(put(CATEGORIES + "/11"), VALID).header(HttpHeaders.AUTHORIZATION, "Bearer nope"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete(CATEGORIES + "/11").header(HttpHeaders.AUTHORIZATION, "Bearer a.b.c"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(categoryService);
    }
}
