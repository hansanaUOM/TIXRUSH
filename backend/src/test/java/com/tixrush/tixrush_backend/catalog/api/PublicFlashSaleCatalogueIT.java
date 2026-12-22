package com.tixrush.tixrush_backend.catalog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManagerFactory;

import com.jayway.jsonpath.JsonPath;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;

import com.tixrush.tixrush_backend.catalog.application.FlashSaleDraft;
import com.tixrush.tixrush_backend.catalog.application.FlashSaleLifecycleService;
import com.tixrush.tixrush_backend.catalog.application.OrganiserFlashSaleService;
import com.tixrush.tixrush_backend.catalog.application.OrganiserSaleProductService;
import com.tixrush.tixrush_backend.catalog.application.SaleProductDraft;
import com.tixrush.tixrush_backend.inventory.application.InventoryService;
import com.tixrush.tixrush_backend.inventory.application.NewInventoryPool;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T030 end to end against MySQL ({@code tixrush_test_db}): the public flash-sale catalogue over HTTP (MockMvc, the
 * real security chain, no token), with a controllable {@link Clock} that replaces the application clock in this
 * context. Mirrors {@code PublicEventCatalogueIT}.
 *
 * <p>Data is created through the real services (organiser flash-sale, product and lifecycle services) while the clock
 * stands at {@link #SETUP}; then the clock is moved forward to the instant under test. A sold-out pool cannot be
 * produced yet (holds arrive in T031), so "sold" units are set on the pools with SQL in this test database only,
 * keeping {@code available + held + sold = total}.
 *
 * <p>Query counts come from Hibernate's statistics ({@code getPrepareStatementCount}: every JDBC statement Hibernate
 * prepares, native queries included), enabled for this test class only.
 */
@MySqlIntegrationTest
@AutoConfigureMockMvc
@Import(PublicFlashSaleCatalogueIT.ClockConfiguration.class)
@TestPropertySource(properties = {
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "logging.level.org.hibernate.engine.internal.StatisticalLoggingSessionEventListener=WARN"})
class PublicFlashSaleCatalogueIT {

    private static final String FLASH_SALES = "/api/v1/flash-sales";
    private static final Instant SETUP = Instant.parse("2030-01-01T00:00:00Z");
    /** "Now" for most tests: after the start of the main window, before its end. */
    private static final Instant NOW = Instant.parse("2030-02-01T00:00:00Z");
    private static final Instant OPEN_START = Instant.parse("2030-01-15T00:00:00Z");
    private static final Instant OPEN_END = Instant.parse("2030-02-15T00:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private OrganiserFlashSaleService flashSaleService;

    @Autowired
    private OrganiserSaleProductService productService;

    @Autowired
    private FlashSaleLifecycleService lifecycleService;

    @Autowired
    private InventoryService inventoryService;

    @Autowired
    private MutableClock clock;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private long organiserId;

    @BeforeEach
    void setUp() {
        databaseCleaner.clean();
        clock.set(SETUP);
        jdbcTemplate.update("""
                INSERT INTO users (email, password_hash, display_name, role, status, created_at, updated_at)
                VALUES ('organiser@example.com', '{bcrypt}x', 'Organiser', 'ORGANISER', 'ACTIVE',
                        '2029-12-01 00:00:00', '2029-12-01 00:00:00')""");
        organiserId = jdbcTemplate.queryForObject("SELECT id FROM users", Long.class);
    }

    // --- visibility -------------------------------------------------------------------------------------------------

    @Test
    void listAndDetailNeedNoTokenAndShowOnlyPublishedFlashSalesInTheList() throws Exception {
        long published = published("Published", OPEN_START, OPEN_END, 100, 20);
        long draft = flashSale("Draft", OPEN_START, OPEN_END);
        product(draft, "Hoodie", 10);
        long cancelled = published("Cancelled", OPEN_START, OPEN_END, 5);
        lifecycleService.cancel(organiserId, cancelled);
        clock.set(NOW);

        mockMvc.perform(get(FLASH_SALES))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[*].id").value(new ArrayList<>(List.of((int) published))))
                .andExpect(jsonPath("$.serverTime").value("2030-02-01T00:00:00Z"));
        mockMvc.perform(get(FLASH_SALES + "/" + published)).andExpect(status().isOk());
    }

    @Test
    void draftAndMissingDetailsAreIdentical404s() throws Exception {
        long draft = flashSale("Secret draft", OPEN_START, OPEN_END);
        product(draft, "Hoodie", 10);
        clock.set(NOW);

        String draftBody = mockMvc.perform(get(FLASH_SALES + "/" + draft).header("X-Correlation-Id", "same"))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String missingBody = mockMvc.perform(get(FLASH_SALES + "/" + (draft + 1000))
                        .header("X-Correlation-Id", "same"))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(draftBody).isEqualTo(missingBody).contains("Flash sale not found.").doesNotContain("Secret draft");
    }

    @Test
    void publishedDetailShowsProductsWithAvailabilityFromTheirPools() throws Exception {
        long flashSale = flashSale("Merch Drop", OPEN_START, OPEN_END);
        long hoodie = productFull(flashSale, "Hoodie", "Black, unisex", "4500.50", 100, 2);
        long cap = productFull(flashSale, "Cap", null, "1999.00", 20, 3);
        lifecycleService.publish(organiserId, flashSale);
        sell(hoodie, 30); // 70 left
        clock.set(Instant.parse("2030-02-01T00:00:00.654321Z"));

        mockMvc.perform(get(FLASH_SALES + "/" + flashSale))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(9))
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.saleStatus").value("ON_SALE"))
                .andExpect(jsonPath("$.serverTime").value("2030-02-01T00:00:00.654321Z"))
                .andExpect(jsonPath("$.products[*].id").value(new ArrayList<>(List.of((int) hoodie, (int) cap))))
                .andExpect(jsonPath("$.products[*].availableQuantity").value(new ArrayList<>(List.of(70, 20))))
                .andExpect(jsonPath("$.products[*].perUserLimit").value(new ArrayList<>(List.of(2, 3))))
                .andExpect(jsonPath("$.products[0].description").value("Black, unisex"))
                .andExpect(jsonPath("$.products[1].description").isEmpty())
                .andExpect(jsonPath("$.organiserId").doesNotExist())
                .andExpect(jsonPath("$.products[0].sellableQuantity").doesNotExist())
                .andExpect(content().string(containsString("\"price\":4500.50")))
                .andExpect(content().string(containsString("\"price\":1999.00")));
    }

    @Test
    void aCancelledFlashSaleIsVisibleByIdAsCancelledWithNothingAvailable() throws Exception {
        long flashSale = published("Cancelled drop", OPEN_START, OPEN_END, 100, 20);
        lifecycleService.cancel(organiserId, flashSale);
        clock.set(NOW);

        mockMvc.perform(get(FLASH_SALES + "/" + flashSale))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.saleStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.products.length()").value(2))
                .andExpect(jsonPath("$.products[*].availableQuantity").value(new ArrayList<>(List.of(0, 0))));
        // The pools themselves are CLOSED with their counters intact (T028); the catalogue never changes them.
        assertThat(jdbcTemplate.queryForList("SELECT CONCAT(available_quantity, ' ', status) FROM inventory_pools "
                + "ORDER BY id", String.class)).containsExactly("100 CLOSED", "20 CLOSED");
    }

    // --- derived status and filtering --------------------------------------------------------------------------------

    @Test
    void eachFilterReturnsExactlyTheFlashSalesWithThatDerivedStatusWithCorrectTotals() throws Exception {
        long upcoming = published("Upcoming", Instant.parse("2030-03-01T00:00:00Z"),
                Instant.parse("2030-03-10T00:00:00Z"), 10);
        long onSale = published("On sale", OPEN_START, OPEN_END, 10, 10);
        long partly = published("Partly sold out", OPEN_START, OPEN_END, 10, 10);
        long soldOut = published("Sold out", OPEN_START, OPEN_END, 10, 5);
        long ended = published("Ended", Instant.parse("2030-01-05T00:00:00Z"), Instant.parse("2030-01-20T00:00:00Z"),
                10);
        long endedSoldOut = published("Ended and sold out", Instant.parse("2030-01-05T00:00:00Z"),
                Instant.parse("2030-01-20T00:00:00Z"), 3);
        sellAll(firstProduct(partly));
        productsOf(soldOut).forEach(this::sellAll);
        productsOf(endedSoldOut).forEach(this::sellAll);
        long draft = flashSale("Draft", OPEN_START, OPEN_END);
        product(draft, "Hoodie", 1);
        long cancelled = published("Cancelled", OPEN_START, OPEN_END, 10);
        lifecycleService.cancel(organiserId, cancelled);
        clock.set(NOW);

        assertFilter(null, upcoming, onSale, partly, soldOut, ended, endedSoldOut);
        assertFilter("UPCOMING", upcoming);
        assertFilter("ON_SALE", onSale, partly);
        assertFilter("SOLD_OUT", soldOut);
        assertFilter("ENDED", ended, endedSoldOut);
        // The SQL filter and the Java derivation (SaleStatus.derive) agree for every published flash sale.
        for (long id : List.of(upcoming, onSale, partly, soldOut, ended, endedSoldOut)) {
            String derived = JsonPath.read(body(get(FLASH_SALES + "/" + id)), "$.saleStatus");
            List<Integer> inFilter = JsonPath.read(body(get(FLASH_SALES).param("status", derived).param("size", "100")),
                    "$.content[*].id");
            assertThat(inFilter).as("flash sale %d (%s)", id, derived).contains((int) id);
        }
        assertThat(JsonPath.<String>read(body(get(FLASH_SALES + "/" + partly)), "$.saleStatus")).isEqualTo("ON_SALE");
        assertThat(JsonPath.<String>read(body(get(FLASH_SALES + "/" + endedSoldOut)), "$.saleStatus"))
                .isEqualTo("ENDED");
    }

    @Test
    void boundariesAreHalfOpenAtMicrosecondPrecision() throws Exception {
        Instant start = Instant.parse("2030-01-15T00:00:00.000001Z");
        Instant end = Instant.parse("2030-02-15T00:00:00.000001Z");
        long flashSale = published("Boundaries", start, end, 10);

        for (Object[] row : new Object[][] {
                {start.minusNanos(1000), "UPCOMING"}, {start, "ON_SALE"}, {start.plusNanos(999), "ON_SALE"},
                {end.minusNanos(1000), "ON_SALE"}, {end, "ENDED"}, {end.plusSeconds(1), "ENDED"}}) {
            clock.set((Instant) row[0]);
            mockMvc.perform(get(FLASH_SALES + "/" + flashSale))
                    .andExpect(jsonPath("$.saleStatus").value(row[1]));
            mockMvc.perform(get(FLASH_SALES).param("status", (String) row[1]))
                    .andExpect(jsonPath("$.content[*].id").value(hasItem((int) flashSale)))
                    .andExpect(jsonPath("$.totalElements").value(1));
        }
    }

    @Test
    void unsupportedStatusValuesAreValidationErrors() throws Exception {
        for (String status : new String[] {"CANCELLED", "on_sale", "DRAFT", "PUBLISHED"}) {
            mockMvc.perform(get(FLASH_SALES).param("status", status))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[0].field").value("status"));
        }
    }

    // --- availability matching -----------------------------------------------------------------------------------------

    @Test
    void availabilityComesFromTheSaleProductPoolNotFromATicketCategoryPoolWithTheSameId() throws Exception {
        long flashSale = flashSale("Same ids", OPEN_START, OPEN_END);
        long hoodie = product(flashSale, "Hoodie", 10);
        lifecycleService.publish(organiserId, flashSale);
        sellAll(hoodie);
        // A TICKET_CATEGORY pool whose numeric source id equals the product id, with plenty of stock.
        inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, hoodie, 999));
        clock.set(NOW);

        mockMvc.perform(get(FLASH_SALES + "/" + flashSale))
                .andExpect(jsonPath("$.saleStatus").value("SOLD_OUT"))
                .andExpect(jsonPath("$.products[0].availableQuantity").value(0));
        mockMvc.perform(get(FLASH_SALES).param("status", "SOLD_OUT"))
                .andExpect(jsonPath("$.content[*].id").value(new ArrayList<>(List.of((int) flashSale))));
        mockMvc.perform(get(FLASH_SALES).param("status", "ON_SALE"))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void aMissingPoolIsReportedAsNothingAvailableNotAsTheSellableQuantity() throws Exception {
        long flashSale = flashSale("Missing pool", OPEN_START, OPEN_END);
        long hoodie = product(flashSale, "Hoodie", 10);
        long cap = product(flashSale, "Cap", 5);
        lifecycleService.publish(organiserId, flashSale);
        jdbcTemplate.update("DELETE FROM inventory_pools WHERE source_type = 'SALE_PRODUCT' AND source_id = ?",
                hoodie); // simulated inconsistency
        clock.set(NOW);

        mockMvc.perform(get(FLASH_SALES + "/" + flashSale))
                .andExpect(jsonPath("$.saleStatus").value("ON_SALE"))
                .andExpect(jsonPath("$.products[*].availableQuantity").value(new ArrayList<>(List.of(0, 5))));
        sellAll(cap);
        mockMvc.perform(get(FLASH_SALES + "/" + flashSale)).andExpect(jsonPath("$.saleStatus").value("SOLD_OUT"));
        mockMvc.perform(get(FLASH_SALES).param("status", "SOLD_OUT"))
                .andExpect(jsonPath("$.content[*].id").value(new ArrayList<>(List.of((int) flashSale))));
        mockMvc.perform(get(FLASH_SALES).param("status", "ON_SALE"))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void theCatalogueIsReadOnly() throws Exception {
        long flashSale = published("Read only", OPEN_START, OPEN_END, 10, 20);
        String before = poolSnapshot();
        clock.set(NOW);

        mockMvc.perform(get(FLASH_SALES)).andExpect(status().isOk());
        mockMvc.perform(get(FLASH_SALES).param("status", "ON_SALE")).andExpect(status().isOk());
        mockMvc.perform(get(FLASH_SALES + "/" + flashSale)).andExpect(status().isOk());

        assertThat(poolSnapshot()).isEqualTo(before);
    }

    // --- pagination ---------------------------------------------------------------------------------------------------

    @Test
    void paginationIsDoneByTheDatabaseInAscendingIdOrderWithFilteredTotals() throws Exception {
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add((int) published("On sale " + i, OPEN_START, OPEN_END, 10));
            published("Upcoming " + i, Instant.parse("2030-03-01T00:00:00Z"), Instant.parse("2030-03-10T00:00:00Z"),
                    10);
        }
        clock.set(NOW);

        mockMvc.perform(get(FLASH_SALES).param("status", "ON_SALE").param("size", "2"))
                .andExpect(jsonPath("$.content[*].id").value(new ArrayList<>(ids.subList(0, 2))))
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(3));
        mockMvc.perform(get(FLASH_SALES).param("status", "ON_SALE").param("size", "2").param("page", "1"))
                .andExpect(jsonPath("$.content[*].id").value(new ArrayList<>(ids.subList(2, 4))));
        mockMvc.perform(get(FLASH_SALES).param("status", "ON_SALE").param("size", "2").param("page", "2"))
                .andExpect(jsonPath("$.content[*].id").value(new ArrayList<>(ids.subList(4, 5))))
                .andExpect(jsonPath("$.page").value(2));
        mockMvc.perform(get(FLASH_SALES).param("status", "ON_SALE").param("size", "2").param("page", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(3));
        mockMvc.perform(get(FLASH_SALES).param("size", "3"))
                .andExpect(jsonPath("$.totalElements").value(10))
                .andExpect(jsonPath("$.totalPages").value(4));
        mockMvc.perform(get(FLASH_SALES).param("status", "SOLD_OUT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.totalPages").value(0));
        mockMvc.perform(get(FLASH_SALES).param("size", "101"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(get(FLASH_SALES).param("page", "-1"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    // --- query efficiency (no N+1) -------------------------------------------------------------------------------------

    @Test
    void aPageCostsTheSameFixedNumberOfStatementsWhateverTheNumberOfFlashSalesAndProducts() throws Exception {
        for (int i = 0; i < 2; i++) {
            published("Small " + i, OPEN_START, OPEN_END, 10, 10, 10);
        }
        clock.set(NOW);
        long smallPage = statementsFor(get(FLASH_SALES).param("size", "10"));
        long smallFiltered = statementsFor(get(FLASH_SALES).param("status", "ON_SALE").param("size", "10"));

        clock.set(SETUP);
        for (int i = 0; i < 18; i++) {
            published("Large " + i, OPEN_START, OPEN_END, 10, 10, 10);
        }
        clock.set(NOW);
        // 20 flash sales with 3 products each: a full first page of 10 (so the count query runs too), 30 products.
        long largePage = statementsFor(get(FLASH_SALES).param("size", "10"));
        long largeFiltered = statementsFor(get(FLASH_SALES).param("status", "ON_SALE").param("size", "10"));
        long detail = statementsFor(get(FLASH_SALES + "/" + jdbcTemplate.queryForObject(
                "SELECT MIN(id) FROM flash_sales", Long.class)));

        System.out.printf("T030 query counts: page of 2 flash sales=%d, filtered=%d; page of 10 of 20 flash sales "
                + "(30 products)=%d, filtered=%d; detail=%d%n", smallPage, smallFiltered, largePage, largeFiltered,
                detail);
        // Page query + count query + one products query + one pools query, independent of the page's contents.
        assertThat(largePage).isEqualTo(4);
        assertThat(largeFiltered).isEqualTo(4);
        assertThat(smallPage).isLessThanOrEqualTo(4);
        assertThat(smallFiltered).isLessThanOrEqualTo(4);
        assertThat(detail).isEqualTo(3); // flash sale + products + pools
    }

    // --- helpers --------------------------------------------------------------------------------------------------------

    private long statementsFor(RequestBuilder request) throws Exception {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        mockMvc.perform(request).andExpect(status().isOk());
        return statistics.getPrepareStatementCount();
    }

    private String poolSnapshot() {
        return jdbcTemplate.queryForList("SELECT CONCAT_WS(',', id, source_type, source_id, total_quantity, "
                + "available_quantity, held_quantity, sold_quantity, status, updated_at) FROM inventory_pools "
                + "ORDER BY id", String.class).toString();
    }

    private void assertFilter(String status, long... expected) throws Exception {
        var request = get(FLASH_SALES).param("size", "100");
        if (status != null) {
            request.param("status", status);
        }
        List<Integer> ids = new ArrayList<>();
        for (long id : expected) {
            ids.add((int) id);
        }
        mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].id").value(ids))
                .andExpect(jsonPath("$.totalElements").value(expected.length));
        if (status != null) {
            mockMvc.perform(request).andExpect(jsonPath("$.content[*].saleStatus").value(
                    org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is(status))));
        }
    }

    private String body(RequestBuilder request) throws Exception {
        MvcResult result = mockMvc.perform(request).andExpect(status().isOk()).andReturn();
        return result.getResponse().getContentAsString();
    }

    private long flashSale(String title, Instant saleStart, Instant saleEnd) {
        return flashSaleService.create(organiserId, new FlashSaleDraft(title, null, saleStart, saleEnd)).id();
    }

    private long product(long flashSale, String name, int quantity) {
        return productFull(flashSale, name, null, "999.00", quantity, 2);
    }

    private long productFull(long flashSale, String name, String description, String price, int quantity,
            int perUserLimit) {
        return productService.create(organiserId, flashSale, new SaleProductDraft(name, description,
                new BigDecimal(price), quantity, perUserLimit)).id();
    }

    /** A published flash sale with one product per quantity (named P0, P1, ...). */
    private long published(String title, Instant saleStart, Instant saleEnd, int... quantities) {
        long flashSale = flashSale(title, saleStart, saleEnd);
        for (int i = 0; i < quantities.length; i++) {
            product(flashSale, "P" + i, quantities[i]);
        }
        lifecycleService.publish(organiserId, flashSale);
        return flashSale;
    }

    private List<Long> productsOf(long flashSale) {
        return jdbcTemplate.queryForList("SELECT id FROM sale_products WHERE flash_sale_id = ? ORDER BY id", Long.class,
                flashSale);
    }

    private long firstProduct(long flashSale) {
        return productsOf(flashSale).get(0);
    }

    /** Test-database stand-in for confirmed sales (T031+): moves units from available to sold, keeping the invariant. */
    private void sell(long productId, int units) {
        assertThat(jdbcTemplate.update("""
                UPDATE inventory_pools SET available_quantity = available_quantity - ?, sold_quantity = sold_quantity + ?
                WHERE source_type = 'SALE_PRODUCT' AND source_id = ?""", units, units, productId)).isOne();
    }

    private void sellAll(long productId) {
        Map<String, Object> pool = jdbcTemplate.queryForMap("SELECT available_quantity FROM inventory_pools "
                + "WHERE source_type = 'SALE_PRODUCT' AND source_id = ?", productId);
        sell(productId, ((Number) pool.get("available_quantity")).intValue());
    }

    /** A clock the test can move; replaces the application's UTC clock in this test context only. */
    static final class MutableClock extends Clock {

        private volatile Instant instant = SETUP;

        void set(Instant now) {
            this.instant = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {

        @Bean
        @Primary
        MutableClock publicFlashSaleCatalogueTestClock() {
            return new MutableClock();
        }
    }
}
