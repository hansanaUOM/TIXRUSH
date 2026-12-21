package com.tixrush.tixrush_backend.catalog.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManagerFactory;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.domain.FlashSale;
import com.tixrush.tixrush_backend.catalog.domain.SaleProduct;
import com.tixrush.tixrush_backend.catalog.domain.TicketCategory;
import com.tixrush.tixrush_backend.shared.config.TixrushProperties;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T021/T024: the Flyway-created catalog schema in {@code tixrush_test_db} (V3 events/ticket categories, V4 flash
 * sales/sale products), Hibernate validation of the catalog entities against it, and the configured platform currency
 * (Q-02). Read-only: it inspects metadata and changes no rows.
 */
@MySqlIntegrationTest
class CatalogSchemaIT {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private Environment environment;

    @Autowired
    private TixrushProperties tixrushProperties;

    @Test
    void flywayAppliedV3AndV4AfterTheUnchangedEarlierMigrations() {
        List<Map<String, Object>> history = jdbcTemplate.queryForList("""
                SELECT version, description, success FROM flyway_schema_history
                WHERE version IS NOT NULL ORDER BY installed_rank""");

        assertThat(history).extracting(row -> row.get("version")).startsWith("1", "2", "3", "4");
        assertThat(history.get(2)).containsEntry("description", "create events and ticket categories");
        assertThat(history.get(3)).containsEntry("description", "create flash sales and sale products");
        assertThat(history).allSatisfy(row -> assertThat(row.get("success")).isIn(true, 1));
        // Flyway validates the checksums of applied migrations at every startup (validateOnMigrate), so this context
        // starting at all proves V1, V2 and V3 are unchanged.
    }

    @Test
    void hibernateValidatedTheNewEntitiesAgainstTheFlywaySchema() {
        // ddl-auto=validate: had any mapped column been missing or of an incompatible type, the context would not
        // have started. This asserts the setting really is validate and that both entities are part of the model.
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
        assertThat(entityManagerFactory.getMetamodel().getEntities())
                .<Class<?>>extracting(type -> type.getJavaType())
                .contains(Event.class, TicketCategory.class, FlashSale.class, SaleProduct.class);
    }

    @Test
    void tablesHaveTheExpectedKeysAndIndexes() {
        assertThat(indexColumns("events", "idx_events_organiser_id")).containsExactly("organiser_id");
        assertThat(indexColumns("ticket_categories", "uk_ticket_categories_event_name"))
                .containsExactly("event_id", "name");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT MAX(non_unique) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'ticket_categories'
                  AND index_name = 'uk_ticket_categories_event_name'""", Integer.class)).isZero();

        assertThat(jdbcTemplate.queryForList("""
                SELECT CONCAT(table_name, '.', constraint_name, ' -> ', referenced_table_name)
                FROM information_schema.referential_constraints
                WHERE constraint_schema = DATABASE() AND table_name IN ('events', 'ticket_categories')
                ORDER BY 1""", String.class))
                .containsExactly("events.fk_events_organiser -> users",
                        "ticket_categories.fk_ticket_categories_event -> events");
    }

    @Test
    void flashSaleTablesHaveTheExpectedKeysAndIndexesWithoutCascadesOrUniqueProductNames() {
        assertThat(indexColumns("flash_sales", "idx_flash_sales_organiser_id")).containsExactly("organiser_id");
        assertThat(indexColumns("sale_products", "idx_sale_products_flash_sale_id")).containsExactly("flash_sale_id");

        assertThat(jdbcTemplate.queryForList("""
                SELECT CONCAT(table_name, '.', constraint_name, ' -> ', referenced_table_name, ' ', delete_rule, '/',
                              update_rule)
                FROM information_schema.referential_constraints
                WHERE constraint_schema = DATABASE() AND table_name IN ('flash_sales', 'sale_products')
                ORDER BY 1""", String.class))
                .containsExactly("flash_sales.fk_flash_sales_organiser -> users NO ACTION/NO ACTION",
                        "sale_products.fk_sale_products_flash_sale -> flash_sales NO ACTION/NO ACTION");

        // T024 decision: product names are not unique within a flash sale, so the only unique index is the primary key.
        assertThat(jdbcTemplate.queryForList("""
                SELECT DISTINCT CONCAT(table_name, '.', index_name) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name IN ('flash_sales', 'sale_products') AND non_unique = 0
                ORDER BY 1""", String.class))
                .containsExactly("flash_sales.PRIMARY", "sale_products.PRIMARY");
    }

    @Test
    void allPlannedCheckConstraintsExistAndAreEnforced() {
        List<Map<String, Object>> checks = jdbcTemplate.queryForList("""
                SELECT constraint_name, enforced FROM information_schema.table_constraints
                WHERE table_schema = DATABASE() AND constraint_type = 'CHECK'
                  AND table_name IN ('events', 'ticket_categories', 'flash_sales', 'sale_products')""");

        assertThat(checks).extracting(row -> row.get("constraint_name")).containsExactlyInAnyOrder(
                "ck_events_title_not_blank", "ck_events_description_valid", "ck_events_venue_not_blank",
                "ck_events_sale_window", "ck_events_status", "ck_events_updated_not_before_created",
                "ck_ticket_categories_name_not_blank", "ck_ticket_categories_name_trimmed",
                "ck_ticket_categories_price_non_negative", "ck_ticket_categories_quantity_positive",
                "ck_ticket_categories_limit_positive", "ck_ticket_categories_updated_not_before_created",
                "ck_flash_sales_title_not_blank", "ck_flash_sales_description_valid", "ck_flash_sales_sale_window",
                "ck_flash_sales_status", "ck_flash_sales_updated_not_before_created",
                "ck_sale_products_name_not_blank", "ck_sale_products_name_trimmed",
                "ck_sale_products_description_valid", "ck_sale_products_price_non_negative",
                "ck_sale_products_quantity_positive", "ck_sale_products_limit_positive",
                "ck_sale_products_updated_not_before_created");
        assertThat(checks).allSatisfy(row -> assertThat(row.get("enforced")).isEqualTo("YES"));
    }

    @Test
    void columnsHaveTheExpectedTypesAndCollations() {
        assertThat(columnType("ticket_categories", "price")).isEqualTo("decimal(12,2)");
        assertThat(columnType("events", "sale_starts_at")).isEqualTo("datetime(6)");
        assertThat(columnType("events", "description")).isEqualTo("text");
        assertThat(columnCollation("ticket_categories", "name")).isEqualTo("utf8mb4_0900_as_ci");
        assertThat(columnCollation("events", "status")).isEqualTo("ascii_bin");
    }

    @Test
    void flashSaleColumnsUseTheSameTypesAsTheEventAndTicketCategoryColumns() {
        for (String column : List.of("id", "organiser_id", "title", "description", "sale_starts_at", "sale_ends_at",
                "status", "created_at", "updated_at")) {
            assertThat(columnDefinition("flash_sales", column)).as(column)
                    .isEqualTo(columnDefinition("events", column));
        }
        assertThat(columnDefinition("sale_products", "flash_sale_id"))
                .isEqualTo(columnDefinition("ticket_categories", "event_id"));
        for (String column : List.of("id", "name", "price", "sellable_quantity", "per_user_limit", "created_at",
                "updated_at")) {
            assertThat(columnDefinition("sale_products", column)).as(column)
                    .isEqualTo(columnDefinition("ticket_categories", column));
        }
        assertThat(columnDefinition("sale_products", "description"))
                .isEqualTo(columnDefinition("events", "description"));

        assertThat(columnType("sale_products", "price")).isEqualTo("decimal(12,2)");
        assertThat(columnType("flash_sales", "sale_ends_at")).isEqualTo("datetime(6)");
        assertThat(columnCollation("flash_sales", "status")).isEqualTo("ascii_bin");
        assertThat(columnCollation("sale_products", "name")).isEqualTo("utf8mb4_0900_as_ci");
    }

    @Test
    void platformCurrencyIsLkr() {
        assertThat(tixrushProperties.currency().getCurrencyCode()).isEqualTo("LKR");
    }

    private List<String> indexColumns(String table, String index) {
        return jdbcTemplate.queryForList("""
                SELECT column_name FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = ? AND index_name = ?
                ORDER BY seq_in_index""", String.class, table, index);
    }

    private String columnType(String table, String column) {
        return jdbcTemplate.queryForObject("""
                SELECT column_type FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = ? AND column_name = ?""", String.class, table, column);
    }

    /** Type, nullability, character set and collation of a column. */
    private String columnDefinition(String table, String column) {
        return jdbcTemplate.queryForObject("""
                SELECT CONCAT_WS(' ', column_type, is_nullable, character_set_name, collation_name)
                FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = ? AND column_name = ?""", String.class, table, column);
    }

    private String columnCollation(String table, String column) {
        return jdbcTemplate.queryForObject("""
                SELECT collation_name FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = ? AND column_name = ?""", String.class, table, column);
    }
}
