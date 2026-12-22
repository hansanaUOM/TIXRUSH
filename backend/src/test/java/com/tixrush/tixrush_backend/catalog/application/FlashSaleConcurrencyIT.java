package com.tixrush.tixrush_backend.catalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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

import com.tixrush.tixrush_backend.catalog.infrastructure.FlashSaleRepository;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T025 concurrency against MySQL ({@code tixrush_test_db}): flash-sale edits/deletion and every product mutation take
 * the owned flash sale's row lock, so none of them can act on a stale DRAFT status or on a flash sale that is being
 * deleted.
 *
 * <p>Deterministic, no fixed sleeps (as {@code TicketCategoryConcurrencyIT}): a competing transaction (a "publish"
 * standing in for T028, or a real deletion) locks the flash-sale row; the mutation under test is started and the test
 * waits until MySQL reports that its {@code SELECT ... FOR UPDATE} on {@code flash_sales} is running (it can only still
 * be running because it is blocked on the held lock); then the competing transaction commits.
 */
@MySqlIntegrationTest
class FlashSaleConcurrencyIT {

    private static final SaleProductDraft HOODIE = new SaleProductDraft("Hoodie", null, new BigDecimal("999.99"),
            50, 2);

    @Autowired
    private OrganiserFlashSaleService flashSaleService;

    @Autowired
    private OrganiserSaleProductService productService;

    @Autowired
    private FlashSaleRepository flashSaleRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private long organiserId;
    private long flashSaleId;

    @BeforeEach
    void setUp() {
        databaseCleaner.clean();
        jdbcTemplate.update("""
                INSERT INTO users (email, password_hash, display_name, role, status, created_at, updated_at)
                VALUES ('organiser@example.com', '{bcrypt}x', 'Organiser', 'ORGANISER', 'ACTIVE',
                        '2026-12-20 00:00:00', '2026-12-20 00:00:00')""");
        organiserId = jdbcTemplate.queryForObject("SELECT id FROM users", Long.class);
        flashSaleId = flashSaleService.create(organiserId, new FlashSaleDraft("Merch Drop", null,
                Instant.parse("2027-01-10T10:00:00Z"), Instant.parse("2027-01-10T12:00:00Z"))).id();
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void productCreationWaitingForAPublishSeesThePublishedStatusAndInsertsNothing() throws Exception {
        Throwable outcome = runBehindPublish(() -> productService.create(organiserId, flashSaleId, HOODIE));

        assertConflict(outcome);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sale_products", Long.class)).isZero();
        assertThat(status()).isEqualTo("PUBLISHED");
    }

    @Test
    void productUpdateAndDeleteWaitingForAPublishAreRejectedAndChangeNothing() throws Exception {
        long productId = productService.create(organiserId, flashSaleId, HOODIE).id();
        List<Map<String, Object>> before = products();

        for (Callable<Object> mutation : List.<Callable<Object>>of(
                () -> productService.update(organiserId, flashSaleId, productId,
                        new SaleProductDraft("Changed", null, BigDecimal.ONE, 1, 1)),
                () -> {
                    productService.delete(organiserId, flashSaleId, productId);
                    return null;
                })) {
            jdbcTemplate.update("UPDATE flash_sales SET status = 'DRAFT' WHERE id = ?", flashSaleId);

            assertConflict(runBehindPublish(mutation));
            assertThat(products()).isEqualTo(before);
        }
    }

    @Test
    void flashSaleUpdateAndDeleteWaitingForAPublishAreRejectedAndChangeNothing() throws Exception {
        productService.create(organiserId, flashSaleId, HOODIE);
        FlashSaleDraft edit = new FlashSaleDraft("Edited", null, Instant.parse("2027-02-01T10:00:00Z"),
                Instant.parse("2027-02-01T12:00:00Z"));

        for (Callable<Object> mutation : List.<Callable<Object>>of(
                () -> flashSaleService.update(organiserId, flashSaleId, edit),
                () -> {
                    flashSaleService.delete(organiserId, flashSaleId);
                    return null;
                })) {
            jdbcTemplate.update("UPDATE flash_sales SET status = 'DRAFT' WHERE id = ?", flashSaleId);

            assertConflict(runBehindPublish(mutation));
            // Not a lost update: the edit did not write DRAFT or its title back over the publish.
            assertThat(status()).isEqualTo("PUBLISHED");
            assertThat(jdbcTemplate.queryForObject("SELECT title FROM flash_sales WHERE id = ?", String.class,
                    flashSaleId)).isEqualTo("Merch Drop");
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sale_products", Long.class)).isOne();
        }
    }

    @Test
    void productCreationWaitingForADeletionOfTheFlashSaleIsNotFoundAndInsertsNothing() throws Exception {
        CountDownLatch deletionHoldsLock = new CountDownLatch(1);
        CountDownLatch creationIsBlocked = new CountDownLatch(1);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        Future<?> deletion = executor.submit(() -> tx.executeWithoutResult(status -> {
            flashSaleRepository.findByIdAndOrganiserIdForUpdate(flashSaleId, organiserId).orElseThrow();
            deletionHoldsLock.countDown();
            await(creationIsBlocked);
            flashSaleService.delete(organiserId, flashSaleId); // joins this transaction; commits below
        }));
        await(deletionHoldsLock);
        Future<Throwable> creation = executor.submit(
                () -> catchThrowable(() -> productService.create(organiserId, flashSaleId, HOODIE)));
        awaitBlockedFlashSaleLock();
        creationIsBlocked.countDown();

        deletion.get(30, TimeUnit.SECONDS);
        assertThat(creation.get(30, TimeUnit.SECONDS)).isInstanceOf(NotFoundException.class)
                .hasMessage("Flash sale not found.");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM flash_sales", Long.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sale_products", Long.class)).isZero();
    }

    /**
     * Runs {@code mutation} while a "publish" transaction holds the flash-sale row lock: the mutation is started, the
     * test waits until it is blocked on that lock, then the publish changes the status conditionally (as T028 will) and
     * commits. Returns what the mutation threw ({@code null} if nothing).
     */
    private Throwable runBehindPublish(Callable<Object> mutation) throws Exception {
        CountDownLatch publishHoldsLock = new CountDownLatch(1);
        CountDownLatch mutationIsBlocked = new CountDownLatch(1);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Future<?> publish = executor.submit(() -> tx.executeWithoutResult(status -> {
            flashSaleRepository.findByIdAndOrganiserIdForUpdate(flashSaleId, organiserId).orElseThrow();
            publishHoldsLock.countDown();
            await(mutationIsBlocked);
            assertThat(jdbcTemplate.update(
                    "UPDATE flash_sales SET status = 'PUBLISHED' WHERE id = ? AND status = 'DRAFT'", flashSaleId))
                    .isOne();
        }));
        await(publishHoldsLock);
        Future<Throwable> result = executor.submit(() -> catchThrowable(mutation::call));
        awaitBlockedFlashSaleLock();
        mutationIsBlocked.countDown();
        publish.get(30, TimeUnit.SECONDS);
        return result.get(30, TimeUnit.SECONDS);
    }

    private static void assertConflict(Throwable outcome) {
        assertThat(outcome).isInstanceOfSatisfying(ConflictException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
    }

    private String status() {
        return jdbcTemplate.queryForObject("SELECT status FROM flash_sales WHERE id = ?", String.class, flashSaleId);
    }

    private List<Map<String, Object>> products() {
        return jdbcTemplate.queryForList("""
                SELECT id, name, CAST(price AS CHAR) AS price, sellable_quantity, per_user_limit,
                       DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s.%f') AS updated
                FROM sale_products ORDER BY id""");
    }

    /**
     * Waits until another connection of the test account is executing a {@code SELECT ... FOR UPDATE} on
     * {@code flash_sales}. Uncontended, that statement finishes in milliseconds; while another transaction holds the
     * row lock, it stays visible here, waiting. (The test account sees its own connections without the PROCESS
     * privilege.)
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
        throw new AssertionError("The mutation never waited for the flash-sale row lock");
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
