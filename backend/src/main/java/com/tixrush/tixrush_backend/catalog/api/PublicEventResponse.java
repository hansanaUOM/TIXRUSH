package com.tixrush.tixrush_backend.catalog.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.tixrush.tixrush_backend.catalog.application.PublicEventView;

/**
 * An event in the public catalogue (T029). Times are UTC ISO-8601 instants. No organiser or record-keeping fields.
 *
 * @param description      {@code null} when the event has no description
 * @param status           persisted lifecycle status: {@code PUBLISHED} or {@code CANCELLED} (drafts are never public)
 * @param saleStatus       derived customer-facing status: {@code UPCOMING}, {@code ON_SALE}, {@code SOLD_OUT},
 *                         {@code ENDED} or {@code CANCELLED}
 * @param ticketCategories oldest first; {@code []} if none
 */
public record PublicEventResponse(long id, String title, String description, String venue, Instant eventStartsAt,
        Instant saleStartsAt, Instant saleEndsAt, String status, String saleStatus,
        List<PublicTicketCategoryResponse> ticketCategories) {

    /**
     * A ticket category in the public catalogue.
     *
     * @param price             exact amount in the platform currency ({@code tixrush.currency}, LKR)
     * @param availableQuantity units a customer can still obtain: the category's inventory pool; {@code 0} if the sale
     *                          was cancelled
     */
    public record PublicTicketCategoryResponse(long id, String name, BigDecimal price, int perUserLimit,
            int availableQuantity) {

        static PublicTicketCategoryResponse from(PublicEventView.Category category) {
            return new PublicTicketCategoryResponse(category.id(), category.name(), category.price(),
                    category.perUserLimit(), category.availableQuantity());
        }
    }

    static PublicEventResponse from(PublicEventView event) {
        return new PublicEventResponse(event.id(), event.title(), event.description(), event.venue(),
                event.eventStartsAt(), event.saleStartsAt(), event.saleEndsAt(), event.status().name(),
                event.saleStatus().name(),
                event.ticketCategories().stream().map(PublicTicketCategoryResponse::from).toList());
    }
}
