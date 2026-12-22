package com.tixrush.tixrush_backend.catalog.infrastructure;

import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.CREATED;
import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.EVENT_START;
import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.SALE_END;
import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.SALE_START;
import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.draftEvent;
import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.insertOrganiser;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.ER_NO_REFERENCED_ROW_2;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.ER_ROW_IS_REFERENCED_2;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertMySqlError;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertRejected;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertRejectedByCheck;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.domain.EventStatus;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T021: the {@code events} table (Flyway V3) and {@link EventRepository} against real MySQL ({@code tixrush_test_db}).
 *
 * <p>Not {@code @Transactional}: every save is flushed and committed, so the constraints really run in MySQL. Rules
 * that the entity already enforces are tested with plain SQL, which bypasses Java entirely, so a passing test proves
 * the database itself rejects the row.
 */
@MySqlIntegrationTest
class EventRepositoryIT {

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private long organiserId;

    @BeforeEach
    void setUp() {
        databaseCleaner.clean();
        organiserId = insertOrganiser(jdbcTemplate, "organiser@example.com");
    }

    // --- save and retrieve ------------------------------------------------------------------------------------------

    @Test
    void savesAnEventAndReadsBackEveryField() {
        Long id = eventRepository.saveAndFlush(draftEvent(organiserId, "Colombo Jazz Night")).getId();

        assertThat(id).isNotNull().isPositive();
        Event found = eventRepository.findById(id).orElseThrow();
        assertThat(found.getOrganiserId()).isEqualTo(organiserId);
        assertThat(found.getTitle()).isEqualTo("Colombo Jazz Night");
        assertThat(found.getDescription()).isEqualTo("Description of Colombo Jazz Night");
        assertThat(found.getVenue()).isEqualTo("Nelum Pokuna, Colombo");
        assertThat(found.getEventStartsAt()).isEqualTo(EVENT_START);
        assertThat(found.getSaleStartsAt()).isEqualTo(SALE_START);
        assertThat(found.getSaleEndsAt()).isEqualTo(SALE_END);
        assertThat(found.getStatus()).isEqualTo(EventStatus.DRAFT);
        assertThat(found.getCreatedAt()).isEqualTo(CREATED);
        assertThat(found.getUpdatedAt()).isEqualTo(CREATED);
    }

    @Test
    void storesTimesAsUtcWithMicrosecondPrecisionAndTheStatusByName() {
        Event event = new Event(organiserId, "T", null, "V", Instant.parse("2027-02-01T18:30:00.123456789Z"),
                Instant.parse("2027-01-10T10:00:00.000001Z"), Instant.parse("2027-01-20T10:00:00.5Z"),
                Instant.parse("2026-12-21T08:00:00.999999999Z"));
        Long id = eventRepository.saveAndFlush(event).getId();

        Map<String, Object> raw = jdbcTemplate.queryForMap("""
                SELECT DATE_FORMAT(event_starts_at, '%Y-%m-%d %H:%i:%s.%f') AS event_start,
                       DATE_FORMAT(sale_starts_at, '%Y-%m-%d %H:%i:%s.%f') AS sale_start,
                       DATE_FORMAT(sale_ends_at, '%Y-%m-%d %H:%i:%s.%f') AS sale_end,
                       DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f') AS created,
                       status, description, organiser_id
                FROM events WHERE id = ?""", id);

        // Literal UTC wall-clock values, independent of the MySQL session and JVM time zones.
        assertThat(raw).containsEntry("event_start", "2027-02-01 18:30:00.123456")
                .containsEntry("sale_start", "2027-01-10 10:00:00.000001")
                .containsEntry("sale_end", "2027-01-20 10:00:00.500000")
                .containsEntry("created", "2026-12-21 08:00:00.999999")
                .containsEntry("status", "DRAFT")
                .containsEntry("description", null);
        assertThat(((Number) raw.get("organiser_id")).longValue()).isEqualTo(organiserId);
        assertThat(eventRepository.findById(id).orElseThrow().getEventStartsAt())
                .isEqualTo(Instant.parse("2027-02-01T18:30:00.123456Z"));
    }

    // --- organiser relationship (foreign key to users) --------------------------------------------------------------

    @Test
    void eventForANonExistentOrganiserIsRejectedByTheForeignKey() {
        long missingUserId = organiserId + 1000;

        assertThatThrownBy(() -> eventRepository.saveAndFlush(draftEvent(missingUserId, "Orphan")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertMySqlError(ex, ER_NO_REFERENCED_ROW_2, "fk_events_organiser"));
        assertThat(eventRepository.count()).isZero();
    }

    @Test
    void organiserWithEventsCannotBeDeleted() {
        eventRepository.saveAndFlush(draftEvent(organiserId, "Kept"));

        assertRejected(() -> jdbcTemplate.update("DELETE FROM users WHERE id = ?", organiserId),
                ER_ROW_IS_REFERENCED_2, "fk_events_organiser");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Long.class)).isEqualTo(1);
    }

    @Test
    void findsAnEventByIdOnlyForItsOwnOrganiser() {
        long otherOrganiserId = insertOrganiser(jdbcTemplate, "other@example.com");
        Long id = eventRepository.saveAndFlush(draftEvent(organiserId, "Mine")).getId();

        assertThat(eventRepository.findByIdAndOrganiserId(id, organiserId))
                .hasValueSatisfying(event -> assertThat(event.getTitle()).isEqualTo("Mine"));
        assertThat(eventRepository.findByIdAndOrganiserId(id, otherOrganiserId)).isEmpty();
        assertThat(eventRepository.findByIdAndOrganiserId(id + 1, organiserId)).isEmpty();
    }

    @Test
    void listsOnlyTheOrganisersOwnEventsPaginatedOldestFirst() {
        long otherOrganiserId = insertOrganiser(jdbcTemplate, "other@example.com");
        Long first = eventRepository.saveAndFlush(draftEvent(organiserId, "First")).getId();
        eventRepository.saveAndFlush(draftEvent(otherOrganiserId, "Not mine"));
        Long second = eventRepository.saveAndFlush(draftEvent(organiserId, "Second")).getId();
        Long third = eventRepository.saveAndFlush(draftEvent(organiserId, "Third")).getId();

        Page<Event> page0 = eventRepository.findByOrganiserIdOrderByIdAsc(organiserId, PageRequest.of(0, 2));
        Page<Event> page1 = eventRepository.findByOrganiserIdOrderByIdAsc(organiserId, PageRequest.of(1, 2));

        assertThat(page0.getContent()).extracting(Event::getId).containsExactly(first, second);
        assertThat(page1.getContent()).extracting(Event::getId).containsExactly(third);
        assertThat(page0.getTotalElements()).isEqualTo(3);
        assertThat(page0.getTotalPages()).isEqualTo(2);
    }

    @Test
    void lockingLookupIsOwnerScoped() {
        long otherOrganiserId = insertOrganiser(jdbcTemplate, "other@example.com");
        Long id = eventRepository.saveAndFlush(draftEvent(organiserId, "Mine")).getId();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        Optional<Event> own = tx.execute(status -> eventRepository.findByIdAndOrganiserIdForUpdate(id, organiserId));
        Optional<Event> foreign = tx.execute(
                status -> eventRepository.findByIdAndOrganiserIdForUpdate(id, otherOrganiserId));

        assertThat(own).isPresent();
        assertThat(foreign).isEmpty();
    }

    /**
     * T022: an edit holds the row lock from read to commit, so a concurrent conditional status change (as T027's
     * publish will do) waits, and the edit cannot write the stale {@code DRAFT} status back over it (Hibernate updates
     * every column). Without the lock the final status would be DRAFT.
     */
    @Test
    void editHoldingTheRowLockCannotOverwriteAConcurrentStatusChange() throws Exception {
        Long id = eventRepository.saveAndFlush(draftEvent(organiserId, "Original")).getId();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> edit = executor.submit(() -> tx.executeWithoutResult(status -> {
                Event event = eventRepository.findByIdAndOrganiserIdForUpdate(id, organiserId).orElseThrow();
                locked.countDown();
                sleep(700); // the concurrent status change below starts and must wait for this transaction
                event.updateDraft("Edited", null, "V", EVENT_START, SALE_START, SALE_END, CREATED.plusSeconds(1));
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            long started = System.nanoTime();
            int published = jdbcTemplate.update(
                    "UPDATE events SET status = 'PUBLISHED' WHERE id = ? AND status = 'DRAFT'", id);
            long waitedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            edit.get(10, TimeUnit.SECONDS);

            assertThat(published).isEqualTo(1);
            assertThat(waitedMillis).as("status change waited for the edit's lock").isGreaterThanOrEqualTo(300);
        } finally {
            executor.shutdownNow();
        }
        assertThat(jdbcTemplate.queryForMap("SELECT title, status FROM events WHERE id = ?", id))
                .containsEntry("title", "Edited")
                .containsEntry("status", "PUBLISHED");
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    // --- CHECK constraints enforced by MySQL (plain SQL, bypassing the entity) ----------------------------------------

    @Test
    void databaseRejectsASaleThatDoesNotEndAfterItStarts() {
        assertRejectedByCheck(() -> insertWithSql("T", "V", "2027-01-10 10:00:00", "2027-01-10 10:00:00", "DRAFT"),
                "ck_events_sale_window");
        assertRejectedByCheck(() -> insertWithSql("T", "V", "2027-01-10 10:00:00", "2027-01-09 10:00:00", "DRAFT"),
                "ck_events_sale_window");
        // One microsecond later is a valid window.
        insertWithSql("T", "V", "2027-01-10 10:00:00.000000", "2027-01-10 10:00:00.000001", "DRAFT");

        assertThat(eventRepository.count()).isEqualTo(1);
    }

    @Test
    void databaseRejectsASaleWindowChangedToEndBeforeItStarts() {
        Long id = eventRepository.saveAndFlush(draftEvent(organiserId, "T")).getId();

        assertRejectedByCheck(() -> jdbcTemplate.update(
                "UPDATE events SET sale_ends_at = sale_starts_at - INTERVAL 1 SECOND WHERE id = ?", id),
                "ck_events_sale_window");
        assertThat(eventRepository.findById(id).orElseThrow().getSaleEndsAt()).isEqualTo(SALE_END);
    }

    @Test
    void databaseAcceptsOnlyTheExactEventStatusNames() {
        assertRejectedByCheck(() -> insertWithSql("T", "V", "2027-01-10", "2027-01-11", "draft"), "ck_events_status");
        assertRejectedByCheck(() -> insertWithSql("T", "V", "2027-01-10", "2027-01-11", "ARCHIVED"),
                "ck_events_status");

        for (EventStatus status : EventStatus.values()) {
            insertWithSql("T", "V", "2027-01-10", "2027-01-11", status.name());
        }
        assertThat(eventRepository.findAll()).extracting(Event::getStatus)
                .containsExactlyInAnyOrder(EventStatus.values());
    }

    @Test
    void databaseRejectsBlankTitleVenueAndDescription() {
        assertRejectedByCheck(() -> insertWithSql("  ", "V", "2027-01-10", "2027-01-11", "DRAFT"),
                "ck_events_title_not_blank");
        assertRejectedByCheck(() -> insertWithSql("T", "", "2027-01-10", "2027-01-11", "DRAFT"),
                "ck_events_venue_not_blank");
        assertRejectedByCheck(() -> jdbcTemplate.update("""
                INSERT INTO events (organiser_id, title, description, venue, event_starts_at, sale_starts_at,
                                    sale_ends_at, status, created_at, updated_at)
                VALUES (?, 'T', '   ', 'V', '2027-02-01', '2027-01-10', '2027-01-11', 'DRAFT',
                        '2026-12-21', '2026-12-21')""", organiserId), "ck_events_description_valid");
        assertThat(eventRepository.count()).isZero();
    }

    @Test
    void databaseRejectsUpdatedAtBeforeCreatedAt() {
        Long id = eventRepository.saveAndFlush(draftEvent(organiserId, "T")).getId();

        assertRejectedByCheck(() -> jdbcTemplate.update(
                "UPDATE events SET updated_at = created_at - INTERVAL 1 SECOND WHERE id = ?", id),
                "ck_events_updated_not_before_created");
    }

    // --- helpers ---------------------------------------------------------------------------------------------------

    private void insertWithSql(String title, String venue, String saleStart, String saleEnd, String status) {
        jdbcTemplate.update("""
                INSERT INTO events (organiser_id, title, description, venue, event_starts_at, sale_starts_at,
                                    sale_ends_at, status, created_at, updated_at)
                VALUES (?, ?, NULL, ?, '2027-02-01 18:30:00', ?, ?, ?, '2026-12-21 08:00:00', '2026-12-21 08:00:00')""",
                organiserId, title, venue, saleStart, saleEnd, status);
    }
}
