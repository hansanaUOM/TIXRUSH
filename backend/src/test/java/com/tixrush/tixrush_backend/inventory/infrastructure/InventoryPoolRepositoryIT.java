package com.tixrush.tixrush_backend.inventory.infrastructure;

import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.ER_CHECK_CONSTRAINT_VIOLATED;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.ER_DUP_ENTRY;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertMySqlError;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertRejected;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertRejectedByCheck;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tixrush.tixrush_backend.inventory.domain.InventoryPool;
import com.tixrush.tixrush_backend.inventory.domain.InventoryPoolStatus;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T026: the {@code inventory_pools} table (Flyway V5) and {@link InventoryPoolRepository} against real MySQL 8.4
 * ({@code tixrush_test_db}).
 *
 * <p>The core evidence of T026's acceptance criterion: a valid pool is created, then plain {@code UPDATE} statements
 * sent through {@link JdbcTemplate} (bypassing Java entirely, as a buggy or malicious writer would) try to break each
 * CHECK constraint. Every one is rejected by MySQL with error 3819 naming the violated constraint, and the row is
 * unchanged afterwards. Each violating statement breaks exactly one constraint where that is arithmetically possible,
 * so the named constraint is proven on its own. Positive controls show that legitimate counter moves still pass.
 *
 * <p>Not {@code @Transactional}: every statement is committed (or rejected) by MySQL itself.
 */
@MySqlIntegrationTest
class InventoryPoolRepositoryIT {

    private static final Instant CREATED = Instant.parse("2026-12-21T08:00:00.123456Z");

    private static final String TOTAL = "ck_inventory_pools_total_non_negative";
    private static final String AVAILABLE = "ck_inventory_pools_available_non_negative";
    private static final String HELD = "ck_inventory_pools_held_non_negative";
    private static final String SOLD = "ck_inventory_pools_sold_non_negative";
    private static final String BALANCE = "ck_inventory_pools_quantities_balance";
    private static final String STATUS = "ck_inventory_pools_status";
    private static final String SOURCE_TYPE = "ck_inventory_pools_source_type";
    private static final String SOURCE_ID = "ck_inventory_pools_source_id_positive";
    private static final String TIMESTAMPS = "ck_inventory_pools_updated_not_before_created";

    @Autowired
    private InventoryPoolRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @BeforeEach
    void setUp() {
        databaseCleaner.clean();
    }

    // --- save and retrieve ------------------------------------------------------------------------------------------

    @Test
    void savesANewPoolAndReadsBackEveryField() {
        Long id = repository.saveAndFlush(
                new InventoryPool(InventorySourceType.TICKET_CATEGORY, 7L, 100, CREATED)).getId();

        assertThat(id).isNotNull().isPositive();
        InventoryPool found = repository.findById(id).orElseThrow();
        assertThat(found.getSourceType()).isEqualTo(InventorySourceType.TICKET_CATEGORY);
        assertThat(found.getSourceId()).isEqualTo(7L);
        assertThat(found.getTotalQuantity()).isEqualTo(100);
        assertThat(found.getAvailableQuantity()).isEqualTo(100);
        assertThat(found.getHeldQuantity()).isZero();
        assertThat(found.getSoldQuantity()).isZero();
        assertThat(found.getStatus()).isEqualTo(InventoryPoolStatus.ACTIVE);
        assertThat(found.getCreatedAt()).isEqualTo(CREATED);
        assertThat(found.getUpdatedAt()).isEqualTo(CREATED);

        // Stored by exact constant names and as UTC wall-clock values with microseconds.
        assertThat(jdbcTemplate.queryForMap("""
                SELECT source_type, source_id, total_quantity, available_quantity, held_quantity, sold_quantity, status,
                       CAST(created_at AS CHAR) AS created, CAST(updated_at AS CHAR) AS updated
                FROM inventory_pools WHERE id = ?""", id))
                .containsEntry("source_type", "TICKET_CATEGORY").containsEntry("source_id", 7L)
                .containsEntry("total_quantity", 100).containsEntry("available_quantity", 100)
                .containsEntry("held_quantity", 0).containsEntry("sold_quantity", 0)
                .containsEntry("status", "ACTIVE")
                .containsEntry("created", "2026-12-21 08:00:00.123456")
                .containsEntry("updated", "2026-12-21 08:00:00.123456");
    }

    @Test
    void bothSourceTypesCanUseTheSameNumericSourceIdAndAreFoundSeparately() {
        Long category = repository.saveAndFlush(
                new InventoryPool(InventorySourceType.TICKET_CATEGORY, 7L, 100, CREATED)).getId();
        Long product = repository.saveAndFlush(
                new InventoryPool(InventorySourceType.SALE_PRODUCT, 7L, 50, CREATED)).getId();

        assertThat(category).isNotEqualTo(product);
        assertThat(repository.findBySourceTypeAndSourceId(InventorySourceType.TICKET_CATEGORY, 7L))
                .get().extracting(InventoryPool::getId, InventoryPool::getTotalQuantity).containsExactly(category, 100);
        assertThat(repository.findBySourceTypeAndSourceId(InventorySourceType.SALE_PRODUCT, 7L))
                .get().extracting(InventoryPool::getId, InventoryPool::getTotalQuantity).containsExactly(product, 50);
        assertThat(repository.findBySourceTypeAndSourceId(InventorySourceType.SALE_PRODUCT, 8L)).isEmpty();
        assertThat(repository.findById(product + 1000)).isEmpty();
    }

    // --- unique (source_type, source_id) -----------------------------------------------------------------------------

    @Test
    void aSecondPoolForTheSameSourceIsRejectedByTheUniqueKey() {
        repository.saveAndFlush(new InventoryPool(InventorySourceType.SALE_PRODUCT, 7L, 50, CREATED));

        assertThatThrownBy(() -> repository.saveAndFlush(
                new InventoryPool(InventorySourceType.SALE_PRODUCT, 7L, 10, CREATED)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertMySqlError(ex, ER_DUP_ENTRY, "uk_inventory_pools_source"));
        assertThat(count()).isOne();
    }

    @Test
    void plainSqlCannotInsertADuplicateSourceEither() {
        insertPool("TICKET_CATEGORY", 3L, 10, 10, 0, 0, "ACTIVE");

        assertRejected(() -> insertPool("TICKET_CATEGORY", 3L, 10, 10, 0, 0, "CLOSED"), ER_DUP_ENTRY,
                "uk_inventory_pools_source");
        assertThat(count()).isOne();
    }

    @Test
    void plainSqlCannotMoveAPoolOntoASourceThatAlreadyHasOne() {
        insertPool("TICKET_CATEGORY", 3L, 10, 10, 0, 0, "ACTIVE");
        long other = insertPool("SALE_PRODUCT", 3L, 10, 10, 0, 0, "ACTIVE");

        assertRejected(() -> jdbcTemplate.update(
                "UPDATE inventory_pools SET source_type = 'TICKET_CATEGORY' WHERE id = ?", other), ER_DUP_ENTRY,
                "uk_inventory_pools_source");
        assertThat(jdbcTemplate.queryForObject("SELECT source_type FROM inventory_pools WHERE id = ?", String.class,
                other)).isEqualTo("SALE_PRODUCT");
    }

    // --- direct SQL UPDATEs violating each CHECK (acceptance criterion) ----------------------------------------------

    /**
     * Pool before every case: total 10 = available 6 + held 3 + sold 1. Each SET clause breaks exactly the named
     * constraint and nothing else, unless the case says otherwise.
     */
    static Stream<Arguments> violatingUpdates() {
        return Stream.of(
                // non-negative counters (the sum is kept balanced, so only the sign check fails)
                Arguments.of("available below zero", "available_quantity = -1, held_quantity = 10", AVAILABLE),
                Arguments.of("held below zero", "held_quantity = -1, available_quantity = 10", HELD),
                Arguments.of("sold below zero", "sold_quantity = -1, available_quantity = 8", SOLD),
                Arguments.of("available far below zero", "available_quantity = -2147483648, "
                        + "held_quantity = 2147483647, sold_quantity = 11", AVAILABLE),
                // the invariant available + held + sold = total (every counter stays non-negative)
                Arguments.of("total raised alone", "total_quantity = 11", BALANCE),
                Arguments.of("total lowered alone", "total_quantity = 9", BALANCE),
                Arguments.of("unit created from nothing (available + 1)", "available_quantity = 7", BALANCE),
                Arguments.of("hold without taking from available", "held_quantity = 5", BALANCE),
                Arguments.of("sale without consuming a hold", "sold_quantity = 2", BALANCE),
                Arguments.of("oversell: hold more than available", "available_quantity = 0, held_quantity = 13",
                        BALANCE),
                Arguments.of("lost unit: release without returning to available", "held_quantity = 2", BALANCE),
                Arguments.of("everything zeroed but total kept",
                        "available_quantity = 0, held_quantity = 0, sold_quantity = 0", BALANCE),
                // status, source and timestamps
                Arguments.of("unknown status", "status = 'OPEN'", STATUS),
                Arguments.of("lower-case status", "status = 'active'", STATUS),
                Arguments.of("status with trailing space (PAD SPACE collation)", "status = 'CLOSED '", STATUS),
                Arguments.of("empty status", "status = ''", STATUS),
                Arguments.of("unknown source type", "source_type = 'EVENT'", SOURCE_TYPE),
                Arguments.of("lower-case source type", "source_type = 'sale_product'", SOURCE_TYPE),
                Arguments.of("source type with trailing space", "source_type = 'SALE_PRODUCT '", SOURCE_TYPE),
                Arguments.of("source id zero", "source_id = 0", SOURCE_ID),
                Arguments.of("source id negative", "source_id = -7", SOURCE_ID),
                Arguments.of("updated before created", "updated_at = '2026-12-21 08:00:00.123455'", TIMESTAMPS));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("violatingUpdates")
    void mysqlRejectsADirectUpdateThatViolatesACheckAndLeavesTheRowUnchanged(String description, String setClause,
            String constraint) {
        long id = insertPool("SALE_PRODUCT", 5L, 10, 6, 3, 1, "ACTIVE");
        Map<String, Object> before = row(id);

        assertRejectedByCheck(() -> jdbcTemplate.update("UPDATE inventory_pools SET " + setClause + " WHERE id = ?",
                id), constraint);

        assertThat(row(id)).isEqualTo(before);
        assertInvariantHoldsForEveryPool();
    }

    /**
     * {@code total_quantity < 0} cannot be written while the other three CHECKs and the balance hold (a negative sum
     * needs a negative counter), so these statements necessarily break two constraints at once. MySQL reports one of
     * them; the test accepts exactly the constraints the statement breaks and proves the row is unchanged.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("negativeTotals")
    void mysqlRejectsANegativeTotal(String description, String setClause, List<String> brokenConstraints) {
        long id = insertPool("TICKET_CATEGORY", 5L, 10, 6, 3, 1, "ACTIVE");
        Map<String, Object> before = row(id);

        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE inventory_pools SET " + setClause + " WHERE id = ?", id))
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> {
                    SQLException sql = deepestSqlException(ex);
                    assertThat(sql.getErrorCode()).isEqualTo(ER_CHECK_CONSTRAINT_VIOLATED);
                    assertThat(brokenConstraints).anySatisfy(name -> assertThat(sql.getMessage()).contains(name));
                });

        assertThat(row(id)).isEqualTo(before);
        assertInvariantHoldsForEveryPool();
    }

    static Stream<Arguments> negativeTotals() {
        return Stream.of(
                Arguments.of("total below zero alone", "total_quantity = -1", List.of(TOTAL, BALANCE)),
                Arguments.of("total and available below zero, balanced",
                        "total_quantity = -1, available_quantity = -5", List.of(TOTAL, AVAILABLE)));
    }

    @Test
    void aMultiRowUpdateIsRejectedAsAWholeWhenOneRowWouldBreakTheInvariant() {
        long plenty = insertPool("TICKET_CATEGORY", 1L, 10, 10, 0, 0, "ACTIVE");
        long scarce = insertPool("TICKET_CATEGORY", 2L, 3, 3, 0, 0, "ACTIVE");
        Map<String, Object> plentyBefore = row(plenty);
        Map<String, Object> scarceBefore = row(scarce);

        // Holding 5 of each: fine for the first pool, an oversell for the second.
        assertRejectedByCheck(() -> jdbcTemplate.update("""
                UPDATE inventory_pools SET available_quantity = available_quantity - 5,
                                           held_quantity = held_quantity + 5
                ORDER BY id"""), AVAILABLE);

        assertThat(row(plenty)).isEqualTo(plentyBefore);
        assertThat(row(scarce)).isEqualTo(scarceBefore);
    }

    @Test
    void legitimateCounterMovesThatKeepTheInvariantAreAccepted() {
        // Positive control: the constraints reject only broken states, not the moves T031 will make.
        long id = insertPool("SALE_PRODUCT", 5L, 10, 10, 0, 0, "ACTIVE");

        update(id, "available_quantity = available_quantity - 4, held_quantity = held_quantity + 4"); // hold 4
        update(id, "held_quantity = held_quantity - 1, available_quantity = available_quantity + 1"); // release 1
        update(id, "held_quantity = held_quantity - 3, sold_quantity = sold_quantity + 3");           // confirm 3
        update(id, "available_quantity = 0, held_quantity = 7");                                      // hold the rest
        update(id, "status = 'CLOSED', updated_at = '2026-12-22 00:00:00'");
        update(id, "updated_at = created_at");                                                        // boundary

        assertThat(jdbcTemplate.queryForMap("""
                SELECT total_quantity, available_quantity, held_quantity, sold_quantity, status
                FROM inventory_pools WHERE id = ?""", id))
                .containsEntry("total_quantity", 10).containsEntry("available_quantity", 0)
                .containsEntry("held_quantity", 7).containsEntry("sold_quantity", 3)
                .containsEntry("status", "CLOSED");
        assertInvariantHoldsForEveryPool();
    }

    @Test
    void aPoolWithZeroTotalIsAllowedBySchema() {
        // The schema's lower bound is 0 (D-12: ">= 0"); a positive initial quantity is the service's rule (T026).
        long id = insertPool("SALE_PRODUCT", 5L, 0, 0, 0, 0, "ACTIVE");

        assertThat(row(id)).containsEntry("total_quantity", 0);
    }

    // --- INSERTs violating a CHECK ----------------------------------------------------------------------------------

    static Stream<Arguments> violatingInserts() {
        return Stream.of(
                Arguments.of("TICKET_CATEGORY", 1L, 10, 9, 0, 0, "ACTIVE", BALANCE),
                Arguments.of("TICKET_CATEGORY", 1L, 10, 11, 0, 0, "ACTIVE", BALANCE),
                Arguments.of("TICKET_CATEGORY", 1L, 10, -1, 11, 0, "ACTIVE", AVAILABLE),
                Arguments.of("TICKET_CATEGORY", 1L, 10, 11, -1, 0, "ACTIVE", HELD),
                Arguments.of("TICKET_CATEGORY", 1L, 10, 11, 0, -1, "ACTIVE", SOLD),
                Arguments.of("SALE_PRODUCT", 1L, 10, 10, 0, 0, "PUBLISHED", STATUS),
                Arguments.of("SALE_PRODUCT", 1L, 10, 10, 0, 0, "ACTIVE ", STATUS),
                Arguments.of("FLASH_SALE", 1L, 10, 10, 0, 0, "ACTIVE", SOURCE_TYPE),
                Arguments.of("SALE_PRODUCT", 0L, 10, 10, 0, 0, "ACTIVE", SOURCE_ID));
    }

    @ParameterizedTest
    @MethodSource("violatingInserts")
    void mysqlRejectsAnInsertThatViolatesACheck(String sourceType, long sourceId, int total, int available, int held,
            int sold, String status, String constraint) {
        assertRejectedByCheck(() -> insertPool(sourceType, sourceId, total, available, held, sold, status),
                constraint);
        assertThat(count()).isZero();
    }

    @Test
    void mysqlRejectsAnInsertWhoseUpdatedAtIsBeforeCreatedAt() {
        assertRejectedByCheck(() -> jdbcTemplate.update("""
                INSERT INTO inventory_pools (source_type, source_id, total_quantity, available_quantity, held_quantity,
                                             sold_quantity, status, created_at, updated_at)
                VALUES ('SALE_PRODUCT', 1, 1, 1, 0, 0, 'ACTIVE', '2026-12-21 08:00:00', '2026-12-21 07:59:59')"""),
                TIMESTAMPS);
        assertThat(count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"source_type", "source_id", "total_quantity", "available_quantity", "held_quantity",
            "sold_quantity", "status", "created_at", "updated_at"})
    void everyColumnIsNotNull(String column) {
        long id = insertPool("SALE_PRODUCT", 5L, 10, 10, 0, 0, "ACTIVE");
        Map<String, Object> before = row(id);

        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE inventory_pools SET " + column + " = NULL WHERE id = ?",
                id)).isInstanceOf(DataAccessException.class);
        assertThat(row(id)).isEqualTo(before);
    }

    // --- helpers ----------------------------------------------------------------------------------------------------

    private long insertPool(String sourceType, long sourceId, int total, int available, int held, int sold,
            String status) {
        jdbcTemplate.update("""
                INSERT INTO inventory_pools (source_type, source_id, total_quantity, available_quantity, held_quantity,
                                             sold_quantity, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, '2026-12-21 08:00:00.123456', '2026-12-21 08:00:00.123456')""",
                sourceType, sourceId, total, available, held, sold, status);
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private void update(long id, String setClause) {
        assertThat(jdbcTemplate.update("UPDATE inventory_pools SET " + setClause + " WHERE id = ?", id)).isOne();
    }

    private Map<String, Object> row(long id) {
        return jdbcTemplate.queryForMap("""
                SELECT source_type, source_id, total_quantity, available_quantity, held_quantity, sold_quantity, status,
                       CAST(created_at AS CHAR) AS created, CAST(updated_at AS CHAR) AS updated
                FROM inventory_pools WHERE id = ?""", id);
    }

    private long count() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM inventory_pools", Long.class);
    }

    private void assertInvariantHoldsForEveryPool() {
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM inventory_pools
                WHERE available_quantity + held_quantity + sold_quantity <> total_quantity
                   OR available_quantity < 0 OR held_quantity < 0 OR sold_quantity < 0 OR total_quantity < 0""",
                Long.class)).isZero();
    }

    private static SQLException deepestSqlException(Throwable thrown) {
        SQLException found = null;
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql) {
                found = sql;
            }
        }
        if (found == null) {
            throw new AssertionError("Expected a SQLException in the cause chain of " + thrown, thrown);
        }
        return found;
    }
}
