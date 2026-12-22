package com.tixrush.tixrush_backend.catalog.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;

/**
 * Argument checks shared by the catalog entities. Violations are programming errors that the API layer prevents with
 * its own request validation (same limits), so they are reported as {@link IllegalArgumentException}. Business rules a
 * client can break with well-formed input (e.g. the sale window) throw a {@link BusinessException} instead.
 *
 * <p>The sale-window rule and the price rule are shared by events/flash sales and ticket categories/sale products
 * (T024), so both kinds of sale validate identically and the rules exist once.
 */
final class CatalogRules {

    /** Decimal places of every catalog price column ({@code DECIMAL(12,2)}). */
    static final int PRICE_SCALE = 2;

    /** Total digits of every catalog price column ({@code DECIMAL(12,2)}). */
    static final int PRICE_PRECISION = 12;

    /** Largest storable price, {@code 9999999999.99}. */
    static final BigDecimal MAX_PRICE = new BigDecimal("9999999999.99");

    /** Problem detail of a sale window that does not end after it starts (events and flash sales). */
    static final String SALE_WINDOW_DETAIL = "The sale must end after it starts (saleEndsAt after saleStartsAt).";

    private CatalogRules() {
    }

    /** Truncates to microseconds, the precision of the {@code DATETIME(6)} columns, so memory equals storage. */
    static Instant toStoredPrecision(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    static <T> T requireNonNull(T value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        return value;
    }

    static String requireText(String value, String name, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        if (value.length() > maxLength) {
            throw new IllegalArgumentException(name + " must not be longer than " + maxLength + " characters");
        }
        return value;
    }

    static int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    /**
     * The sale must end strictly after it starts (FR-09; {@code ck_events_sale_window},
     * {@code ck_flash_sales_sale_window}). Both times must already be at the stored precision.
     *
     * @throws BusinessException {@code INVALID_SALE_CONFIGURATION} (400) otherwise
     */
    static void requireSaleWindow(Instant saleStartsAt, Instant saleEndsAt) {
        if (!saleEndsAt.isAfter(saleStartsAt)) {
            throw new BusinessException(ErrorCode.INVALID_SALE_CONFIGURATION, SALE_WINDOW_DETAIL);
        }
    }

    /** Problem detail of publishing a sale whose end is not in the future (events and flash sales, T027/T028). */
    static final String SALE_ALREADY_ENDED_DETAIL = "The sale has already ended (saleEndsAt must be in the future to "
            + "publish).";

    /**
     * The publish-time schedule rule shared by events (T027) and flash sales (T028): the stored window is still
     * consistent and the sale ends strictly after {@code now}. A sale that has already started may be published.
     *
     * @throws BusinessException {@code INVALID_SALE_CONFIGURATION} (400) otherwise
     */
    static void requirePublishableSaleWindow(Instant saleStartsAt, Instant saleEndsAt, Instant now) {
        requireSaleWindow(saleStartsAt, saleEndsAt);
        if (!saleEndsAt.isAfter(now)) {
            throw new BusinessException(ErrorCode.INVALID_SALE_CONFIGURATION, SALE_ALREADY_ENDED_DETAIL);
        }
    }

    /**
     * A price that is non-negative, has at most {@value #PRICE_SCALE} meaningful decimal places and fits
     * {@code DECIMAL(12,2)}; returned with scale exactly {@value #PRICE_SCALE}, as stored. A value with more decimal
     * places is rejected, never rounded (MySQL itself would round it silently).
     */
    static BigDecimal requirePrice(BigDecimal price) {
        requireNonNull(price, "price");
        if (price.signum() < 0) {
            throw new IllegalArgumentException("price must not be negative");
        }
        if (price.stripTrailingZeros().scale() > PRICE_SCALE) {
            throw new IllegalArgumentException("price must not have more than " + PRICE_SCALE + " decimal places");
        }
        if (price.compareTo(MAX_PRICE) > 0) {
            throw new IllegalArgumentException("price must not be greater than " + MAX_PRICE.toPlainString());
        }
        return price.setScale(PRICE_SCALE);
    }
}
