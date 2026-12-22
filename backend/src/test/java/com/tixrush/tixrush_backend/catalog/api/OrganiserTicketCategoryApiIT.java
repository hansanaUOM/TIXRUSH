package com.tixrush.tixrush_backend.catalog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
 * T023 end to end against MySQL ({@code tixrush_test_db}): ticket-category create/update/delete and the event detail's
 * {@code ticketCategories}, with real registration, login and tokens, the real security chain, services, entities,
 * locks and constraints. Roles are set with SQL in the test database before login.
 */
@MySqlIntegrationTest
@AutoConfigureMockMvc
class OrganiserTicketCategoryApiIT {

    private static final String PASSWORD = "test-only-Passw0rd!";
    private static final String EVENTS = "/api/v1/organiser/events";
    private static final String EVENT_BODY = """
            {"title":"%s","venue":"Colombo","eventStartsAt":"2027-02-01T18:30:00Z",
             "saleStartsAt":"2027-01-10T10:00:00Z","saleEndsAt":"2027-01-20T10:00:00Z"}""";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    private String aliceToken;
    private String bobToken;
    private String customerToken;
    private String adminToken;
    private long aliceEvent;

    @BeforeEach
    void setUp() throws Exception {
        databaseCleaner.clean();
        long alice = register("alice@example.com");
        long bob = register("bob@example.com");
        register("carol@example.com");
        long admin = register("admin@example.com");
        jdbcTemplate.update("UPDATE users SET role = 'ORGANISER' WHERE id IN (?, ?)", alice, bob);
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", admin);
        aliceToken = token("alice@example.com");
        bobToken = token("bob@example.com");
        customerToken = token("carol@example.com");
        adminToken = token("admin@example.com");
        aliceEvent = createEvent(aliceToken, "Alice's concert");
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
        request.header(CorrelationIdFilter.HEADER, "categories-it");
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mockMvc.perform(request);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String categories(long eventId) {
        return EVENTS + "/" + eventId + "/ticket-categories";
    }

    private static String category(String name, String price, long quantity, long limit) {
        return "{\"name\":\"" + name + "\",\"price\":" + price + ",\"sellableQuantity\":" + quantity
                + ",\"perUserLimit\":" + limit + "}";
    }

    private long createEvent(String token, String title) throws Exception {
        MvcResult result = perform(json(post(EVENTS), EVENT_BODY.formatted(title)), token)
                .andExpect(status().isCreated()).andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private long createCategory(String token, long eventId, String body) throws Exception {
        MvcResult result = perform(json(post(categories(eventId)), body), token)
                .andExpect(status().isCreated()).andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private List<Map<String, Object>> rows() {
        return jdbcTemplate.queryForList("""
                SELECT id, event_id, name, CAST(price AS CHAR) AS price, sellable_quantity, per_user_limit,
                       DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f') AS created,
                       DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s.%f') AS updated
                FROM ticket_categories ORDER BY id""");
    }

    private Map<String, Object> row(long id) {
        return rows().stream().filter(r -> ((Number) r.get("id")).longValue() == id).findFirst().orElseThrow();
    }

    private String eventDetail(String token, long eventId) throws Exception {
        return perform(get(EVENTS + "/" + eventId), token).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private void setStatus(long eventId, String status) {
        jdbcTemplate.update("UPDATE events SET status = ? WHERE id = ?", status, eventId); // no publish API until T027
    }

    // --- create (1–3) -------------------------------------------------------------------------------------------------

    @Test
    void organiserCreatesACategoryPersistedForThatEvent() throws Exception {
        String response = perform(json(post(categories(aliceEvent)), category(" General ", "2500.00", 100, 4)),
                aliceToken)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("General"))
                .andExpect(jsonPath("$.sellableQuantity").value(100))
                .andExpect(jsonPath("$.perUserLimit").value(4))
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(response, "$.id")).longValue();

        assertThat(response).contains("\"price\":2500.00");
        Map<String, Object> row = row(id);
        assertThat(((Number) row.get("event_id")).longValue()).isEqualTo(aliceEvent);
        assertThat(row).containsEntry("name", "General").containsEntry("price", "2500.00");
        assertThat(((Number) row.get("sellable_quantity")).intValue()).isEqualTo(100);
        assertThat(((Number) row.get("per_user_limit")).intValue()).isEqualTo(4);
        assertThat(row.get("created")).isEqualTo(row.get("updated"));
    }

    // --- event detail (4, 5) --------------------------------------------------------------------------------------------

    @Test
    void eventDetailListsAllCategoriesOldestFirstWithExactPrices() throws Exception {
        long general = createCategory(aliceToken, aliceEvent, category("General", "2500", 100, 4));
        long vip = createCategory(aliceToken, aliceEvent, category("VIP", "7500.5", 20, 2));
        long free = createCategory(aliceToken, aliceEvent, category("Free", "0", 10, 1));

        String detail = eventDetail(aliceToken, aliceEvent);

        List<Number> ids = JsonPath.read(detail, "$.ticketCategories[*].id");
        assertThat(ids).extracting(Number::longValue).containsExactly(general, vip, free);
        assertThat(detail).contains("\"price\":2500.00", "\"price\":7500.50", "\"price\":0.00");
        assertThat((List<String>) JsonPath.read(detail, "$.ticketCategories[*].name"))
                .containsExactly("General", "VIP", "Free");
        assertThat((Map<String, Object>) JsonPath.read(detail, "$.ticketCategories[1]"))
                .containsOnlyKeys("id", "name", "price", "sellableQuantity", "perUserLimit");
    }

    @Test
    void eventDetailHasAnEmptyListWithoutCategoriesAndTheListEndpointHasNoCategories() throws Exception {
        perform(get(EVENTS + "/" + aliceEvent), aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticketCategories").isArray())
                .andExpect(jsonPath("$.ticketCategories.length()").value(0));
        createCategory(aliceToken, aliceEvent, category("General", "1.00", 1, 1));

        perform(get(EVENTS), aliceToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].ticketCategories").doesNotExist());
    }

    // --- update (6, 7) ---------------------------------------------------------------------------------------------------

    @Test
    void organiserUpdatesACategoryAndTheValuesPersist() throws Exception {
        long id = createCategory(aliceToken, aliceEvent, category("General", "2500.00", 100, 4));
        Map<String, Object> before = row(id);

        String response = perform(json(put(categories(aliceEvent) + "/" + id), category("Standard", "1999.99", 150, 6)),
                aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.name").value("Standard"))
                .andReturn().getResponse().getContentAsString();

        assertThat(response).contains("\"price\":1999.99");
        Map<String, Object> after = row(id);
        assertThat(after).containsEntry("name", "Standard").containsEntry("price", "1999.99")
                .containsEntry("created", before.get("created"));
        assertThat(((Number) after.get("sellable_quantity")).intValue()).isEqualTo(150);
        assertThat(((Number) after.get("per_user_limit")).intValue()).isEqualTo(6);
        assertThat(((Number) after.get("event_id")).longValue()).isEqualTo(aliceEvent);
        assertThat((String) after.get("updated")).isGreaterThanOrEqualTo((String) before.get("updated"));
    }

    @Test
    void renamingACategoryToADifferentCaseOfItsOwnNameIsAllowed() throws Exception {
        long id = createCategory(aliceToken, aliceEvent, category("vip", "1.00", 1, 1));

        perform(json(put(categories(aliceEvent) + "/" + id), category("VIP", "1.00", 1, 1)), aliceToken)
                .andExpect(status().isOk());
        assertThat(row(id)).containsEntry("name", "VIP");
    }

    // --- delete (8, 9) ---------------------------------------------------------------------------------------------------

    @Test
    void organiserDeletesACategoryAndItDisappearsFromTheDetail() throws Exception {
        long general = createCategory(aliceToken, aliceEvent, category("General", "1.00", 1, 1));
        long vip = createCategory(aliceToken, aliceEvent, category("VIP", "2.00", 1, 1));

        perform(delete(categories(aliceEvent) + "/" + general), aliceToken)
                .andExpect(status().isNoContent());

        assertThat(rows()).extracting(r -> ((Number) r.get("id")).longValue()).containsExactly(vip);
        List<Number> ids = JsonPath.read(eventDetail(aliceToken, aliceEvent), "$.ticketCategories[*].id");
        assertThat(ids).extracting(Number::longValue).containsExactly(vip);
        // Deleting again: it no longer exists.
        perform(delete(categories(aliceEvent) + "/" + general), aliceToken).andExpect(status().isNotFound());
    }

    // --- duplicate names (10–12) -------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"VIP", "vip", "  Vip  "})
    void duplicateNameInTheSameEventIs409IgnoringCase(String duplicate) throws Exception {
        createCategory(aliceToken, aliceEvent, category("VIP", "7500.00", 20, 2));

        perform(json(post(categories(aliceEvent)), category(duplicate, "1.00", 1, 1)), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_TICKET_CATEGORY_NAME"))
                .andExpect(jsonPath("$.detail").value("This event already has a ticket category with this name."))
                .andExpect(jsonPath("$.correlationId").value("categories-it"));
        assertThat(rows()).hasSize(1);
    }

    @Test
    void renamingToAnotherCategorysNameIs409AndChangesNothing() throws Exception {
        createCategory(aliceToken, aliceEvent, category("VIP", "7500.00", 20, 2));
        long general = createCategory(aliceToken, aliceEvent, category("General", "2500.00", 100, 4));
        Map<String, Object> before = row(general);

        perform(json(put(categories(aliceEvent) + "/" + general), category("vIp", "1.00", 1, 1)), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_TICKET_CATEGORY_NAME"));
        assertThat(row(general)).isEqualTo(before);
    }

    @Test
    void namesDifferingInAccentsAndTheSameNameInAnotherEventAreAllowed() throws Exception {
        long otherEvent = createEvent(aliceToken, "Another concert");
        createCategory(aliceToken, aliceEvent, category("Cafe", "1.00", 1, 1));
        createCategory(aliceToken, aliceEvent, category("Café", "1.00", 1, 1));
        createCategory(aliceToken, otherEvent, category("Cafe", "1.00", 1, 1));
        long bobsEvent = createEvent(bobToken, "Bob's");
        createCategory(bobToken, bobsEvent, category("Cafe", "1.00", 1, 1));

        assertThat(rows()).hasSize(4);
    }

    // --- validation (13–17) --------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "negative price        | A                  | -1.00        | 1  | 1  | price",
        "three decimal places  | A                  | 2500.005     | 1  | 1  | price",
        "zero quantity         | A                  | 1.00         | 0  | 1  | sellableQuantity",
        "negative quantity     | A                  | 1.00         | -3 | 1  | sellableQuantity",
        "zero limit            | A                  | 1.00         | 1  | 0  | perUserLimit",
        "negative limit        | A                  | 1.00         | 1  | -2 | perUserLimit",
        "blank name            | '   '              | 1.00         | 1  | 1  | name",
    })
    void invalidValuesAre400AndNothingIsStored(String caseName, String name, String price, long quantity, long limit,
            String field) throws Exception {
        perform(json(post(categories(aliceEvent)), category(name, price, quantity, limit)), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value(field));
        assertThat(rows()).isEmpty();
    }

    @Test
    void overlongNameAndExtraDecimalsAreRejectedNotTruncatedOrRounded() throws Exception {
        perform(json(post(categories(aliceEvent)), category("n".repeat(101), "1.00", 1, 1)), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("name"));
        perform(json(post(categories(aliceEvent)), category("A", "10.005", 1, 1)), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("price"));
        perform(json(post(categories(aliceEvent)),
                "{\"name\":\"A\",\"price\":1.00,\"sellableQuantity\":1.5,\"perUserLimit\":1}"), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        assertThat(rows()).isEmpty();

        // A rejected update changes nothing either.
        long id = createCategory(aliceToken, aliceEvent, category("General", "2500.00", 100, 4));
        Map<String, Object> before = row(id);
        perform(json(put(categories(aliceEvent) + "/" + id), category("General", "-5", 0, 0)), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(3));
        assertThat(row(id)).isEqualTo(before);
    }

    @Test
    void largestValuesFitTheColumns() throws Exception {
        long id = createCategory(aliceToken, aliceEvent, category("n".repeat(100), "9999999999.99", 2147483647L,
                2147483647L));

        assertThat(row(id)).containsEntry("price", "9999999999.99");
        perform(json(post(categories(aliceEvent)), category("B", "1.00", 2147483648L, 1)), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("sellableQuantity"));
    }

    // --- ownership and scoping (18–20) ------------------------------------------------------------------------------

    @Test
    void anotherOrganiserCannotTouchCategoriesOfAnEventTheyDoNotOwn() throws Exception {
        long id = createCategory(aliceToken, aliceEvent, category("General", "2500.00", 100, 4));
        List<Map<String, Object>> before = rows();

        String createForeign = perform(json(post(categories(aliceEvent)), category("Bob's", "1.00", 1, 1)), bobToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String createMissing = perform(json(post(categories(aliceEvent + 1000)), category("X", "1.00", 1, 1)),
                bobToken).andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(createForeign).isEqualTo(createMissing).contains("Event not found.");

        String updateForeign = perform(json(put(categories(aliceEvent) + "/" + id), category("Hijack", "0", 1, 1)),
                bobToken).andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String deleteForeign = perform(delete(categories(aliceEvent) + "/" + id), bobToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String updateMissing = perform(json(put(categories(aliceEvent) + "/" + (id + 1000)),
                category("X", "0", 1, 1)), aliceToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(updateForeign).isEqualTo(deleteForeign).isEqualTo(updateMissing)
                .contains("Ticket category not found.").doesNotContain("General");

        assertThat(rows()).isEqualTo(before);
    }

    @Test
    void aCategoryCannotBeManipulatedThroughAnotherEventsUrl() throws Exception {
        long otherOwnEvent = createEvent(aliceToken, "Other own event");
        long bobsEvent = createEvent(bobToken, "Bob's");
        long alicesCategory = createCategory(aliceToken, aliceEvent, category("General", "2500.00", 100, 4));
        long bobsCategory = createCategory(bobToken, bobsEvent, category("Bob VIP", "100.00", 5, 1));
        List<Map<String, Object>> before = rows();

        // Own category, wrong (own) event in the URL.
        perform(json(put(categories(otherOwnEvent) + "/" + alicesCategory), category("Moved", "1.00", 1, 1)),
                aliceToken).andExpect(status().isNotFound());
        perform(delete(categories(otherOwnEvent) + "/" + alicesCategory), aliceToken)
                .andExpect(status().isNotFound());
        // Bob's category through Alice's own event URL.
        String viaOwnEvent = perform(delete(categories(aliceEvent) + "/" + bobsCategory), aliceToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String missing = perform(delete(categories(aliceEvent) + "/" + (bobsCategory + 1000)), aliceToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(viaOwnEvent).isEqualTo(missing);

        assertThat(rows()).isEqualTo(before);
    }

    // --- roles and authentication (21, 22) -----------------------------------------------------------------------------

    @Test
    void customersAndAdminsGet403AndMissingOrInvalidTokens401() throws Exception {
        long id = createCategory(aliceToken, aliceEvent, category("General", "2500.00", 100, 4));
        List<Map<String, Object>> before = rows();

        for (String token : new String[] {customerToken, adminToken}) {
            perform(json(post(categories(aliceEvent)), category("X", "1.00", 1, 1)), token)
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            perform(json(put(categories(aliceEvent) + "/" + id), category("X", "1.00", 1, 1)), token)
                    .andExpect(status().isForbidden());
            perform(delete(categories(aliceEvent) + "/" + id), token).andExpect(status().isForbidden());
        }
        perform(json(post(categories(aliceEvent)), category("X", "1.00", 1, 1)), null)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        perform(delete(categories(aliceEvent) + "/" + id), aliceToken + "tampered")
                .andExpect(status().isUnauthorized());

        assertThat(rows()).isEqualTo(before);
    }

    // --- draft-only (23, 24) -----------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"PUBLISHED", "CANCELLED"})
    void mutationsOnANonDraftEventAre409AndChangeNothing(String status) throws Exception {
        long id = createCategory(aliceToken, aliceEvent, category("General", "2500.00", 100, 4));
        setStatus(aliceEvent, status);
        List<Map<String, Object>> before = rows();

        perform(json(post(categories(aliceEvent)), category("VIP", "1.00", 1, 1)), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"))
                .andExpect(jsonPath("$.detail").value("Only draft events can be edited."));
        perform(json(put(categories(aliceEvent) + "/" + id), category("Changed", "1.00", 1, 1)), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        perform(delete(categories(aliceEvent) + "/" + id), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));

        assertThat(rows()).isEqualTo(before);
        // Still readable in the detail.
        perform(get(EVENTS + "/" + aliceEvent), aliceToken)
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.ticketCategories[0].name").value("General"));
    }

    @Test
    void anotherOrganisersNonDraftEventIsStill404() throws Exception {
        setStatus(aliceEvent, "PUBLISHED");

        perform(json(post(categories(aliceEvent)), category("X", "1.00", 1, 1)), bobToken)
                .andExpect(status().isNotFound());
    }
}
