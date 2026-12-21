package com.tixrush.tixrush_backend.catalog.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;

/** T024: {@link SaleProduct} invariants, mirroring the CHECK constraints of {@code sale_products}. */
class SaleProductTest {

    private static final Instant NOW = Instant.parse("2026-12-21T08:00:00.123456789Z");

    private static final FlashSale SALE = new FlashSale(1L, "Merch Drop", null, Instant.parse("2027-01-10T10:00:00Z"),
            Instant.parse("2027-01-10T12:00:00Z"), Instant.parse("2026-12-21T08:00:00Z"));

    private static SaleProduct product(String name, String price, int quantity, int limit) {
        return new SaleProduct(SALE, name, null, price == null ? null : new BigDecimal(price), quantity, limit, NOW);
    }

    @Test
    void newProductHasAllValuesSet() {
        SaleProduct product = new SaleProduct(SALE, "Tour Hoodie", "Black, size M.", new BigDecimal("999.99"), 50, 2,
                NOW);

        assertThat(product.getId()).isNull();
        assertThat(product.getFlashSale()).isSameAs(SALE);
        assertThat(product.getName()).isEqualTo("Tour Hoodie");
        assertThat(product.getDescription()).isEqualTo("Black, size M.");
        assertThat(product.getPrice()).isEqualTo(new BigDecimal("999.99"));
        assertThat(product.getSellableQuantity()).isEqualTo(50);
        assertThat(product.getPerUserLimit()).isEqualTo(2);
        assertThat(product.getCreatedAt()).isEqualTo(Instant.parse("2026-12-21T08:00:00.123456Z"));
        assertThat(product.getUpdatedAt()).isEqualTo(product.getCreatedAt());
    }

    @Test
    void descriptionIsOptionalButNotBlankOrTooLong() {
        assertThat(product("A", "1.00", 1, 1).getDescription()).isNull();
        String longest = "d".repeat(SaleProduct.DESCRIPTION_MAX_LENGTH);
        assertThat(new SaleProduct(SALE, "A", longest, BigDecimal.ONE, 1, 1, NOW).getDescription())
                .isEqualTo(longest);

        assertThatThrownBy(() -> new SaleProduct(SALE, "A", " \t", BigDecimal.ONE, 1, 1, NOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("description");
        assertThatThrownBy(() -> new SaleProduct(SALE, "A", longest + "d", BigDecimal.ONE, 1, 1, NOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("description");
    }

    @Test
    void nameIsStrippedAndMustNotBeBlankOrTooLong() {
        assertThat(product("  Tour Hoodie \t", "1.00", 1, 1).getName()).isEqualTo("Tour Hoodie");

        assertThatThrownBy(() -> product(" \t ", "1.00", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("name");
        assertThatThrownBy(() -> product("", "1.00", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("name");
        assertThatThrownBy(() -> product(null, "1.00", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("name");

        String longest = "n".repeat(SaleProduct.NAME_MAX_LENGTH);
        assertThat(product(" " + longest + " ", "1.00", 1, 1).getName()).isEqualTo(longest);
        assertThatThrownBy(() -> product(longest + "n", "1.00", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("name");
    }

    @Test
    void priceIsKeptWithScaleTwoUpToTheDecimal12x2Maximum() {
        assertThat(product("A", "999", 1, 1).getPrice()).isEqualTo(new BigDecimal("999.00"));
        assertThat(product("A", "999.9", 1, 1).getPrice()).isEqualTo(new BigDecimal("999.90"));
        // Trailing zeros beyond two places are not meaningful: 10.500 is exactly 10.50.
        assertThat(product("A", "10.500", 1, 1).getPrice()).isEqualTo(new BigDecimal("10.50"));
        assertThat(product("A", "0", 1, 1).getPrice()).isEqualTo(new BigDecimal("0.00"));
        assertThat(product("A", "9999999999.99", 1, 1).getPrice()).isEqualTo(SaleProduct.MAX_PRICE);
        assertThat(SaleProduct.MAX_PRICE).isEqualTo(TicketCategory.MAX_PRICE);
    }

    @Test
    void rejectsInvalidPricesInsteadOfRoundingThem() {
        assertThatThrownBy(() -> product("A", "-0.01", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("negative");
        assertThatThrownBy(() -> product("A", "10.005", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("decimal places");
        assertThatThrownBy(() -> product("A", "0.001", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("decimal places");
        assertThatThrownBy(() -> product("A", "10000000000.00", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("greater than");
        assertThatThrownBy(() -> product("A", "9999999999.991", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("decimal places");
        assertThatThrownBy(() -> product("A", null, 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("price");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void rejectsNonPositiveQuantityAndLimit(int value) {
        assertThatThrownBy(() -> product("A", "1.00", value, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sellableQuantity");
        assertThatThrownBy(() -> product("A", "1.00", 1, value))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("perUserLimit");
    }

    @Test
    void acceptsTheLargestQuantityAndLimit() {
        SaleProduct product = product("A", "1.00", Integer.MAX_VALUE, Integer.MAX_VALUE);

        assertThat(product.getSellableQuantity()).isEqualTo(Integer.MAX_VALUE);
        assertThat(product.getPerUserLimit()).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void requiresFlashSaleAndTime() {
        assertThatThrownBy(() -> new SaleProduct(null, "A", null, BigDecimal.ONE, 1, 1, NOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("flashSale");
        assertThatThrownBy(() -> new SaleProduct(SALE, "A", null, BigDecimal.ONE, 1, 1, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("now");
    }

    @ParameterizedTest
    @EnumSource(value = FlashSaleStatus.class, names = {"PUBLISHED", "CANCELLED"})
    void productsCanBeCreatedOnlyForADraftFlashSale(FlashSaleStatus status) {
        FlashSale sale = new FlashSale(1L, "Merch Drop", null, Instant.parse("2027-01-10T10:00:00Z"),
                Instant.parse("2027-01-10T12:00:00Z"), Instant.parse("2026-12-21T08:00:00Z"));
        ReflectionTestUtils.setField(sale, "status", status); // no transition method until T028

        assertThatThrownBy(() -> new SaleProduct(sale, "A", null, BigDecimal.ONE, 1, 1, NOW))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
                    assertThat(ex.getMessage()).isEqualTo("Only draft flash sales can be edited.");
                });
    }

    // --- update (T025) ------------------------------------------------------------------------------------------------

    @Test
    void updateReplacesAllValuesAndKeepsFlashSaleAndCreationTime() {
        SaleProduct product = new SaleProduct(SALE, "Tour Hoodie", "Black, size M.", new BigDecimal("999.99"), 50, 2,
                NOW);

        product.update("  Tour Cap ", null, new BigDecimal("1500.500"), 75, 3, NOW.plusSeconds(60));

        assertThat(product.getName()).isEqualTo("Tour Cap");
        assertThat(product.getDescription()).isNull();
        assertThat(product.getPrice()).isEqualTo(new BigDecimal("1500.50"));
        assertThat(product.getSellableQuantity()).isEqualTo(75);
        assertThat(product.getPerUserLimit()).isEqualTo(3);
        assertThat(product.getFlashSale()).isSameAs(SALE);
        assertThat(product.getCreatedAt()).isEqualTo(Instant.parse("2026-12-21T08:00:00.123456Z"));
        assertThat(product.getUpdatedAt()).isEqualTo(Instant.parse("2026-12-21T08:01:00.123456Z"));
    }

    @Test
    void rejectedUpdateChangesNothing() {
        SaleProduct product = new SaleProduct(SALE, "Tour Hoodie", null, new BigDecimal("999.99"), 50, 2, NOW);

        assertThatThrownBy(() -> product.update("A", null, new BigDecimal("1.005"), 1, 1, NOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("price");
        assertThatThrownBy(() -> product.update("A", null, BigDecimal.ONE, 0, 1, NOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sellableQuantity");
        assertThatThrownBy(() -> product.update("A", null, BigDecimal.ONE, 1, -1, NOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("perUserLimit");
        assertThatThrownBy(() -> product.update("A", " ", BigDecimal.ONE, 1, 1, NOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("description");
        assertThatThrownBy(() -> product.update("A", null, BigDecimal.ONE, 1, 1, NOW.minusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("createdAt");

        assertThat(product.getName()).isEqualTo("Tour Hoodie");
        assertThat(product.getPrice()).isEqualTo(new BigDecimal("999.99"));
        assertThat(product.getSellableQuantity()).isEqualTo(50);
        assertThat(product.getUpdatedAt()).isEqualTo(product.getCreatedAt());
    }

    @ParameterizedTest
    @EnumSource(value = FlashSaleStatus.class, names = {"PUBLISHED", "CANCELLED"})
    void productsCanBeUpdatedOnlyWhileTheFlashSaleIsADraft(FlashSaleStatus status) {
        FlashSale sale = new FlashSale(1L, "Merch Drop", null, Instant.parse("2027-01-10T10:00:00Z"),
                Instant.parse("2027-01-10T12:00:00Z"), Instant.parse("2026-12-21T08:00:00Z"));
        SaleProduct product = new SaleProduct(sale, "A", null, BigDecimal.ONE, 1, 1, NOW);
        ReflectionTestUtils.setField(sale, "status", status);

        assertThatThrownBy(() -> product.update("B", null, BigDecimal.TEN, 2, 2, NOW))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION));
        assertThat(product.getName()).isEqualTo("A");
    }
}
