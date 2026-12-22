package com.tixrush.tixrush_backend.inventory.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionTemplate;

import com.tixrush.tixrush_backend.inventory.domain.InventoryPoolStatus;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T026: {@link InventoryService#createPool} against MySQL ({@code tixrush_test_db}): the stored row, duplicate
 * prevention by the unique key (also under a real race), and atomicity inside a caller's transaction as T027/T028 will
 * use it.
 *
 * <p>The race is deterministic, without fixed sleeps (same technique as {@code FlashSaleConcurrencyIT}): a first
 * transaction inserts the pool and keeps it uncommitted; a second creation of the same source is started and the test
 * waits until MySQL shows its {@code INSERT} still running (blocked on the first transaction's unique-key lock); then
 * the first transaction commits or rolls back.
 */
@MySqlIntegrationTest
class InventoryServiceIT {

    private static final NewInventoryPool HOODIE = new NewInventoryPool(InventorySourceType.SALE_PRODUCT, 7L, 50);

    @Autowired
    private InventoryService inventoryService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    private final ExecutorService executor = Executors.newFixedThreadPool(2);

    @BeforeEach
    void setUp() {
        databaseCleaner.clean();
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void createsAnActivePoolWithTheSellableQuantityAvailable() {
        InventoryPoolDetails created = inventoryService.createPool(HOODIE);

        assertThat(created.id()).isPositive();
        assertThat(created.sourceType()).isEqualTo(InventorySourceType.SALE_PRODUCT);
        assertThat(created.sourceId()).isEqualTo(7L);
        assertThat(created.totalQuantity()).isEqualTo(50);
        assertThat(created.availableQuantity()).isEqualTo(50);
        assertThat(created.heldQuantity()).isZero();
        assertThat(created.soldQuantity()).isZero();
        assertThat(created.status()).isEqualTo(InventoryPoolStatus.ACTIVE);
        assertThat(created.updatedAt()).isEqualTo(created.createdAt());
        assertThat(created.createdAt()).isBefore(Instant.now().plusSeconds(60));

        assertThat(jdbcTemplate.queryForMap("""
                SELECT source_type, source_id, total_quantity, available_quantity, held_quantity, sold_quantity, status
                FROM inventory_pools WHERE id = ?""", created.id()))
                .containsEntry("source_type", "SALE_PRODUCT").containsEntry("source_id", 7L)
                .containsEntry("total_quantity", 50).containsEntry("available_quantity", 50)
                .containsEntry("held_quantity", 0).containsEntry("sold_quantity", 0)
                .containsEntry("status", "ACTIVE");
    }

    @Test
    void aTicketCategoryAndASaleProductWithTheSameIdEachGetTheirOwnPool() {
        long category = inventoryService.createPool(
                new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 7L, 100)).id();
        long product = inventoryService.createPool(HOODIE).id();

        assertThat(category).isNotEqualTo(product);
        assertThat(pools()).extracting(row -> row.get("source_type") + ":" + row.get("source_id"))
                .containsExactly("TICKET_CATEGORY:7", "SALE_PRODUCT:7");
    }

    @Test
    void aSecondPoolForTheSameSourceIsRejectedAndTheFirstIsUnchanged() {
        inventoryService.createPool(HOODIE);
        List<Map<String, Object>> before = pools();

        assertThatThrownBy(() -> inventoryService.createPool(
                new NewInventoryPool(InventorySourceType.SALE_PRODUCT, 7L, 999)))
                .isInstanceOf(InventoryPoolAlreadyExistsException.class)
                .hasMessage("Inventory has already been provisioned for this item.");

        assertThat(pools()).isEqualTo(before);
    }

    @Test
    void whenTwoCreationsRaceTheSecondWaitsForTheFirstAndFailsOnceItCommits() throws Exception {
        Throwable second = raceAgainstUncommittedCreation(true);

        assertThat(second).isInstanceOf(InventoryPoolAlreadyExistsException.class);
        assertThat(pools()).hasSize(1).first().satisfies(row -> assertThat(row).containsEntry("total_quantity", 50));
    }

    @Test
    void whenTheFirstOfTwoRacingCreationsRollsBackTheSecondSucceeds() throws Exception {
        Throwable second = raceAgainstUncommittedCreation(false);

        assertThat(second).isNull();
        assertThat(pools()).hasSize(1).first().satisfies(row -> assertThat(row).containsEntry("total_quantity", 25));
    }

    @Test
    void poolsCreatedInACallersTransactionAreRolledBackWithIt() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 1L, 100));
            inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 2L, 20));
            throw new IllegalStateException("publish failed after creating pools");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(pools()).isEmpty();
    }

    @Test
    void aDuplicateInsideACallersTransactionRollsBackThePoolsItAlreadyCreated() {
        inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 2L, 20));
        List<Map<String, Object>> before = pools();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        // Even if the caller swallowed the conflict, its transaction is rollback-only: no partial pools survive.
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 1L, 100));
            assertThat(catchThrowable(() -> inventoryService.createPool(
                    new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 2L, 20))))
                    .isInstanceOf(InventoryPoolAlreadyExistsException.class);
        })).isInstanceOf(UnexpectedRollbackException.class);

        assertThat(pools()).isEqualTo(before);
    }

    // --- findPools (T029) --------------------------------------------------------------------------------------------

    @Test
    void findPoolsReturnsOnlyPoolsOfTheRequestedSourceType() {
        long category = inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 7L, 10))
                .id();
        inventoryService.createPool(new NewInventoryPool(InventorySourceType.SALE_PRODUCT, 7L, 999));
        inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 8L, 20));

        Map<Long, InventoryPoolDetails> pools = inventoryService.findPools(InventorySourceType.TICKET_CATEGORY,
                List.of(7L, 9L));

        assertThat(pools).containsOnlyKeys(7L);
        assertThat(pools.get(7L).id()).isEqualTo(category);
        assertThat(pools.get(7L).sourceType()).isEqualTo(InventorySourceType.TICKET_CATEGORY);
        assertThat(pools.get(7L).availableQuantity()).isEqualTo(10);
    }

    // --- closePools (T027) -------------------------------------------------------------------------------------------

    @Test
    void closePoolsClosesOnlyTheListedPoolsOfThatSourceTypeAndKeepsEveryCounter() {
        long cat1 = inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 1L, 10)).id();
        long cat2 = inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 2L, 20)).id();
        long cat3 = inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 3L, 30)).id();
        long product1 = inventoryService.createPool(new NewInventoryPool(InventorySourceType.SALE_PRODUCT, 1L, 5)).id();
        // Simulate earlier holds and sales (T031 will make these moves) so "counters unchanged" is meaningful.
        jdbcTemplate.update("""
                UPDATE inventory_pools SET available_quantity = 4, held_quantity = 3, sold_quantity = 3 WHERE id = ?""",
                cat1);

        assertThat(inventoryService.closePools(InventorySourceType.TICKET_CATEGORY, List.of(1L, 2L))).isEqualTo(2);

        assertThat(jdbcTemplate.queryForList("""
                SELECT CONCAT(id, ' ', status, ' ', total_quantity, '/', available_quantity, '/', held_quantity, '/',
                              sold_quantity) FROM inventory_pools ORDER BY id""", String.class))
                .containsExactly(cat1 + " CLOSED 10/4/3/3", cat2 + " CLOSED 20/20/0/0", cat3 + " ACTIVE 30/30/0/0",
                        product1 + " ACTIVE 5/5/0/0");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM inventory_pools WHERE updated_at < created_at", Long.class)).isZero();
    }

    @Test
    void closingAMissingOrAlreadyClosedPoolFailsAndRollsBackTheOthersClosedInTheSameTransaction() {
        inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 1L, 10));
        inventoryService.createPool(new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 2L, 20));
        jdbcTemplate.update("UPDATE inventory_pools SET status = 'CLOSED' WHERE source_id = 2");
        List<Map<String, Object>> before = pools();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        for (List<Long> ids : List.of(List.of(1L, 2L), List.of(1L, 99L))) {
            assertThatThrownBy(() -> tx.executeWithoutResult(
                    status -> inventoryService.closePools(InventorySourceType.TICKET_CATEGORY, ids)))
                    .isInstanceOf(IllegalStateException.class);
            // The UPDATE did close pool 1 before the count check failed; the rollback undid it.
            assertThat(pools()).isEqualTo(before);
        }
    }

    /**
     * Creates {@link #HOODIE} in a transaction that stays open; starts a second creation of the same source (quantity
     * 25) and waits until it is blocked on the unique key; then commits ({@code commitFirst}) or rolls back the first.
     * Returns what the second creation threw ({@code null} if it succeeded).
     */
    private Throwable raceAgainstUncommittedCreation(boolean commitFirst) throws Exception {
        CountDownLatch firstInserted = new CountDownLatch(1);
        CountDownLatch secondIsBlocked = new CountDownLatch(1);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        Future<?> first = executor.submit(() -> tx.executeWithoutResult(status -> {
            inventoryService.createPool(HOODIE);
            firstInserted.countDown();
            await(secondIsBlocked);
            if (!commitFirst) {
                status.setRollbackOnly();
            }
        }));
        await(firstInserted);
        Future<Throwable> second = executor.submit(() -> catchThrowable(() -> inventoryService.createPool(
                new NewInventoryPool(InventorySourceType.SALE_PRODUCT, 7L, 25))));
        awaitBlockedInsert();
        secondIsBlocked.countDown();

        first.get(30, TimeUnit.SECONDS);
        return second.get(30, TimeUnit.SECONDS);
    }

    private List<Map<String, Object>> pools() {
        return jdbcTemplate.queryForList("""
                SELECT id, source_type, source_id, total_quantity, available_quantity, held_quantity, sold_quantity,
                       status, CAST(created_at AS CHAR) AS created, CAST(updated_at AS CHAR) AS updated
                FROM inventory_pools ORDER BY id""");
    }

    /**
     * Waits until another connection of the test account is executing an {@code INSERT} into
     * {@code inventory_pools}. Uncontended, it finishes in milliseconds; while another transaction holds an
     * uncommitted row with the same unique key, it stays visible here, waiting.
     */
    private void awaitBlockedInsert() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            Long waiting = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.processlist
                    WHERE id <> CONNECTION_ID() AND db = DATABASE() AND command = 'Query'
                      AND info LIKE '%insert into inventory_pools%'""", Long.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            TimeUnit.MILLISECONDS.sleep(5); // short poll interval, not a timing assumption
        }
        throw new AssertionError("The second creation never waited for the first one's unique-key lock");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for " + latch);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
