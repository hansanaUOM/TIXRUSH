package com.tixrush.tixrush_backend.catalog.infrastructure;

import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.CREATED;
import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.draftEvent;
import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.insertOrganiser;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.ER_DUP_ENTRY;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.ER_NO_REFERENCED_ROW_2;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertMySqlError;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertRejected;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertRejectedByCheck;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.domain.TicketCategory;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T021: the {@code ticket_categories} table (Flyway V3) and {@link TicketCategoryRepository} against real MySQL
 * ({@code tixrush_test_db}). Not {@code @Transactional}; numeric rules are tested with plain SQL, which bypasses the
 * entity's own checks, so a passing test proves MySQL itself rejects the row.
 */
@MySqlIntegrationTest
class TicketCategoryRepositoryIT {

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private TicketCategoryRepository categoryRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    private Event event;

    @BeforeEach
    void setUp() {
        databaseCleaner.clean();
        long organiserId = insertOrganiser(jdbcTemplate, "organiser@example.com");
        event = eventRepository.saveAndFlush(draftEvent(organiserId, "Concert"));
    }

    private TicketCategory category(Event owner, String name, String price) {
        return new TicketCategory(owner, name, new BigDecimal(price), 100, 4, CREATED);
    }

    // --- save and retrieve ------------------------------------------------------------------------------------------

    @Test
    void savesACategoryAndReadsBackEveryFieldAndItsEvent() {
        Long id = categoryRepository.saveAndFlush(
                new TicketCategory(event, "General", new BigDecimal("2500.00"), 100, 4, CREATED)).getId();

        assertThat(id).isNotNull().isPositive();
        TicketCategory found = categoryRepository.findById(id).orElseThrow();
        assertThat(found.getEvent().getId()).isEqualTo(event.getId());
        assertThat(found.getName()).isEqualTo("General");
        assertThat(found.getPrice()).isEqualTo(new BigDecimal("2500.00"));
        assertThat(found.getSellableQuantity()).isEqualTo(100);
        assertThat(found.getPerUserLimit()).isEqualTo(4);
        assertThat(found.getCreatedAt()).isEqualTo(CREATED);
        assertThat(found.getUpdatedAt()).isEqualTo(CREATED);
        assertThat(jdbcTemplate.queryForObject("SELECT event_id FROM ticket_categories WHERE id = ?", Long.class, id))
                .isEqualTo(event.getId());
    }

    @Test
    void storesExactDecimalPricesWithTwoDecimalPlaces() {
        Long general = categoryRepository.saveAndFlush(category(event, "General", "2500")).getId();
        Long vip = categoryRepository.saveAndFlush(category(event, "VIP", "999.99")).getId();
        Long cheap = categoryRepository.saveAndFlush(category(event, "Cheap", "0.1")).getId();
        Long free = categoryRepository.saveAndFlush(category(event, "Free", "0")).getId();
        Long max = categoryRepository.saveAndFlush(category(event, "Max", "9999999999.99")).getId();

        // The literal stored text: exact decimals, no binary floating-point artefacts.
        assertThat(storedPrice(general)).isEqualTo("2500.00");
        assertThat(storedPrice(vip)).isEqualTo("999.99");
        assertThat(storedPrice(cheap)).isEqualTo("0.10");
        assertThat(storedPrice(free)).isEqualTo("0.00");
        assertThat(storedPrice(max)).isEqualTo("9999999999.99");

        // Read back as BigDecimal with scale 2: equals(), not only compareTo().
        assertThat(categoryRepository.findById(vip).orElseThrow().getPrice()).isEqualTo(new BigDecimal("999.99"));
        assertThat(categoryRepository.findById(cheap).orElseThrow().getPrice()).isEqualTo(new BigDecimal("0.10"));
    }

    @Test
    void findsTheCategoriesOfOneEventOldestFirst() {
        Event other = eventRepository.saveAndFlush(draftEvent(event.getOrganiserId(), "Other"));
        Long general = categoryRepository.saveAndFlush(category(event, "General", "2500.00")).getId();
        categoryRepository.saveAndFlush(category(other, "General", "1000.00"));
        Long vip = categoryRepository.saveAndFlush(category(event, "VIP", "7500.00")).getId();

        assertThat(categoryRepository.findByEventIdOrderByIdAsc(event.getId()))
                .extracting(TicketCategory::getId).containsExactly(general, vip);
        assertThat(categoryRepository.findByEventIdOrderByIdAsc(other.getId())).hasSize(1);
        assertThat(categoryRepository.findByEventIdOrderByIdAsc(other.getId() + 1)).isEmpty();
    }

    @Test
    void categoryForANonExistentEventIsRejectedByTheForeignKey() {
        assertRejected(() -> insertWithSql(event.getId() + 1000, "General", "10.00", 1, 1),
                ER_NO_REFERENCED_ROW_2, "fk_ticket_categories_event");
    }

    // --- numeric CHECK constraints (plain SQL, bypassing the entity) --------------------------------------------------

    @Test
    void databaseRejectsANegativePriceButAcceptsZero() {
        assertRejectedByCheck(() -> insertWithSql(event.getId(), "A", "-0.01", 1, 1),
                "ck_ticket_categories_price_non_negative");
        assertRejectedByCheck(() -> insertWithSql(event.getId(), "A", "-2500.00", 1, 1),
                "ck_ticket_categories_price_non_negative");
        insertWithSql(event.getId(), "Free", "0.00", 1, 1);

        assertThat(categoryRepository.count()).isEqualTo(1);
    }

    @Test
    void databaseRejectsAZeroOrNegativeSellableQuantity() {
        assertRejectedByCheck(() -> insertWithSql(event.getId(), "A", "1.00", 0, 1),
                "ck_ticket_categories_quantity_positive");
        assertRejectedByCheck(() -> insertWithSql(event.getId(), "A", "1.00", -5, 1),
                "ck_ticket_categories_quantity_positive");
        insertWithSql(event.getId(), "A", "1.00", 1, 1);

        assertThat(categoryRepository.count()).isEqualTo(1);
    }

    @Test
    void databaseRejectsAZeroOrNegativePerUserLimit() {
        assertRejectedByCheck(() -> insertWithSql(event.getId(), "A", "1.00", 10, 0),
                "ck_ticket_categories_limit_positive");
        assertRejectedByCheck(() -> insertWithSql(event.getId(), "A", "1.00", 10, -1),
                "ck_ticket_categories_limit_positive");

        assertThat(categoryRepository.count()).isZero();
    }

    @Test
    void databaseRejectsAnUpdateThatBreaksANumericRule() {
        Long id = categoryRepository.saveAndFlush(category(event, "General", "2500.00")).getId();

        assertRejectedByCheck(() -> jdbcTemplate.update(
                "UPDATE ticket_categories SET sellable_quantity = 0 WHERE id = ?", id),
                "ck_ticket_categories_quantity_positive");
        assertRejectedByCheck(() -> jdbcTemplate.update(
                "UPDATE ticket_categories SET price = -1 WHERE id = ?", id),
                "ck_ticket_categories_price_non_negative");
        assertThat(storedPrice(id)).isEqualTo("2500.00");
    }

    @Test
    void databaseRoundsExtraDecimalPlacesSilentlyWhichIsWhyTheEntityRejectsThem() {
        // MySQL rounds a value with more decimals than DECIMAL(12,2) allows (a note, not an error, even in strict
        // mode). TicketCategory therefore refuses such prices instead of letting money be rounded (TicketCategoryTest).
        insertWithSql(event.getId(), "A", "10.005", 1, 1);
        assertThat(jdbcTemplate.queryForObject("SELECT CAST(price AS CHAR) FROM ticket_categories", String.class))
                .isEqualTo("10.01");
    }

    @Test
    void databaseRejectsAPriceThatDoesNotFitTheColumn() {
        assertThatThrownBy(() -> insertWithSql(event.getId(), "A", "10000000000.00", 1, 1))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertMySqlError(ex, 1264, "price")); // ER_WARN_DATA_OUT_OF_RANGE (strict mode)
    }

    // --- name uniqueness within an event -----------------------------------------------------------------------------

    @Test
    void duplicateNameInTheSameEventIsRejectedByTheUniqueConstraint() {
        categoryRepository.saveAndFlush(category(event, "VIP", "7500.00"));

        assertThatThrownBy(() -> categoryRepository.saveAndFlush(category(event, "VIP", "100.00")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertMySqlError(ex, ER_DUP_ENTRY, "uk_ticket_categories_event_name"));
        assertThat(categoryRepository.count()).isEqualTo(1);
    }

    @Test
    void namesDifferingOnlyInCaseOrSurroundingSpacesAreDuplicates() {
        categoryRepository.saveAndFlush(category(event, "VIP", "7500.00"));

        // Case: rejected by the case-insensitive collation of the unique key.
        assertThatThrownBy(() -> categoryRepository.saveAndFlush(category(event, "vip", "1.00")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertMySqlError(ex, ER_DUP_ENTRY, "uk_ticket_categories_event_name"));
        // Surrounding spaces: the entity strips them, so this is the same name again.
        assertThatThrownBy(() -> categoryRepository.saveAndFlush(category(event, "  VIP ", "1.00")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertMySqlError(ex, ER_DUP_ENTRY, "uk_ticket_categories_event_name"));
        // Plain SQL cannot sneak a padded variant past the unique key either.
        assertRejectedByCheck(() -> insertWithSql(event.getId(), "VIP ", "1.00", 1, 1),
                "ck_ticket_categories_name_trimmed");
        assertRejected(() -> insertWithSql(event.getId(), "Vip", "1.00", 1, 1), ER_DUP_ENTRY,
                "uk_ticket_categories_event_name");
        assertThatThrownBy(() -> insertWithSql(event.getId(), "VIP", "1.00", 1, 1))
                .isInstanceOf(DuplicateKeyException.class);

        assertThat(categoryRepository.count()).isEqualTo(1);
    }

    @Test
    void namesDifferingInAccentsAreDistinct() {
        categoryRepository.saveAndFlush(category(event, "Cafe", "1.00"));
        categoryRepository.saveAndFlush(category(event, "Café", "1.00"));

        assertThat(categoryRepository.count()).isEqualTo(2);
    }

    @Test
    void theSameNameIsAllowedForADifferentEvent() {
        Event other = eventRepository.saveAndFlush(draftEvent(event.getOrganiserId(), "Other"));

        categoryRepository.saveAndFlush(category(event, "VIP", "7500.00"));
        categoryRepository.saveAndFlush(category(other, "VIP", "5000.00"));

        assertThat(categoryRepository.count()).isEqualTo(2);
    }

    @Test
    void databaseRejectsBlankNames() {
        assertRejectedByCheck(() -> insertWithSql(event.getId(), "", "1.00", 1, 1),
                "ck_ticket_categories_name_not_blank");
        assertRejectedByCheck(() -> insertWithSql(event.getId(), "   ", "1.00", 1, 1),
                "ck_ticket_categories_name");
    }

    @Test
    void concurrentInsertsOfTheSameNameLeaveExactlyOneCategory() throws Exception {
        int threads = 8;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String variant = i % 2 == 0 ? "Early Bird" : " EARLY BIRD ";
                Callable<Boolean> insert = () -> {
                    startGate.await();
                    try {
                        categoryRepository.saveAndFlush(category(event, variant, "1500.00"));
                        return true;
                    } catch (DataIntegrityViolationException ex) {
                        assertMySqlError(ex, ER_DUP_ENTRY, "uk_ticket_categories_event_name");
                        return false;
                    }
                };
                results.add(executor.submit(insert));
            }
            startGate.countDown();

            int successes = 0;
            for (Future<Boolean> result : results) {
                if (result.get(30, TimeUnit.SECONDS)) {
                    successes++;
                }
            }
            assertThat(successes).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
        assertThat(categoryRepository.count()).isEqualTo(1);
    }

    // --- helpers ---------------------------------------------------------------------------------------------------

    private String storedPrice(Long id) {
        return jdbcTemplate.queryForObject("SELECT CAST(price AS CHAR) FROM ticket_categories WHERE id = ?",
                String.class, id);
    }

    private void insertWithSql(long eventId, String name, String price, int quantity, int limit) {
        jdbcTemplate.update("""
                INSERT INTO ticket_categories (event_id, name, price, sellable_quantity, per_user_limit,
                                               created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, '2026-12-21 08:00:00', '2026-12-21 08:00:00')""",
                eventId, name, new BigDecimal(price), quantity, limit);
    }
}
