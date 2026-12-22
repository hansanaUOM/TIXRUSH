package com.tixrush.tixrush_backend.catalog.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.tixrush.tixrush_backend.catalog.domain.EventStatus;
import com.tixrush.tixrush_backend.catalog.domain.SaleStatus;

/**
 * An event as shown in the public catalogue (T029): only customer-relevant fields (no organiser, no timestamps of
 * record keeping), the persisted lifecycle {@code status} (PUBLISHED or CANCELLED) and the derived {@code saleStatus}.
 * The result of {@link PublicEventCatalogueService}; entities never leave the application layer (decision D-04).
 */
public record PublicEventView(long id, String title, String description, String venue, Instant eventStartsAt,
        Instant saleStartsAt, Instant saleEndsAt, EventStatus status, SaleStatus saleStatus,
        List<Category> ticketCategories) {

    public PublicEventView {
        ticketCategories = List.copyOf(ticketCategories);
    }

    /**
     * A ticket category with the stock a customer can still obtain.
     *
     * @param availableQuantity the {@code available_quantity} of the category's ACTIVE {@code TICKET_CATEGORY} pool;
     *                          {@code 0} when the pool is CLOSED (cancelled sale) or, inconsistently, missing — never
     *                          the configured sellable quantity
     */
    public record Category(long id, String name, BigDecimal price, int perUserLimit, int availableQuantity) {
    }

    /** One page of published events and the time ({@code serverTime}) the statuses were derived at. */
    public record PageResult(org.springframework.data.domain.Page<PublicEventView> events, Instant serverTime) {
    }

    /** One event and the time ({@code serverTime}) its status was derived at. */
    public record Detail(PublicEventView event, Instant serverTime) {
    }
}
