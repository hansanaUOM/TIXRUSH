package com.tixrush.tixrush_backend.catalog.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

import com.tixrush.tixrush_backend.catalog.application.EventDetails;
import com.tixrush.tixrush_backend.catalog.application.EventDraft;
import com.tixrush.tixrush_backend.catalog.application.EventWithTicketCategories;
import com.tixrush.tixrush_backend.catalog.application.TicketCategoryDetails;
import java.math.BigDecimal;
import org.springframework.test.web.servlet.MvcResult;
import com.tixrush.tixrush_backend.catalog.application.OrganiserEventService;
import com.tixrush.tixrush_backend.catalog.domain.EventStatus;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;
import com.tixrush.tixrush_backend.shared.security.SecurityConfiguration;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

/**
 * MVC slice test (no database) of {@link OrganiserEventController} behind the real security chain, with real signed
 * tokens: HTTP mapping, request validation and normalisation, ProblemDetails and role rules. The service is mocked
 * ({@code OrganiserEventServiceTest}); everything runs for real against MySQL in {@code OrganiserEventApiIT}.
 */
@WebMvcTest(controllers = OrganiserEventController.class)
@Import(SecurityConfiguration.class)
class OrganiserEventControllerTest {

    private static final long ORGANISER_ID = 7L;
    private static final String EVENTS = "/api/v1/organiser/events";
    private static final Instant SALE_START = Instant.parse("2027-01-10T10:00:00Z");
    private static final Instant SALE_END = Instant.parse("2027-01-20T10:00:00Z");
    private static final Instant EVENT_START = Instant.parse("2027-02-01T18:30:00Z");
    private static final Instant CREATED = Instant.parse("2026-12-21T09:00:00Z");
    private static final String VALID_BODY = """
            {"title":"Concert","description":"An evening","venue":"Colombo",
             "eventStartsAt":"2027-02-01T18:30:00Z","saleStartsAt":"2027-01-10T10:00:00Z",
             "saleEndsAt":"2027-01-20T10:00:00Z"}""";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtEncoder jwtEncoder;

    @MockitoBean
    private OrganiserEventService eventService;

    private String token(String role) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(String.valueOf(ORGANISER_ID)).claim("role", role)
                .issuedAt(now).expiresAt(now.plusSeconds(600)).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String role) {
        return request.header(CorrelationIdFilter.HEADER, "org-events")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(role));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static EventDetails details(long id) {
        return new EventDetails(id, "Concert", "An evening", "Colombo", EVENT_START, SALE_START, SALE_END,
                EventStatus.DRAFT, CREATED, CREATED);
    }

    private static final EventDraft EXPECTED_DRAFT = new EventDraft("Concert", "An evening", "Colombo", EVENT_START,
            SALE_START, SALE_END);

    // --- create -------------------------------------------------------------------------------------------------------

    @Test
    void createReturns201WithLocationAndTheSafeEvent() throws Exception {
        given(eventService.create(ORGANISER_ID, EXPECTED_DRAFT)).willReturn(details(42L));

        mockMvc.perform(as(json(post(EVENTS), VALID_BODY), "ORGANISER"))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, "/api/v1/organiser/events/42"))
                .andExpect(jsonPath("$.length()").value(10))
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.title").value("Concert"))
                .andExpect(jsonPath("$.description").value("An evening"))
                .andExpect(jsonPath("$.venue").value("Colombo"))
                .andExpect(jsonPath("$.eventStartsAt").value("2027-02-01T18:30:00Z"))
                .andExpect(jsonPath("$.saleStartsAt").value("2027-01-10T10:00:00Z"))
                .andExpect(jsonPath("$.saleEndsAt").value("2027-01-20T10:00:00Z"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-21T09:00:00Z"))
                .andExpect(jsonPath("$.updatedAt").value("2026-12-21T09:00:00Z"))
                .andExpect(jsonPath("$.organiserId").doesNotExist());
    }

    @Test
    void clientSuppliedOrganiserIdAndStatusAreIgnored() throws Exception {
        given(eventService.create(ORGANISER_ID, EXPECTED_DRAFT)).willReturn(details(42L));
        String body = VALID_BODY.replace("{", "{\"organiserId\":999,\"status\":\"PUBLISHED\",\"id\":5,");

        mockMvc.perform(as(json(post(EVENTS), body), "ORGANISER")).andExpect(status().isCreated());

        // The organiser is the token's subject and the draft has no status: nothing from the body reaches either.
        verify(eventService).create(ORGANISER_ID, EXPECTED_DRAFT);
    }

    @Test
    void titleAndVenueAreTrimmedAndABlankDescriptionMeansNone() throws Exception {
        given(eventService.create(anyLong(), any())).willReturn(details(1L));
        String body = VALID_BODY.replace("\"Concert\"", "\"  Concert \"").replace("\"Colombo\"", "\" Colombo\"")
                .replace("\"An evening\"", "\"   \"");

        mockMvc.perform(as(json(post(EVENTS), body), "ORGANISER")).andExpect(status().isCreated());

        verify(eventService).create(ORGANISER_ID, new EventDraft("Concert", null, "Colombo", EVENT_START, SALE_START,
                SALE_END));
    }

    @Test
    void timesWithAnOffsetAreConvertedToUtcAndFractionsAreKept() throws Exception {
        given(eventService.create(anyLong(), any())).willReturn(details(1L));
        String body = VALID_BODY.replace("2027-01-10T10:00:00Z", "2027-01-10T15:30:00.123456+05:30");

        mockMvc.perform(as(json(post(EVENTS), body), "ORGANISER")).andExpect(status().isCreated());

        verify(eventService).create(ORGANISER_ID, new EventDraft("Concert", "An evening", "Colombo", EVENT_START,
                Instant.parse("2027-01-10T10:00:00.123456Z"), SALE_END));
    }

    @Test
    void missingAndInvalidFieldsAreReportedPerField() throws Exception {
        String body = """
                {"title":"  ","venue":"%s","description":"%s","saleStartsAt":"2027-01-10T10:00:00Z"}"""
                .formatted("v".repeat(201), "d".repeat(5001));

        mockMvc.perform(as(json(post(EVENTS), body), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.correlationId").value("org-events"))
                .andExpect(jsonPath("$.errors.length()").value(5))
                .andExpect(jsonPath("$.errors[0].field").value("description"))
                .andExpect(jsonPath("$.errors[1].field").value("eventStartsAt"))
                .andExpect(jsonPath("$.errors[2].field").value("saleEndsAt"))
                .andExpect(jsonPath("$.errors[3].field").value("title"))
                .andExpect(jsonPath("$.errors[4].field").value("venue"));
        verifyNoInteractions(eventService);
    }

    @Test
    void fieldsAtTheirMaximumLengthAreAccepted() throws Exception {
        given(eventService.create(anyLong(), any())).willReturn(details(1L));
        String body = VALID_BODY.replace("\"Concert\"", "\"" + "t".repeat(200) + "\"")
                .replace("\"Colombo\"", "\"" + "v".repeat(200) + "\"")
                .replace("\"An evening\"", "\"" + "d".repeat(5000) + "\"");

        mockMvc.perform(as(json(post(EVENTS), body), "ORGANISER")).andExpect(status().isCreated());
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"2027-01-10T10:00:00\"", "\"2027-01-10\"", "\"10/01/2027 10:00\"", "\"not-a-time\"",
            "\"\"", "\"2027-01-10T10:00:00Z[Asia/Colombo]\"", "\"0999-12-31T23:59:59Z\"",
            "\"9999-12-31T23:00:00-05:00\"", "\"+10000-01-01T00:00:00Z\"", "\"2027-02-30T10:00:00Z\"",
            "1799999999", "1799999999.5", "true"})
    void timesMustBeIsoWithAnOffsetInTheStorableRangeReportedPerField(String value) throws Exception {
        String body = VALID_BODY.replace("\"2027-01-10T10:00:00Z\"", value);

        mockMvc.perform(as(json(post(EVENTS), body), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("saleStartsAt"))
                .andExpect(jsonPath("$.errors[0].message").value(org.hamcrest.Matchers.startsWith(
                        "must be an ISO-8601 date-time with a time zone offset")));
        verifyNoInteractions(eventService);
    }

    @Test
    void timesAtTheEdgesOfTheStorableRangeAreAccepted() throws Exception {
        given(eventService.create(anyLong(), any())).willReturn(details(1L));
        String body = VALID_BODY.replace("2027-01-10T10:00:00Z", "1970-01-01T05:30:00+05:30")
                .replace("2027-02-01T18:30:00Z", "9999-12-31T23:59:59.999999Z");

        mockMvc.perform(as(json(post(EVENTS), body), "ORGANISER")).andExpect(status().isCreated());

        verify(eventService).create(ORGANISER_ID, new EventDraft("Concert", "An evening", "Colombo",
                Instant.parse("9999-12-31T23:59:59.999999Z"), Instant.EPOCH, SALE_END));
    }

    @Test
    void aNonScalarTimeIsMalformedJson() throws Exception {
        String body = VALID_BODY.replace("\"2027-01-10T10:00:00Z\"", "[2027,1,10,10,0]");

        mockMvc.perform(as(json(post(EVENTS), body), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(eventService);
    }

    @Test
    void scheduleErrorsFromTheDomainBecome400InvalidSaleConfiguration() throws Exception {
        given(eventService.create(anyLong(), any())).willThrow(new BusinessException(
                ErrorCode.INVALID_SALE_CONFIGURATION, "The sale must end after it starts."));

        mockMvc.perform(as(json(post(EVENTS), VALID_BODY), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SALE_CONFIGURATION"))
                .andExpect(jsonPath("$.detail").value("The sale must end after it starts."))
                .andExpect(jsonPath("$.correlationId").value("org-events"));
    }

    @Test
    void malformedJsonAndWrongContentTypeAreRejected() throws Exception {
        mockMvc.perform(as(json(post(EVENTS), "{\"title\":"), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(as(post(EVENTS).contentType(MediaType.TEXT_PLAIN).content("x"), "ORGANISER"))
                .andExpect(status().isUnsupportedMediaType());
        verifyNoInteractions(eventService);
    }

    // --- list / get / update ---------------------------------------------------------------------------------------

    @Test
    void listReturnsAPageAndDefaultsToTheFirstPageOfTwenty() throws Exception {
        given(eventService.list(ORGANISER_ID, 0, 20)).willReturn(new PageImpl<>(List.of(details(1L), details(2L)),
                PageRequest.of(0, 20), 2));

        mockMvc.perform(as(get(EVENTS), "ORGANISER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.content[0].id").value(1))
                .andExpect(jsonPath("$.content[1].id").value(2));
    }

    @Test
    void pageAndSizeAreValidated() throws Exception {
        mockMvc.perform(as(get(EVENTS).param("size", "101"), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("size"));
        mockMvc.perform(as(get(EVENTS).param("size", "0"), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("size"));
        mockMvc.perform(as(get(EVENTS).param("page", "-1"), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("page"));
        mockMvc.perform(as(get(EVENTS).param("page", "x"), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(eventService);
    }

    @Test
    void getReturnsTheEventOr404() throws Exception {
        given(eventService.get(ORGANISER_ID, 42L)).willReturn(new EventWithTicketCategories(details(42L), List.of(
                new TicketCategoryDetails(7L, "General", new BigDecimal("2500.00"), 100, 4),
                new TicketCategoryDetails(8L, "Free", new BigDecimal("0.00"), 10, 1))));
        given(eventService.get(ORGANISER_ID, 43L)).willThrow(new NotFoundException("Event not found."));

        MvcResult detail = mockMvc.perform(as(get(EVENTS + "/42"), "ORGANISER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(11))
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.ticketCategories.length()").value(2))
                .andExpect(jsonPath("$.ticketCategories[0].length()").value(5))
                .andExpect(jsonPath("$.ticketCategories[0].id").value(7))
                .andExpect(jsonPath("$.ticketCategories[0].name").value("General"))
                .andExpect(jsonPath("$.ticketCategories[0].sellableQuantity").value(100))
                .andExpect(jsonPath("$.ticketCategories[0].perUserLimit").value(4))
                .andExpect(jsonPath("$.ticketCategories[1].id").value(8))
                .andReturn();
        // Exact decimals with two places in the JSON text itself (never a binary floating-point rendering).
        org.assertj.core.api.Assertions.assertThat(detail.getResponse().getContentAsString())
                .contains("\"price\":2500.00").contains("\"price\":0.00");
        mockMvc.perform(as(get(EVENTS + "/43"), "ORGANISER"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Event not found."));
        mockMvc.perform(as(get(EVENTS + "/abc"), "ORGANISER"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void updateReturnsTheUpdatedEventAndMapsConflicts() throws Exception {
        given(eventService.update(ORGANISER_ID, 42L, EXPECTED_DRAFT)).willReturn(details(42L));
        given(eventService.update(ORGANISER_ID, 44L, EXPECTED_DRAFT)).willThrow(
                new ConflictException(ErrorCode.INVALID_STATE_TRANSITION, "Only draft events can be edited."));

        mockMvc.perform(as(json(put(EVENTS + "/42"), VALID_BODY), "ORGANISER"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(42))
                .andExpect(header().doesNotExist(HttpHeaders.LOCATION));
        mockMvc.perform(as(json(put(EVENTS + "/44"), VALID_BODY), "ORGANISER"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void updateValidatesTheBodyLikeCreate() throws Exception {
        mockMvc.perform(as(json(put(EVENTS + "/42"), "{}"), "ORGANISER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.length()").value(5));
        verifyNoInteractions(eventService);
    }

    // --- roles ----------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"CUSTOMER", "ADMIN"})
    void nonOrganisersGet403OnEveryEndpoint(String role) throws Exception {
        mockMvc.perform(as(get(EVENTS), role))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mockMvc.perform(as(get(EVENTS + "/1"), role)).andExpect(status().isForbidden());
        mockMvc.perform(as(json(post(EVENTS), VALID_BODY), role)).andExpect(status().isForbidden());
        mockMvc.perform(as(json(put(EVENTS + "/1"), VALID_BODY), role)).andExpect(status().isForbidden());
        verifyNoInteractions(eventService);
    }

    @Test
    void requestsWithoutAValidTokenGet401() throws Exception {
        mockMvc.perform(get(EVENTS))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, org.hamcrest.Matchers.startsWith("Bearer")));
        mockMvc.perform(json(post(EVENTS), VALID_BODY)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(EVENTS + "/1").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(json(put(EVENTS + "/1"), VALID_BODY).header(HttpHeaders.AUTHORIZATION, "Bearer x.y.z"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(eventService);
    }
}
