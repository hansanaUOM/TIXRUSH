package com.tixrush.tixrush_backend.inventory.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManagerFactory;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tixrush.tixrush_backend.inventory.domain.InventoryPool;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T026: the Flyway-created {@code inventory_pools} table in {@code tixrush_test_db} (V5), applied after the unchanged
 * V1–V4, and Hibernate validation of {@link InventoryPool} against it. Read-only: it inspects metadata and changes no
 * rows.
 */
@MySqlIntegrationTest
class InventorySchemaIT {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private Environment environment;

    @Test
    void flywayAppliedV5AfterTheUnchangedEarlierMigrations() {
        List<Map<String, Object>> history = jdbcTemplate.queryForList("""
                SELECT version, description, success FROM flyway_schema_history
                WHERE version IS NOT NULL ORDER BY installed_rank""");

        assertThat(history).extracting(row -> row.get("version")).startsWith("1", "2", "3", "4", "5");
        assertThat(history.get(4)).containsEntry("description", "create inventory pools");
        assertThat(history).allSatisfy(row -> assertThat(row.get("success")).isIn(true, 1));
        // Flyway validates the checksums of applied migrations at every startup (validateOnMigrate), so this context
        // starting at all proves V1-V4 are unchanged.
    }

    @Test
    void hibernateValidatedTheInventoryPoolEntityAgainstTheFlywaySchema() {
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
        assertThat(entityManagerFactory.getMetamodel().getEntities())
                .<Class<?>>extracting(type -> type.getJavaType())
                .contains(InventoryPool.class);
    }

    @Test
    void columnsHaveTheExpectedTypesNullabilityAndCollations() {
        assertThat(jdbcTemplate.queryForList("""
                SELECT CONCAT_WS(' ', column_name, column_type, is_nullable, collation_name)
                FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'inventory_pools'
                ORDER BY ordinal_position""", String.class))
                .containsExactly(
                        "id bigint NO",
                        "source_type varchar(20) NO ascii_bin",
                        "source_id bigint NO",
                        "total_quantity int NO",
                        "available_quantity int NO",
                        "held_quantity int NO",
                        "sold_quantity int NO",
                        "status varchar(20) NO ascii_bin",
                        "created_at datetime(6) NO",
                        "updated_at datetime(6) NO");
        // Same types as the catalogue columns the pools are provisioned from and refer to.
        assertThat(columnType("ticket_categories", "sellable_quantity")).isEqualTo("int");
        assertThat(columnType("sale_products", "sellable_quantity")).isEqualTo("int");
        assertThat(columnType("ticket_categories", "id")).isEqualTo("bigint");
        assertThat(columnType("sale_products", "id")).isEqualTo("bigint");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT engine FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name = 'inventory_pools'""", String.class))
                .isEqualTo("InnoDB");
    }

    @Test
    void theOnlyIndexesAreThePrimaryKeyAndTheUniqueSourceKey() {
        assertThat(jdbcTemplate.queryForList("""
                SELECT CONCAT(index_name, ' ', non_unique, ' ', GROUP_CONCAT(column_name ORDER BY seq_in_index))
                FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'inventory_pools'
                GROUP BY index_name, non_unique ORDER BY index_name""", String.class))
                .containsExactly("PRIMARY 0 id", "uk_inventory_pools_source 0 source_type,source_id");
    }

    @Test
    void thePolymorphicSourceHasNoForeignKey() {
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.referential_constraints
                WHERE constraint_schema = DATABASE()
                  AND (table_name = 'inventory_pools' OR referenced_table_name = 'inventory_pools')""", Long.class))
                .isZero();
    }

    @Test
    void allCheckConstraintsExistAndAreEnforced() {
        List<Map<String, Object>> checks = jdbcTemplate.queryForList("""
                SELECT constraint_name, enforced FROM information_schema.table_constraints
                WHERE table_schema = DATABASE() AND table_name = 'inventory_pools' AND constraint_type = 'CHECK'""");

        assertThat(checks).extracting(row -> row.get("constraint_name")).containsExactlyInAnyOrder(
                "ck_inventory_pools_source_type", "ck_inventory_pools_source_id_positive",
                "ck_inventory_pools_total_non_negative", "ck_inventory_pools_available_non_negative",
                "ck_inventory_pools_held_non_negative", "ck_inventory_pools_sold_non_negative",
                "ck_inventory_pools_quantities_balance", "ck_inventory_pools_status",
                "ck_inventory_pools_updated_not_before_created");
        assertThat(checks).allSatisfy(row -> assertThat(row.get("enforced")).isEqualTo("YES"));

        assertThat(checkClause("ck_inventory_pools_quantities_balance"))
                .contains("available_quantity", "held_quantity", "sold_quantity", "total_quantity");
    }

    private String columnType(String table, String column) {
        return jdbcTemplate.queryForObject("""
                SELECT column_type FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = ? AND column_name = ?""", String.class, table, column);
    }

    private String checkClause(String constraint) {
        return jdbcTemplate.queryForObject("""
                SELECT check_clause FROM information_schema.check_constraints
                WHERE constraint_schema = DATABASE() AND constraint_name = ?""", String.class, constraint);
    }
}
