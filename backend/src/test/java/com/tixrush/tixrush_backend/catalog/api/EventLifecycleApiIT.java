package com.tixrush.tixrush_backend.catalog.api;

import static org.assertj.core.api.Assertions.assertThat;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.tixrush.tixrush_backend.inventory.application.InventoryService;
import com.tixrush.tixrush_backend.inventory.application.NewInventoryPool;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T027 end to end against MySQL ({@code tixrush_test_db}): real registration, login, tokens, security chain,
 * services, entities, inventory module and database. Events and categories are created through the T022/T023 APIs;
 * accounts are promoted to ORGANISER with SQL in the test database (as in {@code OrganiserEventApiIT}).
 *
 * <p>Includes the atomicity evidence: a publish whose second pool insert fails leaves the event DRAFT and no pool of
 * that attempt (the first pool's insert really ran and was rolled back — it consumed an auto-increment id), and a
 * cancel whose pool closing fails after the UPDATE already closed a pool leaves the event PUBLISHED and that pool
 * ACTIVE.
 */
@MySqlIntegrationTest
@AutoConfigureMockMvc
class EventLifecycleApiIT {

    private static final String PASSWORD = "test-only-Passw0rd!";
    private static final String EVENTS = "/api/v1/organiser/events";
    /** Far in the future, so the test does not age. */
    private static final String FUTURE = window("2030-01-10T10:00:00Z", "2030-01-20T10:00:00Z", "2030-02-01T18:30:00Z");
    private static final String ENDED = window("2020-01-10T10:00:00Z", "2020-01-20T10:00:00Z", "2020-02-01T18:30:00Z");
    /** Sale started in the past, ends in the future. */
    private static final String RUNNING = window("2026-01-01T00:00:00Z", "2030-01-20T10:00:00Z",
            "2030-02-01T18:30:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private InventoryService inventoryService;

    private String aliceToken;
    private String bobToken;
    private String customerToken;
    private String adminToken;

    private static String window(String saleStart, String saleEnd, String eventStart) {
        return """
                {"title":"%s","venue":"Nelum Pokuna, Colombo","eventStartsAt":"%s","saleStartsAt":"%s",
                 "saleEndsAt":"%s"}""".formatted("%s", eventStart, saleStart, saleEnd);
    }

    @BeforeEach
    void createAccounts() throws Exception {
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
    }

    // --- publish ------------------------------------------------------------------------------------------------------

    @Test
    void publishingAnEventWithOneCategoryCreatesOneActivePool() throws Exception {
        long event = createEvent(aliceToken, FUTURE, "Jazz Night");
        long general = addCategory(aliceToken, event, "General", "2500.00", 100, 4);

        perform(post(EVENTS + "/" + event + "/publish"), aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(event))
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.title").value("Jazz Night"));

        assertThat(eventStatus(event)).isEqualTo("PUBLISHED");
        assertThat(pools()).containsExactly("TICKET_CATEGORY " + general + " 100/100/0/0 ACTIVE");
        assertInvariant();
    }

    @Test
    void publishingAnEventWithSeveralCategoriesCreatesExactlyOnePoolPerCategoryAndNoneForOthers() throws Exception {
        long other = createEvent(aliceToken, FUTURE, "Other draft");
        addCategory(aliceToken, other, "Other", "1.00", 9, 1);
        long event = createEvent(aliceToken, FUTURE, "Concert");
        long general = addCategory(aliceToken, event, "General", "2500.00", 100, 4);
        long vip = addCategory(aliceToken, event, "VIP", "7500.00", 20, 2);
        long student = addCategory(aliceToken, event, "Student", "0.00", 1, 1);

        perform(post(EVENTS + "/" + event + "/publish"), aliceToken).andExpect(status().isOk());

        assertThat(pools()).containsExactly(
                "TICKET_CATEGORY " + general + " 100/100/0/0 ACTIVE",
                "TICKET_CATEGORY " + vip + " 20/20/0/0 ACTIVE",
                "TICKET_CATEGORY " + student + " 1/1/0/0 ACTIVE");
        assertThat(eventStatus(other)).isEqualTo("DRAFT");
        // The detail view now shows PUBLISHED; the event can no longer be edited.
        perform(get(EVENTS + "/" + event), aliceToken).andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.ticketCategories.length()").value(3));
        perform(json(put(EVENTS + "/" + event), FUTURE.formatted("Edited")), aliceToken)
                .andExpect(status().isConflict());
    }

    @Test
    void anEventWithoutCategoriesCannotBePublished() throws Exception {
        long event = createEvent(aliceToken, FUTURE, "Empty");

        perform(post(EVENTS + "/" + event + "/publish"), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SALE_CONFIGURATION"))
                .andExpect(jsonPath("$.detail").value("Add at least one ticket category before publishing the event."));

        assertThat(eventStatus(event)).isEqualTo("DRAFT");
        assertThat(pools()).isEmpty();
    }

    @Test
    void anEventWhoseSaleHasEndedCannotBePublished() throws Exception {
        long event = createEvent(aliceToken, ENDED, "Last year");
        addCategory(aliceToken, event, "General", "10.00", 5, 1);

        perform(post(EVENTS + "/" + event + "/publish"), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SALE_CONFIGURATION"))
                .andExpect(jsonPath("$.detail")
                        .value("The sale has already ended (saleEndsAt must be in the future to publish)."));

        assertThat(eventStatus(event)).isEqualTo("DRAFT");
        assertThat(pools()).isEmpty();
    }

    @Test
    void anEventWhoseSaleHasStartedButNotEndedCanBePublished() throws Exception {
        long event = createEvent(aliceToken, RUNNING, "On sale now");
        long general = addCategory(aliceToken, event, "General", "10.00", 5, 1);

        perform(post(EVENTS + "/" + event + "/publish"), aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
        assertThat(pools()).containsExactly("TICKET_CATEGORY " + general + " 5/5/0/0 ACTIVE");
    }

    @Test
    void publishedAndCancelledEventsCannotBePublishedAgain() throws Exception {
        long published = publishedEvent(aliceToken, "Published", 10);
        long cancelled = createEvent(aliceToken, FUTURE, "Cancelled");
        addCategory(aliceToken, cancelled, "General", "10.00", 5, 1);
        perform(post(EVENTS + "/" + cancelled + "/cancel"), aliceToken).andExpect(status().isOk());
        List<String> poolsBefore = pools();

        for (long event : new long[] {published, cancelled}) {
            perform(post(EVENTS + "/" + event + "/publish"), aliceToken)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"))
                    .andExpect(jsonPath("$.detail").value("Only draft events can be published."));
        }
        assertThat(pools()).isEqualTo(poolsBefore).hasSize(1);
        assertThat(eventStatus(published)).isEqualTo("PUBLISHED");
        assertThat(eventStatus(cancelled)).isEqualTo("CANCELLED");
    }

    @Test
    void anotherOrganisersEventAndAMissingEventGiveIdentical404s() throws Exception {
        long bobs = createEvent(bobToken, FUTURE, "Bob's");
        addCategory(bobToken, bobs, "General", "10.00", 5, 1);

        for (String action : new String[] {"/publish", "/cancel"}) {
            String foreign = perform(post(EVENTS + "/" + bobs + action), aliceToken)
                    .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
            String missing = perform(post(EVENTS + "/" + (bobs + 1000) + action), aliceToken)
                    .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
            assertThat(foreign).isEqualTo(missing).doesNotContain("Bob's"); // nothing reveals Bob's event
            assertThat(JsonPath.<String>read(foreign, "$.detail")).isEqualTo("Event not found.");
        }
        assertThat(eventStatus(bobs)).isEqualTo("DRAFT");
        assertThat(pools()).isEmpty();
    }

    @Test
    void onlyOrganisersWithAValidTokenMayPublishOrCancel() throws Exception {
        long event = createEvent(aliceToken, FUTURE, "Secured");
        addCategory(aliceToken, event, "General", "10.00", 5, 1);

        for (String action : new String[] {"/publish", "/cancel"}) {
            for (String token : new String[] {customerToken, adminToken}) {
                perform(post(EVENTS + "/" + event + action), token)
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            }
            perform(post(EVENTS + "/" + event + action), null)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            perform(post(EVENTS + "/" + event + action), aliceToken + "x")
                    .andExpect(status().isUnauthorized());
        }
        assertThat(eventStatus(event)).isEqualTo("DRAFT");
        assertThat(pools()).isEmpty();
    }

    @Test
    void aFailingPoolCreationRollsBackTheWholePublication() throws Exception {
        long event = createEvent(aliceToken, FUTURE, "Rollback");
        long general = addCategory(aliceToken, event, "General", "2500.00", 100, 4);
        long vip = addCategory(aliceToken, event, "VIP", "7500.00", 20, 2);
        // A conflicting pool for the SECOND category: the first category's pool is inserted, then the second fails.
        long conflicting = inventoryService.createPool(
                new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, vip, 7)).id();
        jdbcTemplate.update("UPDATE inventory_pools SET available_quantity = 5, held_quantity = 2 WHERE id = ?",
                conflicting);
        List<String> before = pools();

        perform(post(EVENTS + "/" + event + "/publish"), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"))
                .andExpect(jsonPath("$.detail").value("Inventory has already been provisioned for this item."));

        assertThat(eventStatus(event)).isEqualTo("DRAFT");
        assertThat(pools()).isEqualTo(before).containsExactly("TICKET_CATEGORY " + vip + " 7/5/2/0 ACTIVE");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM inventory_pools WHERE source_id = ?", Long.class, general)).isZero();
        assertInvariant();
        // Proof that both INSERTs really ran (nothing was skipped by a pre-check): the first pool's successful INSERT
        // and the second's duplicate-key INSERT each consumed an auto-increment id, which InnoDB never hands out
        // again; the first row itself is gone, so it was rolled back.
        long next = inventoryService.createPool(new NewInventoryPool(InventorySourceType.SALE_PRODUCT, 1L, 1)).id();
        assertThat(next).isEqualTo(conflicting + 3);
    }

    // --- cancel -------------------------------------------------------------------------------------------------------

    @Test
    void cancellingADraftSucceedsAndCreatesNoPools() throws Exception {
        long event = createEvent(aliceToken, FUTURE, "Draft to cancel");
        addCategory(aliceToken, event, "General", "10.00", 5, 1);

        perform(post(EVENTS + "/" + event + "/cancel"), aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(eventStatus(event)).isEqualTo("CANCELLED");
        assertThat(pools()).isEmpty();
    }

    @Test
    void cancellingAPublishedEventWithHoldsAndSalesClosesItsPoolsAndKeepsEveryCounter() throws Exception {
        long event = createEvent(aliceToken, FUTURE, "To cancel");
        long general = addCategory(aliceToken, event, "General", "2500.00", 100, 4);
        long vip = addCategory(aliceToken, event, "VIP", "7500.00", 20, 2);
        perform(post(EVENTS + "/" + event + "/publish"), aliceToken).andExpect(status().isOk());
        long otherEvent = publishedEvent(aliceToken, "Unrelated", 50);
        // Stand-in for confirmed orders and active holds (the order/reservation tables arrive in T034/T050): sold and
        // held units on the pools. Q-07: cancellation is still allowed, and nothing is refunded or changed.
        jdbcTemplate.update("""
                UPDATE inventory_pools SET available_quantity = 90, held_quantity = 4, sold_quantity = 6
                WHERE source_type = 'TICKET_CATEGORY' AND source_id = ?""", general);

        perform(post(EVENTS + "/" + event + "/cancel"), aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(eventStatus(event)).isEqualTo("CANCELLED");
        List<String> pools = pools();
        assertThat(pools).contains("TICKET_CATEGORY " + general + " 100/90/4/6 CLOSED",
                "TICKET_CATEGORY " + vip + " 20/20/0/0 CLOSED");
        assertThat(pools).filteredOn(p -> p.endsWith("ACTIVE")).hasSize(1); // the unrelated event's pool
        assertThat(eventStatus(otherEvent)).isEqualTo("PUBLISHED");
        assertInvariant();
    }

    @Test
    void aCancelledEventCannotBeCancelledAgain() throws Exception {
        long event = publishedEvent(aliceToken, "Twice", 10);
        perform(post(EVENTS + "/" + event + "/cancel"), aliceToken).andExpect(status().isOk());
        List<String> before = pools();

        perform(post(EVENTS + "/" + event + "/cancel"), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"))
                .andExpect(jsonPath("$.detail").value("This event is already cancelled."));
        assertThat(pools()).isEqualTo(before);
    }

    @Test
    void aFailingPoolClosureRollsBackEarlierClosuresAndTheCancellation() throws Exception {
        long event = createEvent(aliceToken, FUTURE, "Inconsistent");
        long general = addCategory(aliceToken, event, "General", "10.00", 10, 1);
        long vip = addCategory(aliceToken, event, "VIP", "20.00", 2, 1);
        perform(post(EVENTS + "/" + event + "/publish"), aliceToken).andExpect(status().isOk());
        // Corrupt the data: VIP's pool is already CLOSED although the event is PUBLISHED.
        jdbcTemplate.update("UPDATE inventory_pools SET status = 'CLOSED' WHERE source_id = ?", vip);
        String eventBefore = eventRow(event);
        List<String> before = pools();

        perform(post(EVENTS + "/" + event + "/cancel"), aliceToken)
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value("An unexpected error occurred. Please try again later."));

        // The UPDATE had closed General's pool before the count check failed: rolled back with the status change.
        assertThat(eventRow(event)).isEqualTo(eventBefore).contains("PUBLISHED");
        assertThat(pools()).isEqualTo(before).contains("TICKET_CATEGORY " + general + " 10/10/0/0 ACTIVE");
    }

    @Test
    void cancellingAnotherOrganisersPublishedEventIs404AndClosesNothing() throws Exception {
        long bobs = publishedEvent(bobToken, "Bob's published", 10);

        perform(post(EVENTS + "/" + bobs + "/cancel"), aliceToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Event not found."));
        assertThat(eventStatus(bobs)).isEqualTo("PUBLISHED");
        assertThat(pools()).allSatisfy(p -> assertThat(p).endsWith("ACTIVE"));
    }

    // --- helpers ------------------------------------------------------------------------------------------------------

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
        request.header(CorrelationIdFilter.HEADER, "event-lifecycle-it");
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mockMvc.perform(request);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private long createEvent(String token, String bodyTemplate, String title) throws Exception {
        MvcResult result = perform(json(post(EVENTS), bodyTemplate.formatted(title)), token)
                .andExpect(status().isCreated()).andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private long addCategory(String token, long event, String name, String price, int quantity, int limit)
            throws Exception {
        MvcResult result = perform(json(post(EVENTS + "/" + event + "/ticket-categories"),
                "{\"name\":\"%s\",\"price\":%s,\"sellableQuantity\":%d,\"perUserLimit\":%d}"
                        .formatted(name, price, quantity, limit)), token)
                .andExpect(status().isCreated()).andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private long publishedEvent(String token, String title, int quantity) throws Exception {
        long event = createEvent(token, FUTURE, title);
        addCategory(token, event, "General", "10.00", quantity, 1);
        perform(post(EVENTS + "/" + event + "/publish"), token).andExpect(status().isOk());
        return event;
    }

    private String eventStatus(long event) {
        return jdbcTemplate.queryForObject("SELECT status FROM events WHERE id = ?", String.class, event);
    }

    private String eventRow(long event) {
        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT status, DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s.%f') AS updated FROM events WHERE id = ?""",
                event);
        return row.toString();
    }

    /** One line per pool, ordered by id: {@code TYPE sourceId total/available/held/sold STATUS}. */
    private List<String> pools() {
        return jdbcTemplate.queryForList("""
                SELECT CONCAT(source_type, ' ', source_id, ' ', total_quantity, '/', available_quantity, '/',
                              held_quantity, '/', sold_quantity, ' ', status)
                FROM inventory_pools ORDER BY id""", String.class);
    }

    private void assertInvariant() {
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM inventory_pools
                WHERE available_quantity + held_quantity + sold_quantity <> total_quantity""", Long.class)).isZero();
    }
}
