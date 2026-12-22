package com.tixrush.tixrush_backend.catalog.api;

import java.math.BigDecimal;

/**
 * Normalisation of a request price before Bean Validation, shared by {@link TicketCategoryRequest} (T023) and
 * {@link SaleProductRequest} (T025) so both accept exactly the same prices.
 */
final class PriceInput {

    /** Decimal places of every catalog price ({@code DECIMAL(12,2)}; the entities' {@code PRICE_SCALE}). */
    static final int SCALE = 2;

    private PriceInput() {
    }

    /**
     * {@code 10.500} → {@code 10.50} (equal value, as the entities accept it); a value that would need rounding
     * ({@code 10.505}) is returned unchanged so {@code @Digits} rejects it. Never rounds.
     */
    static BigDecimal exactlyAtMoneyScale(BigDecimal price) {
        if (price == null || price.scale() <= SCALE) {
            return price;
        }
        try {
            return price.setScale(SCALE); // no rounding mode: throws if digits would be lost
        } catch (ArithmeticException needsRounding) {
            return price;
        }
    }
}
