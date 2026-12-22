package com.tixrush.tixrush_backend.catalog.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * The customer-facing sale status of a published or cancelled sale (plan §4.4, T029), derived at read time from the
 * persisted lifecycle status, the sale window, the injected {@code Clock} and the inventory pools. Never stored. Not
 * to be confused with the persisted lifecycle status ({@link EventStatus}: DRAFT/PUBLISHED/CANCELLED).
 *
 * <p>Rules, in this order ({@link #derive}):
 * <ol>
 *   <li>the sale was cancelled → {@link #CANCELLED} (whatever the dates or stock);</li>
 *   <li>{@code now < saleStartsAt} → {@link #UPCOMING};</li>
 *   <li>{@code now >= saleEndsAt} → {@link #ENDED} (also when sold out);</li>
 *   <li>within the window and no item has stock that can still be obtained → {@link #SOLD_OUT};</li>
 *   <li>otherwise → {@link #ON_SALE}.</li>
 * </ol>
 * So the window is half-open, {@code [saleStartsAt, saleEndsAt)}, compared at microsecond precision like the stored
 * {@code DATETIME(6)} values. The same rules are applied in SQL for the list filters
 * ({@code EventRepository.findPublicPage}, T029; {@code FlashSaleRepository.findPublicPage}, T030);
 * {@code PublicEventCatalogueIT} and {@code PublicFlashSaleCatalogueIT} check that both agree. Shared by events and
 * flash sales: one implementation of the rules.
 */
public enum SaleStatus {

    /** Published; the sale has not started yet. */
    UPCOMING,

    /** Published; the sale is open and at least one item still has stock. */
    ON_SALE,

    /** Published; the sale is open but no item has stock left. */
    SOLD_OUT,

    /** Published; the sale window has passed. */
    ENDED,

    /** The sale was cancelled by its organiser (Q-07). */
    CANCELLED;

    /**
     * Applies the rules above.
     *
     * @param cancelled         whether the persisted lifecycle status is CANCELLED (drafts are never derived)
     * @param saleStartsAt      start of the sale window (inclusive)
     * @param saleEndsAt        end of the sale window (exclusive)
     * @param anyStockAvailable whether at least one item has stock that can still be obtained
     * @param now               current time from the injected {@code Clock}; truncated to microseconds
     */
    public static SaleStatus derive(boolean cancelled, Instant saleStartsAt, Instant saleEndsAt,
            boolean anyStockAvailable, Instant now) {
        if (cancelled) {
            return CANCELLED;
        }
        Instant at = now.truncatedTo(ChronoUnit.MICROS);
        if (at.isBefore(saleStartsAt)) {
            return UPCOMING;
        }
        if (!at.isBefore(saleEndsAt)) {
            return ENDED;
        }
        return anyStockAvailable ? ON_SALE : SOLD_OUT;
    }
}
