package com.tixrush.tixrush_backend.catalog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
 * T025 end to end against MySQL ({@code tixrush_test_db}): organiser flash-sale create/list/get/update/delete with real
 * registration, login and tokens, the real security chain, services, entities, locks and constraints. Roles are set
 * with SQL in the test database before login; non-DRAFT statuses are set with SQL (no publish API until T028).
 */
@MySqlIntegrationTest
@AutoConfigureMockMvc
class OrganiserFlashSaleApiIT {

    private static final String PASSWORD = "test-only-Passw0rd!";
    private static final String FLASH_SALES = "/api/v1/organiser/flash-sales";
    private static final String BODY = """
            {"title":"%s","description":"Limited tour merchandise","saleStartsAt":"2027-01-10T10:00:00Z",
             "saleEndsAt":"2027-01-10T12:00:00Z"}""";
    private static final String PRODUCT = """
            {"name":"Tour Hoodie","price":999.99,"sellableQuantity":50,"perUserLimit":2}""";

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
    private String adminToken;

    @BeforeEach
    void createAccounts() throws Exception {
        databaseCleaner.clean();
        aliceId = register("alice@example.com");
        long bobId = register("bob@example.com");
        register("carol@example.com");
        long adminId = register("admin@example.com");
        jdbcTemplate.update("UPDATE users SET role = 'ORGANISER' WHERE id IN (?, ?)", aliceId, bobId);
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", adminId);
        aliceToken = token("alice@example.com");
        bobToken = token("bob@example.com");
        customerToken = token("carol@example.com");
        adminToken = token("admin@example.com");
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
        request.header(CorrelationIdFilter.HEADER, "flash-sales-it");
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mockMvc.perform(request);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private long create(String token, String title) throws Exception {
        MvcResult result = perform(json(post(FLASH_SALES), BODY.formatted(title)), token)
                .andExpect(status().isCreated()).andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private long addProduct(String token, long flashSaleId) throws Exception {
        MvcResult result = perform(json(post(FLASH_SALES + "/" + flashSaleId + "/products"), PRODUCT), token)
                .andExpect(status().isCreated()).andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private Map<String, Object> row(long id) {
        return jdbcTemplate.queryForMap("""
                SELECT organiser_id, title, description, status,
                       DATE_FORMAT(sale_starts_at, '%Y-%m-%d %H:%i:%s.%f') AS sale_start,
                       DATE_FORMAT(sale_ends_at, '%Y-%m-%d %H:%i:%s.%f') AS sale_end,
                       DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f') AS created,
                       DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s.%f') AS updated
                FROM flash_sales WHERE id = ?""", id);
    }

    private long count(String table) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    private void setStatus(long id, String status) {
        jdbcTemplate.update("UPDATE flash_sales SET status = ? WHERE id = ?", status, id); // no publish API until T028
    }

    // --- create -------------------------------------------------------------------------------------------------------

    @Test
    void organiserCreatesADraftFlashSaleOwnedByThemselves() throws Exception {
        MvcResult result = perform(json(post(FLASH_SALES), BODY.formatted("Merch Drop")), aliceToken)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.length()").value(8))
                .andExpect(jsonPath("$.title").value("Merch Drop"))
                .andExpect(jsonPath("$.description").value("Limited tour merchandise"))
                .andExpect(jsonPath("$.saleStartsAt").value("2027-01-10T10:00:00Z"))
                .andExpect(jsonPath("$.saleEndsAt").value("2027-01-10T12:00:00Z"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.organiserId").doesNotExist())
                .andReturn();
        long id = ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();

        assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isEqualTo(FLASH_SALES + "/" + id);
        Map<String, Object> row = row(id);
        assertThat(((Number) row.get("organiser_id")).longValue()).isEqualTo(aliceId);
        assertThat(row).containsEntry("status", "DRAFT")
                .containsEntry("title", "Merch Drop")
                .containsEntry("sale_start", "2027-01-10 10:00:00.000000")
                .containsEntry("sale_end", "2027-01-10 12:00:00.000000");
        assertThat(row.get("created")).isEqualTo(row.get("updated"));

        perform(get(result.getResponse().getHeader(HttpHeaders.LOCATION)), aliceToken)
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
    }

    @Test
    void clientCannotChooseOrganiserOrStatusAndTimesAreStoredInUtc() throws Exception {
        long bobId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = 'bob@example.com'", Long.class);
        String body = BODY.formatted("Sneaky").replace("{",
                        "{\"organiserId\":" + bobId + ",\"status\":\"PUBLISHED\",")
                .replace("2027-01-10T10:00:00Z", "2027-01-10T15:30:00.123456789+05:30");

        long id = ((Number) JsonPath.read(perform(json(post(FLASH_SALES), body), aliceToken)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.saleStartsAt").value("2027-01-10T10:00:00.123456Z"))
                .andReturn().getResponse().getContentAsString(), "$.id")).longValue();

        assertThat(((Number) row(id).get("organiser_id")).longValue()).isEqualTo(aliceId);
        assertThat(row(id)).containsEntry("status", "DRAFT")
                .containsEntry("sale_start", "2027-01-10 10:00:00.123456");
    }

    @Test
    void invalidSaleWindowIs400InvalidSaleConfigurationAndNothingIsStored() throws Exception {
        String endBeforeStart = BODY.formatted("Bad").replace("2027-01-10T12:00:00Z", "2027-01-10T09:00:00Z");
        String endEqualsStart = BODY.formatted("Bad").replace("2027-01-10T12:00:00Z", "2027-01-10T15:30:00+05:30");

        for (String body : List.of(endBeforeStart, endEqualsStart)) {
            perform(json(post(FLASH_SALES), body), aliceToken)
                    .andExpect(status().isBadRequest())
                    .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE))
                    .andExpect(jsonPath("$.code").value("INVALID_SALE_CONFIGURATION"))
                    .andExpect(jsonPath("$.detail").value(
                            "The sale must end after it starts (saleEndsAt after saleStartsAt)."))
                    .andExpect(jsonPath("$.correlationId").value("flash-sales-it"));
        }
        assertThat(count("flash_sales")).isZero();
    }

    @Test
    void invalidFieldsAreRejectedPerFieldAndNothingIsStored() throws Exception {
        perform(json(post(FLASH_SALES), "{\"title\":\" \",\"description\":\"" + "d".repeat(5001)
                + "\",\"saleStartsAt\":\"2027-01-10T10:00:00\",\"saleEndsAt\":1799999999}"), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field").value(org.hamcrest.Matchers.containsInAnyOrder(
                        "description", "saleEndsAt", "saleStartsAt", "title")));
        perform(json(post(FLASH_SALES), BODY.formatted("t".repeat(201))), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("title"));
        perform(json(post(FLASH_SALES), "not json"), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        assertThat(count("flash_sales")).isZero();

        // Limits that fit the columns are accepted and stored exactly.
        long id = create(aliceToken, "t".repeat(200));
        assertThat((String) row(id).get("title")).hasSize(200);
    }

    // --- list ---------------------------------------------------------------------------------------------------------

    @Test
    void listShowsOnlyTheCallersFlashSalesOldestFirstPaginatedByTheDatabase() throws Exception {
        for (int i = 1; i <= 5; i++) {
            create(aliceToken, "Sale " + i);
            if (i == 2) {
                create(bobToken, "Bob's sale");
            }
        }

        List<String> titles = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            MvcResult result = perform(get(FLASH_SALES).param("page", "" + page).param("size", "2"), aliceToken)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.page").value(page))
                    .andExpect(jsonPath("$.size").value(2))
                    .andExpect(jsonPath("$.totalElements").value(5))
                    .andExpect(jsonPath("$.totalPages").value(3))
                    .andExpect(jsonPath("$.content[0].products").doesNotExist())
                    .andReturn();
            titles.addAll(JsonPath.read(result.getResponse().getContentAsString(), "$.content[*].title"));
        }
        assertThat(titles).containsExactly("Sale 1", "Sale 2", "Sale 3", "Sale 4", "Sale 5");

        perform(get(FLASH_SALES), aliceToken).andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.content.length()").value(5));
        perform(get(FLASH_SALES), bobToken).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].title").value("Bob's sale"));
        perform(get(FLASH_SALES).param("size", "101"), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("size"));
        perform(get(FLASH_SALES).param("page", "-1"), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("page"));
    }

    // --- get ----------------------------------------------------------------------------------------------------------

    @Test
    void detailHasAnEmptyProductArrayAndHidesOtherOrganisersSalesExactlyLikeMissingOnes() throws Exception {
        long alices = create(aliceToken, "Mine");
        long bobs = create(bobToken, "Bob's");

        perform(get(FLASH_SALES + "/" + alices), aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(9))
                .andExpect(jsonPath("$.id").value(alices))
                .andExpect(jsonPath("$.title").value("Mine"))
                .andExpect(jsonPath("$.products").isArray())
                .andExpect(jsonPath("$.products.length()").value(0));

        String foreign = perform(get(FLASH_SALES + "/" + bobs), aliceToken)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Flash sale not found."))
                .andReturn().getResponse().getContentAsString();
        String absent = perform(get(FLASH_SALES + "/" + (bobs + 1000)), aliceToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(foreign).isEqualTo(absent).doesNotContain("Bob's");
    }

    // --- update -------------------------------------------------------------------------------------------------------

    @Test
    void organiserUpdatesOwnDraftAndTheChangePersists() throws Exception {
        long id = create(aliceToken, "Old title");
        Map<String, Object> before = row(id);
        String body = """
                {"title":"  New title ","organiserId":999,"status":"PUBLISHED",
                 "saleStartsAt":"2027-02-01T08:00:00Z","saleEndsAt":"2027-02-01T20:00:00Z"}""";

        perform(json(put(FLASH_SALES + "/" + id), body), aliceToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.title").value("New title"))
                .andExpect(jsonPath("$.description").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.products").doesNotExist());

        Map<String, Object> after = row(id);
        assertThat(after).containsEntry("title", "New title")
                .containsEntry("description", null) // PUT replaces: an omitted description is removed
                .containsEntry("status", "DRAFT")
                .containsEntry("sale_start", "2027-02-01 08:00:00.000000")
                .containsEntry("sale_end", "2027-02-01 20:00:00.000000")
                .containsEntry("created", before.get("created"));
        assertThat(((Number) after.get("organiser_id")).longValue()).isEqualTo(aliceId);
        assertThat((String) after.get("updated")).isGreaterThanOrEqualTo((String) before.get("updated"));
    }

    @Test
    void rejectedUpdatesChangeNothing() throws Exception {
        long id = create(aliceToken, "Valid");
        Map<String, Object> before = row(id);

        perform(json(put(FLASH_SALES + "/" + id), BODY.formatted("Invalid")
                        .replace("2027-01-10T12:00:00Z", "2027-01-01T10:00:00Z")), aliceToken)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SALE_CONFIGURATION"));
        perform(json(put(FLASH_SALES + "/" + id), "{}"), aliceToken)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.length()").value(3));

        assertThat(row(id)).isEqualTo(before);
    }

    // --- delete -------------------------------------------------------------------------------------------------------

    @Test
    void organiserDeletesOwnDraftTogetherWithItsProducts() throws Exception {
        long doomed = create(aliceToken, "Doomed");
        long kept = create(aliceToken, "Kept");
        addProduct(aliceToken, doomed);
        addProduct(aliceToken, doomed);
        long keptProduct = addProduct(aliceToken, kept);

        String body = perform(delete(FLASH_SALES + "/" + doomed), aliceToken)
                .andExpect(status().isNoContent()).andReturn().getResponse().getContentAsString();

        assertThat(body).isEmpty();
        assertThat(jdbcTemplate.queryForList("SELECT id FROM flash_sales", Long.class)).containsExactly(kept);
        assertThat(jdbcTemplate.queryForList("SELECT id FROM sale_products", Long.class)).containsExactly(keptProduct);
        perform(get(FLASH_SALES + "/" + doomed), aliceToken).andExpect(status().isNotFound());
        perform(delete(FLASH_SALES + "/" + doomed), aliceToken).andExpect(status().isNotFound());
    }

    // --- ownership, draft-only, roles ---------------------------------------------------------------------------------

    @Test
    void anotherOrganisersFlashSaleIs404OnUpdateAndDeleteLikeAMissingOneAndChangesNothing() throws Exception {
        long bobs = create(bobToken, "Bob's");
        addProduct(bobToken, bobs);
        Map<String, Object> before = row(bobs);

        String updateForeign = perform(json(put(FLASH_SALES + "/" + bobs), BODY.formatted("Hijacked")), aliceToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String deleteForeign = perform(delete(FLASH_SALES + "/" + bobs), aliceToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        String deleteMissing = perform(delete(FLASH_SALES + "/" + (bobs + 1000)), aliceToken)
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(updateForeign).isEqualTo(deleteForeign).isEqualTo(deleteMissing)
                .contains("Flash sale not found.");

        // Even when Bob's flash sale is not a draft: 404, never 409 (existence is not revealed).
        setStatus(bobs, "PUBLISHED");
        perform(delete(FLASH_SALES + "/" + bobs), aliceToken).andExpect(status().isNotFound());
        setStatus(bobs, "DRAFT");

        assertThat(row(bobs)).isEqualTo(before);
        assertThat(count("sale_products")).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUBLISHED", "CANCELLED"})
    void ownNonDraftFlashSaleCannotBeUpdatedOrDeleted(String status) throws Exception {
        long id = create(aliceToken, "Locked");
        addProduct(aliceToken, id);
        setStatus(id, status);
        Map<String, Object> before = row(id);

        perform(json(put(FLASH_SALES + "/" + id), BODY.formatted("Changed")), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"))
                .andExpect(jsonPath("$.detail").value("Only draft flash sales can be edited."));
        perform(delete(FLASH_SALES + "/" + id), aliceToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));

        assertThat(row(id)).isEqualTo(before);
        assertThat(count("sale_products")).isOne();
        perform(get(FLASH_SALES + "/" + id), aliceToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.products.length()").value(1));
    }

    @Test
    void customersAndAdminsGet403AndMissingOrInvalidTokens401() throws Exception {
        long id = create(aliceToken, "Mine");
        Map<String, Object> before = row(id);

        for (String token : new String[] {customerToken, adminToken}) {
            perform(get(FLASH_SALES), token)
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            perform(get(FLASH_SALES + "/" + id), token).andExpect(status().isForbidden());
            perform(json(post(FLASH_SALES), BODY.formatted("X")), token).andExpect(status().isForbidden());
            perform(json(put(FLASH_SALES + "/" + id), BODY.formatted("X")), token).andExpect(status().isForbidden());
            perform(delete(FLASH_SALES + "/" + id), token).andExpect(status().isForbidden());
        }
        perform(get(FLASH_SALES), null)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        perform(delete(FLASH_SALES + "/" + id), "not-a-jwt")
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        perform(json(put(FLASH_SALES + "/" + id), BODY.formatted("X")), aliceToken + "tampered")
                .andExpect(status().isUnauthorized());

        assertThat(row(id)).isEqualTo(before);
        assertThat(count("flash_sales")).isOne();
    }
}
