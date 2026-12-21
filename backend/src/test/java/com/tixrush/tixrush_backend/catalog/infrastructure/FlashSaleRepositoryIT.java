package com.tixrush.tixrush_backend.catalog.infrastructure;

import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.CREATED;
import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.SALE_END;
import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.SALE_START;
import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.draftEvent;
import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.draftFlashSale;
import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.insertOrganiser;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.ER_NO_REFERENCED_ROW_2;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.ER_ROW_IS_REFERENCED_2;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertMySqlError;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertRejected;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertRejectedByCheck;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.tixrush.tixrush_backend.catalog.domain.Event;
import com.tixrush.tixrush_backend.catalog.domain.FlashSale;
import com.tixrush.tixrush_backend.catalog.domain.FlashSaleStatus;
import com.tixrush.tixrush_backend.catalog.domain.SaleProduct;
import com.tixrush.tixrush_backend.catalog.domain.TicketCategory;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T024: the {@code flash_sales} table (Flyway V4) and {@link FlashSaleRepository} against real MySQL
 * ({@code tixrush_test_db}).
 *
 * <p>Not {@code @Transactional}: every save is flushed and committed, so the constraints really run in MySQL. Rules
 * that the entity already enforces are tested with plain SQL, which bypasses Java entirely, so a passing test proves
 * the database itself rejects the row.
 */
@MySqlIntegrationTest
class FlashSaleRepositoryIT {

    /** MySQL: "Statement aborted because lock(s) could not be acquired immediately and NOWAIT is set". */
    private static final int ER_LOCK_NOWAIT = 3572;

    @Autowired
    private FlashSaleRepository flashSaleRepository;

    @Autowired
    private SaleProductRepository productRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private TicketCategoryRepository categoryRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private long organiserId;

    @BeforeEach
    void setUp() {
        databaseCleaner.clean();
        organiserId = insertOrganiser(jdbcTemplate, "organiser@example.com");
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    // --- save and retrieve ------------------------------------------------------------------------------------------

    @Test
    void savesAFlashSaleAndReadsBackEveryFieldWithItsOrganiserId() {
        Long id = flashSaleRepository.saveAndFlush(new FlashSale(organiserId, "Midnight Merch Drop",
                "Limited tour merchandise.", Instant.parse("2027-01-10T10:00:00.000001Z"), SALE_END, CREATED)).getId();

        assertThat(id).isNotNull().isPositive();
        FlashSale found = flashSaleRepository.findById(id).orElseThrow();
        assertThat(found.getOrganiserId()).isEqualTo(organiserId);
        assertThat(found.getTitle()).isEqualTo("Midnight Merch Drop");
        assertThat(found.getDescription()).isEqualTo("Limited tour merchandise.");
        assertThat(found.getSaleStartsAt()).isEqualTo(Instant.parse("2027-01-10T10:00:00.000001Z"));
        assertThat(found.getSaleEndsAt()).isEqualTo(SALE_END);
        assertThat(found.getStatus()).isEqualTo(FlashSaleStatus.DRAFT);
        assertThat(found.getCreatedAt()).isEqualTo(CREATED);
        assertThat(found.getUpdatedAt()).isEqualTo(CREATED);

        // Stored as UTC wall-clock values with microseconds, and the status by its exact constant name.
        assertThat(jdbcTemplate.queryForMap("""
                SELECT organiser_id, status, CAST(sale_starts_at AS CHAR) AS starts, CAST(created_at AS CHAR) AS created
                FROM flash_sales WHERE id = ?""", id))
                .containsEntry("organiser_id", organiserId)
                .containsEntry("status", "DRAFT")
                .containsEntry("starts", "2027-01-10 10:00:00.000001")
                .containsEntry("created", "2026-12-21 08:00:00.123456");
    }

    @Test
    void savesAFlashSaleWithoutADescription() {
        Long id = flashSaleRepository.saveAndFlush(
                new FlashSale(organiserId, "T", null, SALE_START, SALE_END, CREATED)).getId();

        assertThat(flashSaleRepository.findById(id).orElseThrow().getDescription()).isNull();
    }

    @Test
    void findsAFlashSaleOnlyForItsOwnOrganiser() {
        long other = insertOrganiser(jdbcTemplate, "other@example.com");
        Long id = flashSaleRepository.saveAndFlush(draftFlashSale(organiserId, "Mine")).getId();

        assertThat(flashSaleRepository.findByIdAndOrganiserId(id, organiserId)).isPresent();
        Optional<FlashSale> foreign = flashSaleRepository.findByIdAndOrganiserId(id, other);
        Optional<FlashSale> missing = flashSaleRepository.findByIdAndOrganiserId(id + 1000, organiserId);
        assertThat(foreign).isEmpty();
        assertThat(missing).isEmpty();
    }

    @Test
    void pagesAnOrganisersFlashSalesOldestFirstWithoutOtherOrganisersSales() {
        long other = insertOrganiser(jdbcTemplate, "other@example.com");
        Long first = flashSaleRepository.saveAndFlush(draftFlashSale(organiserId, "First")).getId();
        flashSaleRepository.saveAndFlush(draftFlashSale(other, "Foreign"));
        Long second = flashSaleRepository.saveAndFlush(draftFlashSale(organiserId, "Second")).getId();
        Long third = flashSaleRepository.saveAndFlush(draftFlashSale(organiserId, "Third")).getId();

        Page<FlashSale> page0 = flashSaleRepository.findByOrganiserIdOrderByIdAsc(organiserId, PageRequest.of(0, 2));
        Page<FlashSale> page1 = flashSaleRepository.findByOrganiserIdOrderByIdAsc(organiserId, PageRequest.of(1, 2));

        assertThat(page0.getContent()).extracting(FlashSale::getId).containsExactly(first, second);
        assertThat(page1.getContent()).extracting(FlashSale::getId).containsExactly(third);
        assertThat(page0.getTotalElements()).isEqualTo(3);
        assertThat(page0.getTotalPages()).isEqualTo(2);
        assertThat(flashSaleRepository.findByOrganiserIdOrderByIdAsc(other, PageRequest.of(0, 10)).getContent())
                .extracting(FlashSale::getTitle).containsExactly("Foreign");
    }

    @Test
    void lockingFindIsOwnerScopedAndHoldsTheRowLockUntilCommit() throws Exception {
        long other = insertOrganiser(jdbcTemplate, "other@example.com");
        Long id = flashSaleRepository.saveAndFlush(draftFlashSale(organiserId, "Locked")).getId();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        tx.executeWithoutResult(status -> {
            assertThat(flashSaleRepository.findByIdAndOrganiserIdForUpdate(id, other)).isEmpty();
            assertThat(flashSaleRepository.findByIdAndOrganiserIdForUpdate(id, organiserId)).isPresent();
            // Another connection cannot lock the row while this transaction holds it (NOWAIT fails at once instead of
            // waiting, so the check needs no timing assumptions).
            Throwable blocked = runOnOtherConnection(id);
            assertThat(blocked).isInstanceOf(DataAccessException.class);
            assertMySqlError(blocked, ER_LOCK_NOWAIT, "NOWAIT");
        });

        assertThat(runOnOtherConnection(id)).as("lock released at commit").isNull();
    }

    private Throwable runOnOtherConnection(long id) {
        try {
            return executor.submit(() -> {
                try {
                    jdbcTemplate.queryForList("SELECT id FROM flash_sales WHERE id = ? FOR UPDATE NOWAIT", id);
                    return null;
                } catch (RuntimeException ex) {
                    return (Throwable) ex;
                }
            }).get(30, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    // --- foreign keys ------------------------------------------------------------------------------------------------

    @Test
    void flashSaleForANonExistentOrganiserIsRejectedByTheForeignKey() {
        assertThatThrownBy(() -> flashSaleRepository.saveAndFlush(draftFlashSale(organiserId + 1000, "Orphan")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertMySqlError(ex, ER_NO_REFERENCED_ROW_2, "fk_flash_sales_organiser"));
        assertRejected(() -> insertWithSql(organiserId + 1000, "T", null, "2027-01-10", "2027-01-11", "DRAFT"),
                ER_NO_REFERENCED_ROW_2, "fk_flash_sales_organiser");
        assertThat(flashSaleRepository.count()).isZero();
    }

    @Test
    void organiserWithFlashSalesAndFlashSaleWithProductsCannotBeDeleted() {
        FlashSale sale = flashSaleRepository.saveAndFlush(draftFlashSale(organiserId, "T"));
        productRepository.saveAndFlush(new SaleProduct(sale, "Hoodie", null, BigDecimal.TEN, 5, 1, CREATED));

        assertRejected(() -> jdbcTemplate.update("DELETE FROM flash_sales WHERE id = ?", sale.getId()),
                ER_ROW_IS_REFERENCED_2, "fk_sale_products_flash_sale");
        assertRejected(() -> jdbcTemplate.update("DELETE FROM users WHERE id = ?", organiserId),
                ER_ROW_IS_REFERENCED_2, "fk_flash_sales_organiser");
        assertThat(flashSaleRepository.count()).isEqualTo(1);
        assertThat(productRepository.count()).isEqualTo(1);
    }

    // --- CHECK constraints enforced by MySQL (plain SQL, bypassing the entity) ----------------------------------------

    @Test
    void databaseRejectsASaleThatDoesNotEndAfterItStarts() {
        assertRejectedByCheck(() -> insertWithSql(organiserId, "T", null, "2027-01-10 10:00:00",
                "2027-01-10 10:00:00", "DRAFT"), "ck_flash_sales_sale_window");
        assertRejectedByCheck(() -> insertWithSql(organiserId, "T", null, "2027-01-10 10:00:00",
                "2027-01-09 10:00:00", "DRAFT"), "ck_flash_sales_sale_window");
        // One microsecond later is a valid window.
        insertWithSql(organiserId, "T", null, "2027-01-10 10:00:00.000000", "2027-01-10 10:00:00.000001", "DRAFT");

        assertThat(flashSaleRepository.count()).isEqualTo(1);
    }

    @Test
    void databaseRejectsASaleWindowChangedToEndBeforeItStarts() {
        Long id = flashSaleRepository.saveAndFlush(draftFlashSale(organiserId, "T")).getId();

        assertRejectedByCheck(() -> jdbcTemplate.update(
                "UPDATE flash_sales SET sale_ends_at = sale_starts_at - INTERVAL 1 SECOND WHERE id = ?", id),
                "ck_flash_sales_sale_window");
        assertThat(flashSaleRepository.findById(id).orElseThrow().getSaleEndsAt()).isEqualTo(SALE_END);
    }

    @Test
    void databaseAcceptsOnlyTheExactFlashSaleStatusNames() {
        assertRejectedByCheck(() -> insertWithSql(organiserId, "T", null, "2027-01-10", "2027-01-11", "draft"),
                "ck_flash_sales_status");
        assertRejectedByCheck(() -> insertWithSql(organiserId, "T", null, "2027-01-10", "2027-01-11", "ARCHIVED"),
                "ck_flash_sales_status");
        assertRejectedByCheck(() -> insertWithSql(organiserId, "T", null, "2027-01-10", "2027-01-11", "DRAFT "),
                "ck_flash_sales_status");

        for (FlashSaleStatus status : FlashSaleStatus.values()) {
            insertWithSql(organiserId, "T", null, "2027-01-10", "2027-01-11", status.name());
        }
        assertThat(flashSaleRepository.findAll()).extracting(FlashSale::getStatus)
                .containsExactlyInAnyOrder(FlashSaleStatus.values());
    }

    @Test
    void databaseRejectsBlankTitleAndBlankOrOverlongDescription() {
        assertRejectedByCheck(() -> insertWithSql(organiserId, "", null, "2027-01-10", "2027-01-11", "DRAFT"),
                "ck_flash_sales_title_not_blank");
        assertRejectedByCheck(() -> insertWithSql(organiserId, "   ", null, "2027-01-10", "2027-01-11", "DRAFT"),
                "ck_flash_sales_title_not_blank");
        assertRejectedByCheck(() -> insertWithSql(organiserId, "T", "  ", "2027-01-10", "2027-01-11", "DRAFT"),
                "ck_flash_sales_description_valid");
        assertRejectedByCheck(() -> insertWithSql(organiserId, "T", "d".repeat(5001), "2027-01-10", "2027-01-11",
                "DRAFT"), "ck_flash_sales_description_valid");
        insertWithSql(organiserId, "T", "d".repeat(5000), "2027-01-10", "2027-01-11", "DRAFT");

        assertThat(flashSaleRepository.count()).isEqualTo(1);
    }

    @Test
    void databaseRejectsUpdatedAtBeforeCreatedAt() {
        Long id = flashSaleRepository.saveAndFlush(draftFlashSale(organiserId, "T")).getId();

        assertRejectedByCheck(() -> jdbcTemplate.update(
                "UPDATE flash_sales SET updated_at = created_at - INTERVAL 1 MICROSECOND WHERE id = ?", id),
                "ck_flash_sales_updated_not_before_created");
        assertRejectedByCheck(() -> jdbcTemplate.update("""
                INSERT INTO flash_sales (organiser_id, title, description, sale_starts_at, sale_ends_at, status,
                                         created_at, updated_at)
                VALUES (?, 'T', NULL, '2027-01-10', '2027-01-11', 'DRAFT', '2026-12-21 08:00:00',
                        '2026-12-21 07:59:59.999999')""", organiserId), "ck_flash_sales_updated_not_before_created");
    }

    // --- coexistence with the T021 catalogue tables -----------------------------------------------------------------

    @Test
    void eventsAndCategoriesAreUnaffectedByFlashSalesOfTheSameOrganiser() {
        Event event = eventRepository.saveAndFlush(draftEvent(organiserId, "Concert"));
        TicketCategory category = categoryRepository.saveAndFlush(
                new TicketCategory(event, "VIP", new BigDecimal("7500.00"), 20, 2, CREATED));
        FlashSale sale = flashSaleRepository.saveAndFlush(draftFlashSale(organiserId, "Merch"));
        SaleProduct product = productRepository.saveAndFlush(
                new SaleProduct(sale, "VIP", null, new BigDecimal("999.99"), 50, 2, CREATED));

        // Separate tables and id sequences; the same organiser and even the same name in both kinds of sale.
        assertThat(eventRepository.findByOrganiserIdOrderByIdAsc(organiserId, PageRequest.of(0, 10)).getContent())
                .extracting(Event::getTitle).containsExactly("Concert");
        assertThat(categoryRepository.findByEventIdOrderByIdAsc(event.getId()))
                .extracting(TicketCategory::getId).containsExactly(category.getId());
        assertThat(flashSaleRepository.findByOrganiserIdOrderByIdAsc(organiserId, PageRequest.of(0, 10)).getContent())
                .extracting(FlashSale::getTitle).containsExactly("Merch");
        assertThat(productRepository.findByFlashSaleIdOrderByIdAsc(sale.getId()))
                .extracting(SaleProduct::getId).containsExactly(product.getId());
        assertThat(categoryRepository.findById(category.getId()).orElseThrow().getPrice())
                .isEqualTo(new BigDecimal("7500.00"));
    }

    // --- helpers ---------------------------------------------------------------------------------------------------

    private void insertWithSql(long organiser, String title, String description, String saleStart, String saleEnd,
            String status) {
        jdbcTemplate.update("""
                INSERT INTO flash_sales (organiser_id, title, description, sale_starts_at, sale_ends_at, status,
                                         created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, '2026-12-21 08:00:00', '2026-12-21 08:00:00')""",
                organiser, title, description, saleStart, saleEnd, status);
    }
}
