package com.tixrush.tixrush_backend.catalog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

import com.tixrush.tixrush_backend.catalog.application.FlashSaleDetails;
import com.tixrush.tixrush_backend.catalog.application.FlashSaleDraft;
import com.tixrush.tixrush_backend.catalog.application.FlashSaleWithProducts;
import com.tixrush.tixrush_backend.catalog.application.OrganiserFlashSaleService;
import com.tixrush.tixrush_backend.catalog.application.SaleProductDetails;
import com.tixrush.tixrush_backend.catalog.domain.FlashSaleStatus;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;
import com.tixrush.tixrush_backend.shared.security.SecurityConfiguration;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

/**
 * MVC slice test (no database) of {@link OrganiserFlashSaleController} behind the real security chain with real signed
 * tokens: HTTP mapping, request validation and normalisation, ProblemDetails and role rules. The service is mocked
 * ({@code OrganiserFlashSaleServiceTest}); everything runs for real against MySQL in {@code OrganiserFlashSaleApiIT}.
 */
@WebMvcTest(controllers = OrganiserFlashSaleController.class)
@Import(SecurityConfiguration.class)
class OrganiserFlashSaleControllerTest {

    private static final long ORGANISER_ID = 7L;
    private static final String FLASH_SALES = "/api/v1/organiser/flash-sales";
    private static final Instant SALE_START = Instant.parse("2027-01-10T10:00:00Z");
    private static final Instant SALE_END = Instant.parse("2027-01-10T12:00:00Z");
    private static final Instant CREATED = Instant.parse("2026-12-21T09:00:00Z");
    private static final String VALID_BODY = """
            {"title":"Merch Drop","description":"Tour merchandise","saleStartsAt":"2027-01-10T10:00:00Z",
             "saleEndsAt":"2027-01-10T12:00:00Z"}""";
    private static final FlashSaleDraft EXPECTED_DRAFT = new FlashSaleDraft("Merch Drop", "Tour merchandise",
            SALE_START, SALE_END);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtEncoder jwtEncoder;

    @MockitoBean
    private OrganiserFlashSaleService flashSaleService;

    private String token(String role) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(String.valueOf(ORGANISER_ID)).claim("role", role)
                .issuedAt(now).expiresAt(now.plusSeconds(600)).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String role) {
        return request.header(CorrelationIdFilter.HEADER, "flash-sales")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(role));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static FlashSaleDetails details(long id) {
        return new FlashSaleDetails(id, "Merch Drop", "Tour merchandise", SALE_START, SALE_END, FlashSaleStatus.DRAFT,
                CREATED, CREATED);
    }

    // --- create -------------------------------------------------------------------------------------------------------

    @Test
    void createReturns201WithLocationAndTheSafeFlashSale() throws Exception {
        given(flashSaleService.create(ORGANISER_ID, EXPECTED_DRAFT)).willReturn(details(42L));

        mockMvc.perform(as(json(post(FLASH_SALES), VALID_BODY), "ORGANISER"))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, "/api/v1/organiser/flash-sales/42"))
                .andExpect(jsonPath("$.length()").value(8))
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.title").value("Merch Drop"))
                .andExpect(jsonPath("$.description").value("Tour merchandise"))
                .andExpect(jsonPath("$.saleStartsAt").value("2027-01-10T10:00:00Z"))
                .andExpect(jsonPath("$.saleEndsAt").value("2027-01-10T12:00:00Z"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-21T09:00:00Z"))
                .andExpect(jsonPath("$.updatedAt").value("2026-12-21T09:00:00Z"))
                .andExpect(jsonPath("$.organiserId").doesNotExist())
                .andExpect(jsonPath("$.products").doesNotExist());
    }

    @Test
    void clientSuppliedOrganiserStatusAndEventFieldsAreIgnoredAndTextIsNormalised() throws Exception {
        given(flashSaleService.create(anyLong(), any())).willReturn(details(1L));
        String body = """
                {"organiserId":99,"status":"PUBLISHED","venue":"Colombo","eventStartsAt":"2027-02-01T00:00:00Z",
                 "title":"  Merch Drop ","description":"   ","saleStartsAt":"2027-01-10T15:30:00.5+05:30",
                 "saleEndsAt":"2027-01-10T12:00:00Z"}""";

        mockMvc.perform(as(json(post(FLASH_SALES), body), "ORGANISER")).andExpect(status().isCreated());

        verify(flashSaleService).create(ORGANISER_ID, new FlashSaleDraft("Merch Drop", null,
                Instant.parse("2027-01-10T10:00:00.500Z"), SALE_END));
    }

    @Test
    void missingAndInvalidFieldsAreReportedPerField() throws Exception {
        String body = """
                {"title":"  ","description":"%s","saleStartsAt":"2027-01-10T10:00:00"}"""
                .formatted("d".repeat(5001));

        mockMvc.perform(as(json(post(FLASH_SALES), body), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.correlationId").value("flash-sales"))
                .andExpect(jsonPath("$.errors.length()").value(4))
                .andExpect(jsonPath("$.errors[0].field").value("description"))
                .andExpect(jsonPath("$.errors[1].field").value("saleEndsAt"))
                .andExpect(jsonPath("$.errors[2].field").value("saleStartsAt"))
                .andExpect(jsonPath("$.errors[3].field").value("title"));
        mockMvc.perform(as(json(post(FLASH_SALES), VALID_BODY.replace("Merch Drop", "t".repeat(201))), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("title"));
        verifyNoInteractions(flashSaleService);
    }

    @Test
    void fieldsAtTheirMaximumLengthAreAccepted() throws Exception {
        given(flashSaleService.create(anyLong(), any())).willReturn(details(1L));
        String body = VALID_BODY.replace("\"Merch Drop\"", "\"" + "t".repeat(200) + "\"")
                .replace("\"Tour merchandise\"", "\"" + "d".repeat(5000) + "\"");

        mockMvc.perform(as(json(post(FLASH_SALES), body), "ORGANISER")).andExpect(status().isCreated());
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"2027-01-10T10:00:00\"", "\"2027-01-10\"", "\"not-a-time\"", "\"\"",
            "\"0999-12-31T23:59:59Z\"", "\"2027-02-30T10:00:00Z\"", "1799999999", "true"})
    void timesMustBeIsoWithAnOffsetInTheStorableRangeReportedPerField(String value) throws Exception {
        String body = VALID_BODY.replace("\"2027-01-10T12:00:00Z\"", value);

        mockMvc.perform(as(json(post(FLASH_SALES), body), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("saleEndsAt"));
        verifyNoInteractions(flashSaleService);
    }

    @Test
    void saleWindowErrorsFromTheDomainBecome400InvalidSaleConfiguration() throws Exception {
        given(flashSaleService.create(anyLong(), any())).willThrow(new BusinessException(
                ErrorCode.INVALID_SALE_CONFIGURATION, "The sale must end after it starts (saleEndsAt after saleStartsAt)."));

        mockMvc.perform(as(json(post(FLASH_SALES), VALID_BODY), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SALE_CONFIGURATION"))
                .andExpect(jsonPath("$.correlationId").value("flash-sales"));
    }

    @Test
    void malformedJsonAndWrongContentTypeAreRejected() throws Exception {
        mockMvc.perform(as(json(post(FLASH_SALES), "{\"title\":"), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(as(post(FLASH_SALES).contentType(MediaType.TEXT_PLAIN).content("x"), "ORGANISER"))
                .andExpect(status().isUnsupportedMediaType());
        verifyNoInteractions(flashSaleService);
    }

    // --- list / get / update / delete ---------------------------------------------------------------------------------

    @Test
    void listReturnsAPageAndDefaultsToTheFirstPageOfTwenty() throws Exception {
        given(flashSaleService.list(ORGANISER_ID, 0, 20)).willReturn(new PageImpl<>(List.of(details(1L), details(2L)),
                PageRequest.of(0, 20), 2));

        mockMvc.perform(as(get(FLASH_SALES), "ORGANISER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].id").value(1))
                .andExpect(jsonPath("$.content[1].id").value(2))
                .andExpect(jsonPath("$.content[0].products").doesNotExist());
    }

    @Test
    void pageAndSizeAreValidated() throws Exception {
        mockMvc.perform(as(get(FLASH_SALES).param("size", "101"), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("size"));
        mockMvc.perform(as(get(FLASH_SALES).param("page", "-1"), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("page"));
        verifyNoInteractions(flashSaleService);
    }

    @Test
    void getReturnsTheDetailWithProductsOr404() throws Exception {
        given(flashSaleService.get(ORGANISER_ID, 42L)).willReturn(new FlashSaleWithProducts(details(42L), List.of(
                new SaleProductDetails(7L, "Hoodie", "Black", new BigDecimal("999.99"), 50, 2),
                new SaleProductDetails(8L, "Hoodie", null, new BigDecimal("0.00"), 10, 1))));
        given(flashSaleService.get(ORGANISER_ID, 43L)).willThrow(new NotFoundException("Flash sale not found."));

        String detail = mockMvc.perform(as(get(FLASH_SALES + "/42"), "ORGANISER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(9))
                .andExpect(jsonPath("$.products.length()").value(2))
                .andExpect(jsonPath("$.products[0].length()").value(6))
                .andExpect(jsonPath("$.products[0].id").value(7))
                .andExpect(jsonPath("$.products[0].description").value("Black"))
                .andExpect(jsonPath("$.products[0].sellableQuantity").value(50))
                .andExpect(jsonPath("$.products[0].perUserLimit").value(2))
                .andExpect(jsonPath("$.products[1].id").value(8))
                .andReturn().getResponse().getContentAsString();
        assertThat(detail).contains("\"price\":999.99").contains("\"price\":0.00");
        mockMvc.perform(as(get(FLASH_SALES + "/43"), "ORGANISER"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Flash sale not found."));
        mockMvc.perform(as(get(FLASH_SALES + "/abc"), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void emptyProductsAreAnEmptyArray() throws Exception {
        given(flashSaleService.get(ORGANISER_ID, 42L)).willReturn(new FlashSaleWithProducts(details(42L), List.of()));

        mockMvc.perform(as(get(FLASH_SALES + "/42"), "ORGANISER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.products").isArray())
                .andExpect(jsonPath("$.products.length()").value(0));
    }

    @Test
    void updateReturnsTheUpdatedFlashSaleAndMapsConflicts() throws Exception {
        given(flashSaleService.update(ORGANISER_ID, 42L, EXPECTED_DRAFT)).willReturn(details(42L));
        given(flashSaleService.update(ORGANISER_ID, 44L, EXPECTED_DRAFT)).willThrow(
                new ConflictException(ErrorCode.INVALID_STATE_TRANSITION, "Only draft flash sales can be edited."));

        mockMvc.perform(as(json(put(FLASH_SALES + "/42"), VALID_BODY), "ORGANISER"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.length()").value(8))
                .andExpect(header().doesNotExist(HttpHeaders.LOCATION));
        mockMvc.perform(as(json(put(FLASH_SALES + "/44"), VALID_BODY), "ORGANISER"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        mockMvc.perform(as(json(put(FLASH_SALES + "/42"), "{}"), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(3));
    }

    @Test
    void deleteReturns204WithoutBodyAndMapsServiceOutcomes() throws Exception {
        willThrow(new ConflictException(ErrorCode.INVALID_STATE_TRANSITION, "Only draft flash sales can be edited."))
                .given(flashSaleService).delete(ORGANISER_ID, 44L);
        willThrow(new NotFoundException("Flash sale not found.")).given(flashSaleService).delete(ORGANISER_ID, 45L);

        String body = mockMvc.perform(as(delete(FLASH_SALES + "/42"), "ORGANISER"))
                .andExpect(status().isNoContent()).andReturn().getResponse().getContentAsString();
        assertThat(body).isEmpty();
        verify(flashSaleService).delete(ORGANISER_ID, 42L);
        mockMvc.perform(as(delete(FLASH_SALES + "/44"), "ORGANISER"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        mockMvc.perform(as(delete(FLASH_SALES + "/45"), "ORGANISER"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    // --- roles --------------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"CUSTOMER", "ADMIN"})
    void nonOrganisersGet403OnEveryEndpoint(String role) throws Exception {
        mockMvc.perform(as(get(FLASH_SALES), role))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mockMvc.perform(as(get(FLASH_SALES + "/1"), role)).andExpect(status().isForbidden());
        mockMvc.perform(as(json(post(FLASH_SALES), VALID_BODY), role)).andExpect(status().isForbidden());
        mockMvc.perform(as(json(put(FLASH_SALES + "/1"), VALID_BODY), role)).andExpect(status().isForbidden());
        mockMvc.perform(as(delete(FLASH_SALES + "/1"), role)).andExpect(status().isForbidden());
        verifyNoInteractions(flashSaleService);
    }

    @Test
    void requestsWithoutAValidTokenGet401() throws Exception {
        mockMvc.perform(get(FLASH_SALES))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, org.hamcrest.Matchers.startsWith("Bearer")));
        mockMvc.perform(json(post(FLASH_SALES), VALID_BODY)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(FLASH_SALES + "/1").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete(FLASH_SALES + "/1").header(HttpHeaders.AUTHORIZATION, "Bearer x.y.z"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(flashSaleService);
    }
}
