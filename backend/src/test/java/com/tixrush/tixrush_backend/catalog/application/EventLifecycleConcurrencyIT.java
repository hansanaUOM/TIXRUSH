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
 * T027 concurrency against MySQL ({@code tixrush_test_db}): publish, cancel and ticket-category mutations of one event
 * all take the event's row lock first, so only serial outcomes are possible.
 *
 * <p>Deterministic, no fixed sleeps (as {@code FlashSaleConcurrencyIT}): the first operation runs inside a
 * transaction that is kept open after the operation finished (the operation joins it, so its lock and its writes stay
 * uncommitted); the second operation is started and the test waits until MySQL's processlist shows its
 * {@code SELECT ... FOR UPDATE} on {@code events} running — it can only still be running because it is blocked on the
 * held lock; then the first transaction commits and the second proceeds against the committed result.
 */
@MySqlIntegrationTest
class EventLifecycleConcurrencyIT {

    @Autowired
    private EventLifecycleService lifecycleService;

    @Autowired
    private OrganiserEventService eventService;

    @Autowired
    private OrganiserTicketCategoryService categoryService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private long organiserId;
    private long eventId;
    private long generalId;
    private long vipId;

    @BeforeEach
    void setUp() {
        databaseCleaner.clean();
        jdbcTemplate.update("""
                INSERT INTO users (email, password_hash, display_name, role, status, created_at, updated_at)
                VALUES ('organiser@example.com', '{bcrypt}x', 'Organiser', 'ORGANISER', 'ACTIVE',
                        '2026-12-20 00:00:00', '2026-12-20 00:00:00')""");
        organiserId = jdbcTemplate.queryForObject("SELECT id FROM users", Long.class);
        eventId = eventService.create(organiserId, new EventDraft("Concert", null, "Colombo",
                Instant.parse("2030-02-01T18:30:00Z"), Instant.parse("2030-01-10T10:00:00Z"),
                Instant.parse("2030-01-20T10:00:00Z"))).id();
        generalId = categoryService.create(organiserId, eventId, draft("General", 100)).id();
        vipId = categoryService.create(organiserId, eventId, draft("VIP", 20)).id();
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void ofTwoConcurrentPublishesExactlyOneSucceedsAndPoolsAreCreatedOnce() throws Exception {
        Throwable second = runBehind(this::publish, this::publish);

        assertConflict(second);
        assertThat(eventStatus()).isEqualTo("PUBLISHED");
        assertThat(pools()).containsExactly(
                generalId + " 100/100/0/0 ACTIVE",
                vipId + " 20/20/0/0 ACTIVE");
    }

    @Test
    void aCancelWaitingForAPublishThenClosesTheNewPools() throws Exception {
        Throwable second = runBehind(this::publish, this::cancel);

        assertThat(second).isNull();
        assertThat(eventStatus()).isEqualTo("CANCELLED");
        assertThat(pools()).containsExactly(
                generalId + " 100/100/0/0 CLOSED",
                vipId + " 20/20/0/0 CLOSED");
    }

    @Test
    void aPublishWaitingForACancelIsRejectedAndCreatesNoPools() throws Exception {
        Throwable second = runBehind(this::cancel, this::publish);

        assertConflict(second);
        assertThat(eventStatus()).isEqualTo("CANCELLED");
        assertThat(pools()).isEmpty();
    }

    @Test
    void aCategoryCreationWaitingForAPublishIsRejectedAndGetsNoPool() throws Exception {
        Throwable second = runBehind(this::publish,
                () -> categoryService.create(organiserId, eventId, draft("Late", 5)));

        assertConflict(second);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ticket_categories", Long.class)).isEqualTo(2);
        assertThat(pools()).hasSize(2);
    }

    @Test
    void aCategoryUpdateWaitingForAPublishIsRejectedSoThePoolMatchesTheStoredQuantity() throws Exception {
        Throwable second = runBehind(this::publish,
                () -> categoryService.update(organiserId, eventId, generalId, draft("General", 999)));

        assertConflict(second);
        assertThat(jdbcTemplate.queryForObject("SELECT sellable_quantity FROM ticket_categories WHERE id = ?",
                Integer.class, generalId)).isEqualTo(100);
        assertThat(pools()).contains(generalId + " 100/100/0/0 ACTIVE");
    }

    @Test
    void aPublishWaitingForCategoryChangesProvisionsFromTheCommittedCategories() throws Exception {
        long[] lateId = new long[1];
        Throwable second = runBehind(() -> {
            categoryService.update(organiserId, eventId, generalId, draft("General", 150));
            categoryService.delete(organiserId, eventId, vipId);
            lateId[0] = categoryService.create(organiserId, eventId, draft("Late", 5)).id();
            return null;
        }, this::publish);

        assertThat(second).isNull();
        assertThat(eventStatus()).isEqualTo("PUBLISHED");
        // Not stale: the updated quantity, no pool for the deleted category, a pool for the new one.
        assertThat(pools()).containsExactly(
                generalId + " 150/150/0/0 ACTIVE",
                lateId[0] + " 5/5/0/0 ACTIVE");
    }

    /**
     * Runs {@code first} inside a transaction that stays open until {@code second} is blocked on the event's row lock,
     * then commits it. Returns what {@code second} threw ({@code null} if it succeeded); {@code first} must succeed.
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
        awaitBlockedEventLock();
        secondIsBlocked.countDown();
        holder.get(30, TimeUnit.SECONDS);
        return result.get(30, TimeUnit.SECONDS);
    }

    private Object publish() {
        return lifecycleService.publish(organiserId, eventId);
    }

    private Object cancel() {
        return lifecycleService.cancel(organiserId, eventId);
    }

    private static TicketCategoryDraft draft(String name, int quantity) {
        return new TicketCategoryDraft(name, new BigDecimal("2500.00"), quantity, 4);
    }

    private static void assertConflict(Throwable outcome) {
        assertThat(outcome).isInstanceOfSatisfying(ConflictException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
    }

    private String eventStatus() {
        return jdbcTemplate.queryForObject("SELECT status FROM events WHERE id = ?", String.class, eventId);
    }

    /** {@code sourceId total/available/held/sold STATUS} per pool, by id; all must be TICKET_CATEGORY pools. */
    private List<String> pools() {
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM inventory_pools WHERE source_type <> 'TICKET_CATEGORY'", Long.class)).isZero();
        return jdbcTemplate.queryForList("""
                SELECT CONCAT(source_id, ' ', total_quantity, '/', available_quantity, '/', held_quantity, '/',
                              sold_quantity, ' ', status)
                FROM inventory_pools ORDER BY source_id""", String.class);
    }

    /**
     * Waits until another connection of the test account is executing a {@code SELECT ... FOR UPDATE} on
     * {@code events}: uncontended it finishes in milliseconds; blocked on the held row lock it stays visible.
     */
    private void awaitBlockedEventLock() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            Long waiting = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.processlist
                    WHERE id <> CONNECTION_ID() AND db = DATABASE() AND command = 'Query'
                      AND info LIKE '%from events%' AND info LIKE '%for update%'""", Long.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            TimeUnit.MILLISECONDS.sleep(5); // short poll interval, not a timing assumption
        }
        throw new AssertionError("The second operation never waited for the event's row lock");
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
