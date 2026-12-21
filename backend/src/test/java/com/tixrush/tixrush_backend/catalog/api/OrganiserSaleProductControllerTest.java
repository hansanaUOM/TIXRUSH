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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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

import com.tixrush.tixrush_backend.catalog.application.OrganiserSaleProductService;
import com.tixrush.tixrush_backend.catalog.application.SaleProductDetails;
import com.tixrush.tixrush_backend.catalog.application.SaleProductDraft;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;
import com.tixrush.tixrush_backend.shared.security.SecurityConfiguration;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

/**
 * MVC slice test (no database) of {@link OrganiserSaleProductController} behind the real security chain with real
 * signed tokens: mapping, request validation (exact decimals, integer ranges, optional description), ProblemDetails and
 * role rules. The service is mocked; everything runs for real against MySQL in {@code OrganiserSaleProductApiIT}.
 */
@WebMvcTest(controllers = OrganiserSaleProductController.class)
@Import(SecurityConfiguration.class)
class OrganiserSaleProductControllerTest {

    private static final long ORGANISER_ID = 7L;
    private static final String PRODUCTS = "/api/v1/organiser/flash-sales/5/products";
    private static final String VALID = "{\"name\":\"Hoodie\",\"description\":\"Black\",\"price\":999.99,"
            + "\"sellableQuantity\":50,\"perUserLimit\":2}";
    private static final SaleProductDraft EXPECTED = new SaleProductDraft("Hoodie", "Black", new BigDecimal("999.99"),
            50, 2);
    private static final SaleProductDetails RESULT = new SaleProductDetails(11L, "Hoodie", "Black",
            new BigDecimal("999.99"), 50, 2);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtEncoder jwtEncoder;

    @MockitoBean
    private OrganiserSaleProductService productService;

    private String token(String role) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(String.valueOf(ORGANISER_ID)).claim("role", role)
                .issuedAt(now).expiresAt(now.plusSeconds(600)).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String role) {
        return request.header(CorrelationIdFilter.HEADER, "products")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(role));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String body(String name, String description, String price, String quantity, String limit) {
        return "{\"name\":" + name + ",\"description\":" + description + ",\"price\":" + price
                + ",\"sellableQuantity\":" + quantity + ",\"perUserLimit\":" + limit + "}";
    }

    // --- happy paths --------------------------------------------------------------------------------------------------

    @Test
    void createReturns201WithExactDecimalPriceAndNoLocation() throws Exception {
        given(productService.create(ORGANISER_ID, 5L, EXPECTED)).willReturn(RESULT);

        String response = mockMvc.perform(as(json(post(PRODUCTS), VALID), "ORGANISER"))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(HttpHeaders.LOCATION))
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$.id").value(11))
                .andExpect(jsonPath("$.name").value("Hoodie"))
                .andExpect(jsonPath("$.description").value("Black"))
                .andExpect(jsonPath("$.sellableQuantity").value(50))
                .andExpect(jsonPath("$.perUserLimit").value(2))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).contains("\"price\":999.99");
    }

    @Test
    void nameIsTrimmedBlankDescriptionMeansNoneAndPriceIsBoundExactly() throws Exception {
        given(productService.create(anyLong(), anyLong(), any())).willReturn(RESULT);

        mockMvc.perform(as(json(post(PRODUCTS), body("\"  Cap \"", "\"  \"", "0.1", "1", "1")), "ORGANISER"))
                .andExpect(status().isCreated());
        mockMvc.perform(as(json(post(PRODUCTS), "{\"name\":\"Cap\",\"price\":999.900,\"sellableQuantity\":1,"
                + "\"perUserLimit\":1}"), "ORGANISER")).andExpect(status().isCreated());

        verify(productService).create(ORGANISER_ID, 5L, new SaleProductDraft("Cap", null, new BigDecimal("0.1"), 1, 1));
        verify(productService).create(ORGANISER_ID, 5L,
                new SaleProductDraft("Cap", null, new BigDecimal("999.90"), 1, 1));
    }

    @Test
    void boundaryValuesAreAccepted() throws Exception {
        given(productService.create(anyLong(), anyLong(), any())).willReturn(RESULT);

        mockMvc.perform(as(json(post(PRODUCTS), body("\"" + "n".repeat(100) + "\"", "\"" + "d".repeat(5000) + "\"",
                "9999999999.99", "2147483647", "2147483647")), "ORGANISER")).andExpect(status().isCreated());
        mockMvc.perform(as(json(post(PRODUCTS), body("\"Free\"", "null", "0", "1", "1")), "ORGANISER"))
                .andExpect(status().isCreated());
    }

    @Test
    void updateReturns200AndDeleteReturns204WithoutBody() throws Exception {
        given(productService.update(ORGANISER_ID, 5L, 11L, EXPECTED)).willReturn(RESULT);

        mockMvc.perform(as(json(put(PRODUCTS + "/11"), VALID), "ORGANISER"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(11));
        String deleted = mockMvc.perform(as(delete(PRODUCTS + "/11"), "ORGANISER"))
                .andExpect(status().isNoContent()).andReturn().getResponse().getContentAsString();

        assertThat(deleted).isEmpty();
        verify(productService).delete(ORGANISER_ID, 5L, 11L);
    }

    // --- validation -------------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "negative price             | '\"A\"'  | null  | -0.01         | 1          | 1          | price",
        "three decimals             | '\"A\"'  | null  | 999.995       | 1          | 1          | price",
        "too many integer digits    | '\"A\"'  | null  | 10000000000   | 1          | 1          | price",
        "missing price              | '\"A\"'  | null  | null          | 1          | 1          | price",
        "zero quantity              | '\"A\"'  | null  | 1.00          | 0          | 1          | sellableQuantity",
        "negative quantity          | '\"A\"'  | null  | 1.00          | -5         | 1          | sellableQuantity",
        "quantity beyond INT        | '\"A\"'  | null  | 1.00          | 2147483648 | 1          | sellableQuantity",
        "missing quantity           | '\"A\"'  | null  | 1.00          | null       | 1          | sellableQuantity",
        "zero limit                 | '\"A\"'  | null  | 1.00          | 1          | 0          | perUserLimit",
        "negative limit             | '\"A\"'  | null  | 1.00          | 1          | -1         | perUserLimit",
        "limit beyond INT           | '\"A\"'  | null  | 1.00          | 1          | 9999999999 | perUserLimit",
        "blank name                 | '\"  \"' | null  | 1.00          | 1          | 1          | name",
        "missing name               | null     | null  | 1.00          | 1          | 1          | name",
    })
    void invalidFieldsAreRejectedPerField(String caseName, String name, String description, String price,
            String quantity, String limit, String field) throws Exception {
        mockMvc.perform(as(json(post(PRODUCTS), body(name, description, price, quantity, limit)), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value(field))
                .andExpect(jsonPath("$.correlationId").value("products"));
        verifyNoInteractions(productService);
    }

    @Test
    void overlongNameOrDescriptionAndEmptyBodiesAreRejected() throws Exception {
        mockMvc.perform(as(json(post(PRODUCTS), body("\"" + "n".repeat(101) + "\"", "null", "1", "1", "1")),
                        "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("name"));
        mockMvc.perform(as(json(post(PRODUCTS), body("\"A\"", "\"" + "d".repeat(5001) + "\"", "1", "1", "1")),
                        "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("description"));
        mockMvc.perform(as(json(put(PRODUCTS + "/11"), "{}"), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(4));
        verifyNoInteractions(productService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.5", "1.0", "\"many\"", "[1]"})
    void nonIntegerQuantitiesAreRejectedNotTruncated(String value) throws Exception {
        mockMvc.perform(as(json(post(PRODUCTS), body("\"A\"", "null", "1.00", value, "1")), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(as(json(put(PRODUCTS + "/11"), body("\"A\"", "null", "1.00", "1", value)), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(productService);
    }

    @Test
    void malformedJsonAndBadIdsAreInvalidRequests() throws Exception {
        mockMvc.perform(as(json(post(PRODUCTS), "{\"name\":"), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(as(json(post("/api/v1/organiser/flash-sales/x/products"), VALID), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(as(delete(PRODUCTS + "/abc"), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(productService);
    }

    // --- business errors from the service ---------------------------------------------------------------------------

    @Test
    void serviceOutcomesMapToTheirStatuses() throws Exception {
        given(productService.create(ORGANISER_ID, 5L, EXPECTED))
                .willThrow(new NotFoundException("Flash sale not found."));
        given(productService.update(ORGANISER_ID, 5L, 11L, EXPECTED)).willThrow(new ConflictException(
                ErrorCode.INVALID_STATE_TRANSITION, "Only draft flash sales can be edited."));
        willThrow(new NotFoundException("Sale product not found.")).given(productService)
                .delete(ORGANISER_ID, 5L, 12L);

        mockMvc.perform(as(json(post(PRODUCTS), VALID), "ORGANISER"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Flash sale not found."));
        mockMvc.perform(as(json(put(PRODUCTS + "/11"), VALID), "ORGANISER"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        mockMvc.perform(as(delete(PRODUCTS + "/12"), "ORGANISER"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Sale product not found."));
    }

    // --- roles --------------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"CUSTOMER", "ADMIN"})
    void nonOrganisersGet403(String role) throws Exception {
        mockMvc.perform(as(json(post(PRODUCTS), VALID), role))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mockMvc.perform(as(json(put(PRODUCTS + "/11"), VALID), role)).andExpect(status().isForbidden());
        mockMvc.perform(as(delete(PRODUCTS + "/11"), role)).andExpect(status().isForbidden());
        verifyNoInteractions(productService);
    }

    @Test
    void missingOrInvalidTokensGet401() throws Exception {
        mockMvc.perform(json(post(PRODUCTS), VALID))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(json(put(PRODUCTS + "/11"), VALID).header(HttpHeaders.AUTHORIZATION, "Bearer nope"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete(PRODUCTS + "/11").header(HttpHeaders.AUTHORIZATION, "Bearer a.b.c"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(productService);
    }
}
