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
 * T025 end to end against MySQL ({@code tixrush_test_db}): sale-product create/update/delete and the flash-sale
 * detail's {@code products}, with real registration, login and tokens, the real security chain, services, entities,
 * locks and constraints. Roles and non-DRAFT statuses are set with SQL in the test database.
 */
@MySqlIntegrationTest
@AutoConfigureMockMvc
class OrganiserSaleProductApiIT {

    private static final String PASSWORD = "test-only-Passw0rd!";
    private static final String FLASH_SALES = "/api/v1/organiser/flash-sales";
    private static final String SALE_BODY = """
            {"title":"%s","saleStartsAt":"2027-01-10T10:00:00Z","saleEndsAt":"2027-01-10T12:00:00Z"}""";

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
    private long aliceSale;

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
        aliceSale = createFlashSale(aliceToken, "Alice's merch drop");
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
        request.header(CorrelationIdFilter.HEADER, "products-it");
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mockMvc.perform(request);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String products(long flashSaleId) {
        return FLASH_SALES + "/" + flashSaleId + "/products";
    }

    private static String product(String name, String price, long quantity, long limit) {
        return "{\"name\":\"" + name + "\",\"price\":" + price + ",\"sellableQuantity\":" + quantity
                + ",\"perUserLimit\":" + limit + "}";
    }

    private long createFlashSale(String token, String title) throws Exception {
        MvcResult result = perform(json(post(FLASH_SALES), SALE_BODY.formatted(title)), token)
                .andExpect(status().isCreated()).andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private long createProduct(String token, long flashSaleId, String body) throws Exception {
        MvcResult result = perform(json(post(products(flashSaleId)), body), token)
                .andExpect(status().isCreated()).andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private List<Map<String, Object>> rows() {
        return jdbcTemplate.queryForList("""
                SELECT id, flash_sale_id, name, description, CAST(price AS CHAR) AS price, sellable_quantity,
                       per_user_limit,
                       DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f') AS created,
                       DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s.%f') AS updated
                FROM sale_products ORDER BY id""");
    }

    private Map<String, Object> row(long id) {
        return rows().stream().filter(r -> ((Number) r.get("id")).longValue() == id).findFirst().orElseThrow();
    }

    private String detail(String token, long flashSaleId) throws Exception {
        return perform(get(FLASH_SALES + "/" + flashSaleId), token).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private void setStatus(long flashSaleId, String status) {
        jdbcTemplate.update("UPDATE flash_sales SET status = ? WHERE id = ?", status, flashSaleId); // no API until T028
    }

    // --- create -------------------------------------------------------------------------------------------------------

    @Test
    void organiserCreatesAProductWithExactValuesPersistedForThatFlashSale() throws Exception {
        String response = perform(json(post(products(aliceSale)), """
                {"name":"  Tour Hoodie ","description":"Black, size M","price":999.99,"sellableQuantity":50,
                 "perUserLimit":2,"flashSaleId":999,"id":5}"""), aliceToken)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$.name").value("Tour Hoodie"))
                .andExpect(jsonPath("$.description").value("Black, size M"))
                .andExpect(jsonPath("$.sellableQuantity").value(50))
                .andExpect(jsonPath("$.perUserLimit").value(2))
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(response, "$.id")).longValue();

        assertThat(response).contains("\"price\":999.99");
        Map<String, Object> row = row(id);
        assertThat(((Number) row.get("flash_sale_id")).longValue()).isEqualTo(aliceSale);
        assertThat(row).containsEntry("name", "Tour Hoodie").containsEntry("description", "Black, size M")
                .containsEntry("price", "999.99");
        assertThat(((Number) row.get("sellable_quantity")).intValue()).isEqualTo(50);
        assertThat(((Number) row.get("per_user_limit")).intValue()).isEqualTo(2);
        assertThat(row.get("created")).isEqualTo(row.get("updated"));
    }

    // --- detail -------------------------------------------------------------------------------------------------------

    @Test
    void detailListsAllProductsOldestFirstWithExactPricesAndTheListHasNone() throws Exception {
        long hoodie = createProduct(aliceToken, aliceSale, product("Hoodie", "999.99", 50, 2));
        long cap = createProduct(aliceToken, aliceSale, product("Cap", "1500.5", 20, 1));
        long sticker = createProduct(aliceToken, aliceSale, product("Sticker", "0", 100, 5));

        String detail = detail(aliceToken, aliceSale);

        List<Number> ids = JsonPath.read(detail, "$.products[*].id");
        assertThat(ids).extracting(Number::longValue).containsExactly(hoodie, cap, sticker);
        assertThat(detail).contains("\"price\":999.99", "\"price\":1500.50", "\"price\":0.00");
        assertThat((Map<String, Object>) JsonPath.read(detail, "$.products[1]"))
                .containsOnlyKeys("id", "name", "description", "price", "sellableQuantity", "perUserLimit");
        perform(get(FLASH_SALES), aliceToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].products").doesNotExist());
    }

    @Test
    void multipleProductsWithTheSameNameAreAllowed() throws Exception {
        long first = createProduct(aliceToken, aliceSale, product("Tour Hoodie", "999.99", 50, 2));
        long second = createProduct(aliceToken, aliceSale, product("Tour Hoodie", "999.99", 30, 2));
        long third = createProduct(aliceToken, aliceSale, product("TOUR HOODIE", "1099.99", 10, 1));
        long renamed = createProduct(aliceToken, aliceSale, product("Cap", "1.00", 1, 1));

        perform(json(put(products(aliceSale) + "/" + renamed), product("Tour Hoodie", "1.00", 1, 1)), aliceToken)
                .andExpect(status().isOk());

        assertThat(rows()).extracting(r -> r.get("name"))
                .containsExactly("Tour Hoodie", "Tour Hoodie", "TOUR HOODIE", "Tour Hoodie");
        List<Number> ids = JsonPath.read(detail(aliceToken, aliceSale), "$.products[*].id");
        assertThat(ids).extracting(Number::longValue).containsExactly(first, second, third, renamed);
    }

    // --- update / delete ------------------------------------------------------------------------------------------------

    @Test
    void organiserUpdatesAProductAndTheValuesPersist() throws Exception {
        long id = createProduct(aliceToken, aliceSale,
                "{\"name\":\"Hoodie\",\"description\":\"Black\",\"price\":999.99,\"sellableQuantity\":50,"
                        + "\"perUserLimit\":2}");
        Map<String, Object> before = row(id);

        String response = perform(json(put(products(aliceSale) + "/" + id), product("Hoodie XL", "1249.50", 75, 3)),
                aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.name").value("Hoodie XL"))
                .andExpect(jsonPath("$.description").value(org.hamcrest.Matchers.nullValue()))
                .andReturn().getResponse().getContentAsString();

        assertThat(response).contains("\"price\":1249.50");
        Map<String, Object> after = row(id);
        assertThat(after).containsEntry("name", "Hoodie XL").containsEntry("price", "1249.50")
                .containsEntry("description", null) // PUT replaces: an omitted description is removed
                .containsEntry("created", before.get("created"));
        assertThat(((Number) after.get("sellable_quantity")).intValue()).isEqualTo(75);
        assertThat(((Number) after.get("per_user_limit")).intValue()).isEqualTo(3);
        assertThat(((Number) after.get("flash_sale_id")).longValue()).isEqualTo(aliceSale);
        assertThat((String) after.get("updated")).isGreaterThanOrEqualTo((String) before.get("updated"));
    }

    @Test
    void organiserDeletesAProductAndItDisappearsFromTheDetail() throws Exception {
        long hoodie = createProduct(aliceToken, aliceSale, product("Hoodie", "1.00", 1, 1));
        long cap = createProduct(aliceToken, aliceSale, product("Cap", "2.00", 1, 1));

        perform(delete(products(aliceSale) + "/" + hoodie), aliceToken).andExpect(status().isNoContent());

        assertThat(rows()).extracting(r -> ((Number) r.get("id")).longValue()).containsExactly(cap);
        List<Number> ids = JsonPath.read(detail(aliceToken, aliceSale), "$.products[*].id");
        assertThat(ids).extracting(Number::longValue).containsExactly(cap);
        perform(delete(products(aliceSale) + "/" + hoodie), aliceToken).andExpect(status().isNotFound());

        perform(delete(products(aliceSale) + "/" + cap), aliceToken).andExpect(status().isNoContent());
        perform(get(FLASH_SALES + "/" + aliceSale), aliceToken)
                .andExpect(jsonPath("$.products").isArray()).andExpect(jsonPath("$.products.length()").value(0));
    }

    // --- validation -----------------------------------------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "negative price        | A      | -1.00          | 1  | 1  | price",
        "three decimal places  | A      | 999.995        | 1  | 1  | price",
        "too large price       | A      | 10000000000.00 | 1  | 1  | price",
        "zero quantity         | A      | 1.00           | 0  | 1  | sellableQuantity",
        "negative quantity     | A      | 1.00           | -3 | 1  | sellableQuantity",
        "zero limit            | A      | 1.00           | 1  | 0  | perUserLimit",
        "negative limit        | A      | 1.00           | 1  | -2 | perUserLimit",
        "blank name            | '   '  | 1.00           | 1  | 1  | name",
    })
    void invalidValuesAre400AndNothingIsStored(String caseName, String name, String price, long quantity, long limit,
            String field) throws Exception {
        perform(json(post(products(aliceSale)), product(name, price, quantity, limit)), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value(field));
        assertThat(rows()).isEmpty();
    }

    @Test
    void overlongTextFractionalIntegersAndExtraDecimalsAreRejectedNotTruncatedOrRounded() throws Exception {
        perform(json(post(products(aliceSale)), product("n".repeat(101), "1.00", 1, 1)), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("name"));
        perform(json(post(products(aliceSale)), "{\"name\":\"A\",\"description\":\"" + "d".repeat(5001)
                + "\",\"price\":1,\"sellableQuantity\":1,\"perUserLimit\":1}"), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("description"));
        perform(json(post(products(aliceSale)), product("A", "10.005", 1, 1)), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("price"));
        for (String fractional : List.of(
                "{\"name\":\"A\",\"price\":1.00,\"sellableQuantity\":1.5,\"perUserLimit\":1}",
                "{\"name\":\"A\",\"price\":1.00,\"sellableQuantity\":1,\"perUserLimit\":2.0}")) {
            perform(json(post(products(aliceSale)), fractional), aliceToken)
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        assertThat(rows()).isEmpty();

        // A rejected update changes nothing either.
        long id = createProduct(aliceToken, aliceSale, product("Hoodie", "999.99", 50, 2));
        Map<String, Object> before = row(id);
        perform(json(put(products(aliceSale) + "/" + id), product("Hoodie", "-5", 0, 0)), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(3));
        perform(json(put(products(aliceSale) + "/" + id),
                "{\"name\":\"A\",\"price\":1.00,\"sellableQuantity\":1.5,\"perUserLimit\":1}"), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        assertThat(row(id)).isEqualTo(before);
    }

    @Test
    void largestValuesFitTheColumnsAndTrailingZerosAreExact() throws Exception {
        long id = createProduct(aliceToken, aliceSale, "{\"name\":\"" + "n".repeat(100) + "\",\"description\":\""
                + "d".repeat(5000) + "\",\"price\":9999999999.99,\"sellableQuantity\":2147483647,"
                + "\"perUserLimit\":2147483647}");
        long trailing = createProduct(aliceToken, aliceSale, product("Trailing", "10.500", 1, 1));

        assertThat(row(id)).containsEntry("price", "9999999999.99");
        assertThat((String) row(id).get("description")).hasSize(5000);
        assertThat(row(trailing)).containsEntry("price", "10.50");
        perform(json(post(products(aliceSale)), product("B", "1.00", 2147483648L, 1)), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("sellableQuantity"));
    }

    // --- ownership and scoping ----------------------------------------------------------------------------------------

    @Test
    void anotherOrganiserCannotTouchProductsOfAFlashSaleTheyDoNotOwn() throws Exception {
        long id = createProduct(aliceToken, aliceSale, product("Hoodie", "999.99", 50, 2));
        List<Map<String, Object>> before = rows();

        String createForeign = perform(json(post(products(aliceSale)), product("Bob's", "1.00", 1, 1)), bobToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String createMissing = perform(json(post(products(aliceSale + 1000)), product("X", "1.00", 1, 1)), bobToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(createForeign).isEqualTo(createMissing).contains("Flash sale not found.");

        String updateForeign = perform(json(put(products(aliceSale) + "/" + id), product("Hijack", "0", 1, 1)),
                bobToken).andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String deleteForeign = perform(delete(products(aliceSale) + "/" + id), bobToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String updateMissing = perform(json(put(products(aliceSale) + "/" + (id + 1000)), product("X", "0", 1, 1)),
                aliceToken).andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(updateForeign).isEqualTo(deleteForeign).isEqualTo(updateMissing)
                .contains("Sale product not found.").doesNotContain("Hoodie");
        perform(get(FLASH_SALES + "/" + aliceSale), bobToken).andExpect(status().isNotFound());

        assertThat(rows()).isEqualTo(before);
    }

    @Test
    void aProductCannotBeManipulatedThroughAnotherFlashSalesUrl() throws Exception {
        long otherOwnSale = createFlashSale(aliceToken, "Other own sale");
        long bobsSale = createFlashSale(bobToken, "Bob's");
        long alicesProduct = createProduct(aliceToken, aliceSale, product("Hoodie", "999.99", 50, 2));
        long bobsProduct = createProduct(bobToken, bobsSale, product("Bob cap", "100.00", 5, 1));
        List<Map<String, Object>> before = rows();

        // Own product, wrong (own) flash sale in the URL.
        perform(json(put(products(otherOwnSale) + "/" + alicesProduct), product("Moved", "1.00", 1, 1)), aliceToken)
                .andExpect(status().isNotFound());
        perform(delete(products(otherOwnSale) + "/" + alicesProduct), aliceToken).andExpect(status().isNotFound());
        // Bob's product through Alice's own flash-sale URL.
        String viaOwnSale = perform(json(put(products(aliceSale) + "/" + bobsProduct), product("Mine", "1", 1, 1)),
                aliceToken).andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String missing = perform(delete(products(aliceSale) + "/" + (bobsProduct + 1000)), aliceToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(viaOwnSale).isEqualTo(missing);
        perform(delete(products(aliceSale) + "/" + bobsProduct), aliceToken).andExpect(status().isNotFound());

        assertThat(rows()).isEqualTo(before);
    }

    // --- roles and authentication -------------------------------------------------------------------------------------

    @Test
    void customersAndAdminsGet403AndMissingOrInvalidTokens401() throws Exception {
        long id = createProduct(aliceToken, aliceSale, product("Hoodie", "999.99", 50, 2));
        List<Map<String, Object>> before = rows();

        for (String token : new String[] {customerToken, adminToken}) {
            perform(json(post(products(aliceSale)), product("X", "1.00", 1, 1)), token)
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            perform(json(put(products(aliceSale) + "/" + id), product("X", "1.00", 1, 1)), token)
                    .andExpect(status().isForbidden());
            perform(delete(products(aliceSale) + "/" + id), token).andExpect(status().isForbidden());
        }
        perform(json(post(products(aliceSale)), product("X", "1.00", 1, 1)), null)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        perform(delete(products(aliceSale) + "/" + id), aliceToken + "tampered")
                .andExpect(status().isUnauthorized());

        assertThat(rows()).isEqualTo(before);
    }

    // --- draft-only ---------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"PUBLISHED", "CANCELLED"})
    void productMutationsOnANonDraftFlashSaleAre409AndChangeNothing(String status) throws Exception {
        long id = createProduct(aliceToken, aliceSale, product("Hoodie", "999.99", 50, 2));
        setStatus(aliceSale, status);
        List<Map<String, Object>> before = rows();

        perform(json(post(products(aliceSale)), product("Cap", "1.00", 1, 1)), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"))
                .andExpect(jsonPath("$.detail").value("Only draft flash sales can be edited."));
        perform(json(put(products(aliceSale) + "/" + id), product("Changed", "1.00", 1, 1)), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        perform(delete(products(aliceSale) + "/" + id), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));

        assertThat(rows()).isEqualTo(before);
        perform(get(FLASH_SALES + "/" + aliceSale), aliceToken)
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.products[0].name").value("Hoodie"));
    }

    @Test
    void anotherOrganisersNonDraftFlashSaleIsStill404() throws Exception {
        setStatus(aliceSale, "PUBLISHED");

        perform(json(post(products(aliceSale)), product("X", "1.00", 1, 1)), bobToken)
                .andExpect(status().isNotFound());
    }
}
