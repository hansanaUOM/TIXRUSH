package com.tixrush.tixrush_backend.catalog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T022 end to end against MySQL ({@code tixrush_test_db}): real registration, login and tokens, the real security
 * chain, service, entity and database. Accounts are registered through the API and promoted to ORGANISER with SQL in
 * the test database (the admin promotion endpoint itself is covered by {@code AdminUserRoleApiIT}).
 */
@MySqlIntegrationTest
@AutoConfigureMockMvc
class OrganiserEventApiIT {

    private static final String PASSWORD = "test-only-Passw0rd!";
    private static final String EVENTS = "/api/v1/organiser/events";
    private static final String BODY = """
            {"title":"%s","description":"An evening of jazz","venue":"Nelum Pokuna, Colombo",
             "eventStartsAt":"2027-02-01T18:30:00Z","saleStartsAt":"2027-01-10T10:00:00Z",
             "saleEndsAt":"2027-01-20T10:00:00Z"}""";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    private long aliceId;
    private String aliceToken;
    private String bobToken;
    private String customerToken;

    @BeforeEach
    void createAccounts() throws Exception {
        databaseCleaner.clean();
        aliceId = register("alice@example.com");
        long bobId = register("bob@example.com");
        register("carol@example.com");
        jdbcTemplate.update("UPDATE users SET role = 'ORGANISER' WHERE id IN (?, ?)", aliceId, bobId);
        aliceToken = token("alice@example.com");
        bobToken = token("bob@example.com");
        customerToken = token("carol@example.com");
    }

    // --- helpers ---------------------------------------------------------------------------------------------------

    private long register(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
                                + "\",\"displayName\":\"Test user\"}"))
                .andExpect(status().isCreated()).andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private String token(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, String token) throws Exception {
        request.header(CorrelationIdFilter.HEADER, "events-it");
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mockMvc.perform(request);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private long create(String token, String title) throws Exception {
        MvcResult result = perform(json(post(EVENTS), BODY.formatted(title)), token)
                .andExpect(status().isCreated()).andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private Map<String, Object> row(long id) {
        return jdbcTemplate.queryForMap("""
                SELECT organiser_id, title, description, venue, status,
                       DATE_FORMAT(event_starts_at, '%Y-%m-%d %H:%i:%s.%f') AS event_start,
                       DATE_FORMAT(sale_starts_at, '%Y-%m-%d %H:%i:%s.%f') AS sale_start,
                       DATE_FORMAT(sale_ends_at, '%Y-%m-%d %H:%i:%s.%f') AS sale_end,
                       DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f') AS created,
                       DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s.%f') AS updated
                FROM events WHERE id = ?""", id);
    }

    private long countEvents() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM events", Long.class);
    }

    // --- create -------------------------------------------------------------------------------------------------------

    @Test
    void organiserCreatesADraftEventOwnedByThemselves() throws Exception {
        MvcResult result = perform(json(post(EVENTS), BODY.formatted("Jazz Night")), aliceToken)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Jazz Night"))
                .andExpect(jsonPath("$.description").value("An evening of jazz"))
                .andExpect(jsonPath("$.venue").value("Nelum Pokuna, Colombo"))
                .andExpect(jsonPath("$.eventStartsAt").value("2027-02-01T18:30:00Z"))
                .andExpect(jsonPath("$.saleStartsAt").value("2027-01-10T10:00:00Z"))
                .andExpect(jsonPath("$.saleEndsAt").value("2027-01-20T10:00:00Z"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn();
        long id = ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();

        assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isEqualTo(EVENTS + "/" + id);
        Map<String, Object> row = row(id);
        assertThat(((Number) row.get("organiser_id")).longValue()).isEqualTo(aliceId);
        assertThat(row).containsEntry("status", "DRAFT")
                .containsEntry("title", "Jazz Night")
                .containsEntry("sale_start", "2027-01-10 10:00:00.000000")
                .containsEntry("sale_end", "2027-01-20 10:00:00.000000")
                .containsEntry("event_start", "2027-02-01 18:30:00.000000");
        assertThat(row.get("created")).isEqualTo(row.get("updated"));

        // The Location header resolves to the same event.
        perform(get(result.getResponse().getHeader(HttpHeaders.LOCATION)), aliceToken)
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
    }

    @Test
    void clientCannotChooseOrganiserOrStatus() throws Exception {
        long bobId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = 'bob@example.com'", Long.class);
        String body = BODY.formatted("Sneaky").replace("{",
                "{\"organiserId\":" + bobId + ",\"organiser_id\":" + bobId + ",\"status\":\"PUBLISHED\",");

        long id = ((Number) JsonPath.read(perform(json(post(EVENTS), body), aliceToken)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn().getResponse().getContentAsString(), "$.id")).longValue();

        assertThat(((Number) row(id).get("organiser_id")).longValue()).isEqualTo(aliceId);
        assertThat(row(id)).containsEntry("status", "DRAFT");
    }

    @Test
    void timesAreConvertedToUtcAndStoredWithMicrosecondPrecision() throws Exception {
        String body = BODY.formatted("Precise")
                .replace("2027-01-10T10:00:00Z", "2027-01-10T15:30:00.123456789+05:30")
                .replace("2027-01-20T10:00:00Z", "2027-01-20T10:00:00.5Z");

        long id = ((Number) JsonPath.read(perform(json(post(EVENTS), body), aliceToken)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.saleStartsAt").value("2027-01-10T10:00:00.123456Z"))
                .andExpect(jsonPath("$.saleEndsAt").value("2027-01-20T10:00:00.500Z"))
                .andReturn().getResponse().getContentAsString(), "$.id")).longValue();

        assertThat(row(id)).containsEntry("sale_start", "2027-01-10 10:00:00.123456")
                .containsEntry("sale_end", "2027-01-20 10:00:00.500000");
        perform(get(EVENTS + "/" + id), aliceToken)
                .andExpect(jsonPath("$.saleStartsAt").value("2027-01-10T10:00:00.123456Z"));
    }

    @Test
    void invalidSaleWindowIsRejectedWithInvalidSaleConfiguration() throws Exception {
        String endBeforeStart = BODY.formatted("Bad").replace("2027-01-20T10:00:00Z", "2027-01-09T10:00:00Z");
        String endEqualsStart = BODY.formatted("Bad").replace("2027-01-20T10:00:00Z", "2027-01-10T10:00:00Z");

        for (String body : List.of(endBeforeStart, endEqualsStart)) {
            perform(json(post(EVENTS), body), aliceToken)
                    .andExpect(status().isBadRequest())
                    .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE))
                    .andExpect(jsonPath("$.code").value("INVALID_SALE_CONFIGURATION"))
                    .andExpect(jsonPath("$.detail").value(
                            "The sale must end after it starts (saleEndsAt after saleStartsAt)."))
                    .andExpect(jsonPath("$.correlationId").value("events-it"));
        }
        assertThat(countEvents()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2027-01-10T10:00:00Z", "2027-01-09T10:00:00Z", "2027-01-10T15:29:59+05:30"})
    void eventStartingAtOrBeforeTheSaleStartIsRejected(String eventStart) throws Exception {
        String body = BODY.formatted("Early").replace("2027-02-01T18:30:00Z", eventStart);

        perform(json(post(EVENTS), body), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SALE_CONFIGURATION"))
                .andExpect(jsonPath("$.detail").value(
                        "The event must start after the sale starts (eventStartsAt after saleStartsAt)."));
        assertThat(countEvents()).isZero();
    }

    @Test
    void missingOrInvalidFieldsAreRejectedPerFieldAndNothingIsStored() throws Exception {
        perform(json(post(EVENTS), "{\"title\":\" \",\"eventStartsAt\":\"2027-02-01T18:30:00\"}"), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field").value(org.hamcrest.Matchers.containsInAnyOrder(
                        "eventStartsAt", "saleEndsAt", "saleStartsAt", "title", "venue")));
        perform(json(post(EVENTS), BODY.formatted("t".repeat(201))), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("title"));
        perform(json(post(EVENTS), "not json"), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        assertThat(countEvents()).isZero();
    }

    // --- list ---------------------------------------------------------------------------------------------------------

    @Test
    void listShowsOnlyTheCallersEventsOldestFirstWithDefaults() throws Exception {
        long first = create(aliceToken, "A1");
        create(bobToken, "B1");
        long second = create(aliceToken, "A2");
        long third = create(aliceToken, "A3");

        MvcResult result = perform(get(EVENTS), aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andReturn();
        List<Number> ids = JsonPath.read(result.getResponse().getContentAsString(), "$.content[*].id");
        assertThat(ids).extracting(Number::longValue).containsExactly(first, second, third);
        assertThat(result.getResponse().getContentAsString()).doesNotContain("B1");

        perform(get(EVENTS), bobToken).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].title").value("B1"));
        perform(get(EVENTS), customerToken).andExpect(status().isForbidden());
    }

    @Test
    void listIsPaginatedByTheDatabaseWithoutOverlap() throws Exception {
        for (int i = 1; i <= 5; i++) {
            create(aliceToken, "Event " + i);
        }
        create(bobToken, "Other");

        List<String> titles = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            MvcResult result = perform(get(EVENTS).param("page", "" + page).param("size", "2"), aliceToken)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(5))
                    .andExpect(jsonPath("$.totalPages").value(3))
                    .andReturn();
            titles.addAll(JsonPath.read(result.getResponse().getContentAsString(), "$.content[*].title"));
        }
        assertThat(titles).containsExactly("Event 1", "Event 2", "Event 3", "Event 4", "Event 5");

        perform(get(EVENTS).param("page", "3").param("size", "2"), aliceToken)
                .andExpect(status().isOk()).andExpect(jsonPath("$.content.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(5));
        perform(get(EVENTS).param("size", "101"), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("size"));
        perform(get(EVENTS).param("page", "-1"), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("page"));
    }

    // --- get ----------------------------------------------------------------------------------------------------------

    @Test
    void getReturnsOwnEventAndHidesOthersExactlyLikeMissingOnes() throws Exception {
        long alices = create(aliceToken, "Mine");
        long bobs = create(bobToken, "Bob's");
        long missing = bobs + 1000;

        perform(get(EVENTS + "/" + alices), aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(alices))
                .andExpect(jsonPath("$.title").value("Mine"));

        String foreign = perform(get(EVENTS + "/" + bobs), aliceToken)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andReturn().getResponse().getContentAsString();
        String absent = perform(get(EVENTS + "/" + missing), aliceToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        // Identical responses: nothing reveals that Bob's event exists.
        assertThat(foreign).isEqualTo(absent).doesNotContain("Bob's");
    }

    @Test
    void getRequiresAnOrganiserToken() throws Exception {
        long id = create(aliceToken, "Mine");

        perform(get(EVENTS + "/" + id), customerToken)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        perform(get(EVENTS + "/" + id), null)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        perform(get(EVENTS + "/" + id), aliceToken + "x")
                .andExpect(status().isUnauthorized());
    }

    // --- update -------------------------------------------------------------------------------------------------------

    @Test
    void organiserUpdatesOwnDraftAndTheChangePersists() throws Exception {
        long id = create(aliceToken, "Old title");
        Map<String, Object> before = row(id);
        String body = """
                {"title":"New title","venue":"Sugathadasa Stadium","organiserId":999,"status":"PUBLISHED",
                 "eventStartsAt":"2027-03-01T19:00:00Z","saleStartsAt":"2027-02-01T08:00:00Z",
                 "saleEndsAt":"2027-02-28T20:00:00Z"}""";

        perform(json(put(EVENTS + "/" + id), body), aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.title").value("New title"))
                .andExpect(jsonPath("$.description").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.venue").value("Sugathadasa Stadium"))
                .andExpect(jsonPath("$.status").value("DRAFT"));

        Map<String, Object> after = row(id);
        assertThat(after).containsEntry("title", "New title")
                .containsEntry("description", null) // PUT replaces: an omitted description is removed
                .containsEntry("venue", "Sugathadasa Stadium")
                .containsEntry("status", "DRAFT")
                .containsEntry("event_start", "2027-03-01 19:00:00.000000")
                .containsEntry("sale_start", "2027-02-01 08:00:00.000000")
                .containsEntry("sale_end", "2027-02-28 20:00:00.000000")
                .containsEntry("created", before.get("created"));
        assertThat(((Number) after.get("organiser_id")).longValue()).isEqualTo(aliceId);
        assertThat((String) after.get("updated")).isGreaterThanOrEqualTo((String) before.get("updated"));

        perform(get(EVENTS + "/" + id), aliceToken).andExpect(jsonPath("$.title").value("New title"));
    }

    @Test
    void updateOfAnotherOrganisersOrAMissingEventIs404AndChangesNothing() throws Exception {
        long bobs = create(bobToken, "Bob's");
        Map<String, Object> before = row(bobs);

        String foreign = perform(json(put(EVENTS + "/" + bobs), BODY.formatted("Hijacked")), aliceToken)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andReturn().getResponse().getContentAsString();
        String absent = perform(json(put(EVENTS + "/" + (bobs + 1000)), BODY.formatted("X")), aliceToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();

        assertThat(foreign).isEqualTo(absent);
        assertThat(row(bobs)).isEqualTo(before);
    }

    @Test
    void anotherOrganisersNonDraftEventIsStill404Not409() throws Exception {
        long bobs = create(bobToken, "Bob's");
        jdbcTemplate.update("UPDATE events SET status = 'PUBLISHED' WHERE id = ?", bobs);

        perform(json(put(EVENTS + "/" + bobs), BODY.formatted("X")), aliceToken)
                .andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUBLISHED", "CANCELLED"})
    void ownNonDraftEventCannotBeEdited(String status) throws Exception {
        long id = create(aliceToken, "Locked");
        jdbcTemplate.update("UPDATE events SET status = ? WHERE id = ?", status, id); // no publish API until T027
        Map<String, Object> before = row(id);

        perform(json(put(EVENTS + "/" + id), BODY.formatted("Changed")), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"))
                .andExpect(jsonPath("$.detail").value("Only draft events can be edited."));

        assertThat(row(id)).isEqualTo(before);
        perform(get(EVENTS + "/" + id), aliceToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(status));
    }

    @Test
    void updateWithAnInvalidScheduleIs400AndChangesNothing() throws Exception {
        long id = create(aliceToken, "Valid");
        Map<String, Object> before = row(id);

        perform(json(put(EVENTS + "/" + id), BODY.formatted("Invalid")
                        .replace("2027-01-20T10:00:00Z", "2027-01-01T10:00:00Z")), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SALE_CONFIGURATION"));
        perform(json(put(EVENTS + "/" + id), BODY.formatted("Invalid")
                        .replace("2027-02-01T18:30:00Z", "2027-01-05T10:00:00Z")), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SALE_CONFIGURATION"));
        perform(json(put(EVENTS + "/" + id), "{}"), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertThat(row(id)).isEqualTo(before);
    }

    @Test
    void updateRequiresAnOrganiserToken() throws Exception {
        long id = create(aliceToken, "Mine");
        Map<String, Object> before = row(id);

        perform(json(put(EVENTS + "/" + id), BODY.formatted("X")), customerToken)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        perform(json(put(EVENTS + "/" + id), BODY.formatted("X")), null)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        perform(json(post(EVENTS), BODY.formatted("X")), customerToken).andExpect(status().isForbidden());

        assertThat(row(id)).isEqualTo(before);
        assertThat(countEvents()).isEqualTo(1);
    }
}
