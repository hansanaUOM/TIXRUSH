package com.tixrush.tixrush_backend.catalog.infrastructure;

import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.CREATED;
import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.draftFlashSale;
import static com.tixrush.tixrush_backend.catalog.infrastructure.CatalogTestData.insertOrganiser;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.ER_NO_REFERENCED_ROW_2;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertMySqlError;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertRejected;
import static com.tixrush.tixrush_backend.testsupport.MySqlErrors.assertRejectedByCheck;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.tixrush.tixrush_backend.catalog.domain.FlashSale;
import com.tixrush.tixrush_backend.catalog.domain.SaleProduct;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

/**
 * T024: the {@code sale_products} table (Flyway V4) and {@link SaleProductRepository} against real MySQL
 * ({@code tixrush_test_db}). Not {@code @Transactional}; rules are tested with plain SQL, which bypasses the entity's
 * own checks, so a passing test proves MySQL itself rejects the row.
 */
@MySqlIntegrationTest
class SaleProductRepositoryIT {

    @Autowired
    private FlashSaleRepository flashSaleRepository;

    @Autowired
    private SaleProductRepository productRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private FlashSale sale;

    @BeforeEach
    void setUp() {
        databaseCleaner.clean();
        long organiserId = insertOrganiser(jdbcTemplate, "organiser@example.com");
        sale = flashSaleRepository.saveAndFlush(draftFlashSale(organiserId, "Merch Drop"));
    }

    private SaleProduct product(FlashSale owner, String name, String price) {
        return new SaleProduct(owner, name, null, new BigDecimal(price), 50, 2, CREATED);
    }

    // --- save and retrieve ------------------------------------------------------------------------------------------

    @Test
    void savesAProductAndReadsBackEveryFieldAndItsFlashSale() {
        Long id = productRepository.saveAndFlush(new SaleProduct(sale, "Tour Hoodie", "Black, size M.",
                new BigDecimal("999.99"), 50, 2, CREATED)).getId();

        assertThat(id).isNotNull().isPositive();
        SaleProduct found = productRepository.findById(id).orElseThrow();
        assertThat(found.getFlashSale().getId()).isEqualTo(sale.getId());
        assertThat(found.getName()).isEqualTo("Tour Hoodie");
        assertThat(found.getDescription()).isEqualTo("Black, size M.");
        assertThat(found.getPrice()).isEqualTo(new BigDecimal("999.99"));
        assertThat(found.getSellableQuantity()).isEqualTo(50);
        assertThat(found.getPerUserLimit()).isEqualTo(2);
        assertThat(found.getCreatedAt()).isEqualTo(CREATED);
        assertThat(found.getUpdatedAt()).isEqualTo(CREATED);
        assertThat(jdbcTemplate.queryForObject("SELECT flash_sale_id FROM sale_products WHERE id = ?", Long.class, id))
                .isEqualTo(sale.getId());
    }

    @Test
    void storesExactDecimalPricesWithTwoDecimalPlacesAndTheLargestValues() {
        Long whole = productRepository.saveAndFlush(product(sale, "Whole", "2500")).getId();
        Long cheap = productRepository.saveAndFlush(product(sale, "Cheap", "0.1")).getId();
        Long free = productRepository.saveAndFlush(product(sale, "Free", "0")).getId();
        Long max = productRepository.saveAndFlush(new SaleProduct(sale, "Max", null, new BigDecimal("9999999999.99"),
                Integer.MAX_VALUE, Integer.MAX_VALUE, CREATED)).getId();

        assertThat(storedPrice(whole)).isEqualTo("2500.00");
        assertThat(storedPrice(cheap)).isEqualTo("0.10");
        assertThat(storedPrice(free)).isEqualTo("0.00");
        assertThat(storedPrice(max)).isEqualTo("9999999999.99");
        SaleProduct largest = productRepository.findById(max).orElseThrow();
        assertThat(largest.getPrice()).isEqualTo(new BigDecimal("9999999999.99"));
        assertThat(largest.getSellableQuantity()).isEqualTo(Integer.MAX_VALUE);
        assertThat(productRepository.findById(cheap).orElseThrow().getPrice()).isEqualTo(new BigDecimal("0.10"));
    }

    @Test
    void findsTheProductsOfOneFlashSaleOldestFirst() {
        FlashSale other = flashSaleRepository.saveAndFlush(draftFlashSale(sale.getOrganiserId(), "Other"));
        Long hoodie = productRepository.saveAndFlush(product(sale, "Hoodie", "999.99")).getId();
        productRepository.saveAndFlush(product(other, "Hoodie", "500.00"));
        Long cap = productRepository.saveAndFlush(product(sale, "Cap", "250.00")).getId();

        assertThat(productRepository.findByFlashSaleIdOrderByIdAsc(sale.getId()))
                .extracting(SaleProduct::getId).containsExactly(hoodie, cap);
        assertThat(productRepository.findByFlashSaleIdOrderByIdAsc(other.getId())).hasSize(1);
        assertThat(productRepository.findByFlashSaleIdOrderByIdAsc(other.getId() + 1)).isEmpty();
    }

    @Test
    void deletesAllProductsOfOneFlashSaleOnlyThenTheFlashSaleCanBeDeleted() {
        FlashSale other = flashSaleRepository.saveAndFlush(draftFlashSale(sale.getOrganiserId(), "Other"));
        productRepository.saveAndFlush(product(sale, "Hoodie", "999.99"));
        productRepository.saveAndFlush(product(sale, "Hoodie", "999.99"));
        Long kept = productRepository.saveAndFlush(product(other, "Cap", "250.00")).getId();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        Integer deleted = tx.execute(status -> productRepository.deleteByFlashSaleId(sale.getId()));
        Integer none = tx.execute(status -> productRepository.deleteByFlashSaleId(sale.getId()));
        flashSaleRepository.deleteById(sale.getId());

        assertThat(deleted).isEqualTo(2);
        assertThat(none).isZero();
        assertThat(jdbcTemplate.queryForList("SELECT id FROM sale_products", Long.class)).containsExactly(kept);
        assertThat(jdbcTemplate.queryForList("SELECT id FROM flash_sales", Long.class)).containsExactly(other.getId());
    }

    @Test
    void findsAProductOnlyWithinItsOwnFlashSale() {
        FlashSale other = flashSaleRepository.saveAndFlush(draftFlashSale(sale.getOrganiserId(), "Other"));
        Long id = productRepository.saveAndFlush(product(sale, "Hoodie", "999.99")).getId();

        assertThat(productRepository.findByIdAndFlashSaleId(id, sale.getId())).isPresent();
        Optional<SaleProduct> viaOtherSale = productRepository.findByIdAndFlashSaleId(id, other.getId());
        Optional<SaleProduct> missing = productRepository.findByIdAndFlashSaleId(id + 1000, sale.getId());
        assertThat(viaOtherSale).isEmpty();
        assertThat(missing).isEmpty();
    }

    @Test
    void productForANonExistentFlashSaleIsRejectedByTheForeignKey() {
        assertRejected(() -> insertWithSql(sale.getId() + 1000, "Hoodie", null, "10.00", 1, 1),
                ER_NO_REFERENCED_ROW_2, "fk_sale_products_flash_sale");
        assertThat(productRepository.count()).isZero();
    }

    // --- T024 decision: names are not unique within a flash sale ------------------------------------------------------

    @Test
    void productsOfOneFlashSaleMayShareAName() {
        productRepository.saveAndFlush(new SaleProduct(sale, "Tour Hoodie", "Size M", BigDecimal.TEN, 5, 1, CREATED));
        productRepository.saveAndFlush(new SaleProduct(sale, "Tour Hoodie", "Size L", BigDecimal.TEN, 5, 1, CREATED));
        insertWithSql(sale.getId(), "tour hoodie", null, "10.00", 1, 1);

        assertThat(productRepository.findByFlashSaleIdOrderByIdAsc(sale.getId())).hasSize(3);
    }

    // --- CHECK constraints (plain SQL, bypassing the entity) -----------------------------------------------------------

    @Test
    void databaseRejectsANegativePriceButAcceptsZero() {
        assertRejectedByCheck(() -> insertWithSql(sale.getId(), "A", null, "-0.01", 1, 1),
                "ck_sale_products_price_non_negative");
        assertRejectedByCheck(() -> insertWithSql(sale.getId(), "A", null, "-999.99", 1, 1),
                "ck_sale_products_price_non_negative");
        insertWithSql(sale.getId(), "Free", null, "0.00", 1, 1);

        assertThat(productRepository.count()).isEqualTo(1);
    }

    @Test
    void databaseRejectsAZeroOrNegativeSellableQuantity() {
        assertRejectedByCheck(() -> insertWithSql(sale.getId(), "A", null, "1.00", 0, 1),
                "ck_sale_products_quantity_positive");
        assertRejectedByCheck(() -> insertWithSql(sale.getId(), "A", null, "1.00", -5, 1),
                "ck_sale_products_quantity_positive");
        insertWithSql(sale.getId(), "A", null, "1.00", 1, 1);

        assertThat(productRepository.count()).isEqualTo(1);
    }

    @Test
    void databaseRejectsAZeroOrNegativePerUserLimit() {
        assertRejectedByCheck(() -> insertWithSql(sale.getId(), "A", null, "1.00", 10, 0),
                "ck_sale_products_limit_positive");
        assertRejectedByCheck(() -> insertWithSql(sale.getId(), "A", null, "1.00", 10, -1),
                "ck_sale_products_limit_positive");

        assertThat(productRepository.count()).isZero();
    }

    @Test
    void databaseRejectsAnUpdateThatBreaksANumericRule() {
        Long id = productRepository.saveAndFlush(product(sale, "Hoodie", "999.99")).getId();

        assertRejectedByCheck(() -> jdbcTemplate.update(
                "UPDATE sale_products SET sellable_quantity = 0 WHERE id = ?", id),
                "ck_sale_products_quantity_positive");
        assertRejectedByCheck(() -> jdbcTemplate.update(
                "UPDATE sale_products SET per_user_limit = -1 WHERE id = ?", id),
                "ck_sale_products_limit_positive");
        assertRejectedByCheck(() -> jdbcTemplate.update(
                "UPDATE sale_products SET price = -1 WHERE id = ?", id),
                "ck_sale_products_price_non_negative");
        assertThat(storedPrice(id)).isEqualTo("999.99");
    }

    @Test
    void databaseRoundsExtraDecimalPlacesSilentlyWhichIsWhyTheEntityRejectsThem() {
        // As for ticket categories: MySQL rounds 10.005 to 10.01 without an error, so SaleProduct refuses such
        // prices instead (SaleProductTest).
        insertWithSql(sale.getId(), "A", null, "10.005", 1, 1);
        assertThat(jdbcTemplate.queryForObject("SELECT CAST(price AS CHAR) FROM sale_products", String.class))
                .isEqualTo("10.01");
    }

    @Test
    void databaseRejectsAPriceThatDoesNotFitDecimal12x2() {
        assertThatThrownBy(() -> insertWithSql(sale.getId(), "A", null, "10000000000.00", 1, 1))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertMySqlError(ex, 1264, "price")); // ER_WARN_DATA_OUT_OF_RANGE (strict mode)
    }

    @Test
    void databaseRejectsBlankOrUntrimmedNames() {
        assertRejectedByCheck(() -> insertWithSql(sale.getId(), "", null, "1.00", 1, 1),
                "ck_sale_products_name_not_blank");
        assertRejectedByCheck(() -> insertWithSql(sale.getId(), "   ", null, "1.00", 1, 1),
                "ck_sale_products_name");
        assertRejectedByCheck(() -> insertWithSql(sale.getId(), " Hoodie", null, "1.00", 1, 1),
                "ck_sale_products_name_trimmed");
        assertRejectedByCheck(() -> insertWithSql(sale.getId(), "Hoodie ", null, "1.00", 1, 1),
                "ck_sale_products_name_trimmed");

        assertThat(productRepository.count()).isZero();
    }

    @Test
    void databaseRejectsABlankOrOverlongDescriptionButAcceptsNullAndTheMaximum() {
        assertRejectedByCheck(() -> insertWithSql(sale.getId(), "A", "  ", "1.00", 1, 1),
                "ck_sale_products_description_valid");
        assertRejectedByCheck(() -> insertWithSql(sale.getId(), "A", "d".repeat(5001), "1.00", 1, 1),
                "ck_sale_products_description_valid");
        insertWithSql(sale.getId(), "A", null, "1.00", 1, 1);
        insertWithSql(sale.getId(), "B", "d".repeat(5000), "1.00", 1, 1);

        assertThat(productRepository.count()).isEqualTo(2);
    }

    @Test
    void databaseRejectsUpdatedAtBeforeCreatedAt() {
        Long id = productRepository.saveAndFlush(product(sale, "Hoodie", "999.99")).getId();

        assertRejectedByCheck(() -> jdbcTemplate.update(
                "UPDATE sale_products SET updated_at = created_at - INTERVAL 1 MICROSECOND WHERE id = ?", id),
                "ck_sale_products_updated_not_before_created");
    }

    // --- helpers ---------------------------------------------------------------------------------------------------

    private String storedPrice(Long id) {
        return jdbcTemplate.queryForObject("SELECT CAST(price AS CHAR) FROM sale_products WHERE id = ?",
                String.class, id);
    }

    private void insertWithSql(long flashSaleId, String name, String description, String price, int quantity,
            int limit) {
        jdbcTemplate.update("""
                INSERT INTO sale_products (flash_sale_id, name, description, price, sellable_quantity, per_user_limit,
                                           created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, '2026-12-21 08:00:00', '2026-12-21 08:00:00')""",
                flashSaleId, name, description, new BigDecimal(price), quantity, limit);
    }
}
