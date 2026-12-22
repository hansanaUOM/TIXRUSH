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
 * T028 end to end against MySQL ({@code tixrush_test_db}): real registration, login, tokens, security chain, services,
 * entities, inventory module and database. Flash sales and products are created through the T025 APIs; accounts are
 * promoted with SQL in the test database (as in {@code EventLifecycleApiIT}).
 *
 * <p>Includes the atomicity evidence: a publish whose second pool insert fails leaves the flash sale DRAFT and no pool
 * of that attempt (the first pool's INSERT really ran — it consumed an auto-increment id — and was rolled back), and a
 * cancel whose pool closing fails after the UPDATE already closed a pool leaves the flash sale PUBLISHED and that pool
 * ACTIVE.
 */
@MySqlIntegrationTest
@AutoConfigureMockMvc
class FlashSaleLifecycleApiIT {

    private static final String PASSWORD = "test-only-Passw0rd!";
    private static final String FLASH_SALES = "/api/v1/organiser/flash-sales";
    private static final String EVENTS = "/api/v1/organiser/events";
    /** Far in the future, so the test does not age. */
    private static final String FUTURE = window("2030-01-10T10:00:00Z", "2030-01-10T12:00:00Z");
    private static final String ENDED = window("2020-01-10T10:00:00Z", "2020-01-10T12:00:00Z");
    /** Sale started in the past, ends in the future. */
    private static final String RUNNING = window("2026-01-01T00:00:00Z", "2030-01-10T12:00:00Z");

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

    private static String window(String saleStart, String saleEnd) {
        return """
                {"title":"%s","saleStartsAt":"%s","saleEndsAt":"%s"}""".formatted("%s", saleStart, saleEnd);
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
    void publishingAFlashSaleWithOneProductCreatesOneActiveSaleProductPool() throws Exception {
        long sale = createFlashSale(aliceToken, FUTURE, "Merch Drop");
        long hoodie = addProduct(aliceToken, sale, "Tour Hoodie", "999.99", 50, 2);

        perform(post(FLASH_SALES + "/" + sale + "/publish"), aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(8))
                .andExpect(jsonPath("$.id").value(sale))
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.title").value("Merch Drop"))
                .andExpect(jsonPath("$.organiserId").doesNotExist());

        assertThat(saleStatus(sale)).isEqualTo("PUBLISHED");
        assertThat(pools()).containsExactly("SALE_PRODUCT " + hoodie + " 50/50/0/0 ACTIVE");
        assertInvariant();
    }

    @Test
    void publishingAFlashSaleWithSeveralProductsCreatesExactlyOnePoolPerProductAndNoneForOthers() throws Exception {
        long other = createFlashSale(aliceToken, FUTURE, "Other draft");
        addProduct(aliceToken, other, "Other", "1.00", 9, 1);
        long sale = createFlashSale(aliceToken, FUTURE, "Merch Drop");
        long hoodie = addProduct(aliceToken, sale, "Tour Hoodie", "999.99", 50, 2);
        long cap = addProduct(aliceToken, sale, "Cap", "250.00", 200, 5);
        long sticker = addProduct(aliceToken, sale, "Sticker", "0.00", 1, 1);

        perform(post(FLASH_SALES + "/" + sale + "/publish"), aliceToken).andExpect(status().isOk());

        assertThat(pools()).containsExactly(
                "SALE_PRODUCT " + hoodie + " 50/50/0/0 ACTIVE",
                "SALE_PRODUCT " + cap + " 200/200/0/0 ACTIVE",
                "SALE_PRODUCT " + sticker + " 1/1/0/0 ACTIVE");
        assertThat(saleStatus(other)).isEqualTo("DRAFT");
        perform(get(FLASH_SALES + "/" + sale), aliceToken)
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.products.length()").value(3));
        // Frozen once published: no edits, no product changes, no deletion.
        perform(json(put(FLASH_SALES + "/" + sale), FUTURE.formatted("Edited")), aliceToken)
                .andExpect(status().isConflict());
        perform(json(post(FLASH_SALES + "/" + sale + "/products"),
                "{\"name\":\"Late\",\"price\":1.00,\"sellableQuantity\":1,\"perUserLimit\":1}"), aliceToken)
                .andExpect(status().isConflict());
        assertThat(pools()).hasSize(3);
    }

    @Test
    void aFlashSaleWithoutProductsCannotBePublished() throws Exception {
        long sale = createFlashSale(aliceToken, FUTURE, "Empty");

        perform(post(FLASH_SALES + "/" + sale + "/publish"), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SALE_CONFIGURATION"))
                .andExpect(jsonPath("$.detail").value("Add at least one product before publishing the flash sale."));

        assertThat(saleStatus(sale)).isEqualTo("DRAFT");
        assertThat(pools()).isEmpty();
    }

    @Test
    void anInvalidSaleWindowNeverReachesPublication() throws Exception {
        // ck_flash_sales_sale_window and the domain rule keep a stored window consistent, so the API rejects it when
        // the flash sale is created (the publish-time re-check is covered by FlashSaleLifecycleTest).
        perform(json(post(FLASH_SALES), window("2030-01-10T12:00:00Z", "2030-01-10T10:00:00Z").formatted("Backwards")),
                aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SALE_CONFIGURATION"));
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM flash_sales", Long.class)).isZero();
    }

    @Test
    void aFlashSaleWhoseSaleHasEndedCannotBePublished() throws Exception {
        long sale = createFlashSale(aliceToken, ENDED, "Last year");
        addProduct(aliceToken, sale, "Hoodie", "10.00", 5, 1);

        perform(post(FLASH_SALES + "/" + sale + "/publish"), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SALE_CONFIGURATION"))
                .andExpect(jsonPath("$.detail")
                        .value("The sale has already ended (saleEndsAt must be in the future to publish)."));

        assertThat(saleStatus(sale)).isEqualTo("DRAFT");
        assertThat(pools()).isEmpty();
    }

    @Test
    void aFlashSaleWhoseSaleHasStartedButNotEndedCanBePublished() throws Exception {
        long sale = createFlashSale(aliceToken, RUNNING, "On sale now");
        long hoodie = addProduct(aliceToken, sale, "Hoodie", "10.00", 5, 1);

        perform(post(FLASH_SALES + "/" + sale + "/publish"), aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
        assertThat(pools()).containsExactly("SALE_PRODUCT " + hoodie + " 5/5/0/0 ACTIVE");
    }

    @Test
    void publishedAndCancelledFlashSalesCannotBePublishedAgain() throws Exception {
        long published = publishedFlashSale(aliceToken, "Published", 10);
        long cancelled = createFlashSale(aliceToken, FUTURE, "Cancelled");
        addProduct(aliceToken, cancelled, "Hoodie", "10.00", 5, 1);
        perform(post(FLASH_SALES + "/" + cancelled + "/cancel"), aliceToken).andExpect(status().isOk());
        List<String> poolsBefore = pools();

        for (long sale : new long[] {published, cancelled}) {
            perform(post(FLASH_SALES + "/" + sale + "/publish"), aliceToken)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"))
                    .andExpect(jsonPath("$.detail").value("Only draft flash sales can be published."));
        }
        assertThat(pools()).isEqualTo(poolsBefore).hasSize(1);
        assertThat(saleStatus(published)).isEqualTo("PUBLISHED");
        assertThat(saleStatus(cancelled)).isEqualTo("CANCELLED");
    }

    @Test
    void anotherOrganisersFlashSaleAndAMissingOneGiveIdentical404s() throws Exception {
        long bobs = createFlashSale(bobToken, FUTURE, "Bob's");
        addProduct(bobToken, bobs, "Hoodie", "10.00", 5, 1);

        for (String action : new String[] {"/publish", "/cancel"}) {
            String foreign = perform(post(FLASH_SALES + "/" + bobs + action), aliceToken)
                    .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
            String missing = perform(post(FLASH_SALES + "/" + (bobs + 1000) + action), aliceToken)
                    .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
            assertThat(foreign).isEqualTo(missing).doesNotContain("Bob's");
            assertThat(JsonPath.<String>read(foreign, "$.detail")).isEqualTo("Flash sale not found.");
        }
        assertThat(saleStatus(bobs)).isEqualTo("DRAFT");
        assertThat(pools()).isEmpty();
    }

    @Test
    void onlyOrganisersWithAValidTokenMayPublishOrCancel() throws Exception {
        long sale = createFlashSale(aliceToken, FUTURE, "Secured");
        addProduct(aliceToken, sale, "Hoodie", "10.00", 5, 1);

        for (String action : new String[] {"/publish", "/cancel"}) {
            for (String token : new String[] {customerToken, adminToken}) {
                perform(post(FLASH_SALES + "/" + sale + action), token)
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            }
            perform(post(FLASH_SALES + "/" + sale + action), null)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            perform(post(FLASH_SALES + "/" + sale + action), aliceToken + "x")
                    .andExpect(status().isUnauthorized());
        }
        assertThat(saleStatus(sale)).isEqualTo("DRAFT");
        assertThat(pools()).isEmpty();
    }

    @Test
    void aFailingPoolCreationRollsBackTheWholePublication() throws Exception {
        long sale = createFlashSale(aliceToken, FUTURE, "Rollback");
        long hoodie = addProduct(aliceToken, sale, "Hoodie", "999.99", 50, 2);
        long cap = addProduct(aliceToken, sale, "Cap", "250.00", 200, 5);
        // A conflicting pool for the SECOND product: the first product's pool is inserted, then the second fails.
        long conflicting = inventoryService.createPool(
                new NewInventoryPool(InventorySourceType.SALE_PRODUCT, cap, 7)).id();
        jdbcTemplate.update("UPDATE inventory_pools SET available_quantity = 5, held_quantity = 2 WHERE id = ?",
                conflicting);
        List<String> before = pools();

        perform(post(FLASH_SALES + "/" + sale + "/publish"), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"))
                .andExpect(jsonPath("$.detail").value("Inventory has already been provisioned for this item."));

        assertThat(saleStatus(sale)).isEqualTo("DRAFT");
        assertThat(pools()).isEqualTo(before).containsExactly("SALE_PRODUCT " + cap + " 7/5/2/0 ACTIVE");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM inventory_pools WHERE source_id = ?",
                Long.class, hoodie)).isZero();
        assertInvariant();
        // Both INSERTs really ran (nothing skipped by a pre-check): the first pool's successful INSERT and the second's
        // duplicate-key INSERT each consumed an auto-increment id; the first row is gone, so it was rolled back.
        long next = inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 1L, 1)).id();
        assertThat(next).isEqualTo(conflicting + 3);
    }

    // --- cancel -------------------------------------------------------------------------------------------------------

    @Test
    void cancellingADraftSucceedsAndCreatesNoPools() throws Exception {
        long sale = createFlashSale(aliceToken, FUTURE, "Draft to cancel");
        addProduct(aliceToken, sale, "Hoodie", "10.00", 5, 1);

        perform(post(FLASH_SALES + "/" + sale + "/cancel"), aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(saleStatus(sale)).isEqualTo("CANCELLED");
        assertThat(pools()).isEmpty();
    }

    @Test
    void cancellingAPublishedFlashSaleClosesOnlyItsPoolsAndKeepsEveryCounter() throws Exception {
        long sale = createFlashSale(aliceToken, FUTURE, "To cancel");
        long hoodie = addProduct(aliceToken, sale, "Hoodie", "999.99", 50, 2);
        long cap = addProduct(aliceToken, sale, "Cap", "250.00", 200, 5);
        perform(post(FLASH_SALES + "/" + sale + "/publish"), aliceToken).andExpect(status().isOk());
        long otherSale = publishedFlashSale(aliceToken, "Unrelated flash sale", 30);
        // A published event whose ticket category has the SAME numeric id as a product of the cancelled flash sale.
        long event = createEvent(aliceToken);
        long category = addCategory(aliceToken, event);
        perform(post(EVENTS + "/" + event + "/publish"), aliceToken).andExpect(status().isOk());
        jdbcTemplate.update("UPDATE inventory_pools SET source_id = ? WHERE source_type = 'TICKET_CATEGORY'", hoodie);
        // Stand-in for holds and confirmed orders (tables arrive in T034/T050): Q-07, cancellation is still allowed.
        jdbcTemplate.update("""
                UPDATE inventory_pools SET available_quantity = 40, held_quantity = 4, sold_quantity = 6
                WHERE source_type = 'SALE_PRODUCT' AND source_id = ?""", hoodie);

        perform(post(FLASH_SALES + "/" + sale + "/cancel"), aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(saleStatus(sale)).isEqualTo("CANCELLED");
        assertThat(pools()).containsExactlyInAnyOrder(
                "SALE_PRODUCT " + hoodie + " 50/40/4/6 CLOSED",
                "SALE_PRODUCT " + cap + " 200/200/0/0 CLOSED",
                "SALE_PRODUCT " + productOf(otherSale) + " 30/30/0/0 ACTIVE",
                "TICKET_CATEGORY " + hoodie + " 10/10/0/0 ACTIVE");
        assertThat(saleStatus(otherSale)).isEqualTo("PUBLISHED");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM events WHERE id = ?", String.class, event))
                .isEqualTo("PUBLISHED");
        assertThat(category).isPositive();
        assertInvariant();
    }

    @Test
    void aCancelledFlashSaleCannotBeCancelledAgain() throws Exception {
        long sale = publishedFlashSale(aliceToken, "Twice", 10);
        perform(post(FLASH_SALES + "/" + sale + "/cancel"), aliceToken).andExpect(status().isOk());
        List<String> before = pools();

        perform(post(FLASH_SALES + "/" + sale + "/cancel"), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"))
                .andExpect(jsonPath("$.detail").value("This flash sale is already cancelled."));
        assertThat(pools()).isEqualTo(before);
    }

    @Test
    void aFailingPoolClosureRollsBackEarlierClosuresAndTheCancellation() throws Exception {
        long sale = createFlashSale(aliceToken, FUTURE, "Inconsistent");
        long hoodie = addProduct(aliceToken, sale, "Hoodie", "10.00", 10, 1);
        long cap = addProduct(aliceToken, sale, "Cap", "20.00", 2, 1);
        perform(post(FLASH_SALES + "/" + sale + "/publish"), aliceToken).andExpect(status().isOk());
        // Corrupt the data: the cap's pool is already CLOSED although the flash sale is PUBLISHED.
        jdbcTemplate.update("UPDATE inventory_pools SET status = 'CLOSED' WHERE source_id = ?", cap);
        String saleBefore = saleRow(sale);
        List<String> before = pools();

        perform(post(FLASH_SALES + "/" + sale + "/cancel"), aliceToken)
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value("An unexpected error occurred. Please try again later."));

        // The UPDATE had closed the hoodie's pool before the count check failed: rolled back with the status change.
        assertThat(saleRow(sale)).isEqualTo(saleBefore).contains("PUBLISHED");
        assertThat(pools()).isEqualTo(before).contains("SALE_PRODUCT " + hoodie + " 10/10/0/0 ACTIVE");
    }

    @Test
    void cancellingAnotherOrganisersPublishedFlashSaleIs404AndClosesNothing() throws Exception {
        long bobs = publishedFlashSale(bobToken, "Bob's published", 10);

        perform(post(FLASH_SALES + "/" + bobs + "/cancel"), aliceToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Flash sale not found."));
        assertThat(saleStatus(bobs)).isEqualTo("PUBLISHED");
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
        request.header(CorrelationIdFilter.HEADER, "flash-sale-lifecycle-it");
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mockMvc.perform(request);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private long id(ResultActions result) throws Exception {
        return ((Number) JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id")).longValue();
    }

    private long createFlashSale(String token, String bodyTemplate, String title) throws Exception {
        return id(perform(json(post(FLASH_SALES), bodyTemplate.formatted(title)), token)
                .andExpect(status().isCreated()));
    }

    private long addProduct(String token, long sale, String name, String price, int quantity, int limit)
            throws Exception {
        return id(perform(json(post(FLASH_SALES + "/" + sale + "/products"),
                "{\"name\":\"%s\",\"price\":%s,\"sellableQuantity\":%d,\"perUserLimit\":%d}"
                        .formatted(name, price, quantity, limit)), token)
                .andExpect(status().isCreated()));
    }

    private long publishedFlashSale(String token, String title, int quantity) throws Exception {
        long sale = createFlashSale(token, FUTURE, title);
        addProduct(token, sale, "Hoodie", "10.00", quantity, 1);
        perform(post(FLASH_SALES + "/" + sale + "/publish"), token).andExpect(status().isOk());
        return sale;
    }

    private long createEvent(String token) throws Exception {
        return id(perform(json(post(EVENTS), """
                {"title":"Concert","venue":"Colombo","eventStartsAt":"2030-02-01T18:30:00Z",
                 "saleStartsAt":"2030-01-10T10:00:00Z","saleEndsAt":"2030-01-20T10:00:00Z"}"""), token)
                .andExpect(status().isCreated()));
    }

    private long addCategory(String token, long event) throws Exception {
        return id(perform(json(post(EVENTS + "/" + event + "/ticket-categories"),
                "{\"name\":\"General\",\"price\":10.00,\"sellableQuantity\":10,\"perUserLimit\":1}"), token)
                .andExpect(status().isCreated()));
    }

    private long productOf(long sale) {
        return jdbcTemplate.queryForObject("SELECT id FROM sale_products WHERE flash_sale_id = ?", Long.class, sale);
    }

    private String saleStatus(long sale) {
        return jdbcTemplate.queryForObject("SELECT status FROM flash_sales WHERE id = ?", String.class, sale);
    }

    private String saleRow(long sale) {
        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT status, DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s.%f') AS updated FROM flash_sales
                WHERE id = ?""", sale);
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
