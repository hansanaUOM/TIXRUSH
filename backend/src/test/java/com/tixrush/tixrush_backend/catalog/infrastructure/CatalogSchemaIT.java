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
import com.tixrush.tixrush_backend.catalog.domain.TicketCategory;
import com.tixrush.tixrush_backend.shared.config.TixrushProperties;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T021: the Flyway-created catalog schema in {@code tixrush_test_db}, Hibernate validation of the new entities against
 * it, and the configured platform currency (Q-02). Read-only: it inspects metadata and changes no rows.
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
    void flywayAppliedV3AfterTheUnchangedEarlierMigrations() {
        List<Map<String, Object>> history = jdbcTemplate.queryForList("""
                SELECT version, description, success FROM flyway_schema_history
                WHERE version IS NOT NULL ORDER BY installed_rank""");

        assertThat(history).extracting(row -> row.get("version")).startsWith("1", "2", "3");
        assertThat(history.get(2)).containsEntry("description", "create events and ticket categories");
        assertThat(history).allSatisfy(row -> assertThat(row.get("success")).isIn(true, 1));
        // Flyway validates the checksums of applied migrations at every startup (validateOnMigrate), so this context
        // starting at all proves V1 and V2 are unchanged.
    }

    @Test
    void hibernateValidatedTheNewEntitiesAgainstTheFlywaySchema() {
        // ddl-auto=validate: had any mapped column been missing or of an incompatible type, the context would not
        // have started. This asserts the setting really is validate and that both entities are part of the model.
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
        assertThat(entityManagerFactory.getMetamodel().getEntities())
                .<Class<?>>extracting(type -> type.getJavaType())
                .contains(Event.class, TicketCategory.class);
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
    void allPlannedCheckConstraintsExistAndAreEnforced() {
        List<Map<String, Object>> checks = jdbcTemplate.queryForList("""
                SELECT constraint_name, enforced FROM information_schema.table_constraints
                WHERE table_schema = DATABASE() AND constraint_type = 'CHECK'
                  AND table_name IN ('events', 'ticket_categories')""");

        assertThat(checks).extracting(row -> row.get("constraint_name")).containsExactlyInAnyOrder(
                "ck_events_title_not_blank", "ck_events_description_valid", "ck_events_venue_not_blank",
                "ck_events_sale_window", "ck_events_status", "ck_events_updated_not_before_created",
                "ck_ticket_categories_name_not_blank", "ck_ticket_categories_name_trimmed",
                "ck_ticket_categories_price_non_negative", "ck_ticket_categories_quantity_positive",
                "ck_ticket_categories_limit_positive", "ck_ticket_categories_updated_not_before_created");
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

    private String columnCollation(String table, String column) {
        return jdbcTemplate.queryForObject("""
                SELECT collation_name FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = ? AND column_name = ?""", String.class, table, column);
    }
}
