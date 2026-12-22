package com.tixrush.tixrush_backend.catalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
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
import org.springframework.transaction.support.TransactionTemplate;

import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T028 concurrency against MySQL ({@code tixrush_test_db}): publish, cancel and every T025 product mutation of one
 * flash sale take the flash sale's row lock first, so only serial outcomes are possible.
 *
 * <p>Deterministic, no fixed sleeps (as {@code EventLifecycleConcurrencyIT}): the first operation runs inside a
 * transaction kept open after it finished (the operation joins it, so its lock and writes stay uncommitted); the second
 * operation is started and the test waits until MySQL's processlist shows its {@code SELECT ... FOR UPDATE} on
 * {@code flash_sales} running — it can only still be running because it is blocked on the held lock; then the first
 * transaction commits and the second proceeds against the committed result.
 */
@MySqlIntegrationTest
class FlashSaleLifecycleConcurrencyIT {

    @Autowired
    private FlashSaleLifecycleService lifecycleService;

    @Autowired
    private OrganiserFlashSaleService flashSaleService;

    @Autowired
    private OrganiserSaleProductService productService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private long organiserId;
    private long flashSaleId;
    private long hoodieId;
    private long capId;

    @BeforeEach
    void setUp() {
        databaseCleaner.clean();
        jdbcTemplate.update("""
                INSERT INTO users (email, password_hash, display_name, role, status, created_at, updated_at)
                VALUES ('organiser@example.com', '{bcrypt}x', 'Organiser', 'ORGANISER', 'ACTIVE',
                        '2026-12-20 00:00:00', '2026-12-20 00:00:00')""");
        organiserId = jdbcTemplate.queryForObject("SELECT id FROM users", Long.class);
        flashSaleId = flashSaleService.create(organiserId, new FlashSaleDraft("Merch Drop", null,
                Instant.parse("2030-01-10T10:00:00Z"), Instant.parse("2030-01-10T12:00:00Z"))).id();
        hoodieId = productService.create(organiserId, flashSaleId, draft("Hoodie", 50)).id();
        capId = productService.create(organiserId, flashSaleId, draft("Cap", 200)).id();
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void ofTwoConcurrentPublishesExactlyOneSucceedsAndPoolsAreCreatedOnce() throws Exception {
        Throwable second = runBehind(this::publish, this::publish);

        assertConflict(second);
        assertThat(saleStatus()).isEqualTo("PUBLISHED");
        assertThat(pools()).containsExactly(
                hoodieId + " 50/50/0/0 ACTIVE",
                capId + " 200/200/0/0 ACTIVE");
    }

    @Test
    void aCancelWaitingForAPublishThenClosesTheNewPools() throws Exception {
        Throwable second = runBehind(this::publish, this::cancel);

        assertThat(second).isNull();
        assertThat(saleStatus()).isEqualTo("CANCELLED");
        assertThat(pools()).containsExactly(
                hoodieId + " 50/50/0/0 CLOSED",
                capId + " 200/200/0/0 CLOSED");
    }

    @Test
    void aPublishWaitingForACancelIsRejectedAndCreatesNoPools() throws Exception {
        Throwable second = runBehind(this::cancel, this::publish);

        assertConflict(second);
        assertThat(saleStatus()).isEqualTo("CANCELLED");
        assertThat(pools()).isEmpty();
    }

    @Test
    void aProductCreationWaitingForAPublishIsRejectedAndGetsNoPool() throws Exception {
        assertConflict(runBehind(this::publish,
                () -> productService.create(organiserId, flashSaleId, draft("Late", 5))));

        assertProductsAndPoolsUnchangedByTheLosingMutation();
    }

    @Test
    void aProductUpdateWaitingForAPublishIsRejectedSoThePoolMatchesTheStoredQuantity() throws Exception {
        assertConflict(runBehind(this::publish,
                () -> productService.update(organiserId, flashSaleId, hoodieId, draft("Hoodie", 999))));

        assertProductsAndPoolsUnchangedByTheLosingMutation();
    }

    @Test
    void aProductDeletionWaitingForAPublishIsRejectedAndThePooledProductRemains() throws Exception {
        assertConflict(runBehind(this::publish, () -> {
            productService.delete(organiserId, flashSaleId, capId);
            return null;
        }));

        assertProductsAndPoolsUnchangedByTheLosingMutation();
    }

    private void assertProductsAndPoolsUnchangedByTheLosingMutation() {
        assertThat(saleStatus()).isEqualTo("PUBLISHED");
        assertThat(jdbcTemplate.queryForList("SELECT CONCAT(id, ' ', sellable_quantity) FROM sale_products ORDER BY id",
                String.class)).containsExactly(hoodieId + " 50", capId + " 200");
        assertThat(pools()).containsExactly(
                hoodieId + " 50/50/0/0 ACTIVE",
                capId + " 200/200/0/0 ACTIVE");
    }

    @Test
    void aPublishWaitingForProductChangesProvisionsFromTheCommittedProducts() throws Exception {
        long[] lateId = new long[1];
        Throwable second = runBehind(() -> {
            productService.update(organiserId, flashSaleId, hoodieId, draft("Hoodie", 75));
            productService.delete(organiserId, flashSaleId, capId);
            lateId[0] = productService.create(organiserId, flashSaleId, draft("Late", 5)).id();
            return null;
        }, this::publish);

        assertThat(second).isNull();
        assertThat(saleStatus()).isEqualTo("PUBLISHED");
        // Not stale: the updated quantity, no pool for the deleted product, a pool for the new one.
        assertThat(pools()).containsExactly(
                hoodieId + " 75/75/0/0 ACTIVE",
                lateId[0] + " 5/5/0/0 ACTIVE");
    }

    /**
     * Runs {@code first} inside a transaction that stays open until {@code second} is blocked on the flash sale's row
     * lock, then commits it. Returns what {@code second} threw ({@code null} if it succeeded); {@code first} must
     * succeed.
     */
    private Throwable runBehind(Callable<Object> first, Callable<Object> second) throws Exception {
        CountDownLatch firstHoldsLock = new CountDownLatch(1);
        CountDownLatch secondIsBlocked = new CountDownLatch(1);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Future<?> holder = executor.submit(() -> tx.executeWithoutResult(status -> {
            try {
                first.call();
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
            firstHoldsLock.countDown();
            await(secondIsBlocked);
        }));
        await(firstHoldsLock);
        Future<Throwable> result = executor.submit(() -> catchThrowable(second::call));
        awaitBlockedFlashSaleLock();
        secondIsBlocked.countDown();
        holder.get(30, TimeUnit.SECONDS);
        return result.get(30, TimeUnit.SECONDS);
    }

    private Object publish() {
        return lifecycleService.publish(organiserId, flashSaleId);
    }

    private Object cancel() {
        return lifecycleService.cancel(organiserId, flashSaleId);
    }

    private static SaleProductDraft draft(String name, int quantity) {
        return new SaleProductDraft(name, null, new BigDecimal("999.99"), quantity, 2);
    }

    private static void assertConflict(Throwable outcome) {
        assertThat(outcome).isInstanceOfSatisfying(ConflictException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
    }

    private String saleStatus() {
        return jdbcTemplate.queryForObject("SELECT status FROM flash_sales WHERE id = ?", String.class, flashSaleId);
    }

    /** {@code sourceId total/available/held/sold STATUS} per pool, by source id; all must be SALE_PRODUCT pools. */
    private List<String> pools() {
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM inventory_pools WHERE source_type <> 'SALE_PRODUCT'", Long.class)).isZero();
        return jdbcTemplate.queryForList("""
                SELECT CONCAT(source_id, ' ', total_quantity, '/', available_quantity, '/', held_quantity, '/',
                              sold_quantity, ' ', status)
                FROM inventory_pools ORDER BY source_id""", String.class);
    }

    /**
     * Waits until another connection of the test account is executing a {@code SELECT ... FOR UPDATE} on
     * {@code flash_sales}: uncontended it finishes in milliseconds; blocked on the held row lock it stays visible.
     */
    private void awaitBlockedFlashSaleLock() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            Long waiting = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.processlist
                    WHERE id <> CONNECTION_ID() AND db = DATABASE() AND command = 'Query'
                      AND info LIKE '%from flash_sales%' AND info LIKE '%for update%'""", Long.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            TimeUnit.MILLISECONDS.sleep(5); // short poll interval, not a timing assumption
        }
        throw new AssertionError("The second operation never waited for the flash sale's row lock");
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
