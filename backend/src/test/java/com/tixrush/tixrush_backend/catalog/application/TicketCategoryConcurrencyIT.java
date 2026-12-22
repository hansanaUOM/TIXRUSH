package com.tixrush.tixrush_backend.catalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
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

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.infrastructure.EventRepository;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T023 concurrency against MySQL ({@code tixrush_test_db}): category mutations take the owned parent event's row lock,
 * so they cannot act on a stale DRAFT status, and the unique key stays the final protection against duplicate names.
 *
 * <p>Deterministic, no fixed sleeps: a "publish" transaction (standing in for T027) locks the event row; the category
 * mutation is started and the test waits until MySQL reports that its {@code SELECT ... FOR UPDATE} on {@code events}
 * is running (it can only still be running because it is blocked on the held lock); then the publish commits.
 */
@MySqlIntegrationTest
class TicketCategoryConcurrencyIT {

    private static final TicketCategoryDraft VIP = new TicketCategoryDraft("VIP", new BigDecimal("7500.00"), 20, 2);

    @Autowired
    private OrganiserTicketCategoryService categoryService;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    private final ExecutorService executor = Executors.newFixedThreadPool(8);
    private long organiserId;
    private long eventId;

    @BeforeEach
    void setUp() {
        databaseCleaner.clean();
        jdbcTemplate.update("""
                INSERT INTO users (email, password_hash, display_name, role, status, created_at, updated_at)
                VALUES ('organiser@example.com', '{bcrypt}x', 'Organiser', 'ORGANISER', 'ACTIVE',
                        '2026-12-20 00:00:00', '2026-12-20 00:00:00')""");
        organiserId = jdbcTemplate.queryForObject("SELECT id FROM users", Long.class);
        eventId = eventRepository.saveAndFlush(new Event(organiserId, "Concert", null, "Colombo",
                Instant.parse("2027-02-01T18:30:00Z"), Instant.parse("2027-01-10T10:00:00Z"),
                Instant.parse("2027-01-20T10:00:00Z"), Instant.parse("2026-12-21T00:00:00Z"))).getId();
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void categoryCreationWaitingForAPublishSeesThePublishedStatusAndInsertsNothing() throws Exception {
        CountDownLatch publishHoldsLock = new CountDownLatch(1);
        CountDownLatch mutationIsBlocked = new CountDownLatch(1);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        Future<?> publish = executor.submit(() -> tx.executeWithoutResult(status -> {
            eventRepository.findByIdAndOrganiserIdForUpdate(eventId, organiserId).orElseThrow();
            publishHoldsLock.countDown();
            await(mutationIsBlocked);
            // What T027's publish will do: a conditional status change while holding the row lock.
            assertThat(jdbcTemplate.update(
                    "UPDATE events SET status = 'PUBLISHED' WHERE id = ? AND status = 'DRAFT'", eventId)).isOne();
        }));
        await(publishHoldsLock);

        Future<Throwable> create = executor.submit(
                () -> catchThrowable(() -> categoryService.create(organiserId, eventId, VIP)));
        awaitBlockedEventLock();
        mutationIsBlocked.countDown();

        publish.get(30, TimeUnit.SECONDS);
        Throwable outcome = create.get(30, TimeUnit.SECONDS);

        assertThat(outcome).isInstanceOfSatisfying(ConflictException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ticket_categories", Long.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM events WHERE id = ?", String.class, eventId))
                .isEqualTo("PUBLISHED");
    }

    @Test
    void categoryUpdateAndDeleteWaitingForAPublishAreRejectedAndChangeNothing() throws Exception {
        long categoryId = categoryService.create(organiserId, eventId, VIP).id();

        for (Callable<Object> mutation : List.<Callable<Object>>of(
                () -> categoryService.update(organiserId, eventId, categoryId,
                        new TicketCategoryDraft("Changed", BigDecimal.ONE, 1, 1)),
                () -> {
                    categoryService.delete(organiserId, eventId, categoryId);
                    return null;
                })) {
            jdbcTemplate.update("UPDATE events SET status = 'DRAFT' WHERE id = ?", eventId);
            CountDownLatch publishHoldsLock = new CountDownLatch(1);
            CountDownLatch mutationIsBlocked = new CountDownLatch(1);
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            Future<?> publish = executor.submit(() -> tx.executeWithoutResult(status -> {
                eventRepository.findByIdAndOrganiserIdForUpdate(eventId, organiserId).orElseThrow();
                publishHoldsLock.countDown();
                await(mutationIsBlocked);
                jdbcTemplate.update("UPDATE events SET status = 'PUBLISHED' WHERE id = ? AND status = 'DRAFT'",
                        eventId);
            }));
            await(publishHoldsLock);
            Future<Throwable> result = executor.submit(() -> catchThrowable(mutation::call));
            awaitBlockedEventLock();
            mutationIsBlocked.countDown();
            publish.get(30, TimeUnit.SECONDS);

            assertThat(result.get(30, TimeUnit.SECONDS)).isInstanceOfSatisfying(ConflictException.class,
                    ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
            assertThat(jdbcTemplate.queryForList("SELECT name FROM ticket_categories", String.class))
                    .containsExactly("VIP");
        }
    }

    @Test
    void concurrentCreatesOfTheSameNameLeaveOneCategoryAndTheOthersGet409() throws Exception {
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Throwable>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            String name = i % 2 == 0 ? "Early Bird" : " EARLY BIRD ";
            results.add(executor.submit(() -> {
                await(start);
                return catchThrowable(() -> categoryService.create(organiserId, eventId,
                        new TicketCategoryDraft(name, new BigDecimal("1500.00"), 10, 1)));
            }));
        }
        start.countDown();

        int created = 0;
        for (Future<Throwable> result : results) {
            Throwable outcome = result.get(30, TimeUnit.SECONDS);
            if (outcome == null) {
                created++;
            } else {
                assertThat(outcome).isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.DUPLICATE_TICKET_CATEGORY_NAME));
            }
        }
        assertThat(created).isOne();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ticket_categories", Long.class)).isOne();
    }

    /**
     * Waits until another connection of the test account is executing a {@code SELECT ... FOR UPDATE} on
     * {@code events}. Uncontended, that statement finishes in milliseconds; while another transaction holds the row
     * lock, it stays visible here, waiting. (The test account sees its own connections without the PROCESS
     * privilege.)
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
            Thread.onSpinWait();
            TimeUnit.MILLISECONDS.sleep(5); // short poll interval, not a timing assumption
        }
        throw new AssertionError("The category mutation never waited for the event row lock");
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
