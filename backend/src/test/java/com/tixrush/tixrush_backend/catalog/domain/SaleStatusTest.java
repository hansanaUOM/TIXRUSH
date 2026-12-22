package com.tixrush.tixrush_backend.catalog.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** T029: {@link SaleStatus#derive} with exact boundaries (no database, no system clock). */
class SaleStatusTest {

    private static final Instant START = Instant.parse("2030-01-10T10:00:00.000001Z");
    private static final Instant END = Instant.parse("2030-01-20T10:00:00.000001Z");

    private static SaleStatus at(String now, boolean stock) {
        return SaleStatus.derive(false, START, END, stock, Instant.parse(now));
    }

    @Test
    void beforeTheSaleStartsItIsUpcomingWhateverTheStock() {
        assertThat(at("2030-01-01T00:00:00Z", true)).isEqualTo(SaleStatus.UPCOMING);
        assertThat(at("2030-01-01T00:00:00Z", false)).isEqualTo(SaleStatus.UPCOMING);
        assertThat(at("2030-01-10T10:00:00Z", true)).as("one microsecond before the start").isEqualTo(SaleStatus.UPCOMING);
    }

    @Test
    void exactlyAtTheStartTheSaleIsOpen() {
        assertThat(at("2030-01-10T10:00:00.000001Z", true)).isEqualTo(SaleStatus.ON_SALE);
        assertThat(at("2030-01-10T10:00:00.000001Z", false)).isEqualTo(SaleStatus.SOLD_OUT);
    }

    @Test
    void withinTheWindowItIsOnSaleWhileAnyStockIsLeftOtherwiseSoldOut() {
        assertThat(at("2030-01-15T00:00:00Z", true)).isEqualTo(SaleStatus.ON_SALE);
        assertThat(at("2030-01-15T00:00:00Z", false)).isEqualTo(SaleStatus.SOLD_OUT);
        assertThat(at("2030-01-20T10:00:00Z", true)).as("one microsecond before the end").isEqualTo(SaleStatus.ON_SALE);
    }

    @Test
    void exactlyAtAndAfterTheEndItHasEndedEvenWhenSoldOut() {
        assertThat(at("2030-01-20T10:00:00.000001Z", true)).isEqualTo(SaleStatus.ENDED);
        assertThat(at("2030-01-20T10:00:00.000001Z", false)).isEqualTo(SaleStatus.ENDED);
        assertThat(at("2031-01-01T00:00:00Z", false)).isEqualTo(SaleStatus.ENDED);
    }

    @ParameterizedTest
    @CsvSource({"2030-01-01T00:00:00Z,true", "2030-01-15T00:00:00Z,true", "2030-01-15T00:00:00Z,false",
            "2031-01-01T00:00:00Z,false"})
    void aCancelledSaleIsCancelledWhateverTheDatesOrStock(String now, boolean stock) {
        assertThat(SaleStatus.derive(true, START, END, stock, Instant.parse(now))).isEqualTo(SaleStatus.CANCELLED);
    }

    @Test
    void nowIsComparedAtTheStoredMicrosecondPrecision() {
        // 999 nanoseconds past the last microsecond before the start still truncates to "before the start".
        assertThat(SaleStatus.derive(false, START, END, true, Instant.parse("2030-01-10T10:00:00.000000999Z")))
                .isEqualTo(SaleStatus.UPCOMING);
        // Nanoseconds past the end's microsecond are at the end, so ENDED; nanoseconds just before stay open.
        assertThat(SaleStatus.derive(false, START, END, true, Instant.parse("2030-01-20T10:00:00.000001999Z")))
                .isEqualTo(SaleStatus.ENDED);
        assertThat(SaleStatus.derive(false, START, END, true, Instant.parse("2030-01-20T10:00:00.000000999Z")))
                .isEqualTo(SaleStatus.ON_SALE);
    }

    @Test
    void theStatusNamesAreThePublicContract() {
        assertThat(SaleStatus.values()).extracting(Enum::name)
                .containsExactly("UPCOMING", "ON_SALE", "SOLD_OUT", "ENDED", "CANCELLED");
    }
}
