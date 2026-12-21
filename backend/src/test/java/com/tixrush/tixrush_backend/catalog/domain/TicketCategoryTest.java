package com.tixrush.tixrush_backend.catalog.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** T021: {@link TicketCategory} invariants, mirroring the CHECK constraints of {@code ticket_categories}. */
class TicketCategoryTest {

    private static final Instant NOW = Instant.parse("2026-12-21T08:00:00.123456789Z");

    private static final Event EVENT = new Event(1L, "Concert", null, "Colombo",
            Instant.parse("2027-02-01T18:30:00Z"), Instant.parse("2027-01-10T10:00:00Z"),
            Instant.parse("2027-01-20T10:00:00Z"), Instant.parse("2026-12-21T08:00:00Z"));

    private static TicketCategory category(String name, String price, int quantity, int limit) {
        return new TicketCategory(EVENT, name, price == null ? null : new BigDecimal(price), quantity, limit, NOW);
    }

    @Test
    void newCategoryHasAllValuesSet() {
        TicketCategory category = category("General", "2500.00", 100, 4);

        assertThat(category.getId()).isNull();
        assertThat(category.getEvent()).isSameAs(EVENT);
        assertThat(category.getName()).isEqualTo("General");
        assertThat(category.getPrice()).isEqualTo(new BigDecimal("2500.00"));
        assertThat(category.getSellableQuantity()).isEqualTo(100);
        assertThat(category.getPerUserLimit()).isEqualTo(4);
        assertThat(category.getCreatedAt()).isEqualTo(Instant.parse("2026-12-21T08:00:00.123456Z"));
        assertThat(category.getUpdatedAt()).isEqualTo(category.getCreatedAt());
    }

    @Test
    void priceIsKeptWithScaleTwo() {
        assertThat(category("A", "2500", 1, 1).getPrice()).isEqualTo(new BigDecimal("2500.00"));
        assertThat(category("A", "999.9", 1, 1).getPrice()).isEqualTo(new BigDecimal("999.90"));
        assertThat(category("A", "10.500", 1, 1).getPrice()).isEqualTo(new BigDecimal("10.50"));
        assertThat(category("A", "0", 1, 1).getPrice()).isEqualTo(new BigDecimal("0.00"));
        assertThat(category("A", "9999999999.99", 1, 1).getPrice()).isEqualTo(TicketCategory.MAX_PRICE);
    }

    @Test
    void rejectsInvalidPrices() {
        assertThatThrownBy(() -> category("A", "-0.01", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("negative");
        assertThatThrownBy(() -> category("A", "10.005", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("decimal places");
        assertThatThrownBy(() -> category("A", "10000000000.00", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("greater than");
        assertThatThrownBy(() -> category("A", null, 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("price");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void rejectsNonPositiveQuantityAndLimit(int value) {
        assertThatThrownBy(() -> category("A", "1.00", value, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sellableQuantity");
        assertThatThrownBy(() -> category("A", "1.00", 1, value))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("perUserLimit");
    }

    @Test
    void nameIsStrippedAndMustNotBeBlankOrTooLong() {
        assertThat(category("  VIP \t", "1.00", 1, 1).getName()).isEqualTo("VIP");

        assertThatThrownBy(() -> category(" \t ", "1.00", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("name");
        assertThatThrownBy(() -> category(null, "1.00", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("name");

        String longest = "n".repeat(TicketCategory.NAME_MAX_LENGTH);
        assertThat(category(" " + longest + " ", "1.00", 1, 1).getName()).isEqualTo(longest);
        assertThatThrownBy(() -> category(longest + "n", "1.00", 1, 1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("name");
    }

    @Test
    void requiresEventAndTime() {
        assertThatThrownBy(() -> new TicketCategory(null, "A", BigDecimal.ONE, 1, 1, NOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("event");
        assertThatThrownBy(() -> new TicketCategory(EVENT, "A", BigDecimal.ONE, 1, 1, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("now");
    }
}
