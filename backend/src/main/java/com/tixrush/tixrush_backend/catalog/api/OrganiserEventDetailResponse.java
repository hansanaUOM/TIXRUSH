package com.tixrush.tixrush_backend.catalog.api;

import java.time.Instant;
import java.util.List;

import com.tixrush.tixrush_backend.catalog.application.EventDetails;
import com.tixrush.tixrush_backend.catalog.application.EventWithTicketCategories;

/**
 * Response of {@code GET /api/v1/organiser/events/{id}} (event detail): the fields of {@link OrganiserEventResponse}
 * plus the event's ticket categories (T023). The list, create and update endpoints keep returning
 * {@link OrganiserEventResponse}, so a paginated list never loads categories.
 *
 * @param ticketCategories oldest first (ascending id); {@code []} when the event has none
 */
public record OrganiserEventDetailResponse(long id, String title, String description, String venue,
        Instant eventStartsAt, Instant saleStartsAt, Instant saleEndsAt, String status, Instant createdAt,
        Instant updatedAt, List<TicketCategoryResponse> ticketCategories) {

    static OrganiserEventDetailResponse from(EventWithTicketCategories detail) {
        EventDetails event = detail.event();
        return new OrganiserEventDetailResponse(event.id(), event.title(), event.description(), event.venue(),
                event.eventStartsAt(), event.saleStartsAt(), event.saleEndsAt(), event.status().name(),
                event.createdAt(), event.updatedAt(),
                detail.ticketCategories().stream().map(TicketCategoryResponse::from).toList());
    }
}
